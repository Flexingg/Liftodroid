package app.liftodroid.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import app.liftodroid.data.ActiveWorkout
import app.liftodroid.data.DrainResult
import app.liftodroid.data.remote.CompletedSet
import app.liftodroid.data.remote.EntryDto
import app.liftodroid.data.remote.SetDto
import app.liftodroid.data.remote.WorkoutDto
import app.liftodroid.sensor.Signal
import app.liftodroid.sensor.engine.GestureStrength
import app.liftodroid.sensor.engine.HeadGesture
import app.liftodroid.sensor.hub.MotionSource
import app.liftodroid.sensor.hub.SetTracker
import app.liftodroid.sensor.hub.TrackerConfig
import app.liftodroid.sensor.hub.TrackerStatus
import app.liftodroid.sensor.hub.TrackerUi
import app.liftodroid.sensor.model.HeadMotionSample
import app.liftodroid.ui.sensor.TrackerActions
import app.liftodroid.ui.sensor.TrackerPanel
import app.liftodroid.ui.theme.Flow
import app.liftodroid.ui.theme.FlowTheme
import app.liftodroid.ui.workout.LocalPhase
import app.liftodroid.ui.workout.SetFlow
import app.liftodroid.ui.workout.WorkoutActions
import app.liftodroid.ui.workout.WorkoutContent
import app.liftodroid.ui.workout.WorkoutUi
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.flow.Flow as KFlow
import kotlinx.coroutines.flow.flow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.sin

