package app.liftodroid.ui

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import app.liftodroid.domain.UnitPref
import app.liftodroid.sensor.engine.GestureSensitivity
import app.liftodroid.sensor.engine.GestureStrength
import app.liftodroid.session.GestureBinding
import app.liftodroid.session.HeadphonePrefs
import app.liftodroid.ui.settings.SettingsContent
import app.liftodroid.ui.settings.gestureHint
import app.liftodroid.ui.theme.FlowTheme
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class GestureSettingsTest {
    @get:Rule val compose = createComposeRule()

    @Test fun `the defaults are nod to start, shake to stop, twice, normal`() {
        val d = HeadphonePrefs()
        assertEquals(GestureBinding.NOD, d.startGesture)
        assertEquals(GestureBinding.SHAKE, d.stopGesture)
        assertEquals(GestureStrength.DOUBLE, d.gestureStrength)
        assertEquals(GestureSensitivity.NORMAL, d.gestureSensitivity)
        assertNull("nothing to warn about with the defaults", gestureHint(d))
    }

    @Test fun `hints explain the choices that need explaining`() {
        val same = gestureHint(HeadphonePrefs(startGesture = GestureBinding.NOD, stopGesture = GestureBinding.NOD))!!
        assertTrue(same, same.contains("toggles"))
        assertTrue(same, same.contains("Shake is the safer way"))
        assertTrue(gestureHint(HeadphonePrefs(stopGesture = GestureBinding.NOD))!!.contains("Shake is the safer way"))
        assertTrue(gestureHint(HeadphonePrefs(startGesture = GestureBinding.OFF))!!.contains("tap Start or Stop"))
        assertNull(gestureHint(HeadphonePrefs(startGesture = GestureBinding.SHAKE, stopGesture = GestureBinding.NOD.let { GestureBinding.SHAKE }))?.takeIf { !it.contains("toggles") })
    }

    private fun settings(h: HeadphonePrefs, onHeadphone: (HeadphonePrefs) -> Unit = {}) = compose.setContent {
        FlowTheme(dark = true, reduceTransparency = true) {
            SettingsContent(true, false, UnitPref.AUTO, {}, {}, {}, {}, 0.dp, headphone = h, onHeadphone = onHeadphone)
        }
    }

    @Test fun `the gesture controls only show when AirPods tracking is on`() {
        settings(HeadphonePrefs(airpodsMotionTracking = false))
        compose.onAllNodesWithText("Start counting with").let { assertEquals(0, it.fetchSemanticsNodes().size) }
    }

    @Test fun `start and stop are chosen independently`() {
        var saved = HeadphonePrefs(airpodsMotionTracking = true)
        settings(saved) { saved = it }
        compose.onNodeWithText("Start counting with").performScrollTo()
        // The first "Shake" is under Start, the second under Stop.
        compose.onAllNodesWithText("Shake")[0].performScrollTo().performClick()
        assertEquals(GestureBinding.SHAKE, saved.startGesture)
        assertEquals("stop is untouched", GestureBinding.SHAKE, saved.stopGesture)
        compose.onAllNodesWithText("Nod")[1].performScrollTo().performClick()
        assertEquals(GestureBinding.NOD, saved.stopGesture)
        compose.onAllNodesWithText("Off")[0].performScrollTo().performClick()
        assertEquals(GestureBinding.OFF, saved.startGesture)
    }

    @Test fun `how many and how sensitive`() {
        var saved = HeadphonePrefs(airpodsMotionTracking = true)
        settings(saved) { saved = it }
        compose.onNodeWithText("Once").performScrollTo().performClick()
        assertEquals(GestureStrength.SINGLE, saved.gestureStrength)
        compose.onNodeWithText("Light").performScrollTo().performClick()
        assertEquals(GestureSensitivity.HIGH, saved.gestureSensitivity)
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/gesture-settings.png")
    }

    @Test fun `a nod to stop shows the caution`() {
        settings(HeadphonePrefs(airpodsMotionTracking = true, stopGesture = GestureBinding.NOD))
        compose.onNodeWithText("Start counting with").performScrollTo()
        compose.onAllNodesWithText("Shake is the safer way", substring = true).let { assertTrue(it.fetchSemanticsNodes().isNotEmpty()) }
    }

    private val flick = app.liftodroid.sensor.gesture.CustomHeadGesture(id = "g1", name = "Wrist flick", source = "ble", accelZSpan = 1f)
    private val tilt = app.liftodroid.sensor.gesture.CustomHeadGesture(id = "g2", name = "Phone tilt", source = "phone", pitchSpan = 30f)

    @Test fun `any gesture, built in or custom, can start or stop counting`() {
        val state = androidx.compose.runtime.mutableStateOf(HeadphonePrefs(airpodsMotionTracking = true, customGestures = listOf(flick, tilt)))
        fun saved() = state.value
        compose.setContent {
            FlowTheme(dark = true, reduceTransparency = true) {
                SettingsContent(true, false, UnitPref.AUTO, {}, {}, {}, {}, 0.dp, headphone = state.value, onHeadphone = { state.value = it })
            }
        }
        compose.onAllNodesWithText("Wrist flick")[0].performScrollTo().performClick()
        assertEquals("g1", saved().customStartGestureId)
        assertEquals(GestureBinding.OFF, saved().startGesture)
        compose.onAllNodesWithText("Phone tilt")[1].performScrollTo().performClick()
        assertEquals("g2", saved().customStopGestureId)
        assertEquals("start untouched", "g1", saved().customStartGestureId)
        // Back to a built-in clears the custom one.
        compose.onAllNodesWithText("Nod")[0].performScrollTo().performClick()
        assertEquals(GestureBinding.NOD, saved().startGesture)
        assertNull(saved().customStartGestureId)
    }

    @Test fun `nod and shake settings show only while nod or shake is in use`() {
        settings(HeadphonePrefs(airpodsMotionTracking = true, customGestures = listOf(flick, tilt), customStartGestureId = "g1", customStopGestureId = "g2", startGesture = GestureBinding.OFF, stopGesture = GestureBinding.OFF))
        assertEquals(0, compose.onAllNodesWithText("Nod & shake: how many").fetchSemanticsNodes().size)
        compose.onAllNodesWithText("Phone gestures work while you hold the phone", substring = true).let { assertTrue(it.fetchSemanticsNodes().isNotEmpty()) }
        compose.onAllNodesWithText("Record")[1].performScrollTo()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/gesture-settings-custom.png")
    }

    @Test fun `the choice reads back, and a deleted gesture reads as off`() {
        val h = HeadphonePrefs(customGestures = listOf(flick), customStartGestureId = "g1", startGesture = GestureBinding.OFF)
        assertEquals(app.liftodroid.ui.settings.GestureChoice.Custom(flick), app.liftodroid.ui.settings.startChoice(h))
        val gone = h.copy(customGestures = emptyList())
        assertEquals(app.liftodroid.ui.settings.GestureChoice.BuiltIn(GestureBinding.OFF), app.liftodroid.ui.settings.startChoice(gone))
        assertTrue(gestureHint(h.copy(customStopGestureId = "g1", stopGesture = GestureBinding.OFF))!!.contains("toggles"))
        assertTrue(gestureHint(h.copy(customGestures = listOf(flick.copy(isEnabled = false))))!!.contains("switched off"))
    }
}
