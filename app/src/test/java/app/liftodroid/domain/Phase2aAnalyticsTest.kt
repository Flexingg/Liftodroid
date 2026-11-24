package app.liftodroid.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Phase2aAnalyticsTest {
    private fun rec(id: Long, date: String, body: String) =
        Liftohistory.parse(id, "${date}T10:00:00Z / exercises: {\n$body\n}")

    private val history = listOf(
        rec(1001L, "2026-01-01", "  Squat, Barbell / 3x5 100kg, 1x8 80kg"),
        rec(1002L, "2026-01-08", "  Squat, Barbell / 3x5 105kg"),
    )

    @Test fun `ProgressPoint carries workoutId and ExerciseProgress populates maxWeight`() {
        val p = ProgressAnalytics.forExercise(history, "Squat, Barbell", WeightUnit.KG, Rm1Formula.RTS)
        assertEquals(listOf(1001L, 1002L), p.e1rm.map { it.workoutId })
        assertEquals(listOf(1001L, 1002L), p.volume.map { it.workoutId })
        assertEquals(listOf(100.0, 105.0), p.maxWeight.map { it.value })
        assertEquals(listOf(1001L, 1002L), p.maxWeight.map { it.workoutId })
    }

    @Test fun `formula parameter changes e1rm, repTable, records, and PrTargets`() {
        val epley = ProgressAnalytics.forExercise(history, "Squat, Barbell", WeightUnit.KG, Rm1Formula.EPLEY)
        val lombardi = ProgressAnalytics.forExercise(history, "Squat, Barbell", WeightUnit.KG, Rm1Formula.LOMBARDI)
        assertTrue(epley.bestE1rm!!.value != lombardi.bestE1rm!!.value)

        val rowsLombardi = Trends.repTable(history, "Squat, Barbell", WeightUnit.KG, formula = Rm1Formula.LOMBARDI)
        val expected5 = Rm1Formula.estimateWeightFor(lombardi.bestE1rm!!.value, 5, 10.0, Rm1Formula.LOMBARDI)
        assertEquals(expected5, rowsLombardi[4].predicted!!.value, 1e-6)

        val bestsLombardi = Records.currentBests(history, WeightUnit.KG, Rm1Formula.LOMBARDI)
        assertEquals(lombardi.bestE1rm!!.value, bestsLombardi.single().bestE1rm.value, 1e-6)

        val timelineLombardi = Records.timeline(history, WeightUnit.KG, Rm1Formula.LOMBARDI)
        assertEquals(
            lombardi.bestE1rm!!.value,
            timelineLombardi.first { it.kind == RecordKind.E1RM }.value.value,
            1e-6,
        )

        assertFalse(PrTargets.isPr(lombardi, Weight(105.0, WeightUnit.KG), 5, Rm1Formula.LOMBARDI))
        assertTrue(PrTargets.isPr(lombardi, Weight(110.0, WeightUnit.KG), 5, Rm1Formula.LOMBARDI))
        val target = PrTargets.target(
            lombardi,
            Weight(105.0, WeightUnit.KG),
            5,
            Rm1Formula.LOMBARDI,
            { PlateCalculator.step(it, null, 2.5, up = true) },
        )!!
        assertEquals(107.5, target.moreWeight!!.value, 0.0)
        assertTrue(ProgressAnalytics.isE1rmPr(lombardi, LoggedSet(reps = 5, weight = Weight(110.0, WeightUnit.KG)), Rm1Formula.LOMBARDI))
    }
}
