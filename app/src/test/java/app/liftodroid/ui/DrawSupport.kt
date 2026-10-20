package app.liftodroid.ui

import android.graphics.RenderNode
import android.view.View.MeasureSpec
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.test.ext.junit.rules.ActivityScenarioRule

/**
 * Runs a real measure + layout + draw pass over the whole window, like a device frame.
 * Compose UI tests never draw on their own, and some library checks (Haze's nesting rule) only run in draw().
 * Recording the draw is enough to trigger them; nothing is rasterised.
 */
fun AndroidComposeTestRule<ActivityScenarioRule<ComponentActivity>, ComponentActivity>.drawFrame(repeat: Int = 2) {
    waitForIdle()
    repeat(repeat) {
        activityRule.scenario.onActivity { act ->
            val v = act.window.decorView
            v.measure(MeasureSpec.makeMeasureSpec(1080, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(2400, MeasureSpec.EXACTLY))
            v.layout(0, 0, 1080, 2400)
            // Record into a RenderNode (a hardware canvas, as on a device): graphics layers can't draw into a software Canvas.
            val node = RenderNode("frame").apply { setPosition(0, 0, 1080, 2400) }
            v.draw(node.beginRecording())
            node.endRecording()
        }
        waitForIdle()
    }
}