/** Renders the AirPods tracker in every state (only writes images with -Proborazzi.test.record=true). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class TrackerShotsTest {
    @get:Rule val compose = createComposeRule()

    private class Src(val blocked: Boolean = false) : MotionSource {
        override fun stream(): KFlow<HeadMotionSample> = flow { }
        override fun isLocationAllowed(exercise: String) = !blocked
        override fun hasPermission() = true
    }

    /** A little sensor noise, so a still head reads as alive rather than a ruler-straight line. */
    private fun Signal.noisy(): List<HeadMotionSample> = samples.mapIndexed { i, s -> s.copy(verticalAccel = s.verticalAccel + 0.012f * sin(i * 1.7f)) }

    /** Runs [script] through a real tracker, with the stream's clock lined up so it ends just after "now". */
    private fun run(
        blocked: Boolean = false,
        armed: Boolean = true,
        strength: GestureStrength = GestureStrength.DOUBLE,
        script: Signal.() -> Unit,
    ): TrackerUi {
        val tracker = SetTracker(Src(blocked), clock = { System.currentTimeMillis() })
        tracker.configure(TrackerConfig(enabled = true, start = HeadGesture.NOD, stop = HeadGesture.SHAKE, strength = GestureStrength.SINGLE))
        tracker.setContext("s1", "Squat", armed)
        val probe = Signal(0).apply(script)
        val shift = System.currentTimeMillis() + 900 - probe.samples.last().timestampMs
        Signal(0).apply(script).noisy().forEach { tracker.ingest(it.copy(timestampMs = it.timestampMs + shift)) }
        return tracker.ui.value.let { it.copy(config = it.config.copy(strength = strength)) }
    }

    private val armed get() = run { still(5000) }
    private val counting get() = run {
        still(800); nod(15f); still(1000)
        physicalRep(0.5f, 0.75f, 900, 650); physicalRep(0.5f, 0.68f, 900, 720); physicalRep(0.5f, 0.52f, 900, 900); physicalRep(0.5f, 0.45f, 900, 1000)
    }
    private val stopped get() = run {
        still(800); nod(15f); still(1000)
        physicalRep(0.5f, 0.75f, 900, 650); physicalRep(0.5f, 0.68f, 900, 720); physicalRep(0.5f, 0.52f, 900, 900)
        still(300); shake(22f, 1f); still(700)
    }

    private fun show(ui: TrackerUi, name: String? = null, actions: TrackerActions = TrackerActions()) {
        val state = mutableStateOf(ui)
        compose.mainClock.autoAdvance = false // the graph and the pulsing light run on the frame clock
        compose.setContent {
            FlowTheme(dark = true, reduceTransparency = true) {
                Column(Modifier.fillMaxSize().background(Flow.colors.bgBase).padding(16.dp)) {
                    TrackerPanel(state, actions, Modifier.fillMaxWidth())
                }
            }
        }
        compose.mainClock.advanceTimeBy(1000)
        name?.let { compose.onRoot().captureRoboImage("build/outputs/roborazzi/tracker-$it.png") }
    }

    @Test fun `armed, it says what to do to start`() {
        val ui = armed
        assertEquals(TrackerStatus.ARMED, ui.status)
        show(ui, "armed")
        compose.onNodeWithText("NOD TWICE TO START").assertExists()
        compose.onNodeWithText("Start").assertExists()
    }

    @Test fun `counting, it says counting, shows the reps and how to stop`() {
        val ui = counting
        assertEquals(TrackerStatus.COUNTING, ui.status)
        assertTrue("reps ${ui.reps}", ui.reps >= 3)
        show(ui, "counting")
        compose.onNodeWithText("COUNTING").assertExists()
        compose.onNodeWithText("Stop").assertExists()
        compose.onNodeWithContentDescription("${ui.reps} reps counted").assertExists()
    }

    @Test fun `stopped, it holds the reps until the set is logged`() {
        val ui = stopped
        assertEquals(TrackerStatus.STOPPED, ui.status)
        show(ui, "stopped")
        compose.onNodeWithText("${ui.reps} REPS COUNTED").assertExists()
        compose.onNodeWithText("Redo").assertExists()
    }

    @Test fun `every way the link can be unhappy is spelled out`() {
        val base = armed
        val cases = listOf(
            base.copy(status = TrackerStatus.NEEDS_PERMISSION) to "ALLOW BLUETOOTH",
            base.copy(status = TrackerStatus.NO_AIRPODS, message = "No AirPods found. Pair them in Bluetooth settings and put them in.") to "NO AIRPODS FOUND",
            base.copy(status = TrackerStatus.CONNECTING) to "CONNECTING…",
            base.copy(status = TrackerStatus.ERROR, message = "socket closed") to "AIRPODS DISCONNECTED",
            base.copy(status = TrackerStatus.UNSUPPORTED, exercise = "Bench Press", message = "The head stays still on Bench Press, so AirPods can't count it.") to "NOT TRACKED HERE",
        )
        for ((ui, text) in cases) {
            assertEquals(text, app.liftodroid.ui.sensor.trackerHeadline(ui))
        }
        show(cases[1].first, "no-airpods")
    }

    @Test fun `the buttons do what they say`() {
        val log = mutableListOf<String>()
        val a = TrackerActions({ log += "start" }, { log += "stop" }, { log += "redo" }, { log += "retry" }, { log += "allow" })
        show(armed, actions = a); compose.onNodeWithText("Start").performClick()
        assertEquals(listOf("start"), log)
    }

    @Test fun `the wording follows the lifter's settings`() {
        val ui = armed
        assertEquals("NOD TWICE TO START", app.liftodroid.ui.sensor.trackerHeadline(ui))
        assertEquals("SHAKE TO START", app.liftodroid.ui.sensor.trackerHeadline(ui.copy(config = ui.config.copy(start = HeadGesture.SHAKE, strength = GestureStrength.SINGLE))))
        assertEquals("TAP TO START", app.liftodroid.ui.sensor.trackerHeadline(ui.copy(config = ui.config.copy(start = null))))
        assertEquals("Shake twice to stop · or tap Stop", app.liftodroid.ui.sensor.trackerSubline(counting.copy(config = counting.config.copy(strength = GestureStrength.DOUBLE))))
    }

    // ------------------------------------------------------------------------------------------ two sensors, learning

    private val wrist = app.liftodroid.sensor.model.SensorSourceType.BLUETOOTH_LE

    /** A press with AirPods in and a watch on: the head barely moves, the wrist does the lift. */
    private fun twoSensors(stop: Boolean, model: app.liftodroid.sensor.engine.ExerciseMotionModel? = null): TrackerUi {
        val src = object : MotionSource {
            override fun stream(): KFlow<HeadMotionSample> = flow { }
            override fun isLocationAllowed(exercise: String) = true
            override fun hasPermission() = true
            override fun model(exercise: String) = model
        }
        val tracker = SetTracker(src, clock = { System.currentTimeMillis() })
        tracker.configure(TrackerConfig(enabled = true, start = HeadGesture.NOD, stop = HeadGesture.SHAKE, strength = GestureStrength.SINGLE))
        tracker.setContext("s1", "Overhead Press", true)
        val h = Signal(0).apply { still(800); nod(15f); still(11_500); if (stop) { shake(22f, 1f); still(700) } }
        val w = Signal(10, source = wrist).apply {
            still(2600)
            upFirstRep(0.75f, 0.5f, 650, 900); upFirstRep(0.68f, 0.5f, 720, 900); upFirstRep(0.55f, 0.5f, 900, 900); upFirstRep(0.45f, 0.5f, 1000, 900)
            still(3000)
        }
        val end = maxOf(h.samples.last().timestampMs, w.samples.last().timestampMs)
        val shift = System.currentTimeMillis() + 900 - end
        val all = (h.noisy() + w.noisy()).filter { it.timestampMs <= h.samples.last().timestampMs }.sortedBy { it.timestampMs }
        all.forEach { tracker.ingest(it.copy(timestampMs = it.timestampMs + shift)) }
        return tracker.ui.value
    }

    @Test fun `with two sensors each gets a lane and a chip, and the one doing the lift counts`() {
        val ui = twoSensors(stop = false)
        assertEquals(TrackerStatus.COUNTING, ui.status)
        assertEquals(wrist, ui.dominantSensor)
        assertEquals(4, ui.reps)
        show(ui, "two-sensors")
        compose.onNodeWithContentDescription("Wrist sensor, counting, sees 4 reps").assertExists()
        compose.onNodeWithContentDescription("Head sensor, tap to count here, sees 0 reps").assertExists()
        compose.onNodeWithText("New lift · counts on wrist up/down · log a set to start training").assertExists()
    }

    @Test fun `tapping the other sensor's chip asks to count there`() {
        val log = mutableListOf<String>()
        show(twoSensors(stop = false), actions = TrackerActions(onToggleSensor = { log += "switch" }))
        compose.onNodeWithContentDescription("Head sensor, tap to count here, sees 0 reps").performClick()
        assertEquals(listOf("switch"), log)
    }

    @Test fun `a trained lift says how well the counter knows it`() {
        val id = app.liftodroid.sensor.engine.ChannelId(wrist, app.liftodroid.sensor.engine.MotionAxis.VERTICAL)
        val model = app.liftodroid.sensor.engine.ExerciseMotionModel(
            name = "Overhead Press",
            channels = mapOf(id.key to app.liftodroid.sensor.engine.ChannelModel(amp = 1.1f, periodMs = 2400f, firstDir = 1, score = 0.9f, sets = 12)),
            active = id.key,
            history = (1..10).map { app.liftodroid.sensor.engine.SetOutcome(it.toLong(), 8, if (it == 4) 9 else 8, id.key) },
            totalSets = 12,
        )
        val ui = twoSensors(stop = true, model = model)
        assertEquals(TrackerStatus.STOPPED, ui.status)
        show(ui, "two-sensors-stopped")
        compose.onNodeWithText("Tuned · 12 sets · 90% exact · counts on wrist up/down").assertExists()
        compose.onNodeWithText("Correct").assertExists()
    }

    // ------------------------------------------------------------------------------------------ in the workout

    private fun sets(vararg done: Boolean) = done.mapIndexed { i, d -> SetDto(setId = "s${i + 1}", index = i, reps = 5, weight = "100kg", timer = 120, completed = if (d) CompletedSet(5, weight = "100kg") else null) }
    private val workout = WorkoutDto(
        programName = "GZCLP", dayName = "A1", startTime = System.currentTimeMillis() - 600_000,
        entries = listOf(
            EntryDto("squat", "squat", "barbell", "Squat", sets = sets(true, false, false)),
            EntryDto("row", "bent_over_row", "barbell", "Bent Over Row", sets = (1..3).map { SetDto(setId = "r$it", index = it, reps = 8, weight = "60kg") }),
        ),
    )

    private fun screen(ui: TrackerUi, folded: Boolean = false, name: String) {
        val active = ActiveWorkout(workout, true, 0, emptySet(), 0, 0, false)
        val flow = SetFlow.resolve(workout, emptySet(), 0, 0, LocalPhase.Idle, null, false, System.currentTimeMillis())
        val state = mutableStateOf(ui)
        compose.mainClock.autoAdvance = false
        compose.setContent {
            FlowTheme(dark = true, reduceTransparency = true) {
                WorkoutContent(
                    WorkoutUi(active, flow, SetFlow.targets(workout), emptyMap(), DrainResult.Done),
                    WorkoutActions({}, {}, {}, {}, {}, {}, {}, {}),
                    tracker = state,
                )
            }
        }
        compose.mainClock.advanceTimeBy(1000)
        if (folded) {
            compose.onNodeWithContentDescription("Collapse the set card").performClick()
            compose.mainClock.advanceTimeBy(1000)
        }
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/$name.png")
    }

    @Test fun `on the workout screen it is in the header and on the set card`() {
        screen(armed, name = "tracker-screen-armed")
        compose.onNodeWithText("NOD TWICE TO START").assertExists()   // the panel
        compose.onNodeWithText("Nod twice to start").assertExists()   // the header pill
    }

    @Test fun `counting on the workout screen puts the reps on the Done button`() {
        val ui = counting
        screen(ui, name = "tracker-screen-counting")
        compose.onNodeWithText("Log ${ui.reps} reps").assertExists()
        compose.onNodeWithText("Counting ${ui.reps}").assertExists()
    }

    @Test fun `folded, the card still says where you stand`() {
        screen(armed, folded = true, name = "tracker-screen-folded")
        // The header pill and the folded bar's own chip.
        compose.onAllNodesWithText("Nod twice to start").assertCountEquals(2)
    }
}
