package app.liftodroid.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import app.liftodroid.data.BarbellUi
import app.liftodroid.domain.Weight
import app.liftodroid.domain.WeightUnit
import app.liftodroid.domain.barbell.BarbellDecision
import app.liftodroid.domain.barbell.BarbellReading
import app.liftodroid.domain.barbell.BarbellSettings
import app.liftodroid.ui.settings.BarbellCameraContent
import app.liftodroid.ui.settings.BarbellScreenActions
import app.liftodroid.ui.settings.BarbellScreenUi
import app.liftodroid.ui.theme.Flow
import app.liftodroid.ui.theme.FlowTheme
import app.liftodroid.ui.workout.BarbellActions
import app.liftodroid.ui.workout.BarbellChip
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Renders the barbell camera UI to build/outputs/roborazzi (only when run with -Proborazzi.test.record=true). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h1400dp-xxhdpi")
class BarbellShotsTest {
    @get:Rule val compose = createComposeRule()

    private fun lb(v: Double) = Weight(v, WeightUnit.LB)
    private val reading = BarbellReading(
        weight = lb(245.0), confidence = 0.94, perSide = listOf(45.0, 45.0, 10.0), perSideB = null, symmetric = null,
        ocr = emptyList(), needsConfirmation = false, status = "ok", reasons = listOf("Differs from the planned 225 lb."),
        frameMs = 1_000L, lastMotionMs = 500L, setId = "s",
    )

    @Test fun chipStates() {
        val states = listOf(
            BarbellUi(BarbellDecision.Agrees(lb(225.0), reading), "s"),
            BarbellUi(BarbellDecision.AutoApply(lb(245.0), lb(225.0), reading), "s"),
            BarbellUi(BarbellDecision.Ask(lb(235.0), lb(225.0), reading.copy(confidence = 0.62), "Not sure (62%)"), "s"),
            BarbellUi(BarbellDecision.Ask(lb(235.0), lb(225.0), reading, "Not sure (62%)"), "s", choice = BarbellUi.Choice.USE_CAMERA),
            BarbellUi(BarbellDecision.Watching("Bar moved; looking again"), "s"),
            BarbellUi(BarbellDecision.Unreadable(reading, "The sleeve couldn't be read: nothing to go on."), "s"),
        )
        compose.setContent {
            FlowTheme(dark = true, reduceTransparency = true) {
                Column(Modifier.fillMaxSize().background(Flow.colors.bgBase).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    states.forEach { s -> BarbellChip(mutableStateOf(s), BarbellActions()) }
                }
            }
        }
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/barbell-chips.png")
    }

    @Test fun settingsScreen() {
        compose.setContent {
            FlowTheme(dark = false, reduceTransparency = true) {
                BarbellCameraContent(
                    BarbellScreenUi(
                        url = "http://homeassistant.local:8123", hasToken = true, settings = BarbellSettings(enabled = true, autoApplyConfidence = 0.8),
                        entity = "sensor.barbell_camera_weight", test = "Connected. The barbell camera is there.", testOk = true,
                        reading = reading, nowMs = 6_000L,
                    ),
                    BarbellScreenActions(),
                )
            }
        }
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/barbell-settings.png")
    }
}
