package app.liftodroid.health

import app.liftodroid.report.SessionDigest
import app.liftodroid.report.SetTrace
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HealthMergeTest {
    private val t0 = 1_760_000_000_000L
    private fun trace(id: String, end: Long, speeds: List<Float> = emptyList(), src: String = "phone") =
        SetTrace(id, "Squat", "100kg", 5, false, t0 + end - 30_000, t0 + end, speeds, src, exerciseId = "squat", rpe = 8.0)

    @Test fun phoneAndWatchCombineIntoOneWorkout() {
        val meta = WorkoutMeta(t0, t0 + 3_600_000, "A1 · GZCLP", "felt good")
        val watch = HealthWorkout(
            startTime = t0, endTime = t0 + 3_590_000, title = "A1", recordedOn = "watch", deviceModel = "Pixel Watch 5",
            sets = listOf(HealthSet("Squat", "squat", start = t0 + 270_000, end = t0 + 300_000, reps = 5, weight = "100kg", setId = "b")),
            heartRate = listOf(HrSample(t0 + 1000, 120), HrSample(t0 + 2000, 130)), totalKcal = 300.0, steps = 250,
        )
        val m = HealthMerge.merge(meta, watch, listOf(trace("a", 120_000, listOf(0.6f)), trace("b", 300_000)), null, version = 42)!!
        assertEquals("A1 · GZCLP", m.title)
        assertEquals("felt good", m.notes)
        assertEquals(t0 + 3_600_000, m.endTime)
        assertEquals(listOf("a", "b"), m.sets.map { it.setId }) // "b" logged on both: counted once
        assertEquals(listOf(0.6f), m.sets.first().speeds)
        assertEquals(8.0, m.sets.first().rpe)
        assertEquals(2, m.heartRate.size); assertEquals(300.0, m.totalKcal); assertEquals(250L, m.steps)
        assertEquals("watch", m.recordedOn); assertEquals("Pixel Watch 5", m.deviceModel); assertEquals(42L, m.version)
    }

    @Test fun phoneAloneAndDigestHeartRate() {
        val meta = WorkoutMeta(t0, t0 + 600_000, "Day 1")
        val alone = HealthMerge.merge(meta, null, listOf(trace("a", 120_000)), null, 1, phoneModel = "Pixel 10")!!
        assertEquals("phone", alone.recordedOn); assertEquals("Pixel 10", alone.deviceModel)
        val withDigest = HealthMerge.merge(meta, null, emptyList(), SessionDigest(t0, listOf(HrSample(t0 + 5000, 110)), listOf(trace("w", 200_000, src = "watch"))), 2)!!
        assertEquals("watch", withDigest.recordedOn)
        assertEquals(listOf("w"), withDigest.sets.map { it.setId })
        assertNull(HealthMerge.merge(null, null, emptyList(), null, 3))
    }
}
