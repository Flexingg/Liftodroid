package app.liftodroid.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PrTargetsTest {
    private fun rec(id: Long, date: String, body: String) = Liftohistory.parse(id, "${date}T10:00:00Z / exercises: {\n$body\n}")

    // Best 5-rep: 105 kg. Best e1RM: 105 × (1 + 5/30) = 122.5 kg.
    private val squat = ProgressAnalytics.historyFor(
        listOf(rec(1, "2026-01-01", "  Squat, Barbell / 3x5 100kg"), rec(2, "2026-01-08", "  Squat, Barbell / 3x5 105kg")),
        "Squat", "barbell", WeightUnit.KG,
    ).progress
    private val kgStep: (Weight) -> Weight = { PlateCalculator.step(it, null, 2.5, up = true) }

    @Test fun `matching your best is not a record, one more step or one more rep is`() {
        val t = PrTargets.target(squat, Weight(105.0, WeightUnit.KG), 5, kgStep)!!
        assertFalse(t.planIsPr)
        assertEquals(107.5, t.moreWeight!!.value, 0.0) // beats the 5-rep record
        assertEquals(6, t.moreReps)                   // 105 × 6 → e1RM 126 > 122.5
        assertEquals("107.5 kg × 5 or 105 kg × 6", PrTargets.describe(t))
    }

    @Test fun `a plan heavier than your best is a record as written`() {
        val t = PrTargets.target(squat, Weight(110.0, WeightUnit.KG), 5, kgStep)!!
        assertTrue(t.planIsPr)
        assertEquals("110 kg × 5 as planned is a record", PrTargets.describe(t))
    }

    @Test fun `a lighter day needs the e1RM, since that rep count is new`() {
        // 3 reps was never done, so only the e1RM counts: 3 reps needs > 111.4 kg; 100 kg needs 7 reps (123.3).
        val t = PrTargets.target(squat, Weight(100.0, WeightUnit.KG), 3, kgStep)!!
        assertEquals(112.5, t.moreWeight!!.value, 0.0)
        assertEquals(7, t.moreReps)
    }

    @Test fun `pounds plans compare against kilogram history`() {
        // 235 lb ≈ 106.6 kg, above the 105 kg five.
        val t = PrTargets.target(squat, Weight(235.0, WeightUnit.LB), 5) { PlateCalculator.step(it, null, 5.0, up = true) }!!
        assertTrue(t.planIsPr)
        val at225 = PrTargets.target(squat, Weight(225.0, WeightUnit.LB), 5) { PlateCalculator.step(it, null, 5.0, up = true) }!!
        assertEquals(235.0, at225.moreWeight!!.value, 0.0) // 230 lb = 104.3 kg isn't enough
    }

    @Test fun `no history means no target, and the top set is the heaviest`() {
        val empty = ProgressAnalytics.historyFor(emptyList(), "Deadlift", null, WeightUnit.KG).progress
        assertNull(PrTargets.target(empty, Weight(100.0, WeightUnit.KG), 5, kgStep))
        val top = PrTargets.topSet(listOf(Weight(100.0, WeightUnit.KG) to 5, Weight(110.0, WeightUnit.KG) to 3, Weight(110.0, WeightUnit.KG) to 4), { it.first }, { it.second })
        assertEquals(Weight(110.0, WeightUnit.KG) to 4, top)
    }
}
