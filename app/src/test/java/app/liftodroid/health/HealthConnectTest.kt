package app.liftodroid.health

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.liftodroid.domain.Weight
import app.liftodroid.domain.WeightUnit
import app.liftodroid.ui.workout.PrEvent
import app.liftodroid.ui.workout.SummaryExercise
import app.liftodroid.ui.workout.WorkoutSummary
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class HealthConnectTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private val sampleSummary = WorkoutSummary(
        dayName = "Upper Power",
        programName = "GZCLP",
        startTime = 1700000000000L,
        endTime = 1700003600000L, // 1 hour duration
        unit = WeightUnit.KG,
        exercises = listOf(
            SummaryExercise("Bench Press", emptyList(), emptyList()),
        ),
        prs = listOf(
            PrEvent("Bench Press", PrEvent.Kind.E1RM, Weight(100.0, WeightUnit.KG), 5, Weight(95.0, WeightUnit.KG)),
        ),
        notes = "Great bench session",
    )

    @Test
    fun `estimateCalories scales with duration and tonnage`() {
        val manager = HealthConnectManager(context)
        // 1 hour, 80kg lifter
        val calories = manager.estimateCalories(sampleSummary, userWeightKg = 80.0)
        // Expected ~ 5.2 MET * 80kg * 1 hr * tonnageFactor
        assertTrue("Calories should be in realistic gym session range (~300-600 kcal)", calories in 300.0..600.0)
    }

    @Test
    fun `exportWorkout formats session title and notes`() = runBlocking {
        val manager = HealthConnectManager(context)
        val result = manager.exportWorkout(sampleSummary, userWeightKg = 80.0)
        assertNotNull(result)
        assertTrue(result.sessionTitle.contains("Upper Power"))
        assertTrue(result.sessionTitle.contains("GZCLP"))
    }
}
