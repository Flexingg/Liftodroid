package app.liftodroid.ui

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import app.liftodroid.sensor.garmin.GarminConnectionState
import app.liftodroid.sensor.hub.PairedDevice
import app.liftodroid.sensor.hub.SensorSnapshot
import app.liftodroid.sensor.hub.WatchLink
import app.liftodroid.sensor.model.CountSensor
import app.liftodroid.sensor.model.GestureSensor
import app.liftodroid.ui.sensor.FoundWatch
import app.liftodroid.ui.sensor.HeadTest
import app.liftodroid.ui.sensor.SensorsActions
import app.liftodroid.ui.sensor.SensorsContent
import app.liftodroid.ui.sensor.SensorsUi
import app.liftodroid.ui.theme.FlowTheme
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Renders the Sensors screen to build/outputs/roborazzi (only when run with -Proborazzi.test.record=true). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h1800dp-xxhdpi")
class SensorsShotsTest {
    @get:Rule val compose = createComposeRule()

    private val pods = PairedDevice("AA", "AirPods Pro", isAudio = true, connected = false)
    private val buds = PairedDevice("BB", "Galaxy Buds2", isAudio = true, connected = true)

    private fun shot(name: String, dark: Boolean, ui: SensorsUi) {
        compose.setContent { FlowTheme(dark = dark, reduceTransparency = true) { SensorsContent(ui, SensorsActions()) } }
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/$name.png")
    }

    @Test fun troubleshooting() = shot(
        "sensors-trouble", true,
        SensorsUi(
            snapshot = SensorSnapshot(true, true, true, pods, 2, headChosen = true, watch = WatchLink.DISCONNECTED, watchName = "Venu 2", gestures = GestureSensor.HEAD, counting = CountSensor.WRIST),
            earbuds = listOf(pods, buds), chosenHead = "AA",
            watchSaved = "Venu 2", scanning = true,
            found = listOf(FoundWatch("Venu 2", "11", -58), FoundWatch("Forerunner 265", "22", -80)),
        ),
    )

    @Test fun allGood() = shot(
        "sensors-ready", false,
        SensorsUi(
            snapshot = SensorSnapshot(true, true, true, pods.copy(connected = true), 1, headChosen = false, watch = WatchLink.CONNECTED, watchName = "Venu 2", gestures = GestureSensor.WRIST, counting = CountSensor.AUTO),
            earbuds = listOf(pods.copy(connected = true)),
            watchState = GarminConnectionState.Connected("Venu 2", "11", model = "Venu 2"), watchSaved = "Venu 2",
            headTest = HeadTest.Passed(75),
        ),
    )
}
