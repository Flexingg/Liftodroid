package app.liftodroid.report

import app.liftodroid.domain.WeightUnit
import app.liftodroid.health.HrSample
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionReportTest {
    private val t0 = 1_700_000_000_000L

    private fun set(id: String, kg: Int, i: Int, speeds: List<Float>, warm: Boolean = false) =
        SetTrace(id, "Squat", "${kg}kg", speeds.size, warm, t0 + i * 240_000L, t0 + i * 240_000L + 30_000, speeds, "watch")

    /** Up during each set (to 160), down during rest (to 110). */
    private fun hr(): List<HrSample> = (0 until 1200 step 5).map { s ->
        val t = t0 + s * 1000L
        val inSet = (s % 240) < 40
        HrSample(t, if (inSet) 120 + (s % 240) else maxOf(110, 160 - (s % 240 - 40)))
    }

    @Test fun buildsVelocityHeartRateAndProfile() {
        val sets = listOf(
            set("w", 60, 0, listOf(1.0f, 1.02f), warm = true),
            set("a", 100, 1, listOf(0.70f, 0.68f, 0.64f, 0.60f, 0.55f)),
            set("b", 120, 2, listOf(0.55f, 0.52f, 0.47f)),
            set("c", 100, 3, listOf(0.62f, 0.58f, 0.51f, 0.45f)),
        )
        val r = SessionReports.build(t0, t0 + 1_200_000, sets, hr(), maxHr = 190, unit = WeightUnit.KG)
        val e = r.exercises.single()
        assertEquals(4, e.sets.size)
        val a = e.sets.first { it.setId == "a" }
        assertEquals(0.70f, a.best)
        assertEquals(21, a.lossPct) // 0.70 -> 0.55
        assertNotNull(a.avgHr); assertNotNull(a.peakHr)
        assertNotNull(a.recovery); assertTrue(a.recovery!! > 20)
        // First reps at 100 kg: 0.70 then 0.62 => 11 % slower.
        assertEquals(11, e.fatiguePct)
        val lv = e.profile!!
        assertTrue(lv.slope < 0)
        assertTrue(lv.e1rm!!.value in 140.0..200.0)
        assertEquals(5, r.zoneMinutes.size)
        assertTrue(r.highlights.any { "fastest rep" in it })
        assertTrue(r.hasVelocity && r.hasHeartRate)
    }

    @Test fun profileNeedsTwoLoadsAndAFallingLine() {
        assertNull(SessionReports.loadVelocity(listOf(100.0 to 0.6, 100.0 to 0.5), 0.3, WeightUnit.KG))
        assertNull(SessionReports.loadVelocity(listOf(100.0 to 0.5, 120.0 to 0.6), 0.3, WeightUnit.KG).let { it?.e1rm })
    }

    @Test fun heartRateOnlyAndThinning() {
        val r = SessionReports.build(t0, t0 + 1_200_000, emptyList(), hr(), 190, WeightUnit.KG)
        assertTrue(r.hasHeartRate); assertTrue(!r.hasVelocity)
        val thin = SessionDigest.thin((0 until 100).map { HrSample(t0 + it * 1000L, 100) })
        assertEquals(20, thin.size)
        val d = SessionDigest(t0, thin, listOf(set("a", 100, 1, listOf(0.5f))))
        assertEquals(d, SessionDigest.decode(d.encode()))
    }

    @Test fun mergePrefersTheCopyWithSpeeds() {
        val bare = set("a", 100, 1, emptyList()).copy(source = "phone")
        val fast = set("a", 100, 1, listOf(0.6f))
        assertEquals(listOf(fast), SessionReports.mergeSets(listOf(bare), listOf(fast)))
    }
}
