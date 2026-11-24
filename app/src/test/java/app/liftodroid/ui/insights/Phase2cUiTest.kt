package app.liftodroid.ui.insights

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import app.liftodroid.data.remote.DashboardPreviewDto
import app.liftodroid.data.remote.DashboardPreviewError
import app.liftodroid.data.remote.DashboardPreviewMuscleGroup
import app.liftodroid.data.remote.DashboardPreviewPoint
import app.liftodroid.data.remote.DashboardPreviewSeries
import app.liftodroid.data.remote.DashboardPreviewWidget
import app.liftodroid.data.remote.DashboardPreviewWindow
import app.liftodroid.domain.Liftohistory
import app.liftodroid.domain.ProgressAnalytics
import app.liftodroid.domain.ProgressPoint
import app.liftodroid.domain.Rm1Formula
import app.liftodroid.domain.WeightUnit
import app.liftodroid.ui.components.MultiTrendChart
import app.liftodroid.ui.components.TrendChart
import app.liftodroid.ui.components.TrendSeries
import app.liftodroid.ui.theme.FlowTheme
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Instant
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class Phase2cUiTest {
    @get:Rule val compose = createComposeRule()

    private val history = (0 until 6).map { i ->
        val day = LocalDate.now().minusDays((10 * (5 - i)).toLong())
        Liftohistory.parse(
            100L + i,
            "${day}T10:00:00Z / dayName: \"A1\" / exercises: {\n  Squat, Barbell / 3x5 ${100 + i * 2.5}kg\n}",
        )
    }

    @Test fun trendChartRangePillsAndWorkoutJump() {
        var openedId: Long? = null
        val points = history.mapIndexed { i, r ->
            ProgressPoint(r.date ?: Instant.now(), 100.0 + i * 5.0, workoutId = r.id)
        }
        compose.setContent {
            FlowTheme(dark = true, reduceTransparency = true) {
                TrendChart(
                    points = points,
                    unitLabel = "kg",
                    showRangePills = true,
                    onOpenWorkout = { openedId = it },
                )
            }
        }
        compose.onNodeWithText("1M").assertExists().performClick()
        compose.onNodeWithText("All").assertExists().performClick()
        compose.onNodeWithText("Workout →").assertExists().performClick()
        assertEquals(105L, openedId)
    }

    @Test fun multiTrendChartLegendToggleAndRangePills() {
        val progress = ProgressAnalytics.forExercise(history, "Squat, Barbell", WeightUnit.KG, Rm1Formula.EPLEY)
        compose.setContent {
            FlowTheme(dark = true, reduceTransparency = true) {
                MultiTrendChart(
                    series = listOf(
                        TrendSeries("Estimated 1RM", progress.e1rm, Color(0xFF9E7BFF)),
                        TrendSeries("Max Weight", progress.maxWeight, Color(0xFFFFC94D)),
                    ),
                    unit = "kg",
                    showRangePills = true,
                )
            }
        }
        compose.onNodeWithText("Estimated 1RM").assertExists()
        compose.onNodeWithText("Max Weight").assertExists().performClick()
        compose.onNodeWithText("3M").assertExists().performClick()
    }

    @Test fun dashboardWidgetCardsRenderAllKinds() {
        val widgets = listOf(
            DashboardPreviewWidget(kind = "value", name = "Weekly Tonnage", value = 12400.0, delta = 450.0, unit = "kg"),
            DashboardPreviewWidget(
                kind = "muscles",
                name = "Muscle Sets",
                window = DashboardPreviewWindow("2026-10-01", "2026-10-28"),
                groups = listOf(DashboardPreviewMuscleGroup("quads", "Quadriceps", 12.0)),
            ),
            DashboardPreviewWidget(
                kind = "calendar",
                name = "Consistency",
                total = 18,
                streakWeeks = 5,
                window = DashboardPreviewWindow("2026-09-01", "2026-10-28"),
            ),
            DashboardPreviewWidget(
                kind = "graph",
                name = "Squat e1RM",
                series = listOf(
                    DashboardPreviewSeries(
                        name = "Squat",
                        status = "ready",
                        pointCount = 6,
                        unit = "kg",
                        first = DashboardPreviewPoint(JsonPrimitive("2026-09-01"), 115.0),
                        last = DashboardPreviewPoint(JsonPrimitive("2026-10-20"), 130.0),
                    ),
                ),
            ),
            DashboardPreviewWidget(kind = "text", name = "Notes", markdown = "Focus on bar speed."),
            DashboardPreviewWidget(kind = "error", name = "Broken Widget", error = "Unknown exercise"),
        )
        val preview = DashboardPreviewDto(
            evaluatedAt = "2026-11-24T00:00:00Z",
            errors = listOf(DashboardPreviewError(line = 3, message = "Unexpected token")),
            widgets = widgets,
        )
        compose.setContent {
            FlowTheme(dark = true, reduceTransparency = true) {
                androidx.compose.foundation.layout.Column {
                    widgets.forEach { w ->
                        DashboardWidgetCard(w, history, WeightUnit.KG, Rm1Formula.EPLEY)
                    }
                }
            }
        }
        compose.onNodeWithText("WEEKLY TONNAGE").assertExists()
        compose.onNodeWithText("Quadriceps").assertExists()
        compose.onNodeWithText("18").assertExists()
        compose.onNodeWithText("5").assertExists()
        compose.onNodeWithText("Focus on bar speed.").assertExists()
        compose.onNodeWithText("Unknown exercise").assertExists()
        assertEquals(1, preview.errors.size)
    }

    @Test fun progressContentRendersUpgradedCharts() {
        compose.setContent {
            FlowTheme(dark = true, reduceTransparency = true) {
                ProgressContent(
                    InsightsUi(
                        loading = false,
                        records = history,
                        exercises = ProgressAnalytics.exerciseLabels(history),
                        unit = WeightUnit.KG,
                        formula = Rm1Formula.RTS,
                    ),
                    bottomInset = 0.dp,
                )
            }
        }
        compose.onNode(androidx.compose.ui.test.hasScrollToNodeAction())
            .performScrollToNode(androidx.compose.ui.test.hasText("Estimated 1RM & Max Weight"))
        compose.onNodeWithText("Estimated 1RM & Max Weight").assertExists()
        compose.onNodeWithText("Max Weight").assertExists()
    }
}
