package app.liftodroid.health

import android.content.Context
import android.os.Build
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ExerciseSegment
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.HealthConnectFeatures
import androidx.health.connect.client.records.ExerciseCompletionGoal
import androidx.health.connect.client.records.ExercisePerformanceTarget
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.PlannedExerciseBlock
import androidx.health.connect.client.records.PlannedExerciseSessionRecord
import androidx.health.connect.client.records.PlannedExerciseStep
import androidx.health.connect.client.records.PowerRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.TotalCaloriesBurnedRecord
import androidx.health.connect.client.units.Mass
import androidx.health.connect.client.units.Power
import app.liftodroid.domain.WeightUnit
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
 *  - a [TotalCaloriesBurnedRecord] for the session,
 *  - optional, when allowed: a [StepsRecord] (steps between stations), [PowerRecord]s (each rep's bar power: load ×
 *    g × bar speed), and a [PlannedExerciseSessionRecord] that the session links to, holding every set's weight,
 *    reps, RPE and AMRAP: the only place Health Connect keeps the weight you lifted.
 *
 * Every record carries a clientRecordId derived from the workout's startTime, so writing the same workout again
 * (a retried Data Layer delivery, a re-sync) replaces it instead of duplicating it.
 */
class HealthConnectWriter(
    private val context: Context?,
    /** Tests hand in a fake Health Connect here. */
    private val clientFor: (() -> HealthConnectClient)? = null,
) {

    fun isAvailable(): Boolean =
        clientFor != null || HealthConnectClient.getSdkStatus(context!!) == HealthConnectClient.SDK_AVAILABLE

    private fun client(): HealthConnectClient = clientFor?.invoke() ?: HealthConnectClient.getOrCreate(context!!)

    suspend fun hasPermissions(): Boolean {
        if (!isAvailable()) return false
        val granted = client().permissionController.getGrantedPermissions()
        return granted.containsAll(PERMISSIONS)
    }

    suspend fun write(w: HealthWorkout): HealthWriteResult {
        if (!isAvailable()) return HealthWriteResult.Unavailable
        val client = client()
        val granted = runCatching { client.permissionController.getGrantedPermissions() }.getOrDefault(emptySet())
        if (!granted.containsAll(PERMISSIONS)) return HealthWriteResult.NeedsPermission
        return try {
            // The plan first: the session links to it by the id Health Connect gives it.
            var planId: String? = null
            var planned = 0
            val planAllowed = PLANNED in granted && runCatching {
                client.features.getFeatureStatus(HealthConnectFeatures.FEATURE_PLANNED_EXERCISE) == HealthConnectFeatures.FEATURE_STATUS_AVAILABLE
            }.getOrDefault(false)
            if (planAllowed) buildPlan(w)?.let { plan ->
                planId = runCatching { client.insertRecords(listOf(plan)).recordIdsList.firstOrNull() }.getOrNull()
                if (planId != null) planned = 1
            }
            val records = buildRecords(w, plannedId = planId).filter { r ->
                when (r) {
                    is StepsRecord -> STEPS in granted
                    is PowerRecord -> POWER in granted
                    else -> true
                }
            }
            try {
                client.insertRecords(records)
                HealthWriteResult.Saved(records.size + planned)
            } catch (e: Exception) {
                // Health Connect takes a batch all or nothing. If an extra (steps, power) was refused, still save
                // what matters most: the session, its heart rate and calories.
                val core = records.filter { it is ExerciseSessionRecord || it is HeartRateRecord || it is TotalCaloriesBurnedRecord }
                if (core.size == records.size) throw e
                client.insertRecords(core)
                HealthWriteResult.Saved(core.size + planned)
            }
        } catch (e: Exception) {
            HealthWriteResult.Failed(e.message ?: e::class.java.simpleName)
        }
    }

    companion object {
        /** Needed to write anything. */
        val PERMISSIONS = setOf(
            HealthPermission.getWritePermission(ExerciseSessionRecord::class),
            HealthPermission.getWritePermission(HeartRateRecord::class),
            HealthPermission.getWritePermission(TotalCaloriesBurnedRecord::class),
        )
        val STEPS = HealthPermission.getWritePermission(StepsRecord::class)
        val POWER = HealthPermission.getWritePermission(PowerRecord::class)
        val PLANNED = HealthPermission.getWritePermission(PlannedExerciseSessionRecord::class)
        /** What to ask for: the required ones plus the extras (written when granted, skipped when not). */
        val ALL_PERMISSIONS = PERMISSIONS + setOf(STEPS, POWER, PLANNED)

        private const val G = 9.80665

        private const val HR_CHUNK_MS = 10 * 60_000L

        /** Pure: everything that gets inserted. Unit-tested on the JVM (record constructors validate themselves). */
        fun buildRecords(w: HealthWorkout, zone: ZoneId = ZoneId.systemDefault(), plannedId: String? = null): List<Record> {
            val start = Instant.ofEpochMilli(w.startTime)
            val end = Instant.ofEpochMilli(maxOf(w.endTime, w.startTime + 1_000))
            val offset: (Instant) -> ZoneOffset = { zone.rules.getOffset(it) }
            val device = Device(
                type = if (w.recordedOn == "watch") Device.TYPE_WATCH else Device.TYPE_PHONE,
                manufacturer = w.deviceManufacturer ?: Build.MANUFACTURER,
                model = w.deviceModel ?: Build.MODEL,
            )
            fun meta(kind: String) = Metadata.activelyRecorded(device, "liftodroid-${w.startTime}-$kind", maxOf(w.version, w.endTime))

            val out = mutableListOf<Record>()
            out += ExerciseSessionRecord(
                startTime = start, startZoneOffset = offset(start),
                endTime = end, endZoneOffset = offset(end),
                metadata = meta("session"),
                exerciseType = ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING,
                title = w.title,
                notes = (listOfNotNull(w.notes?.takeIf { it.isNotBlank() }, setNotes(w.sets)).joinToString("\n\n")).ifBlank { null },
                segments = segments(w.sets, start, end),
                plannedExerciseSessionId = plannedId,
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
            w.steps?.takeIf { it > 0 }?.let { n ->
                out += StepsRecord(startTime = start, startZoneOffset = offset(start), endTime = end, endZoneOffset = offset(end), count = n, metadata = meta("steps"))
            }

            val power = powerSamples(w.sets).filter { it.first in w.startTime until end.toEpochMilli() }
            power.groupBy { (it.first - w.startTime) / HR_CHUNK_MS }.values.forEachIndexed { i, chunk ->
                val s = Instant.ofEpochMilli(chunk.first().first)
                val e = Instant.ofEpochMilli(chunk.last().first + 1)
                out += PowerRecord(
                    startTime = s, startZoneOffset = offset(s), endTime = e, endZoneOffset = offset(e),
                    samples = chunk.map { PowerRecord.Sample(Instant.ofEpochMilli(it.first), Power.watts(it.second)) },
                    metadata = meta("power$i"),
                )
            }
            return out
        }

        /**
         * Each rep's mean concentric power: load × g × bar speed, at the moment the rep ended (spread evenly over the
         * set when the rep times weren't kept). Bodyweight and unloaded sets have no load to go on, so none.
         */
        fun powerSamples(sets: List<HealthSet>): List<Pair<Long, Double>> = sets.flatMap { s ->
            val kg = Weight.parse(s.weight)?.to(WeightUnit.KG)?.value?.takeIf { it > 0 } ?: return@flatMap emptyList()
            val speeds = s.speeds.filter { it > 0f && it < 5f }
            if (speeds.isEmpty()) return@flatMap emptyList()
            val times = s.repEnds.takeIf { it.size == speeds.size }
                ?: List(speeds.size) { i -> s.start + (s.end - s.start) * (i + 1) / (speeds.size + 1) }
            speeds.zip(times) { v, t -> t to kg * G * v }
        }.sortedBy { it.first }.distinctBy { it.first }

        /**
         * What was done, set by set, as a planned session (one block per lift, one step per set with its reps,
         * weight, RPE and AMRAP), so the weights live in Health Connect too. Null when there's nothing to plan.
         */
        fun buildPlan(w: HealthWorkout, zone: ZoneId = ZoneId.systemDefault()): PlannedExerciseSessionRecord? {
            val sets = w.sets.sortedBy { it.end }
            if (sets.isEmpty()) return null
            val start = Instant.ofEpochMilli(w.startTime)
            val end = Instant.ofEpochMilli(maxOf(w.endTime, w.startTime + 1_000))
            val device = Device(type = if (w.recordedOn == "watch") Device.TYPE_WATCH else Device.TYPE_PHONE,
                manufacturer = w.deviceManufacturer ?: Build.MANUFACTURER, model = w.deviceModel ?: Build.MODEL)
            val blocks = sets.groupBy { it.exercise }.map { (name, ss) ->
                PlannedExerciseBlock(
                    repetitions = 1,
                    steps = ss.map { s ->
                        val goal: ExerciseCompletionGoal = when {
                            (s.reps ?: 0) > 0 -> ExerciseCompletionGoal.RepetitionsGoal(s.reps!!)
                            (s.holdSec ?: 0) > 0 -> ExerciseCompletionGoal.DurationGoal(java.time.Duration.ofSeconds(s.holdSec!!.toLong()))
                            else -> ExerciseCompletionGoal.ManualCompletion
                        }
                        val targets = buildList<ExercisePerformanceTarget> {
                            Weight.parse(s.weight)?.to(WeightUnit.KG)?.value?.takeIf { it > 0 }?.let { add(ExercisePerformanceTarget.WeightTarget(Mass.kilograms(it))) }
                            s.rpe?.let { add(ExercisePerformanceTarget.RateOfPerceivedExertionTarget(it.toInt().coerceIn(0, 10))) }
                            if (s.isAmrap) add(ExercisePerformanceTarget.AmrapTarget)
                        }
                        PlannedExerciseStep(
                            exerciseType = SegmentMapping.segmentFor(s.exerciseId, s.exercise, s.equipment),
                            exercisePhase = if (s.isWarmup) PlannedExerciseStep.EXERCISE_PHASE_WARMUP else PlannedExerciseStep.EXERCISE_PHASE_ACTIVE,
                            completionGoal = goal,
                            performanceTargets = targets,
                            description = listOfNotNull(Weight.parse(s.weight)?.takeIf { it.value > 0 }?.display(), s.reps?.let { "× $it" }).joinToString(" ").ifEmpty { null },
                        )
                    },
                    description = name,
                )
            }
            return PlannedExerciseSessionRecord(
                startTime = start, startZoneOffset = zone.rules.getOffset(start),
                endTime = end, endZoneOffset = zone.rules.getOffset(end),
                metadata = Metadata.activelyRecorded(device, "liftodroid-${w.startTime}-plan", maxOf(w.version, w.endTime)),
                blocks = blocks,
                exerciseType = ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING,
                title = w.title,
                notes = null,
            )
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
