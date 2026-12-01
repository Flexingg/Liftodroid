package app.liftodroid.health

import androidx.health.connect.client.records.ExerciseSegment
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.TotalCaloriesBurnedRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

class HealthConnectWriterTest {
    private val t0 = 1_760_000_000_000L
    private fun set(name: String, id: String, start: Long, end: Long, reps: Int, w: String = "100kg", warm: Boolean = false) =
        HealthSet(exercise = name, exerciseId = id, start = t0 + start, end = t0 + end, reps = reps, weight = w, isWarmup = warm)

    private val workout = HealthWorkout(
        startTime = t0,
        endTime = t0 + 3_600_000,
        title = "Day 1 · GZCLP",
        sets = listOf(
            set("Squat", "squat", 60_000, 90_000, 5),
            set("Squat", "squat", 240_000, 270_000, 5),
            set("Bench Press", "benchPress", 400_000, 430_000, 8, "60kg"),
            set("Cable Fly", "cableFly", 600_000, 630_000, 12, "20kg"),
        ),
        heartRate = (0 until 1200).map { HrSample(t0 + it * 3_000L, 90 + it % 60) },
        totalKcal = 312.5,
    )

    @Test
    fun `builds a strength session, heart rate chunks and calories`() {
        val records = HealthConnectWriter.buildRecords(workout, ZoneId.of("UTC"))
        val session = records.filterIsInstance<ExerciseSessionRecord>().single()
        assertEquals(ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING, session.exerciseType)
        assertEquals("Day 1 · GZCLP", session.title)
        // Every record is idempotent by clientRecordId.
        assertTrue(records.all { it.metadata.clientRecordId?.startsWith("liftodroid-$t0-") == true })
        assertEquals(1, records.filterIsInstance<TotalCaloriesBurnedRecord>().size)
        val hr = records.filterIsInstance<HeartRateRecord>()
        assertEquals(1200, hr.sumOf { it.samples.size })
        assertEquals(6, hr.size) // 60 min in 10 min chunks
    }

    @Test
    fun `segments are one per set with rest in between and map to lifts`() {
        val segs = HealthConnectWriter.segments(workout.sets, java.time.Instant.ofEpochMilli(t0), java.time.Instant.ofEpochMilli(workout.endTime))
        val types = segs.map { it.segmentType }
        assertEquals(
            listOf(
                ExerciseSegment.EXERCISE_SEGMENT_TYPE_SQUAT, ExerciseSegment.EXERCISE_SEGMENT_TYPE_REST,
                ExerciseSegment.EXERCISE_SEGMENT_TYPE_SQUAT, ExerciseSegment.EXERCISE_SEGMENT_TYPE_REST,
                ExerciseSegment.EXERCISE_SEGMENT_TYPE_BENCH_PRESS, ExerciseSegment.EXERCISE_SEGMENT_TYPE_REST,
                ExerciseSegment.EXERCISE_SEGMENT_TYPE_WEIGHTLIFTING,
            ),
            types,
        )
        assertEquals(listOf(5, 5, 8, 12), segs.filter { it.segmentType != ExerciseSegment.EXERCISE_SEGMENT_TYPE_REST }.map { it.repetitions })
        segs.zipWithNext().forEach { (a, b) -> assertTrue(!a.endTime.isAfter(b.startTime)) }
    }

    @Test
    fun `overlapping and out-of-range sets are clipped instead of rejected`() {
        val messy = listOf(set("Squat", "squat", -5_000, 20_000, 5), set("Squat", "squat", 10_000, 40_000, 5), set("Squat", "squat", 3_590_000, 3_700_000, 5))
        val segs = HealthConnectWriter.segments(messy, java.time.Instant.ofEpochMilli(t0), java.time.Instant.ofEpochMilli(t0 + 3_600_000))
        assertTrue(segs.first().startTime.toEpochMilli() >= t0)
        assertTrue(segs.last().endTime.toEpochMilli() <= t0 + 3_600_000)
        segs.zipWithNext().forEach { (a, b) -> assertTrue(!a.endTime.isAfter(b.startTime)) }
        // The session record accepts them (its constructor validates segment types and ordering).
        HealthConnectWriter.buildRecords(workout.copy(sets = messy), ZoneId.of("UTC"))
    }

    @Test
    fun `every mapped lift is a segment Health Connect allows in a strength session`() {
        val names = listOf(
            "deadlift", "romanianDeadlift", "squat", "frontSquat", "legPress", "legCurl", "legExtension", "lunge", "bulgarianSplitSquat",
            "hipThrust", "benchPress", "inclineBenchPress", "overheadPress", "shoulderPress", "lateralRaise", "frontRaise", "tricepsExtension",
            "bicepCurl", "hammerCurl", "latPulldown", "pullUp", "chinUp", "bentOverRow", "backExtension", "kettlebellSwing", "plank", "crunch",
            "sitUp", "hangingLegRaise", "burpee", "russianTwist", "facePull",
        )
        val start = t0
        val sets = names.mapIndexed { i, n -> HealthSet(n, n, start = start + i * 60_000L, end = start + i * 60_000L + 30_000, reps = 5, equipment = if (i % 2 == 0) "dumbbell" else "barbell") }
        // Throws if any segment type isn't compatible with EXERCISE_TYPE_STRENGTH_TRAINING.
        HealthConnectWriter.buildRecords(workout.copy(sets = sets, endTime = start + names.size * 60_000L + 60_000), ZoneId.of("UTC"))
    }

    @Test
    fun `notes list each lift's sets`() {
        val notes = HealthConnectWriter.setNotes(workout.sets + set("Squat", "squat", 10_000, 20_000, 5, "60kg", warm = true))!!
        assertTrue(notes, notes.contains("Squat: 100 kg × 5, 100 kg × 5 (warm-up 60 kg × 5)"))
        assertTrue(notes, notes.contains("Bench Press: 60 kg × 8"))
    }

    @Test
    fun `workout survives the trip to the phone`() {
        assertEquals(workout, HealthWorkout.decode(workout.encode()))
    }
}
