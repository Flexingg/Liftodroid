package app.liftodroid.sensor.hub

import app.liftodroid.sensor.engine.ExerciseProfile
import app.liftodroid.sensor.engine.ConcentricLobes
import app.liftodroid.sensor.engine.GestureEvent
import app.liftodroid.sensor.engine.GestureSensitivity
import app.liftodroid.sensor.engine.GestureStrength
import app.liftodroid.sensor.engine.HeadGesture
import app.liftodroid.sensor.engine.HeadGestureDetector
import app.liftodroid.sensor.engine.OnlineRepCalibrator
import app.liftodroid.sensor.engine.RepDetector
import app.liftodroid.sensor.engine.Lobe
import app.liftodroid.sensor.engine.VelocityEstimator
import app.liftodroid.sensor.engine.VelocityPoint
import app.liftodroid.sensor.model.HeadMotionSample
import app.liftodroid.sensor.model.RepDetectionEvent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import kotlin.math.max

/** Thrown by a [MotionSource] when there are no AirPods to connect to. */
class NoAirPodsException(message: String) : IOException(message)

/** Everything the tracker needs from the outside world, so it can be driven by synthetic data in tests. */
interface MotionSource {
    /** Opens the motion stream; throws [NoAirPodsException] / [IOException] if it can't. Cancelling the collector closes it. */
    fun stream(): Flow<HeadMotionSample>
    fun isLocationAllowed(exercise: String): Boolean
    fun template(profileName: String): FloatArray?
    fun saveTemplate(profileName: String, template: FloatArray)
    fun hasPermission(): Boolean
    fun heartRate(): Flow<Int?> = kotlinx.coroutines.flow.emptyFlow()
    fun onExerciseChanged(exercise: String?) {}
    fun activeSensor(): app.liftodroid.sensor.model.SensorSourceType = app.liftodroid.sensor.model.SensorSourceType.AIRPODS
    fun availableSensors(): List<app.liftodroid.sensor.model.SensorSourceType> = listOf(app.liftodroid.sensor.model.SensorSourceType.AIRPODS)
    fun setActiveSensor(source: app.liftodroid.sensor.model.SensorSourceType) {}
    fun notifyCalibration(profileName: String, message: String) {}
    fun saveLearnedDominantSensor(exercise: String, dominant: app.liftodroid.sensor.model.SensorSourceType) {}
    fun getLearnedDominantSensor(exercise: String): app.liftodroid.sensor.model.SensorSourceType? = null
}

/** What the lifter should be told. */
enum class TrackerStatus {
    /** Tracking is switched off in Settings (or no workout is running). */
    OFF,
    NEEDS_PERMISSION,
    NO_AIRPODS,
    CONNECTING,
    /** Connected, but not at a set (resting, logging): gestures are ignored. */
    STANDBY,
    /** Connected and at a set that hasn't started: the start gesture will begin counting. */
    ARMED,
    COUNTING,
    /** Counting ended; the reps are held until the set is logged. */
    STOPPED,
    /** The exercise doesn't move the head, so AirPods can't count it. */
    UNSUPPORTED,
    ERROR,
}

data class TrackerConfig(
    val enabled: Boolean = false,
    val start: HeadGesture? = HeadGesture.NOD,
    val stop: HeadGesture? = HeadGesture.SHAKE,
    val strength: GestureStrength = GestureStrength.DOUBLE,
    val sensitivity: GestureSensitivity = GestureSensitivity.NORMAL,
    /** Hand the counted reps to set logging. */
    val autoReps: Boolean = true,
    /** If the stop gesture is performed while stopped, request logging the set and moving to rest. */
    val logOnStopWhenStopped: Boolean = true,
    /** User-defined custom gestures mapped to arbitrary actions */
    val customGestures: List<app.liftodroid.sensor.gesture.CustomHeadGesture> = emptyList(),
    val customStartGestureId: String? = null,
    val customStopGestureId: String? = null,
    val customStartGestureName: String? = null,
    val customStopGestureName: String? = null,
) {
    val doubleNod: Boolean get() = strength == GestureStrength.DOUBLE
}

