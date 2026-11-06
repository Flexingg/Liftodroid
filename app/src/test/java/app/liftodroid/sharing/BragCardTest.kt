package app.liftodroid.sharing

import app.liftodroid.domain.LoggedSet
import app.liftodroid.domain.Weight
import app.liftodroid.domain.WeightUnit
import app.liftodroid.ui.workout.PrEvent
import app.liftodroid.ui.workout.SummaryExercise
import app.liftodroid.ui.workout.WorkoutSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class BragCardTest {

    @Test
    fun `generateCard renders 1080x1350 bitmap with PRs`() {
        val summary = WorkoutSummary(
            dayName = "Leg Day Heavy",
            programName = "5/3/1",
            startTime = 1700000000000L,
            endTime = 1700003600000L,
            unit = WeightUnit.KG,
            exercises = listOf(
                SummaryExercise(
                    name = "Barbell Squat",
                    sets = listOf(
                        LoggedSet(reps = 5, weight = Weight(140.0, WeightUnit.KG)),
                        LoggedSet(reps = 5, weight = Weight(140.0, WeightUnit.KG)),
                    ),
                    warmups = emptyList(),
                ),
            ),
            prs = listOf(
                PrEvent(
                    exercise = "Barbell Squat",
                    kind = PrEvent.Kind.E1RM,
                    value = Weight(160.0, WeightUnit.KG),
                    reps = 5,
                    previous = Weight(155.0, WeightUnit.KG),
                ),
            ),
            notes = "Crushed all squat targets today",
        )

        val bitmap = BragCardGenerator.generateCard(summary)
        assertNotNull(bitmap)
        assertEquals(1080, bitmap.width)
        assertEquals(1350, bitmap.height)
    }

    @Test
    fun `generateCard renders cleanly when no PRs were broken`() {
        val summary = WorkoutSummary(
            dayName = "Accessory Volume",
            programName = "Bodybuilding Split",
            startTime = 1700000000000L,
            endTime = 1700002400000L,
            unit = WeightUnit.KG,
            exercises = listOf(
                SummaryExercise(
                    name = "Lat Pulldown",
                    sets = listOf(LoggedSet(reps = 10, weight = Weight(60.0, WeightUnit.KG))),
                    warmups = emptyList(),
                ),
            ),
            prs = emptyList(),
            notes = null,
        )

        val bitmap = BragCardGenerator.generateCard(summary)
        assertNotNull(bitmap)
        assertEquals(1080, bitmap.width)
        assertEquals(1350, bitmap.height)
    }
}
