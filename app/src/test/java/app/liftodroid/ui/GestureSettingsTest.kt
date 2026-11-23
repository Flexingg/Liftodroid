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

    private fun openGestures() {
        compose.onNodeWithText("Motion sensors & rep counting").performScrollTo().performClick()
        compose.onNodeWithText("Head & wrist gestures").performScrollTo().performClick()
    }

    @Test fun `the gesture controls only show when AirPods tracking is on`() {
        settings(HeadphonePrefs(airpodsMotionTracking = false))
        compose.onNodeWithText("Motion sensors & rep counting").performScrollTo().performClick()
        compose.onAllNodesWithText("Head & wrist gestures").let { assertEquals(0, it.fetchSemanticsNodes().size) }
        compose.onAllNodesWithText("Start counting with").let { assertEquals(0, it.fetchSemanticsNodes().size) }
    }

    @Test fun `start and stop are chosen independently`() {
        var saved = HeadphonePrefs(airpodsMotionTracking = true)
        settings(saved) { saved = it }
        openGestures()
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
        openGestures()
        compose.onNodeWithText("Once").performScrollTo().performClick()
        assertEquals(GestureStrength.SINGLE, saved.gestureStrength)
        compose.onNodeWithText("Light").performScrollTo().performClick()
        assertEquals(GestureSensitivity.HIGH, saved.gestureSensitivity)
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/gesture-settings.png")
    }

    @Test fun `a nod to stop shows the caution`() {
        settings(HeadphonePrefs(airpodsMotionTracking = true, stopGesture = GestureBinding.NOD))
        openGestures()
        compose.onNodeWithText("Start counting with").performScrollTo()
        compose.onAllNodesWithText("Shake is the safer way", substring = true).let { assertTrue(it.fetchSemanticsNodes().isNotEmpty()) }
    }
}
