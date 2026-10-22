package app.liftodroid.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.liftodroid.R
import app.liftodroid.data.remote.EntryDto
import app.liftodroid.data.remote.SetDto
import app.liftodroid.data.remote.WorkoutDto
import app.liftodroid.domain.AppIcon
import app.liftodroid.ui.dashboard.DashboardContent
import app.liftodroid.ui.dashboard.DashboardUi
import app.liftodroid.ui.splash.AnimatedSplash
import app.liftodroid.ui.splash.SPLASH_MS
import app.liftodroid.ui.theme.FlowTheme
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Renders every splash frame by frame over the Up next screen (so the reveal shows the app) and the three icons as a
 * launcher masks them. Only writes files with -Proborazzi.test.record=true; scripts/splash_gifs.py makes GIFs of them.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w360dp-h760dp-xhdpi")
class SplashFramesTest {
    @get:Rule val compose = createComposeRule()

    private val next = WorkoutDto(
        programName = "GZCLP", dayName = "A1", startTime = 1,
        entries = listOf(
            EntryDto("squat", "squat", "barbell", "Squat", sets = (0..2).map { SetDto(setId = "s$it", index = it, reps = 5, weight = "100kg") }),
            EntryDto("bench", "bench_press", "barbell", "Bench Press", sets = (0..2).map { SetDto(setId = "b$it", index = it, reps = 5, weight = "70kg") }),
        ),
    )

    private fun frames(icon: AppIcon) {
        var time by mutableFloatStateOf(0f)
        compose.setContent {
            FlowTheme(dark = true, reduceTransparency = true) {
                Box(Modifier.fillMaxSize()) {
                    DashboardContent(DashboardUi(next = next, loading = false, scheduled = next), {}, {}, 0.dp)
                    AnimatedSplash(icon, onFinished = {}, timeMs = time)
                }
            }
        }
        var f = 0
        var ms = 0f
        while (ms <= SPLASH_MS) {
            time = ms
            compose.waitForIdle()
            compose.onRoot().captureRoboImage("build/outputs/splash/${icon.key}/f%03d.png".format(f++))
            ms += 40f
        }
    }

    @Test fun plateFrames() = frames(AppIcon.PLATE)
    @Test fun liftFrames() = frames(AppIcon.LIFT)
    @Test fun flowFrames() = frames(AppIcon.FLOW)

    @Test fun icons() {
        compose.setContent {
            Column(Modifier.background(Color(0xFF1B1B1F)).padding(20.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                AppIcon.entries.forEach { icon ->
                    Row(horizontalArrangement = Arrangement.spacedBy(18.dp), verticalAlignment = Alignment.CenterVertically) {
                        app.liftodroid.ui.splash.LauncherIcon(icon, 96.dp)
                        app.liftodroid.ui.splash.LauncherIcon(icon, 48.dp)
                        Text("${icon.ordinal + 1}. ${icon.label}", color = Color.White, fontSize = 18.sp)
                    }
                }
            }
        }
        compose.onRoot().captureRoboImage("build/outputs/splash/icons.png")
    }
}
