package app.liftodroid.health

import android.content.Context
import android.os.Build
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ExerciseSegment
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.TotalCaloriesBurnedRecord
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.Energy
import app.liftodroid.domain.Weight
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

sealed interface HealthWriteResult {
    data class Saved(val records: Int) : HealthWriteResult
    /** Health Connect isn't on this device (most watches): hand it to the phone instead. */
    data object Unavailable : HealthWriteResult
    data object NeedsPermission : HealthWriteResult
    data class Failed(val message: String) : HealthWriteResult
}

/**
 * Writes a [HealthWorkout] to Health Connect as:
 *  - one strength-training [ExerciseSessionRecord] with a segment per set (the lift, with its reps) and a REST
 *    segment between sets, so Fitbit / Google Health show the session's structure,
 *  - [HeartRateRecord]s with every sample the watch took,
 *  - a [TotalCaloriesBurnedRecord] for the session.
 *
 * Every record carries a clientRecordId derived from the workout's startTime, so writing the same workout again
 * (a retried Data Layer delivery, a re-sync) replaces it instead of duplicating it.
 */
class HealthConnectWriter(private val context: Context) {

    fun isAvailable(): Boolean =
        HealthConnectClient.getSdkStatus(context) == HealthConnectClient.SDK_AVAILABLE

    suspend fun hasPermissions(): Boolean {
        if (!isAvailable()) return false
        val granted = HealthConnectClient.getOrCreate(context).permissionController.getGrantedPermissions()
        return granted.containsAll(PERMISSIONS)
    }

    suspend fun write(w: HealthWorkout): HealthWriteResult {
        if (!isAvailable()) return HealthWriteResult.Unavailable
        val client = HealthConnectClient.getOrCreate(context)
        val granted = runCatching { client.permissionController.getGrantedPermissions() }.getOrDefault(emptySet())
        if (!granted.containsAll(PERMISSIONS)) return HealthWriteResult.NeedsPermission
        return try {
            val records = buildRecords(w)
            client.insertRecords(records)
            HealthWriteResult.Saved(records.size)
        } catch (e: Exception) {
            HealthWriteResult.Failed(e.message ?: e::class.java.simpleName)
        }
    }

    companion object {
        val PERMISSIONS = setOf(
            HealthPermission.getWritePermission(ExerciseSessionRecord::class),
            HealthPermission.getWritePermission(HeartRateRecord::class),
            HealthPermission.getWritePermission(TotalCaloriesBurnedRecord::class),
        )

        private const val HR_CHUNK_MS = 10 * 60_000L

        /** Pure: everything that gets inserted. Unit-tested on the JVM (record constructors validate themselves). */
        fun buildRecords(w: HealthWorkout, zone: ZoneId = ZoneId.systemDefault()): List<Record> {
            val start = Instant.ofEpochMilli(w.startTime)
            val end = Instant.ofEpochMilli(maxOf(w.endTime, w.startTime + 1_000))
            val offset: (Instant) -> ZoneOffset = { zone.rules.getOffset(it) }
            val device = Device(
                type = if (w.recordedOn == "watch") Device.TYPE_WATCH else Device.TYPE_PHONE,
                manufacturer = w.deviceManufacturer ?: Build.MANUFACTURER,
                model = w.deviceModel ?: Build.MODEL,
            )
            fun meta(kind: String) = Metadata.activelyRecorded(device, "liftodroid-${w.startTime}-$kind", w.endTime)

            val out = mutableListOf<Record>()
            out += ExerciseSessionRecord(
                startTime = start, startZoneOffset = offset(start),
                endTime = end, endZoneOffset = offset(end),
                metadata = meta("session"),
                exerciseType = ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING,
                title = w.title,
                notes = (listOfNotNull(w.notes?.takeIf { it.isNotBlank() }, setNotes(w.sets)).joinToString("\n\n")).ifBlank { null },
                segments = segments(w.sets, start, end),
            )

            val hr = w.heartRate.filter { it.bpm in 1..300 && it.t in w.startTime..end.toEpochMilli() }.sortedBy { it.t }
            hr.groupBy { (it.t - w.startTime) / HR_CHUNK_MS }.values.forEachIndexed { i, chunk ->
                val s = Instant.ofEpochMilli(chunk.first().t)
                val e = Instant.ofEpochMilli(chunk.last().t + 1)
                out += HeartRateRecord(
                    startTime = s, startZoneOffset = offset(s), endTime = e, endZoneOffset = offset(e),
                    samples = chunk.map { HeartRateRecord.Sample(Instant.ofEpochMilli(it.t), it.bpm.toLong()) },
                    metadata = meta("hr$i"),
                )
            }

            w.totalKcal?.takeIf { it > 0 }?.let { kcal ->
                out += TotalCaloriesBurnedRecord(
                    startTime = start, startZoneOffset = offset(start), endTime = end, endZoneOffset = offset(end),
                    energy = Energy.kilocalories(kcal),
                    metadata = meta("kcal"),
                )
            }
            return out
        }

        /**
         * Set spans, clipped into the session and made non-overlapping (Health Connect rejects overlaps), with a
         * REST segment filling each gap between two sets.
         */
        fun segments(sets: List<HealthSet>, start: Instant, end: Instant): List<ExerciseSegment> {
            val out = mutableListOf<ExerciseSegment>()
            var cursor = start.toEpochMilli()
            val endMs = end.toEpochMilli()
            for (s in sets.sortedBy { it.end }) {
                val a = maxOf(s.start, cursor)
                val b = minOf(maxOf(s.end, a + 1_000), endMs)
                if (b <= a) continue
                if (out.isNotEmpty() && a > cursor) {
                    out += ExerciseSegment(Instant.ofEpochMilli(cursor), Instant.ofEpochMilli(a), ExerciseSegment.EXERCISE_SEGMENT_TYPE_REST, 0)
                }
                out += ExerciseSegment(
                    startTime = Instant.ofEpochMilli(a),
                    endTime = Instant.ofEpochMilli(b),
                    segmentType = SegmentMapping.segmentFor(s.exerciseId, s.exercise, s.equipment),
                    repetitions = (s.reps ?: 0).coerceAtLeast(0),
                )
                cursor = b
            }
            return out
        }

        /** "Squat: 100kg × 5, 100kg × 5\nBench Press: 60kg × 8 (warm-up 40kg × 10)" */
        fun setNotes(sets: List<HealthSet>): String? {
            if (sets.isEmpty()) return null
            return sets.groupBy { it.exercise }.entries.joinToString("\n") { (name, ss) ->
                fun fmt(s: HealthSet) = buildString {
                    Weight.parse(s.weight)?.takeIf { it.value > 0 }?.let { append(it.display()).append(" × ") }
                    if (s.holdSec != null && (s.reps == null || s.reps == 0)) append("${s.holdSec}s") else append(s.reps ?: 0)
                }
                val work = ss.filterNot { it.isWarmup }.joinToString(", ", transform = ::fmt)
                val warm = ss.filter { it.isWarmup }.joinToString(", ", transform = ::fmt)
                "$name: " + listOfNotNull(work.ifEmpty { null }, warm.takeIf { it.isNotEmpty() }?.let { "(warm-up $it)" }).joinToString(" ")
            }
        }
    }
}
