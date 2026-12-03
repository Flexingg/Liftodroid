package app.liftodroid.ui.live

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import app.liftodroid.domain.Weight
import app.liftodroid.domain.WeightUnit
import app.liftodroid.ui.theme.FlowTheme
import app.liftodroid.ui.workout.SetFlowEvent
import app.liftodroid.ui.workout.SetFlowState
import app.liftodroid.ui.workout.SetTarget
import app.liftodroid.wear.HrPt
import app.liftodroid.wear.LiveData
import app.liftodroid.wear.RestSpan
import app.liftodroid.wearsync.RepMark
import app.liftodroid.wearsync.TracePt
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import androidx.compose.ui.unit.dp
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.PI
import kotlin.math.sin

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class LiveScreenTest {
    @get:Rule val compose = createComposeRule()

    private val now = System.currentTimeMillis()
    private val start = now - 30 * 60_000L

    private val squat = SetTarget(
        entryId = "squat", exerciseName = "Squat", exerciseKey = "squat_barbell", equipment = "barbell",
        setId = "s3", number = 3, count = 5, isWarmup = false, reps = 5, minReps = null, isAmrap = false,
        weight = Weight(120.0, WeightUnit.KG), originalWeight = null, plates = emptyList(),
        targetRpe = null, logRpe = false, askWeight = false, isUnilateral = false, restSec = 180, holdSec = null,
        promptedVars = emptyList(), completed = null, rewritePending = false,
    )

    /** 30 minutes of a workout: HR climbs in each set, drops in each 3-minute rest. */
    private fun data(): LiveData {
        val rests = (0 until 6).map { i -> RestSpan(start + i * 300_000L + 60_000, start + i * 300_000L + 240_000) } +
            RestSpan(now - 85_000, now + 95_000)
        val hr = (0 until 1800 step 5).map { s ->
            val t = start + s * 1000L
            val inRest = rests.any { t in it.start..it.end }
            val base = 100 + s / 60
            HrPt(t, if (inRest) base + 10 else base + 45 + (sin(s / 8.0) * 6).toInt())
        }
        val reps = listOf(0.62f, 0.60f, 0.57f, 0.52f, 0.46f).mapIndexed { i, v -> RepMark(now - 20_000 + i * 3000L, now - 18_500 + i * 3000L, v) }
        val trace = (0 until 160).map { i ->
            val t = now - 20_000 + i * 100L
            val phase = (i % 30) / 30.0
            TracePt(t, (if (phase < 0.5) sin(phase * 2 * PI) * (0.62 - i * 0.001) else 0.0).toFloat().coerceAtLeast(0f))
        }
        return LiveData(workoutStart = start, hr = hr, kcal = 214.0, setId = "s3", tracking = true, phase = "COUNTING",
            trace = trace, reps = reps, lossPct = 26, rests = rests, lastFrameAt = now)
    }

    private val bench = squat.copy(entryId = "bench", exerciseName = "Bench Press", setId = "b1", number = 1, count = 5, reps = 3, weight = Weight(97.5, WeightUnit.KG))

    private fun render(flow: SetFlowState, name: String, onEvent: (SetFlowEvent) -> Unit = {}) {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            FlowTheme(dark = true, reduceTransparency = true) {
                LiveScreen(flow, data(), maxHr = 190, watchLinked = true, onEvent = onEvent, onClose = {}, next = bench, bottomInset = 96.dp)
            }
        }
        compose.mainClock.advanceTimeBy(1_500)
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/$name.png")
    }

    @Test fun setPortrait() {
        render(SetFlowState.Ready(squat), "live-set-portrait")
        compose.onNodeWithText("Squat").assertIsDisplayed()
        compose.onNodeWithText("5 reps × 120 kg").assertIsDisplayed()
        compose.onNodeWithText("loss 26%").assertIsDisplayed()
        compose.onNodeWithText("UP NEXT").assertIsDisplayed()
        compose.onNodeWithText("3 reps × 97.5 kg").assertIsDisplayed()
    }

    @Test fun castSheetShowsLinkAndQr() {
        compose.setContent {
            FlowTheme(dark = true, reduceTransparency = true) {
                CastSheet(app.liftodroid.live.LiveCastServer.Running("http://192.168.1.23:8765/?k=ab3dk7mn", 8765), { true }, {}, {})
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("http://192.168.1.23:8765/?k=ab3dk7mn").assertIsDisplayed()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/live-cast-sheet.png")
    }

    @Test fun qrEncodesTheLink() {
        val m = qrMatrix("http://192.168.1.23:8765/?k=ab3dk7mn")
        assertTrue(m.width >= 21 && m.width == m.height)
    }

    @Config(qualifiers = "w891dp-h411dp-xxhdpi")
    @Test fun restLandscape() {
        var skipped = false
        render(SetFlowState.Resting(now + 95_000, 180, squat.copy(setId = "s4", number = 4), isPr = false), "live-rest-landscape") {
            if (it == SetFlowEvent.SkipRest) skipped = true
        }
        compose.onNodeWithText("Next: Squat · 5 reps × 120 kg").assertIsDisplayed()
        compose.onNodeWithText("Skip").performClick()
        assertEquals(true, skipped)
    }

    @Test fun statusSaysWhereTheLinkIsStuck() {
        val idle = LiveData()
        assertEquals("Watch not connected", liveStatus(idle, now, watchLinked = false, ask = null))
        assertEquals("Asking your watch…", liveStatus(idle, now, true, null))
        assertEquals("LiftoDroid isn't running on a watch in reach", liveStatus(idle, now, true, app.liftodroid.wear.AskResult(now, emptyList(), null)))
        assertEquals("Couldn't reach your watch: timeout", liveStatus(idle, now, true, app.liftodroid.wear.AskResult(now, emptyList(), "timeout")))
        assertEquals("Asked Pixel Watch 5 · no answer yet. Open LiftoDroid on the watch",
            liveStatus(idle, now, true, app.liftodroid.wear.AskResult(now, listOf("Pixel Watch 5"), null)))
        assertEquals("Streaming from your watch", liveStatus(data(), now, true, null))
    }

    @Test fun zones() {
        assertEquals(1, hrZone(100, 190))
        assertEquals(2, hrZone(120, 190))
        assertEquals(3, hrZone(140, 190))
        assertEquals(4, hrZone(160, 190))
        assertEquals(5, hrZone(180, 190))
    }

    @Test fun recovery() {
        val hr = listOf(HrPt(1_000, 160), HrPt(31_000, 140), HrPt(61_000, 125))
        assertEquals(35, recoveryBpm(hr, RestSpan(1_000, 181_000), 61_000))
        assertNull(recoveryBpm(hr, null, 61_000))
        assertNull(recoveryBpm(listOf(HrPt(1_000, 160)), RestSpan(1_000, 181_000), 61_000))
    }
}
