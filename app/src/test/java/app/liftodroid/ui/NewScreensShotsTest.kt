package app.liftodroid.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.outlined.FitnessCenter
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Insights
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.FitnessCenter
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Insights
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import app.liftodroid.data.ActiveWorkout
import app.liftodroid.data.DrainResult
import app.liftodroid.data.remote.CompletedSet
import app.liftodroid.data.remote.EntryDto
import app.liftodroid.data.remote.SetDto
import app.liftodroid.data.remote.WorkoutDto
import app.liftodroid.domain.HistoryRecord
import app.liftodroid.domain.Liftohistory
import app.liftodroid.domain.ProgressAnalytics
import app.liftodroid.domain.UnitPref
import app.liftodroid.domain.WeightUnit
import app.liftodroid.domain.historyFor
import app.liftodroid.ui.insights.HistoryContent
import app.liftodroid.ui.insights.InsightsUi
import app.liftodroid.ui.settings.SettingsContent
import app.liftodroid.ui.theme.FlowTheme
import app.liftodroid.ui.theme.LocalShowExerciseImages
import app.liftodroid.ui.workout.ExerciseHistoryContent
import app.liftodroid.ui.workout.ExerciseRef
import app.liftodroid.ui.workout.HistorySheetState
import app.liftodroid.ui.workout.LocalPhase
import app.liftodroid.ui.workout.SetFlow
import app.liftodroid.ui.workout.WorkoutActions
import app.liftodroid.ui.workout.WorkoutContent
import app.liftodroid.ui.workout.WorkoutUi
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Renders the new screens to build/outputs/roborazzi (only when run with -Proborazzi.test.record=true). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class NewScreensShotsTest {
    @get:Rule val compose = createComposeRule()

    private fun set(id: String, done: Boolean = false) =
        SetDto(setId = id, index = 0, reps = 5, weight = "100kg", timer = 120, completed = if (done) CompletedSet(reps = 5, weight = "100kg") else null)

    private val workout = WorkoutDto(
        programName = "GZCLP", dayName = "A1", startTime = System.currentTimeMillis() - 600_000,
        entries = listOf(
            EntryDto("squat", "squat", "barbell", "Squat", imageUrl = "/x/squat.png", sets = listOf(set("a1", true), set("a2"), set("a3"), set("a4"))),
            EntryDto("bench", "bench_press", "barbell", "Bench Press", imageUrl = "/x/bench.png", sets = listOf(set("b1"), set("b2"), set("b3"))),
            EntryDto("row", "bent_over_row", "barbell", "Bent Over Row", sets = listOf(set("c1"), set("c2"))),
        ),
    )

    @Test fun workout() {
        val active = ActiveWorkout(workout, true, 0, emptySet(), 0, 0, false)
        val flow = SetFlow.resolve(workout, emptySet(), 0, 0, LocalPhase.Idle, null, false, System.currentTimeMillis())
        compose.setContent {
            FlowTheme(dark = true, reduceTransparency = true) {
                CompositionLocalProvider(LocalShowExerciseImages provides false) {
                    WorkoutContent(WorkoutUi(active, flow, SetFlow.targets(workout), emptyMap(), DrainResult.Done), WorkoutActions({}, {}, {}, {}, {}, {}, {}, {}))
                }
            }
        }
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/workout-slim.png")
    }

    @Test fun settings() {
        compose.setContent { FlowTheme(dark = true, reduceTransparency = true) { SettingsContent(true, false, UnitPref.LB, {}, {}, {}, {}, 80.dp) } }
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/settings.png")
    }

    private val records: List<HistoryRecord> = listOf(
        Liftohistory.parse(1, "2026-01-01T10:00:00Z / program: \"GZCLP\" / dayName: \"A1\" / duration: 3300s / exercises: {\n  Squat, Barbell / 3x5 100kg @8 / warmup: 1x5 60kg\n  Bench Press, Barbell / 3x8 60kg\n}"),
        Liftohistory.parse(2, "2026-01-08T10:00:00Z / program: \"GZCLP\" / dayName: \"A2\" / exercises: {\n  Squat, Barbell / 3x5 105kg, 1x8 90kg\n}"),
        Liftohistory.parse(3, "2026-01-15T10:00:00Z / program: \"GZCLP\" / dayName: \"A1\" / exercises: {\n  Squat, Barbell / 3x5 107.5kg, 1x1 125kg\n}"),
        Liftohistory.parse(4, "something the parser can't read\nsecond line of raw text"),
    )

    @Test fun historyTab() {
        compose.setContent {
            FlowTheme(dark = true, reduceTransparency = true) { HistoryContent(InsightsUi(false, records.reversed()), 80.dp) }
        }
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/history-tab.png")
    }

    @Test fun exerciseSheetContent() {
        val h = ProgressAnalytics.historyFor(records, "Squat", "barbell", WeightUnit.KG)
        compose.setContent {
            FlowTheme(dark = true, reduceTransparency = true) {
                CompositionLocalProvider(LocalShowExerciseImages provides false) {
                    Box(Modifier.fillMaxSize().background(app.liftodroid.ui.theme.Flow.colors.surfaceSolid)) {
                        ExerciseHistoryContent(HistorySheetState(ExerciseRef("Squat", "barbell", null), h))
                    }
                }
            }
        }
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/exercise-sheet.png")
    }

    @Test fun workoutWithIsland() {
        val active = ActiveWorkout(workout, true, 0, emptySet(), 0, 0, false)
        val flow = SetFlow.resolve(workout, emptySet(), 0, 0, LocalPhase.Idle, null, false, System.currentTimeMillis())
        compose.setContent {
            FlowTheme(dark = true, reduceTransparency = true) {
                CompositionLocalProvider(LocalShowExerciseImages provides false) {
                    Box(Modifier.fillMaxSize()) {
                        WorkoutContent(WorkoutUi(active, flow, SetFlow.targets(workout), emptyMap(), DrainResult.Done), WorkoutActions({}, {}, {}, {}, {}, {}, {}, {}), bottomInset = 104.dp)
                        app.liftodroid.ui.shell.FloatingIsland(
                            listOf(
                                app.liftodroid.ui.shell.IslandTab("Workout", androidx.compose.material.icons.Icons.Outlined.FitnessCenter, androidx.compose.material.icons.Icons.Rounded.FitnessCenter),
                                app.liftodroid.ui.shell.IslandTab("History", androidx.compose.material.icons.Icons.Outlined.History, androidx.compose.material.icons.Icons.Rounded.History),
                                app.liftodroid.ui.shell.IslandTab("Progress", androidx.compose.material.icons.Icons.Outlined.Insights, androidx.compose.material.icons.Icons.Rounded.Insights),
                                app.liftodroid.ui.shell.IslandTab("Settings", androidx.compose.material.icons.Icons.Outlined.Settings, androidx.compose.material.icons.Icons.Rounded.Settings),
                            ),
                            selected = 0, onSelect = {},
                            modifier = Modifier.align(androidx.compose.ui.Alignment.BottomCenter).padding(horizontal = 24.dp, vertical = 12.dp).fillMaxWidth(),
                        )
                    }
                }
            }
        }
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/workout-with-island.png")
    }
}
