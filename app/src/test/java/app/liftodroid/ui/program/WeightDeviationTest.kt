package app.liftodroid.ui.program

import app.liftodroid.data.remote.CompletedSet
import app.liftodroid.data.remote.EntryDto
import app.liftodroid.data.remote.SetDto
import app.liftodroid.data.remote.WorkoutDto
import app.liftodroid.domain.Weight
import app.liftodroid.domain.WeightUnit
import app.liftodroid.ui.workout.SetFlow
import app.liftodroid.ui.workout.WorkoutViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WeightDeviationTest {

    @Test
    fun `detects deviation for last completed working set with absolute originalWeight`() {
        val workout = WorkoutDto(
            startTime = 1L,
            entries = listOf(
                EntryDto(
                    entryId = "bench",
                    exerciseId = "bench_press",
                    equipment = "barbell",
                    name = "Bench Press",
                    warmupSets = listOf(
                        SetDto(setId = "w1", index = 0, isWarmup = true, reps = 5, weight = "45lb", originalWeight = "45lb", completed = CompletedSet(reps = 5, weight = "50lb")),
                    ),
                    sets = listOf(
                        SetDto(setId = "s1", index = 0, reps = 5, weight = "135lb", originalWeight = "135lb", completed = CompletedSet(reps = 5, weight = "135lb")),
                        SetDto(setId = "s2", index = 1, reps = 5, weight = "135lb", originalWeight = "135lb", completed = CompletedSet(reps = 5, weight = "145lb")),
                    ),
                ),
            ),
        )

        val deviations = WorkoutViewModel.computeWeightDeviations(SetFlow.targets(workout))
        assertEquals(1, deviations.size)
        val dev = deviations["bench"]!!
        assertEquals("Bench Press", dev.exerciseName)
        assertEquals(Weight(135.0, WeightUnit.LB), dev.originalWeight)
        assertEquals(Weight(145.0, WeightUnit.LB), dev.completedWeight)
    }

    @Test
    fun `ignores percentage originalWeight, askWeight sets, and matching weights`() {
        val workout = WorkoutDto(
            startTime = 1L,
            entries = listOf(
                EntryDto(
                    entryId = "squat_pct",
                    exerciseId = "squat",
                    name = "Squat",
                    sets = listOf(
                        SetDto(setId = "s1", index = 0, reps = 5, weight = "100kg", originalWeight = "80%", completed = CompletedSet(reps = 5, weight = "110kg")),
                    ),
                ),
                EntryDto(
                    entryId = "curl_ask",
                    exerciseId = "curl",
                    name = "Bicep Curl",
                    sets = listOf(
                        SetDto(setId = "s2", index = 0, reps = 10, weight = "20lb", originalWeight = "20lb", askWeight = true, completed = CompletedSet(reps = 10, weight = "25lb")),
                    ),
                ),
                EntryDto(
                    entryId = "row_same",
                    exerciseId = "row",
                    name = "Barbell Row",
                    sets = listOf(
                        SetDto(setId = "s3", index = 0, reps = 8, weight = "60kg", originalWeight = "60kg", completed = CompletedSet(reps = 8, weight = "60kg")),
                    ),
                ),
            ),
        )

        val deviations = WorkoutViewModel.computeWeightDeviations(SetFlow.targets(workout))
        assertTrue(deviations.isEmpty())
    }
}
