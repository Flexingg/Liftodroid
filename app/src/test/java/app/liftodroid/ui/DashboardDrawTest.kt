package app.liftodroid.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.liftodroid.data.remote.DayData
import app.liftodroid.data.remote.EntryDto
import app.liftodroid.data.remote.GymDto
import app.liftodroid.data.remote.GymsPayload
import app.liftodroid.data.remote.SetDto
import app.liftodroid.data.remote.WorkoutDto
import app.liftodroid.ui.dashboard.DashboardContent
import app.liftodroid.ui.dashboard.DashboardUi
import app.liftodroid.ui.theme.FlowTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Regression test for a crash that only happens in draw(): Haze throws if a blurred (hazeChild)
 * element sits inside the container it blurs (haze). The gym chip appears once gyms load, ~3 s after launch.
 * Compose tests don't draw frames by themselves, so this renders with blur ON through Roborazzi, which does.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class DashboardDrawTest {
    @get:Rule val compose = androidx.compose.ui.test.junit4.createAndroidComposeRule<androidx.activity.ComponentActivity>()

    private val workout = WorkoutDto(
        programId = "abc123", programName = "GZCLP", dayName = "A1", dayData = DayData(1, 1, 1), startTime = 1,
        entries = listOf(EntryDto("squat", "squat", "barbell", "Squat", sets = listOf(SetDto("qwertz", 0, reps = 5, weight = "100kg", timer = 180)))),
    )
    private val ui = DashboardUi(next = workout, loading = false, gyms = GymsPayload("default", listOf(GymDto("default", "Main", true, 8))))

    @Test fun upNextWithGymChipDrawsWithBlurOn() {
        compose.setContent {
            FlowTheme(dark = true, reduceTransparency = false) {
                Box(Modifier.fillMaxSize()) { DashboardContent(ui, onStart = {}, onSwitchGym = {}, bottomInset = 104.dp) }
            }
        }
        compose.drawFrame()
    }
}
