package app.liftodroid.sensor

import app.liftodroid.sensor.engine.GestureStrength
import app.liftodroid.sensor.engine.HeadGesture
import app.liftodroid.sensor.hub.MotionSource
import app.liftodroid.sensor.hub.NoAirPodsException
import app.liftodroid.sensor.hub.SetTracker
import app.liftodroid.sensor.hub.TrackerConfig
import app.liftodroid.sensor.hub.TrackerStatus
import app.liftodroid.sensor.model.HeadMotionSample
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

private class FakeSource(
    var permission: Boolean = true,
    var stream: () -> Flow<HeadMotionSample> = { flow { } },
    val benchBlocked: Boolean = true,
) : MotionSource {
    val templates = mutableMapOf<String, FloatArray>()
    val learnedDominance = mutableMapOf<String, app.liftodroid.sensor.model.SensorSourceType>()
    override fun stream() = stream.invoke()
    override fun isLocationAllowed(exercise: String) = !(benchBlocked && exercise.contains("Bench", ignoreCase = true))
    override fun template(profileName: String) = templates[profileName]
    override fun saveTemplate(profileName: String, template: FloatArray) { templates[profileName] = template }
    override fun hasPermission() = permission
    override fun saveLearnedDominantSensor(exercise: String, dominant: app.liftodroid.sensor.model.SensorSourceType) {
        learnedDominance[exercise.lowercase().trim()] = dominant
    }
    override fun getLearnedDominantSensor(exercise: String): app.liftodroid.sensor.model.SensorSourceType? =
        learnedDominance[exercise.lowercase().trim()]
}

@OptIn(ExperimentalCoroutinesApi::class)
class SetTrackerTest {
    private val source = FakeSource()
    private val tracker = SetTracker(source, clock = { 0L })

    private fun config(
        start: HeadGesture? = HeadGesture.NOD,
        stop: HeadGesture? = HeadGesture.SHAKE,
        strength: GestureStrength = GestureStrength.SINGLE,
        auto: Boolean = true,
    ) = tracker.configure(TrackerConfig(enabled = true, start = start, stop = stop, strength = strength, autoReps = auto))

    private fun feed(from: Long = next, block: Signal.() -> Unit) {
        val s = Signal(from).apply(block)
        s.samples.forEach(tracker::ingest)
        next = s.t
    }
    private var next = 1000L
    private val status get() = tracker.ui.value.status
    private val reps get() = tracker.ui.value.reps

    private fun arm(exercise: String = "Squat", setId: String = "s1") = tracker.setContext(setId, exercise, armed = true)

    @Test fun `armed, a nod starts counting, reps are counted, a shake stops`() {
        config(); arm()
        feed { still(1000) }
        assertEquals(TrackerStatus.ARMED, status)

        feed { nod(15f); still(1200) }
        assertEquals(TrackerStatus.COUNTING, status)

        feed { repeat(3) { squatRep() } }
        assertEquals(3, reps)

        feed { still(600); shake(22f, 1f); still(600) }
        assertEquals(TrackerStatus.STOPPED, status)
        assertEquals("the shake left no phantom rep", 3, reps)
        assertEquals(3, tracker.detectedReps())
    }

    @Test fun `when stopped, repeating the stop gesture emits LogRequested`() {
        config(); arm()
        val events = mutableListOf<app.liftodroid.sensor.hub.TrackerEvent>()
        val job = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined).launch {
            tracker.events.collect { events += it }
        }

        feed { still(1000); nod(15f); still(1200) }
        assertEquals(TrackerStatus.COUNTING, status)
        feed { squatRep(); squatRep(); still(600); shake(22f, 1f); still(1600) }
        assertEquals(TrackerStatus.STOPPED, status)

