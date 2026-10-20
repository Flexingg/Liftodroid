package app.liftodroid.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.PlayCircle
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import app.liftodroid.domain.PlateCount
import app.liftodroid.domain.Weight
import app.liftodroid.domain.WeightUnit
import app.liftodroid.ui.components.FlowIconButton
import app.liftodroid.ui.components.Glass
import app.liftodroid.ui.components.glass
import app.liftodroid.ui.shell.FloatingIsland
import app.liftodroid.ui.shell.IslandTab
import app.liftodroid.ui.theme.FlowRadius
import app.liftodroid.ui.theme.FlowTheme
import app.liftodroid.ui.theme.LocalHazeState
import app.liftodroid.ui.workout.ActiveSetFlowCard
import app.liftodroid.ui.workout.SetFlowState
import app.liftodroid.ui.workout.SetTarget
import dev.chrisbanes.haze.haze
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Draws every glass component with blur ON over a Modifier.haze source, laid out the way the real
 * screens do it. Haze throws from draw() on misuse, and compose tests only draw when a capture asks.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class GlassDrawTest {
    @get:Rule val compose = androidx.compose.ui.test.junit4.createAndroidComposeRule<androidx.activity.ComponentActivity>()

    private val target = SetTarget(
        entryId = "squat", exerciseName = "Squat", exerciseKey = "squat_barbell", equipment = "barbell", setId = "a", number = 1, count = 3,
        isWarmup = false, reps = 5, minReps = null, isAmrap = false, weight = Weight(100.0, WeightUnit.KG), originalWeight = null,
        plates = listOf(PlateCount(Weight(20.0, WeightUnit.KG), 2)), targetRpe = null, logRpe = false, askWeight = false,
        isUnilateral = false, restSec = 120, holdSec = null, promptedVars = emptyList(), completed = null, rewritePending = false,
    )

    /** Same structure as WorkoutScreen: haze source list, then glass top bar (with glass pills) and the card as siblings. */
    @Test fun workoutScreenStructureDrawsWithBlurOn() {
        compose.setContent {
            FlowTheme(dark = true, reduceTransparency = false) {
                Box(Modifier.fillMaxSize().background(Color.Black)) {
                    LazyColumn(Modifier.fillMaxSize().haze(LocalHazeState.current)) {
                        items((1..30).toList()) { Text("Row $it", color = Color.White, modifier = Modifier.padding(16.dp)) }
                    }
                    Row(Modifier.fillMaxWidth().glass(androidx.compose.ui.graphics.RectangleShape, Glass.Regular).padding(16.dp)) {
                        Box(Modifier.glass(FlowRadius.pill, Glass.Thin).padding(8.dp)) { Text("Synced", color = Color.White) }
                        FlowIconButton(Icons.Rounded.Delete, "Discard", {}, size = 48.dp)
                    }
                    ActiveSetFlowCard(SetFlowState.Ready(target), null, {}, Modifier.align(Alignment.BottomCenter).padding(12.dp))
                }
            }
        }
        compose.drawFrame()
    }

    @Test fun floatingIslandOverContentDrawsWithBlurOn() {
        compose.setContent {
            FlowTheme(dark = true, reduceTransparency = false) {
                Box(Modifier.fillMaxSize().background(Color.Black)) {
                    LazyColumn(Modifier.fillMaxSize().haze(LocalHazeState.current)) {
                        items((1..30).toList()) { Text("Row $it", color = Color.White, modifier = Modifier.padding(16.dp)) }
                    }
                    FloatingIsland(
                        listOf(IslandTab("Up next", Icons.Outlined.PlayCircle, Icons.Rounded.PlayCircle), IslandTab("History", Icons.Outlined.History, Icons.Rounded.History)),
                        selected = 0, onSelect = {}, modifier = Modifier.align(Alignment.BottomCenter).padding(24.dp).fillMaxWidth().size(width = 300.dp, height = 64.dp),
                    )
                }
            }
        }
        compose.drawFrame()
    }

    /** Negative control: proves these tests really draw. This is the exact mistake that crashed v1.0.0. */
    @Test fun glassInsideItsOwnHazeSourceThrowsOnDraw() {
        val thrown = runCatching {
            compose.setContent {
                FlowTheme(dark = true, reduceTransparency = false) {
                    Box(Modifier.fillMaxSize().haze(LocalHazeState.current)) {
                        Box(Modifier.size(100.dp).glass(FlowRadius.pill, Glass.Thin))
                    }
                }
            }
            compose.drawFrame()
        }.exceptionOrNull()
        org.junit.Assert.assertTrue("expected Haze to reject this layout, got $thrown", generateSequence(thrown) { it.cause }.any { it is IllegalArgumentException && it.message!!.contains("descendants of each other") })
    }
}