/** One counted rep. Speeds are the estimate from head acceleration; [lossPct] is against the fastest rep so far. */
data class RepMark(
    val index: Int,
    val tMs: Long,
    val peak: Float,
    val mean: Float,
    val lossPct: Float,
    val hasSpeed: Boolean,
)

data class TrackerUi(
    val status: TrackerStatus = TrackerStatus.OFF,
    val reps: Int = 0,
    val config: TrackerConfig = TrackerConfig(),
    val exercise: String? = null,
    /** The live speed trace (up positive), newest last. Frozen while [status] is STOPPED. */
    val trace: List<VelocityPoint> = emptyList(),
    val garminTrace: List<VelocityPoint> = emptyList(),
    val marks: List<RepMark> = emptyList(),
    /** Slowdown of the latest rep against the fastest, in percent; null until a rep has a speed. */
    val lossPct: Float? = null,
    /** When the last sample arrived (ms, wall clock): the signal light. */
    val lastSampleMs: Long = 0L,
    val message: String? = null,
    val lastGesture: GestureEvent? = null,
    val countingSinceMs: Long = 0L,
    val heartRate: Int? = null,
    val activeSensor: app.liftodroid.sensor.model.SensorSourceType = app.liftodroid.sensor.model.SensorSourceType.AIRPODS,
    val availableSensors: List<app.liftodroid.sensor.model.SensorSourceType> = emptyList(),
    val dominantSensor: app.liftodroid.sensor.model.SensorSourceType? = null,
    val airpodsActive: Boolean = false,
    val garminActive: Boolean = false,
) {
    val isLive: Boolean get() = status == TrackerStatus.ARMED || status == TrackerStatus.COUNTING || status == TrackerStatus.STANDBY || status == TrackerStatus.STOPPED
}

sealed interface TrackerEvent {
    data object Connected : TrackerEvent
    data object Started : TrackerEvent
    data class Rep(val index: Int) : TrackerEvent
    data class Stopped(val reps: Int) : TrackerEvent
    data class LogRequested(val reps: Int) : TrackerEvent
    data class CustomGesture(val gesture: app.liftodroid.sensor.gesture.CustomHeadGesture) : TrackerEvent
}

/**
 * The live link between a head-worn sensor and the set on screen.
 *
 * One AirPods stream is held open for the whole workout (connecting takes seconds, far too slow per set). Every
 * sample feeds a gesture detector and a velocity trace; while a set is *armed* the start gesture begins counting,
 * while *counting* the rep detector runs and the stop gesture ends it, and the reps are held until the set is logged.
 * Whoever is on screen tells the tracker which set that is ([setContext]) and when it's logged ([afterLogged]).
 *
 * A manual [startCounting]/[stopCounting] always works too: gestures are a convenience, never the only way.
 */