        // Shake again after cooldown
        feed { shake(22f, 1f); still(600) }
        val logEvent = events.filterIsInstance<app.liftodroid.sensor.hub.TrackerEvent.LogRequested>().firstOrNull()
        assertNotNull("Expected LogRequested event", logEvent)
        assertEquals(2, logEvent!!.reps)
        job.cancel()
    }

    @Test fun `nothing counts before the start gesture`() {
        config(); arm()
        feed { still(500); repeat(2) { squatRep() } }
        assertEquals(TrackerStatus.ARMED, status)
        assertEquals(0, reps)
    }

    @Test fun `the same gesture can start and stop`() {
        config(start = HeadGesture.NOD, stop = HeadGesture.NOD); arm()
        feed { still(800); nod(15f); still(1800) }
        assertEquals(TrackerStatus.COUNTING, status)
        feed { squatRep(); squatRep(); still(600); nod(15f); still(800) }
        assertEquals(TrackerStatus.STOPPED, status)
        assertEquals(2, reps)
    }

    @Test fun `a gesture set to Off does nothing, but the manual buttons still work`() {
        config(start = null, stop = null); arm()
        feed { still(800); nod(15f); still(800); shake(22f, 1f); still(800) }
        assertEquals(TrackerStatus.ARMED, status)
        tracker.startCounting()
        assertEquals(TrackerStatus.COUNTING, status)
        feed { still(900); squatRep(); squatRep() }
        assertEquals(2, reps)
        tracker.stopCounting()
        assertEquals(TrackerStatus.STOPPED, status)
        assertEquals(2, reps)
    }

    @Test fun `gestures are ignored between sets`() {
        config(); tracker.setContext("s1", "Squat", armed = false)
        feed { still(800); nod(15f); still(1000) }
        assertEquals(TrackerStatus.STANDBY, status)
        assertEquals(0, reps)
    }

    @Test fun `a lift that doesn't move the head says so and ignores gestures`() {
        config(); arm(exercise = "Bench Press")
        feed { still(800); nod(15f); still(1500) }
        assertEquals(TrackerStatus.UNSUPPORTED, status)
        assertNotNull(tracker.ui.value.message)
        assertEquals(0, reps)
    }

    @Test fun `stopped, the start gesture picks counting back up where it left off`() {
        config(); arm()
        feed { still(800); nod(15f); still(1200); squatRep(); squatRep(); still(500); shake(22f, 1f); still(1500) }
        assertEquals(TrackerStatus.STOPPED, status)
        assertEquals(2, reps)
        feed { nod(15f); still(1200); squatRep() }
        assertEquals(TrackerStatus.COUNTING, status)
        assertEquals(3, reps)
    }

    @Test fun `logging the set hands over the reps and gets ready for the next`() {
        config(); arm()
        feed { still(800); nod(15f); still(1200); repeat(3) { squatRep() }; still(500); shake(22f, 1f); still(900) }
        assertEquals(3, tracker.takeReps())
        tracker.afterLogged(3)
        assertEquals(TrackerStatus.ARMED, status)
        assertEquals(0, reps)
        assertNull(tracker.detectedReps())
    }

    @Test fun `taking reps while still counting ends the count`() {
        config(); arm()
        feed { still(800); nod(15f); still(1200); squatRep(); squatRep() }
        assertEquals(TrackerStatus.COUNTING, status)
        assertEquals(2, tracker.takeReps())
        assertEquals(TrackerStatus.STOPPED, status)
    }

    @Test fun `reps are not handed to logging when the lifter turned that off`() {
        config(auto = false); arm()
        feed { still(800); nod(15f); still(1200); squatRep() }
        assertNull(tracker.detectedReps())
        assertNull(tracker.takeReps())
    }

    @Test fun `moving to another set throws the old count away`() {
        config(); arm()
        feed { still(800); nod(15f); still(1200); squatRep() }
        assertEquals(1, reps)
        arm(setId = "s2")
        assertEquals(TrackerStatus.ARMED, status)
        assertEquals(0, reps)
    }

    @Test fun `switched off, the tracker is off`() {
        tracker.configure(TrackerConfig(enabled = false)); arm()
        feed { still(800); nod(15f); still(1200) }
        assertEquals(TrackerStatus.OFF, status)
        assertTrue(tracker.ui.value.trace.isEmpty())
    }

    @Test fun `a slower rep shows as velocity loss against the fastest`() {
        config(); arm()
        feed { still(800); nod(15f); still(1200) }
        feed { physicalRep(0.5f, 0.7f, 900, 700); physicalRep(0.5f, 0.55f, 900, 900); physicalRep(0.5f, 0.4f, 900, 1100) }
        val m = tracker.ui.value.marks
        assertTrue("counted ${m.size} reps: $m", m.size == 3)
        assertTrue("speeds: $m", m.all { it.hasSpeed })
        assertEquals(0f, m[0].lossPct, 0.01f)
        assertTrue("loss: $m", m[1].lossPct > 5f)
        assertTrue("loss: $m", m[2].lossPct > m[1].lossPct)
        assertEquals(m[2].lossPct, tracker.ui.value.lossPct!!, 0.01f)
        assertTrue(tracker.ui.value.trace.isNotEmpty())
    }

    @Test fun `the trace is frozen once counting stops`() {
        config(); arm()
        feed { still(800); nod(15f); still(1200); squatRep(); still(500); shake(22f, 1f); still(600) }
        assertEquals(TrackerStatus.STOPPED, status)
        val frozen = tracker.ui.value.trace
        feed { still(800) }
        assertEquals(frozen, tracker.ui.value.trace)
    }

    // ------------------------------------------------------------------------------------------ connection

    @Test fun `without Bluetooth permission it asks for it`() = runTest {
        config(); arm(); source.permission = false
        val job = backgroundScope.launch { tracker.run() }
        runCurrent()
        assertEquals(TrackerStatus.NEEDS_PERMISSION, status)
        job.cancel()
    }

    @Test fun `no AirPods is reported, then a retry connects`() = runTest {
        config(); arm()
        var attempts = 0
        source.stream = {
            flow {
                attempts++
                if (attempts == 1) throw NoAirPodsException("No AirPods found.")
                Signal().apply { still(400) }.samples.forEach { emit(it) }
                kotlinx.coroutines.awaitCancellation()
            }
        }
        val job = backgroundScope.launch { tracker.run() }
        runCurrent()
        assertEquals(TrackerStatus.NO_AIRPODS, status)
        assertEquals("No AirPods found.", tracker.ui.value.message)
        tracker.retryNow()
        runCurrent()
        assertEquals(TrackerStatus.ARMED, status)
        job.cancel()
    }

    @Test fun `it reconnects by itself after the link drops`() = runTest {
        config(); arm()
        var attempts = 0
        source.stream = {
            flow {
                attempts++
                emit(HeadMotionSample(1000L * attempts, 0f, 0f))
                if (attempts == 1) throw IOException("socket closed")
                kotlinx.coroutines.awaitCancellation()
            }
        }
        val job = backgroundScope.launch { tracker.run() }
        runCurrent()
        assertEquals(TrackerStatus.ERROR, status)
        advanceTimeBy(2_100)
        runCurrent()
        assertEquals(2, attempts)
        assertEquals(TrackerStatus.ARMED, status)
        job.cancel()
    }

    @Test fun `losing the sensor mid-set stops counting instead of counting nothing forever`() = runTest {
        config(); arm()
        source.stream = {
            flow {
                Signal().apply { still(800); nod(15f); still(1200); squatRep(); squatRep() }.samples.forEach { emit(it) }
                throw IOException("link lost")
            }
        }
        val job = backgroundScope.launch { tracker.run() }
        runCurrent()
        assertEquals(TrackerStatus.ERROR, status)
        assertEquals("the reps counted before it dropped are kept", 2, reps)
        job.cancel()
    }

    @Test fun `both AirPods and Garmin samples populate their velocity traces simultaneously`() {
        config(); arm("Overhead Press")
        val now = 10_000L
        tracker.ingest(HeadMotionSample(timestampMs = now, pitchDeg = 0f, yawDeg = 0f, verticalAccel = 0.5f, source = app.liftodroid.sensor.model.SensorSourceType.AIRPODS))
        tracker.ingest(HeadMotionSample(timestampMs = now + 20, pitchDeg = 0f, yawDeg = 0f, verticalAccel = 1.2f, source = app.liftodroid.sensor.model.SensorSourceType.BLUETOOTH_LE))

        val ui = tracker.ui.value
        assertTrue("AirPods trace populated", ui.trace.isNotEmpty())
        assertTrue("Garmin trace populated", ui.garminTrace.isNotEmpty())
    }

    @Test fun `learning dominant sensor saves to knowledge store after completed set`() {
        config(); arm("Overhead Press")
        feed { still(1000); nod(15f); still(1200) }
        assertEquals(TrackerStatus.COUNTING, status)

        // Feed strong wrist motion (Garmin) and near stillness for head (AirPods)
        var t = next
        repeat(20) {
            tracker.ingest(HeadMotionSample(t, pitchDeg = 0f, yawDeg = 0f, verticalAccel = 0.02f, source = app.liftodroid.sensor.model.SensorSourceType.AIRPODS))
            tracker.ingest(HeadMotionSample(t + 10, pitchDeg = 15f, yawDeg = 0f, verticalAccel = 2.4f, source = app.liftodroid.sensor.model.SensorSourceType.BLUETOOTH_LE))
            t += 40
        }
        next = t

        tracker.afterLogged(5)
        assertEquals(
            "Wrist is learned as dominant for overhead press",
            app.liftodroid.sensor.model.SensorSourceType.BLUETOOTH_LE,
            source.learnedDominance["overhead press"]
        )
    }
}
