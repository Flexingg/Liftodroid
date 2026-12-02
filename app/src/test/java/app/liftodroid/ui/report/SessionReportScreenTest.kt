package app.liftodroid.ui.report

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import app.liftodroid.domain.WeightUnit
import app.liftodroid.health.HrSample
import app.liftodroid.report.SessionReports
import app.liftodroid.report.SetTrace
import app.liftodroid.ui.theme.FlowTheme
import app.liftodroid.ui.workout.SummaryExercise
import app.liftodroid.ui.workout.SummaryScreen
import app.liftodroid.ui.workout.WorkoutSummary
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class SessionReportScreenTest {
    @get:Rule val compose = createComposeRule()
    private val t0 = 1_700_000_000_000L

    private fun report() = SessionReports.build(
        t0, t0 + 1_500_000,
        listOf(
            SetTrace("w", "Squat", "60kg", 5, true, t0 + 60_000, t0 + 90_000, listOf(1.0f, 1.02f, 0.98f), "watch"),
            SetTrace("a", "Squat", "100kg", 5, false, t0 + 300_000, t0 + 330_000, listOf(0.70f, 0.68f, 0.64f, 0.60f, 0.55f), "phone"),
            SetTrace("b", "Squat", "120kg", 3, false, t0 + 540_000, t0 + 565_000, listOf(0.55f, 0.52f, 0.43f), "watch"),
            SetTrace("c", "Squat", "100kg", 5, false, t0 + 780_000, t0 + 810_000, listOf(0.62f, 0.58f, 0.55f, 0.50f, 0.45f), "phone"),
            SetTrace("d", "Bench Press", "80kg", 8, false, t0 + 1_020_000, t0 + 1_050_000, listOf(0.5f, 0.48f, 0.45f, 0.43f, 0.40f, 0.36f, 0.33f, 0.28f), "watch"),
        ),
        (0 until 1500 step 5).map { s -> val ph = s % 240; HrSample(t0 + s * 1000L, if (ph in 60..100) 130 + (ph - 60) else maxOf(105, 165 - (ph - 100) / 2)) },
        maxHr = 190, unit = WeightUnit.KG,
    )

    @Test fun reportRenders() {
        compose.setContent { FlowTheme(dark = true, reduceTransparency = true) { SessionReportScreen(report(), 190, onClose = {}) } }
        compose.onNodeWithText("Session report").assertIsDisplayed()
        compose.onNodeWithText("Copy highlights").assertIsDisplayed()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/session-report.png")
        compose.onNodeWithText("Bench Press").performScrollTo().assertIsDisplayed()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/session-report-2.png")
    }

    @Test fun summaryOpensReport() {
        val summary = WorkoutSummary("A1", "GZCLP", t0, t0 + 1_500_000, WeightUnit.KG, listOf(SummaryExercise("Squat", emptyList(), emptyList())), emptyList(), null)
        compose.setContent { FlowTheme(dark = true, reduceTransparency = true) { SummaryScreen(summary, null, onDone = {}, report = report()) } }
        compose.onNodeWithTag("open_session_report").performScrollTo().performClick()
        compose.onNodeWithTag("session_report").assertIsDisplayed()
    }
}
