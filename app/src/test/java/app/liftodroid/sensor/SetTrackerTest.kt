package app.liftodroid.sensor

import app.liftodroid.sensor.engine.ExerciseMotionModel
import app.liftodroid.sensor.engine.GestureStrength
import app.liftodroid.sensor.engine.LearnStage
import app.liftodroid.sensor.engine.MotionAxis
import app.liftodroid.sensor.engine.RepSensitivity
import app.liftodroid.sensor.engine.HeadGesture
import app.liftodroid.sensor.hub.MotionSource
import app.liftodroid.sensor.hub.NoAirPodsException
import app.liftodroid.sensor.hub.SetTracker
import app.liftodroid.sensor.hub.TrackerConfig
import app.liftodroid.sensor.hub.TrackerStatus
import app.liftodroid.sensor.model.HeadMotionSample
import app.liftodroid.sensor.model.CountSensor
import app.liftodroid.sensor.model.GestureSensor
import app.liftodroid.sensor.model.SensorSourceType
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
    val models = mutableMapOf<String, ExerciseMotionModel>()
    val notes = mutableListOf<String>()
    override fun stream() = stream.invoke()
    override fun isLocationAllowed(exercise: String) = !(benchBlocked && exercise.contains("Bench", ignoreCase = true))
    override fun hasPermission() = permission
    override fun model(exercise: String) = models[ExerciseMotionModel.key(exercise)]
    override fun saveModel(model: ExerciseMotionModel) { models[ExerciseMotionModel.key(model.name)] = model }
    override fun notifyCalibration(exercise: String, message: String) { notes += message }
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

    // ------------------------------------------------------------------------------------------ two sensors

    private val head = SensorSourceType.AIRPODS
    private val wrist = SensorSourceType.BLUETOOTH_LE

    /** Feeds the head and the wrist at once, sample by sample in time order. */
    private fun feedBoth(headScript: Signal.() -> Unit, wristScript: Signal.() -> Unit) {
        val h = Signal(next).apply(headScript)
        val w = Signal(next + 10, source = wrist).apply(wristScript)
        (h.samples + w.samples).sortedBy { it.timestampMs }.forEach(tracker::ingest)
        next = maxOf(h.t, w.t)
    }

    @Test fun `a press is counted on the wrist while the head stays still`() {
        source.models.clear()
        val src = FakeSource(benchBlocked = false)
        val tr = SetTracker(src, clock = { 0L })
        tr.configure(TrackerConfig(enabled = true, strength = GestureStrength.SINGLE))
        tr.setContext("s1", "Overhead Press", armed = true)
        val h = Signal(1000).apply { still(1000); nod(15f); still(12_000) }
        val w = Signal(1010, source = wrist).apply { still(3000); repeat(5) { upFirstRep() } }
        (h.samples + w.samples).sortedBy { it.timestampMs }.forEach(tr::ingest)
        val ui = tr.ui.value
        assertEquals(TrackerStatus.COUNTING, ui.status)
        assertEquals(5, ui.reps)
        assertEquals(wrist, ui.dominantSensor)
        assertEquals(5, ui.wristReps)
        assertEquals(0, ui.headReps)
        assertTrue("both sensors show as sending", ui.airpodsActive && ui.garminActive)
        assertTrue("the working wrist reads as moving more than the still head", ui.wristLevel >= ui.headLevel)
    }

    @Test fun `with no idea about a lift, counting moves to the sensor that is plainly doing it`() {
        config(); arm("Mystery Lift")
        feed { still(1000); nod(15f); still(800) }
        assertEquals(TrackerStatus.COUNTING, status)
        assertEquals("starts on the head: it's the first guess", head, tracker.ui.value.dominantSensor)
        feedBoth({ still(12_000) }, { still(800); repeat(4) { upFirstRep() } })
        assertEquals(wrist, tracker.ui.value.dominantSensor)
        assertEquals(4, reps)
    }

    @Test fun `tapping the other sensor hands it the count and remembers that for the lift`() {
        config(); arm("Mystery Lift")
        feed { still(1000); nod(15f); still(800) }
        feedBoth({ repeat(4) { squatRep() } }, { still(600); repeat(2) { upFirstRep() }; still(6000) })
        assertEquals(head, tracker.ui.value.dominantSensor)
        assertEquals(4, reps)

        tracker.toggleSensor()
        assertEquals(wrist, tracker.ui.value.dominantSensor)
        assertEquals("recounted from the wrist's own recording of the same set", 2, reps)
        assertEquals(wrist, source.models["mystery lift"]?.pinned)
        assertTrue(tracker.ui.value.learning.pinned)

        tracker.pinSensor(null)
        assertNull(source.models["mystery lift"]?.pinned)
    }

    // ------------------------------------------------------------------------------------------ sensor roles

    private fun roles(gestures: GestureSensor, counting: CountSensor = CountSensor.AUTO) = tracker.configure(
        TrackerConfig(enabled = true, strength = GestureStrength.SINGLE, gestureSensor = gestures, countSensor = counting),
    )

    /** Wrist-only samples, as if only the watch were sending. */
    private fun feedWrist(block: Signal.() -> Unit) {
        val w = Signal(next, source = wrist).apply(block)
        w.samples.forEach(tracker::ingest)
        next = w.t
    }

    @Test fun `gestures on the watch - a hand flick starts, a forearm twist stops`() {
        roles(GestureSensor.WRIST); arm("Mystery Lift")
        feedWrist { still(1000); nod(15f); still(1200) }
        assertEquals(TrackerStatus.COUNTING, status)
        feedWrist { repeat(3) { upFirstRep() }; still(600); twist(22f); still(600) }
        assertEquals(TrackerStatus.STOPPED, status)
    }

    @Test fun `gestures on the watch - a head nod does nothing`() {
        roles(GestureSensor.WRIST); arm()
        feed { still(1000); nod(15f); still(1200) }
        assertEquals(TrackerStatus.ARMED, status)
    }

    @Test fun `gestures on the AirPods (the default) - a wrist flick does nothing`() {
        roles(GestureSensor.HEAD); arm()
        feedWrist { still(1000); nod(15f); still(1200) }
        assertEquals(TrackerStatus.ARMED, status)
        feed { still(400); nod(15f); still(1200) }
        assertEquals(TrackerStatus.COUNTING, status)
    }

    @Test fun `either sensor can start the set`() {
        roles(GestureSensor.EITHER); arm()
        feedWrist { still(1000); nod(15f); still(1200) }
        assertEquals(TrackerStatus.COUNTING, status)
    }

    @Test fun `AirPods for gestures, watch for reps`() {
        roles(GestureSensor.HEAD, CountSensor.WRIST); arm("Mystery Lift")
        feed { still(1000); nod(15f); still(800) }
        assertEquals(TrackerStatus.COUNTING, status)
        // The head bobs as if squatting; the wrist does 4 reps. The watch is the one that counts.
        feedBoth({ repeat(6) { squatRep() } }, { still(600); repeat(4) { upFirstRep() }; still(4000) })
        assertEquals(wrist, tracker.ui.value.dominantSensor)
        assertEquals(4, reps)
        assertTrue(tracker.ui.value.learning.pinned)
    }

    @Test fun `watch for gestures, AirPods for reps`() {
        roles(GestureSensor.WRIST, CountSensor.HEAD); arm("Mystery Lift")
        feedWrist { still(1000); nod(15f); still(800) }
        assertEquals(TrackerStatus.COUNTING, status)
        feedBoth({ still(600); repeat(3) { squatRep() } }, { repeat(5) { upFirstRep() } })
        assertEquals(head, tracker.ui.value.dominantSensor)
        assertEquals(3, reps)
    }

    @Test fun `a lift pinned by hand keeps its sensor whatever the default`() {
        source.models["mystery lift"] = ExerciseMotionModel(name = "Mystery Lift", pinnedSource = SensorSourceType.AIRPODS.id)
        roles(GestureSensor.HEAD, CountSensor.WRIST); arm("Mystery Lift")
        feed { still(1000); nod(15f); still(800) }
        assertEquals(head, tracker.ui.value.dominantSensor)
    }

    @Test fun `changing the counting sensor mid-set hands the count over`() {
        roles(GestureSensor.HEAD); arm("Mystery Lift")
        feed { still(1000); nod(15f); still(800) }
        feedBoth({ repeat(4) { squatRep() } }, { still(600); repeat(2) { upFirstRep() }; still(6000) })
        assertEquals(head, tracker.ui.value.dominantSensor)
        roles(GestureSensor.HEAD, CountSensor.WRIST)
        assertEquals(wrist, tracker.ui.value.dominantSensor)
        assertEquals(2, reps)
    }

    // ------------------------------------------------------------------------------------------ learning

    @Test fun `logging a set teaches the counter and saves what it learned`() {
        config(); arm()
        feed { still(800); nod(15f); still(1200); repeat(5) { squatRep() }; still(500); shake(22f, 1f); still(900) }
        assertEquals(5, reps)
        tracker.afterLogged(5)

        val m = source.models.getValue("squat")
        assertEquals(1, m.totalSets)
        assertEquals(head, m.activeChannel?.source)
        assertEquals(MotionAxis.VERTICAL, m.activeChannel?.axis)
        assertTrue(m.channels.getValue(m.active!!).amp > 0f)
        assertEquals(listOf(5 to 5), m.history.map { it.detected to it.confirmed })
        assertEquals("Counted all 5. First set learned.", source.notes.single())

        // The next set of the same lift shows what was learned.
        arm(setId = "s2")
        val l = tracker.ui.value.learning
        assertEquals(1, l.sets)
        assertEquals(LearnStage.LEARNING, l.stage)
        assertEquals("head up/down", l.channel)
        assertEquals("Counted all 5. First set learned.", l.note)
    }

    @Test fun `a corrected count is learned from, and the same movement then counts right`() {
        // An odd lift the counter has down as "down first" but which really starts by going up.
        val set: Signal.() -> Unit = { still(800); nod(15f); still(1200); repeat(5) { upFirstRep() }; still(500); shake(22f, 1f); still(900) }
        config(); arm("Goblet Thing")
        feed(block = set)
        val first = reps
        assertEquals("starts one short", 4, first)
        tracker.afterLogged(5)
        assertTrue(source.notes.last(), source.notes.last().startsWith("Counted 4, you did 5"))

        arm("Goblet Thing", setId = "s2")
        feed(block = set)
        assertEquals("the second set is counted right", 5, reps)
        tracker.afterLogged(5)
        assertEquals(listOf(4 to 5, 5 to 5), source.models.getValue("goblet thing").history.map { it.detected to it.confirmed })
    }

    @Test fun `logging a set that was never tracked teaches nothing`() {
        config(); arm()
        feed { still(2000) }
        tracker.afterLogged(8)
        assertTrue(source.models.isEmpty())
        assertTrue(source.notes.isEmpty())
    }

    @Test fun `with learning switched off the counter keeps what it knows and adds nothing`() {
        tracker.configure(TrackerConfig(enabled = true, strength = GestureStrength.SINGLE, learn = false)); arm()
        feed { still(800); nod(15f); still(1200); repeat(3) { squatRep() } }
        tracker.afterLogged(3)
        assertTrue(source.models.isEmpty())
    }

    @Test fun `rep sensitivity changes what counts, even for a set already on screen`() {
        config(); arm()
        feed { still(800); nod(15f); still(1200); repeat(4) { squatRep() }; squatRep(speed = 0.27f) }
        tracker.stopCounting()
        val normal = reps
        tracker.configure(TrackerConfig(enabled = true, strength = GestureStrength.SINGLE, repSensitivity = RepSensitivity.STRICT))
        assertEquals(4, reps)
        tracker.configure(TrackerConfig(enabled = true, strength = GestureStrength.SINGLE, repSensitivity = RepSensitivity.LENIENT))
        assertEquals(5, reps)
        assertTrue(normal in 4..5)
    }

    @Test fun `each rep carries its size and the set its rhythm`() {
        config(); arm()
        feed { still(800); nod(15f); still(1200); repeat(4) { squatRep() } }
        val ui = tracker.ui.value
        assertEquals(4, ui.marks.size)
        assertTrue("sizes near typical: ${ui.marks.map { it.sizePct }}", ui.marks.drop(1).all { it.sizePct in 80..125 })
        assertTrue("a rep every ~2.6 s: ${ui.tempoMs}", ui.tempoMs in 2200L..3000L)
    }

    @Test fun `a set logged hands-free teaches nothing`() {
        config(); arm()
        feed { still(800); nod(15f); still(1200); repeat(3) { squatRep() } }
        tracker.afterLogged(tracker.takeReps()!!, reviewed = false)
        assertTrue(source.models.isEmpty())
        assertEquals(TrackerStatus.ARMED, status)
    }

    @Test fun `correcting a set after logging it redoes the lesson instead of adding one`() {
        val set: Signal.() -> Unit = { still(800); nod(15f); still(1200); repeat(5) { upFirstRep() }; still(500); shake(22f, 1f); still(900) }
        config(); arm("Goblet Thing")
        feed(block = set)
        assertEquals(4, reps)
        tracker.afterLogged(4) // logged as counted, without noticing it was one short
        assertEquals(listOf(4 to 4), source.models.getValue("goblet thing").history.map { it.detected to it.confirmed })

        tracker.correctLogged("s1", 5)
        val m = source.models.getValue("goblet thing")
        assertEquals("one set, now with the right answer", listOf(4 to 5), m.history.map { it.detected to it.confirmed })
        assertEquals(1, m.totalSets)

        arm("Goblet Thing", setId = "s2")
        feed(block = set)
        assertEquals("and the next set is counted right", 5, reps)

        // A different set, or the same number again, changes nothing.
        tracker.correctLogged("other", 9)
        tracker.correctLogged("s1", 5)
        assertEquals(1, source.models.getValue("goblet thing").totalSets)
    }

    @Test fun `a slow grinding rep is counted and reads as much slower`() {
        config(); arm()
        feed { still(800); nod(15f); still(1200); repeat(3) { squatRep() }; physicalRep(ve = 0.45f, vc = 0.2f, downMs = 1300, upMs = 2600); still(600) }
        val m = tracker.ui.value.marks
        assertEquals(4, m.size)
        assertTrue("every rep has a speed: $m", m.all { it.hasSpeed })
        assertTrue("the grinder reads as much slower: $m", m.last().lossPct > 40f)
    }

    @Test fun `high-rate sample ingestion does not query availableSensors on every sample`() {
        var availCalls = 0
        var nowMs = 10_000L
        val countingSource = object : MotionSource {
            override fun stream() = flow<HeadMotionSample> { }
            override fun isLocationAllowed(exercise: String) = true
            override fun hasPermission() = true
            override fun availableSensors(): List<SensorSourceType> {
                availCalls++
                return listOf(SensorSourceType.AIRPODS)
            }
        }
        val tr = SetTracker(countingSource, clock = { nowMs })
        tr.configure(TrackerConfig(enabled = true))
        tr.setContext("s1", "Squat", armed = true)
        repeat(100) { i ->
            nowMs = 10_000L + i * 20L // 2 seconds total at 50 Hz
            tr.ingest(HeadMotionSample(timestampMs = nowMs, pitchDeg = 0f, yawDeg = 0f, verticalAccel = 0f))
        }
        assertTrue("Expected availableSensors() to be throttled, got $availCalls calls", availCalls <= 3)
    }

    @Test fun `when gesturesEnabled is false, nod and shake do nothing while manual counting still works`() {
        tracker.configure(TrackerConfig(enabled = true, gesturesEnabled = false, strength = GestureStrength.SINGLE))
        arm()
        feed { still(800); nod(15f); still(1200) }
        assertEquals("nod should be ignored when gesturesEnabled = false", TrackerStatus.ARMED, status)
        tracker.startCounting()
        assertEquals(TrackerStatus.COUNTING, status)
        feed { still(900); squatRep(); squatRep(); still(600); shake(22f, 1f); still(600) }
        assertEquals("shake should not stop counting when gesturesEnabled = false", TrackerStatus.COUNTING, status)
        assertEquals(2, reps)
    }
}