class SetTracker(
    private val source: MotionSource,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private enum class Link { IDLE, NEEDS_PERMISSION, CONNECTING, CONNECTED, NO_AIRPODS, ERROR }

    private val lock = Any()
    private val _ui = MutableStateFlow(TrackerUi())
    val ui: StateFlow<TrackerUi> = _ui.asStateFlow()

    private val _events = MutableSharedFlow<TrackerEvent>(extraBufferCapacity = 32)
    val events: SharedFlow<TrackerEvent> = _events.asSharedFlow()

    /** Bumped when Bluetooth permission is granted, so the connection loop tries again. */
    val permissionVersion = MutableStateFlow(0)
    /** True while something else (the sensor test screen) needs the AirPods stream. */
    val holdOff = MutableStateFlow(false)

    private val gestures = HeadGestureDetector()
    private val airpodsCustomGestureDetector = app.liftodroid.sensor.gesture.CustomGestureDetector()
    private val garminCustomGestureDetector = app.liftodroid.sensor.gesture.CustomGestureDetector()
    private val velocity = VelocityEstimator()
    private val garminVelocity = VelocityEstimator()
    private val lobes = ConcentricLobes()
    /** Recent upward pushes not yet matched to a counted rep, and counted reps still waiting for their push. */
    private val freeLobes = ArrayList<Lobe>()
    private val awaiting = ArrayList<Int>()
    private var detector: RepDetector? = null
    private var profile: ExerciseProfile? = null
    private var lastCompletedDetector: RepDetector? = null
    private var lastCompletedProfile: ExerciseProfile? = null

    private var cfg = TrackerConfig()
    private var link = Link.IDLE
    private var linkMessage = null as String?
    private var counting = false
    private var stopped = false
    private var armedCtx = false
    private var exercise: String? = null
    private var manualDominance: app.liftodroid.sensor.model.SensorSourceType? = null
    private var setId: String? = null
    private var lastSampleMs = 0L
    private var lastAirpodsSampleMs = 0L
    private var lastGarminSampleMs = 0L
    private var airpodsMotionSum = 0f
    private var airpodsMotionCount = 0
    private var garminMotionSum = 0f
    private var garminMotionCount = 0
    /** Timestamp of the newest sample: "now" on the stream's own clock (equal to wall time on a real stream). */
    private var streamNowMs = 0L
    private var countingSince = 0L
    private var settleUntil = 0L
    private var repOffset = 0
    private var lastGesture: GestureEvent? = null
    private var frozen: List<VelocityPoint>? = null
    private var frozenGarmin: List<VelocityPoint>? = null
    private val marks = ArrayList<RepMark>()
    private val trace = ArrayDeque<VelocityPoint>()
    private val garminTrace = ArrayDeque<VelocityPoint>()
    private var currentHr: Int? = null
    private val retry = Channel<Unit>(Channel.CONFLATED)

    // ------------------------------------------------------------------------------------------ configuration

    fun configure(c: TrackerConfig) = locked {
        cfg = c
        gestures.strength = c.strength
        gestures.sensitivity = c.sensitivity
        airpodsCustomGestureDetector.gestures = c.customGestures
        garminCustomGestureDetector.gestures = c.customGestures
        if (!c.enabled) {
            link = Link.IDLE
            linkMessage = null
            resetSet()
        }
    }

    /**
     * Which set the lifter is on. [armed] = at a set that hasn't started (the card is showing Ready): only then does
     * the start gesture count. A different [setId] throws away whatever the last set had counted.
     */
    fun setContext(setId: String?, exercise: String?, armed: Boolean) = locked {
        if (setId != this.setId) {
            this.setId = setId
            resetSet()
        }
        if (exercise != this.exercise) {
            this.exercise = exercise
            manualDominance = exercise?.let { source.getLearnedDominantSensor(it) }
            profile = exercise?.let(ExerciseProfile::forExercise)
            source.onExerciseChanged(exercise)
        }
        armedCtx = armed
    }

    /** Easily swaps between Wrist dominant and Head dominant, immediately remembering the choice for this lift. */
    fun toggleSensor() = locked {
        val current = currentDominantSensor()
        val next = if (current == app.liftodroid.sensor.model.SensorSourceType.BLUETOOTH_LE) {
            app.liftodroid.sensor.model.SensorSourceType.AIRPODS
        } else {
            app.liftodroid.sensor.model.SensorSourceType.BLUETOOTH_LE
        }
        manualDominance = next
        exercise?.let { source.saveLearnedDominantSensor(it, next) }
        source.setActiveSensor(next)
    }

    // ------------------------------------------------------------------------------------------ the set

    /** Begin counting now, without a gesture. */
    fun startCounting() = locked {
        if (!cfg.enabled || link != Link.CONNECTED || counting) return@locked
        if (stopped) resume(null) else if (armedCtx && supported()) begin(null)
    }

    /** End counting now, keeping the reps. */
    fun stopCounting() = locked { if (counting) end(null) }

    /** Throw the count away and wait for the start gesture again. */
    fun restart() = locked { resetSet() }

    /** Reps counted so far for the set on screen, if the lifter wants them used. */
    fun detectedReps(): Int? = synchronized(lock) { if (cfg.autoReps && (counting || stopped) && marks.isNotEmpty()) marks.size else null }

    /** Like [detectedReps], but also ends counting if it's still going (logging the set means it's over). */
    fun takeReps(): Int? {
        locked { if (counting) end(null) }
        return detectedReps()
    }

    /**
     * The set was logged with [confirmedReps]. Teach the rep detector from what you actually did, then get ready for
     * the next set.
     */
    fun afterLogged(confirmedReps: Int) = locked {
        val d = detector ?: lastCompletedDetector
        val p = profile ?: lastCompletedProfile
        if (d != null && p != null && confirmedReps > 0) {
            val report = OnlineRepCalibrator.calibrate(d, confirmedReps)
            d.personalTemplate?.let { source.saveTemplate(p.name, it) }
            source.notifyCalibration(p.name, report.message)
        }
        learnDominance()
        resetSet()
    }

    private fun learnDominance() {
        val ex = exercise ?: return
        if (manualDominance != null) return // Lifter's manual selection takes precedence!
        if (garminMotionCount >= 10 && airpodsMotionCount >= 10) {
            val gAvg = garminMotionSum / garminMotionCount
            val aAvg = airpodsMotionSum / airpodsMotionCount
            val learned = when {
                gAvg > aAvg * 1.25f -> app.liftodroid.sensor.model.SensorSourceType.BLUETOOTH_LE
                aAvg > gAvg * 1.25f -> app.liftodroid.sensor.model.SensorSourceType.AIRPODS
                else -> null
            }
            if (learned != null) {
                source.saveLearnedDominantSensor(ex, learned)
            }
        }
    }

    private fun currentDominantSensor(): app.liftodroid.sensor.model.SensorSourceType {
        manualDominance?.let { return it }

        val ex = exercise
        if (ex != null) {
            val learned = source.getLearnedDominantSensor(ex)
            if (learned != null) return learned

            if (garminMotionCount >= 8 && airpodsMotionCount >= 8) {
                val gAvg = garminMotionSum / garminMotionCount
                val aAvg = airpodsMotionSum / airpodsMotionCount
                if (gAvg > aAvg * 1.3f) return app.liftodroid.sensor.model.SensorSourceType.BLUETOOTH_LE
                if (aAvg > gAvg * 1.3f) return app.liftodroid.sensor.model.SensorSourceType.AIRPODS
            }

            val p = profile
            if (p != null) {
                if (p.name == "PRESS" || p.name == "ARM_ISOLATION") {
                    if (lastGarminSampleMs > 0 && clock() - lastGarminSampleMs < 5000L) {
                        return app.liftodroid.sensor.model.SensorSourceType.BLUETOOTH_LE
                    }
                }
            }
        }
        val garminLive = lastGarminSampleMs > 0 && clock() - lastGarminSampleMs < 4000L
        val airpodsLive = lastAirpodsSampleMs > 0 && clock() - lastAirpodsSampleMs < 4000L
        return when {
            garminLive && !airpodsLive -> app.liftodroid.sensor.model.SensorSourceType.BLUETOOTH_LE
            airpodsLive && !garminLive -> app.liftodroid.sensor.model.SensorSourceType.AIRPODS
            else -> source.activeSensor()
        }
    }

    // ------------------------------------------------------------------------------------------ samples

    /** One motion sample from the stream. Also the entry point for tests. */
    fun ingest(s: HeadMotionSample) = locked {
        lastSampleMs = clock()
        streamNowMs = s.timestampMs
        if (link != Link.CONNECTED) {
            link = Link.CONNECTED
            linkMessage = null
            _events.tryEmit(TrackerEvent.Connected)
        }

        val isGarmin = s.source == app.liftodroid.sensor.model.SensorSourceType.BLUETOOTH_LE
        val sampleSpeed: Float

        if (isGarmin) {
            lastGarminSampleMs = clock()
            val gv = garminVelocity.process(s)
            sampleSpeed = gv
            garminTrace.addLast(VelocityPoint(s.timestampMs, gv))
            while (garminTrace.isNotEmpty() && garminTrace.first().tMs < s.timestampMs - TRACE_KEEP_MS) {
                garminTrace.removeFirst()
            }
            if (counting) {
                garminMotionSum += kotlin.math.abs(s.verticalAccel)
                garminMotionCount++
            }
        } else {
            lastAirpodsSampleMs = clock()
            val v = velocity.process(s)
            sampleSpeed = v
            trace.addLast(VelocityPoint(s.timestampMs, v))
            while (trace.isNotEmpty() && trace.first().tMs < s.timestampMs - TRACE_KEEP_MS) {
                trace.removeFirst()
            }
            if (counting) {
                airpodsMotionSum += kotlin.math.abs(s.verticalAccel)
                airpodsMotionCount++
            }
        }

        val dominant = currentDominantSensor()
        val isDominantSample = (dominant == app.liftodroid.sensor.model.SensorSourceType.BLUETOOTH_LE && isGarmin) ||
                               (dominant != app.liftodroid.sensor.model.SensorSourceType.BLUETOOTH_LE && !isGarmin)

        if (isDominantSample) {
            lobes.feed(s.timestampMs, sampleSpeed)?.let { onLobe(it) }
        }

        val listening = cfg.enabled && (counting || stopped || (armedCtx && supported()))
        val g = if (listening && !isGarmin) gestures.process(s) else null.also { if (!isGarmin) gestures.reset() }
        if (g != null) lastGesture = g

        var customTriggered = false
        if (cfg.enabled) {
            val cgDetector = if (isGarmin) garminCustomGestureDetector else airpodsCustomGestureDetector
            val cg = cgDetector.process(s)
            if (cg != null) {
                _events.tryEmit(TrackerEvent.CustomGesture(cg))
                val isStart = cg.id == cfg.customStartGestureId || cg.action == app.liftodroid.session.HeadphoneAction.START_SET
                val isStop = cg.id == cfg.customStopGestureId || cg.action == app.liftodroid.session.HeadphoneAction.STOP_SET

                if (isStart) {
                    when {
                        armedCtx && supported() -> { begin(null); customTriggered = true }
                        stopped -> { resume(null); customTriggered = true }
                    }
                }
                if (!customTriggered && isStop) {
                    when {
                        counting && s.timestampMs - countingSince > MIN_COUNT_MS -> { end(null); customTriggered = true }
                        stopped && cfg.logOnStopWhenStopped -> {
                            _events.tryEmit(TrackerEvent.LogRequested(detectedReps() ?: 0))
                            customTriggered = true
                        }
                    }
                }
            }
        }

        if (!customTriggered) {
            when {
                counting -> {
                    if (isDominantSample && s.timestampMs >= settleUntil) {
                        detector?.processSample(s)?.let { onRep(it, s.timestampMs) }
                    }
                    if (g != null && cfg.customStopGestureId == null && g.gesture == cfg.stop && s.timestampMs - countingSince > MIN_COUNT_MS) end(g)
                }
                stopped -> {
                    if (g != null && cfg.customStartGestureId == null && g.gesture == cfg.start) {
                        resume(g)
                    } else if (g != null && cfg.customStopGestureId == null && g.gesture == cfg.stop && cfg.logOnStopWhenStopped) {
                        _events.tryEmit(TrackerEvent.LogRequested(detectedReps() ?: 0))
                    }
                }
                armedCtx && supported() -> if (g != null && cfg.customStartGestureId == null && g.gesture == cfg.start) begin(g)
            }
        }
    }

    // ------------------------------------------------------------------------------------------ connection

    /**
     * Holds the AirPods connection open until cancelled, reconnecting when it drops. Run it only while tracking is
     * wanted; it reports progress through [ui].
     */
    suspend fun run() = coroutineScope {
        // The signal light and "lost" state need a heartbeat even when no samples arrive.
        val ticker = launch { while (isActive) { delay(1000); locked { } } }
        val hrCollector = launch {
            try {
                source.heartRate().collect { hr ->
                    locked { currentHr = hr }
                }
            } catch (_: Throwable) {
            }
        }
        var backoff = FIRST_BACKOFF_MS
        try {
            while (currentCoroutineContext().isActive) {
                if (!source.hasPermission()) {
                    setLink(Link.NEEDS_PERMISSION, null)
                    delay(2000)
                    continue
                }
                setLink(Link.CONNECTING, null)
                try {
                    source.stream().collect { backoff = FIRST_BACKOFF_MS; ingest(it) }
                    setLink(Link.ERROR, "Your AirPods stopped sending motion data.")
                } catch (e: CancellationException) {
                    throw e
                } catch (e: NoAirPodsException) {
                    setLink(Link.NO_AIRPODS, e.message)
                } catch (e: Throwable) {
                    setLink(Link.ERROR, e.message ?: "Couldn't read your AirPods.")
                }
                withTimeoutOrNull(backoff) { retry.receive() }
                backoff = (backoff * 2).coerceAtMost(MAX_BACKOFF_MS)
            }
        } finally {
            ticker.cancel()
            hrCollector.cancel()
            setLink(Link.IDLE, null)
        }
    }

    /** Skip the wait and try to connect again now. */
    fun retryNow() {
        retry.trySend(Unit)
    }

    private fun setLink(l: Link, message: String?) = locked {
        link = l
        linkMessage = message
        if (l != Link.CONNECTED && counting) end(null) // never keep counting a set whose sensor is gone
    }

    // ------------------------------------------------------------------------------------------ internals

    private fun supported(): Boolean = exercise?.let(source::isLocationAllowed) ?: true

    private fun begin(g: GestureEvent?) {
        counting = true
        stopped = false
        marks.clear()
        freeLobes.clear()
        awaiting.clear()
        repOffset = 0
        newDetector()
        val now = g?.endMs ?: streamNow()
        countingSince = now
        settleUntil = now + SETTLE_MS
        gestures.reset()
        _events.tryEmit(TrackerEvent.Started)
    }

    private fun streamNow() = if (streamNowMs > 0) streamNowMs else clock()

    /** Pick counting up again after a stop, keeping what was counted. */
    private fun resume(g: GestureEvent?) {
        counting = true
        stopped = false
        frozen = null
        frozenGarmin = null
        repOffset = marks.size
        newDetector()
        val now = g?.endMs ?: streamNow()
        countingSince = now
        settleUntil = now + SETTLE_MS
        gestures.reset()
        _events.tryEmit(TrackerEvent.Started)
    }

    private fun newDetector() {
        val p = profile ?: ExerciseProfile.GENERIC_HEAD
        detector = RepDetector(p.copy(), source.template(p.name)).also { it.reset() }
    }

    private fun end(g: GestureEvent?) {
        counting = false
        stopped = true
        // The head/wrist movement of the stop gesture itself must not leave a phantom rep behind.
        if (g != null) marks.removeAll { it.tMs >= g.startMs - 150 }
        awaiting.clear()
        frozen = trace.toList()
        frozenGarmin = garminTrace.toList()
        lastCompletedDetector = detector
        lastCompletedProfile = profile
        gestures.reset()
        learnDominance()
        _events.tryEmit(TrackerEvent.Stopped(marks.size))
    }

    private fun onRep(ev: RepDetectionEvent, tMs: Long) {
        val index = repOffset + ev.repIndex
        marks += RepMark(index, tMs, 0f, 0f, 0f, hasSpeed = false)
        // Its push may already have finished, or may finish a moment from now: take either.
        val lobe = freeLobes.filter { it.endMs in (tMs - MATCH_BEFORE_MS)..(tMs + 100) }.maxByOrNull { it.endMs }
        if (lobe != null) assign(marks.lastIndex, lobe) else awaiting += marks.lastIndex
        _events.tryEmit(TrackerEvent.Rep(index))
    }

    private fun onLobe(l: Lobe) {
        if (!counting) return
        val waiting = awaiting.firstOrNull { marks.getOrNull(it)?.let { m -> l.endMs - m.tMs in -100L..MATCH_AFTER_MS } == true }
        if (waiting != null) {
            awaiting.remove(waiting)
            assign(waiting, l)
        } else {
            freeLobes += l
            freeLobes.removeAll { it.endMs < l.endMs - MATCH_BEFORE_MS }
        }
    }

    /** Attach a push's speed to a counted rep, and rate it against the fastest rep so far. */
    private fun assign(markIndex: Int, l: Lobe) {
        freeLobes.remove(l)
        val before = marks.filterIndexed { i, m -> i != markIndex && m.hasSpeed }
        val best = before.maxOfOrNull { it.mean }
        val loss = if (best != null) VelocityEstimator.lossPercent(max(best, l.mean), l.mean) else 0f
        marks[markIndex] = marks[markIndex].copy(peak = l.peak, mean = l.mean, lossPct = loss, hasSpeed = true)
    }

    private fun resetSet() {
        counting = false
        stopped = false
        marks.clear()
        freeLobes.clear()
        awaiting.clear()
        lobes.reset()
        frozen = null
        frozenGarmin = null
        detector = null
        repOffset = 0
        gestures.reset()
        airpodsCustomGestureDetector.reset()
        garminCustomGestureDetector.reset()
        velocity.reset()
        garminVelocity.reset()
        airpodsMotionSum = 0f
        airpodsMotionCount = 0
        garminMotionSum = 0f
        garminMotionCount = 0
        manualDominance = exercise?.let { source.getLearnedDominantSensor(it) }
    }

    private fun status(): TrackerStatus = when {
        !cfg.enabled -> TrackerStatus.OFF
        link == Link.NEEDS_PERMISSION -> TrackerStatus.NEEDS_PERMISSION
        link == Link.NO_AIRPODS -> TrackerStatus.NO_AIRPODS
        link == Link.ERROR -> TrackerStatus.ERROR
        link != Link.CONNECTED -> TrackerStatus.CONNECTING
        counting -> TrackerStatus.COUNTING
        stopped -> TrackerStatus.STOPPED
        armedCtx && !supported() -> TrackerStatus.UNSUPPORTED
        armedCtx -> TrackerStatus.ARMED
        else -> TrackerStatus.STANDBY
    }

    private fun publish() {
        val st = status()
        val speeds = marks.filter { it.hasSpeed }
        val dom = currentDominantSensor()
        val apLive = lastAirpodsSampleMs > 0 && clock() - lastAirpodsSampleMs < 3500L
        val gmLive = lastGarminSampleMs > 0 && clock() - lastGarminSampleMs < 3500L
        _ui.value = TrackerUi(
            status = st,
            reps = marks.size,
            config = cfg,
            exercise = exercise,
            trace = if (st == TrackerStatus.OFF) emptyList() else (frozen ?: trace.toList()),
            garminTrace = if (st == TrackerStatus.OFF) emptyList() else (frozenGarmin ?: garminTrace.toList()),
            marks = marks.toList(),
            lossPct = speeds.lastOrNull()?.lossPct,
            lastSampleMs = lastSampleMs,
            message = when (st) {
                TrackerStatus.UNSUPPORTED -> if (dom == app.liftodroid.sensor.model.SensorSourceType.BLUETOOTH_LE) {
                    "Wrist movement on ${exercise ?: "this lift"} is ignored per sensor routing rules."
                } else {
                    "The head stays still on ${exercise ?: "this lift"}, so AirPods can't count it."
                }
                else -> linkMessage
            },
            lastGesture = lastGesture,
            countingSinceMs = countingSince,
            heartRate = currentHr,
            activeSensor = dom,
            availableSensors = source.availableSensors(),
            dominantSensor = dom,
            airpodsActive = apLive,
            garminActive = gmLive,
        )
    }

    private inline fun locked(block: () -> Unit) {
        synchronized(lock) {
            block()
            publish()
        }
    }

    companion object {
        /** How much speed history is kept (the graph shows the last 8 s of it). */
        const val TRACE_KEEP_MS = 10_000L
        /** After the start gesture, ignore the tail of the head movement before counting reps. */
        const val SETTLE_MS = 700L
        /** A stop gesture right after starting is the same gesture still echoing; ignore it. */
        const val MIN_COUNT_MS = 1200L
        /** A rep's upward push ended this long before, or this long after, the rep was counted. */
        private const val MATCH_BEFORE_MS = 3_000L
        private const val MATCH_AFTER_MS = 1_500L
        private const val FIRST_BACKOFF_MS = 2_000L
        private const val MAX_BACKOFF_MS = 15_000L
    }
}
