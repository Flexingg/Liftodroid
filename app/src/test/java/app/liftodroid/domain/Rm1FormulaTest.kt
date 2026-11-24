package app.liftodroid.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.math.pow

class Rm1FormulaTest {

    @Test fun `fromKey resolves known keys and defaults to RTS`() {
        assertEquals(Rm1Formula.RTS, Rm1Formula.fromKey("rts"))
        assertEquals(Rm1Formula.EPLEY, Rm1Formula.fromKey("epley"))
        assertEquals(Rm1Formula.BRZYCKI, Rm1Formula.fromKey("brzycki"))
        assertEquals(Rm1Formula.LOMBARDI, Rm1Formula.fromKey("lombardi"))
        assertEquals(Rm1Formula.RTS, Rm1Formula.fromKey(null))
        assertEquals(Rm1Formula.RTS, Rm1Formula.fromKey("unknown"))
    }

    @Test fun `1 rep at RPE 10 returns 1_0 across all formulas`() {
        for (formula in Rm1Formula.entries) {
            assertEquals(1.0, Rm1Formula.rpeMultiplier(1, 10.0, formula), 1e-9)
        }
    }

    @Test fun `RTS matches Liftosaur piecewise chart and Epley tail`() {
        // x = 10 - 10 + (1 - 1) = 0 -> 1.0
        assertEquals(1.0, Rm1Formula.rpeMultiplier(1, 10.0, Rm1Formula.RTS), 1e-9)

        // x = 2.0 (e.g. 3 reps @10 or 1 rep @8): quadratic fit (0.347619 * 4 - 4.60714 * 2 + 99.9667) / 100
        val expectedX2 = (0.347619 * 4.0 - 4.60714 * 2.0 + 99.9667) / 100.0
        assertEquals(expectedX2, Rm1Formula.rpeMultiplier(3, 10.0, Rm1Formula.RTS), 1e-9)
        assertEquals(expectedX2, Rm1Formula.rpeMultiplier(1, 8.0, Rm1Formula.RTS), 1e-9)

        // x = 4.0 (5 reps @10): linear fit (-2.64249 * 4 + 97.0955) / 100
        val expectedX4 = (-2.64249 * 4.0 + 97.0955) / 100.0
        assertEquals(expectedX4, Rm1Formula.rpeMultiplier(5, 10.0, Rm1Formula.RTS), 1e-9)

        // x = 16.0 (edge) and x = 20.0 (Epley tail)
        val rtsFit16 = (-2.64249 * 16.0 + 97.0955) / 100.0
        assertEquals(rtsFit16, Rm1Formula.rpeMultiplier(17, 10.0, Rm1Formula.RTS), 1e-9)
        val expectedX20 = rtsFit16 * (30.0 + 16.0 + 1.0) / (30.0 + 20.0 + 1.0)
        assertEquals(expectedX20, Rm1Formula.rpeMultiplier(15, 4.0, Rm1Formula.RTS), 1e-9)
    }

    @Test fun `Epley, Brzycki, and Lombardi match Liftosaur formulas`() {
        // 5 reps @ 9 RPE -> repsToFailure = 6
        assertEquals(1.0 / (1.0 + 6.0 / 30.0), Rm1Formula.rpeMultiplier(5, 9.0, Rm1Formula.EPLEY), 1e-9)
        assertEquals((37.0 - 6.0) / 36.0, Rm1Formula.rpeMultiplier(5, 9.0, Rm1Formula.BRZYCKI), 1e-9)
        assertEquals(6.0.pow(-0.1), Rm1Formula.rpeMultiplier(5, 9.0, Rm1Formula.LOMBARDI), 1e-9)

        // Brzycki clamps repsToFailure at 30
        assertEquals((37.0 - 30.0) / 36.0, Rm1Formula.rpeMultiplier(28, 5.0, Rm1Formula.BRZYCKI), 1e-9)
    }

    @Test fun `rpeMultiplier clamps reps and rpe bounds`() {
        assertEquals(Rm1Formula.rpeMultiplier(1, 10.0, Rm1Formula.EPLEY), Rm1Formula.rpeMultiplier(0, 12.0, Rm1Formula.EPLEY), 1e-9)
        assertEquals(Rm1Formula.rpeMultiplier(30, 1.0, Rm1Formula.EPLEY), Rm1Formula.rpeMultiplier(50, -3.0, Rm1Formula.EPLEY), 1e-9)
    }

    @Test fun `estimate1Rm handles invalid inputs and round-trips with estimateWeightFor`() {
        assertNull(Rm1Formula.estimate1Rm(0.0, 5))
        assertNull(Rm1Formula.estimate1Rm(-100.0, 5))
        assertNull(Rm1Formula.estimate1Rm(100.0, 0))
        assertNull(Rm1Formula.estimate1Rm(100.0, 31))
        assertEquals(225.0, Rm1Formula.estimate1Rm(225.0, 1, 10.0, Rm1Formula.EPLEY)!!, 1e-9)

        for (formula in Rm1Formula.entries) {
            val e1rm = Rm1Formula.estimate1Rm(100.0, 8, 8.5, formula)!!
            val back = Rm1Formula.estimateWeightFor(e1rm, 8, 8.5, formula)
            assertEquals(100.0, back, 1e-9)
        }
    }

    @Test fun `previewText produces expected formatted percentages`() {
        assertEquals("5 reps: 87% · 10 reps: 73% · 15 reps: 60%", Rm1Formula.previewText(Rm1Formula.RTS))
        assertEquals("5 reps: 86% · 10 reps: 75% · 15 reps: 67%", Rm1Formula.previewText(Rm1Formula.EPLEY))
        assertEquals("5 reps: 89% · 10 reps: 75% · 15 reps: 61%", Rm1Formula.previewText(Rm1Formula.BRZYCKI))
        assertEquals("5 reps: 85% · 10 reps: 79% · 15 reps: 76%", Rm1Formula.previewText(Rm1Formula.LOMBARDI))
    }
}
