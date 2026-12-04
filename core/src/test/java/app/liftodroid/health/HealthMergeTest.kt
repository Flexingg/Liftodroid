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

    @Test fun everyCompletedSetCountsEvenWhenNoDeviceTimedIt() {
        fun h(id: String, reps: Int = 5, w: String = "100kg") = HealthSet("Squat", "squat", start = 0, end = 0, reps = reps, weight = w, setId = id)
        // Five sets done; the phone timed b (with speeds), the watch timed d; a, c and e came from an NFC tag,
        // a headphone gesture and "+ Set", so nobody timed them.
        val meta = WorkoutMeta(t0, t0 + 1_500_000, "A1", sets = listOf(h("a"), h("b"), h("c", reps = 6), h("d"), h("e", reps = 3)))
        val phone = listOf(trace("b", 400_000, listOf(0.6f)))
        val watch = HealthWorkout(t0, t0 + 1_500_000, "A1", sets = listOf(HealthSet("Squat", "squat", start = t0 + 870_000, end = t0 + 900_000, reps = 5, weight = "100kg", setId = "d")))
        val m = HealthMerge.merge(meta, watch, phone, null, 1)!!
        assertEquals(listOf("a", "b", "c", "d", "e"), m.sets.map { it.setId })
        assertEquals(6, m.sets[2].reps) // the numbers come from the finished workout
        assertEquals(t0 + 400_000, m.sets[1].end); assertEquals(listOf(0.6f), m.sets[1].speeds)
        assertEquals(t0 + 900_000, m.sets[3].end)
        // Untimed ones fall between their neighbours, in order, inside the session, without overlapping.
        assertEquals(t0 + 200_000, m.sets[0].end)
        assertEquals(t0 + 650_000, m.sets[2].end)
        assertEquals(t0 + 1_200_000, m.sets[4].end)
        m.sets.zipWithNext().forEach { (x, y) -> assert(x.end <= y.start) { "$x overlaps $y" } }
        m.sets.forEach { assert(it.start >= t0 && it.end <= t0 + 1_500_000) }
        // And they make a valid Health Connect session.
        HealthConnectWriter.buildRecords(m, java.time.ZoneId.of("UTC"))
        HealthConnectWriter.buildPlan(m, java.time.ZoneId.of("UTC"))
    }
}
