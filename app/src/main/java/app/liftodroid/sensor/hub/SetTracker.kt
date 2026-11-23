package app.liftodroid.sensor.hub

import app.liftodroid.sensor.engine.AngleFilter
import app.liftodroid.sensor.engine.ChannelId
import app.liftodroid.sensor.engine.ConcentricLobes
import app.liftodroid.sensor.engine.CountingFilter
import app.liftodroid.sensor.engine.ExerciseMotionModel
import app.liftodroid.sensor.engine.ExerciseProfile
import app.liftodroid.sensor.engine.GestureEvent
import app.liftodroid.sensor.engine.GestureSensitivity
import app.liftodroid.sensor.engine.GestureStrength
import app.liftodroid.sensor.engine.HeadGesture
import app.liftodroid.sensor.engine.HeadGestureDetector
import app.liftodroid.sensor.engine.LearnStage
import app.liftodroid.sensor.engine.Lobe
import app.liftodroid.sensor.engine.MotionAxis
import app.liftodroid.sensor.engine.RepLearner
import app.liftodroid.sensor.engine.RepMath
import app.liftodroid.sensor.engine.RepSensitivity
import app.liftodroid.sensor.engine.RepSpan
import app.liftodroid.sensor.engine.RepTuning
import app.liftodroid.sensor.engine.SetRecording
import app.liftodroid.sensor.engine.SwingTracker
import app.liftodroid.sensor.engine.VelocityEstimator
import app.liftodroid.sensor.engine.VelocityPoint
import app.liftodroid.sensor.model.HeadMotionSample
import app.liftodroid.sensor.model.SensorSourceType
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
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max

/** Thrown by a [MotionSource] when there are no AirPods to connect to. */
class NoAirPodsException(message: String) : IOException(message)

/** Everything the tracker needs from the outside world, so it can be driven by synthetic data in tests. */
interface MotionSource {
    /** Opens the motion stream; throws [NoAirPodsException] / [IOException] if it can't. Cancelling the collector closes it. */
    fun stream(): Flow<HeadMotionSample>
    fun isLocationAllowed(exercise: String): Boolean
    fun hasPermission(): Boolean
    fun heartRate(): Flow<Int?> = kotlinx.coroutines.flow.emptyFlow()
    fun availableSensors(): List<SensorSourceType> = listOf(SensorSourceType.AIRPODS)
    /** What has been learned about counting [exercise], if anything. */
    fun model(exercise: String): ExerciseMotionModel? = null
    fun saveModel(model: ExerciseMotionModel) {}
    /** One line about what the counter just learned from a logged set. */
    fun notifyCalibration(exercise: String, message: String) {}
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
    val gesturesEnabled: Boolean = true,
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
    /** How big a movement must be to count as a rep. */
    val repSensitivity: RepSensitivity = RepSensitivity.NORMAL,
    /** Learn from the reps the lifter logs. Off: the counter keeps what it knows and stops adapting. */
    val learn: Boolean = true,
    /** Which sensor listens for the start and stop gestures (built-in and custom). */
    val gestureSensor: app.liftodroid.sensor.model.GestureSensor = app.liftodroid.sensor.model.GestureSensor.HEAD,
    /** Which sensor counts reps; a lift pinned by hand overrides it. */
    val countSensor: app.liftodroid.sensor.model.CountSensor = app.liftodroid.sensor.model.CountSensor.AUTO,
) {
    val doubleNod: Boolean get() = strength == GestureStrength.DOUBLE
}

/**
 * One counted rep. Speeds are the estimate from acceleration; [lossPct] is against the fastest rep so far.
 * [sizePct] is how big the movement was against a typical rep of this lift (100 = typical); [activeMs] how long it
 * was moving.
 */
data class RepMark(
    val index: Int,
    val tMs: Long,
    val peak: Float,
    val mean: Float,
    val lossPct: Float,
    val hasSpeed: Boolean,
    val sizePct: Int = 100,
    val activeMs: Long = 0L,
)

/** What the counter knows about the lift on screen, for the panel. */
data class LearningUi(
    val stage: LearnStage = LearnStage.NEW,
    val sets: Int = 0,
    val accuracyPct: Int? = null,
    /** The signal doing the counting, in words ("wrist up/down"). */
    val channel: String = "",
    /** True when the lifter chose the sensor; false when the counter did. */
    val pinned: Boolean = false,
    /** What the last logged set taught, if it was this lift. */
    val note: String? = null,
)

data class TrackerUi(
    val status: TrackerStatus = TrackerStatus.OFF,
    val reps: Int = 0,
    val config: TrackerConfig = TrackerConfig(),
    val exercise: String? = null,
    /** The head sensor's live signal, newest last. Frozen while [status] is STOPPED. */
    val trace: List<VelocityPoint> = emptyList(),
    /** The wrist sensor's live signal. */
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
    val activeSensor: SensorSourceType = SensorSourceType.AIRPODS,
    val availableSensors: List<SensorSourceType> = emptyList(),
    /** The sensor doing the counting. */
    val dominantSensor: SensorSourceType? = null,
    val airpodsActive: Boolean = false,
    val garminActive: Boolean = false,
    /** Which signal each sensor's trace shows. */
    val headAxis: MotionAxis = MotionAxis.VERTICAL,
    val wristAxis: MotionAxis = MotionAxis.VERTICAL,
    /** How much each sensor is moving right now, 0..1. */
    val headLevel: Float = 0f,
    val wristLevel: Float = 0f,
    /** What each sensor would count for this set on its own (null when it isn't sending or nothing is being counted). */
    val headReps: Int? = null,
    val wristReps: Int? = null,
    /** Typical seconds per rep in this set, 0 until there are two. */
    val tempoMs: Long = 0L,
    val learning: LearningUi = LearningUi(),
) {
    val isLive: Boolean get() = status == TrackerStatus.ARMED || status == TrackerStatus.COUNTING || status == TrackerStatus.STANDBY || status == TrackerStatus.STOPPED
}

sealed interface TrackerEvent {
    data object Connected : TrackerEvent
    data object Started : TrackerEvent
    data class Rep(val index: Int) : TrackerEvent
    data class Stopped(val reps: Int) : TrackerEvent
    data class LogRequested(val reps: Int) : TrackerEvent
    /** A custom gesture was recognised. [learned] is the gesture as it should be saved after this recognition. */
    data class CustomGesture(
        val gesture: app.liftodroid.sensor.gesture.CustomHeadGesture,
        val learned: app.liftodroid.sensor.gesture.CustomHeadGesture? = null,
    ) : TrackerEvent
    /** A logged set taught the counter something. */
    data class Learned(val exercise: String, val message: String, val retuned: Boolean) : TrackerEvent
}

/**
 * The live link between the body-worn sensors and the set on screen.
 *
 * One stream is held open for the whole workout (connecting takes seconds, far too slow per set), carrying every
 * sensor that is on: AirPods on the head, a watch on the wrist. Every sample feeds a gesture detector and a live
 * trace. While a set is *armed* the start gesture begins counting; while *counting*, every signal of every sensor is
 * reduced to its turning points ([SwingTracker]) and the reps are counted on the one signal that suits this lift
 * ([RepMath.detect]); the stop gesture ends it, and the reps are held until the set is logged. Logging hands the
 * whole recording to [RepLearner] with the reps you actually did, which is how the counter gets better at each lift.
 *
 * Whoever is on screen tells the tracker which set that is ([setContext]) and when it's logged ([afterLogged]).
 * A manual [startCounting]/[stopCounting] always works too: gestures are a convenience, never the only way.
 */
class SetTracker(
    private val source: MotionSource,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private enum class Link { IDLE, NEEDS_PERMISSION, CONNECTING, CONNECTED, NO_AIRPODS, ERROR }

    /** One sensor: its filters, its live trace, and how lively it is. */
    private class Lane(val source: SensorSourceType) {
        /** The speed signal reps are counted on, and each rep's push is measured on. */
        val counting = CountingFilter()
        val lobes = ConcentricLobes()
        val pitch = AngleFilter()
        val roll = AngleFilter()
        val customGestures = app.liftodroid.sensor.gesture.CustomGestureDetector()
        val trace = ArrayDeque<VelocityPoint>()
        var frozen: List<VelocityPoint>? = null
        var axis = MotionAxis.VERTICAL
        var seen = false
        var lastWallMs = 0L
        var lastStreamMs = 0L
        var level = 0f

        fun reset() {
            counting.reset(); lobes.reset(); pitch.reset(); roll.reset(); customGestures.reset()
            frozen = null
        }
    }

    /** What the counter last learned from, kept so the lesson can be redone if that set's reps are corrected. */
    private data class Taught(
        val setId: String?,
        val exercise: String,
        val recording: SetRecording,
        val used: ChannelId?,
        val detected: Int,
        val confirmed: Int,
        val before: ExerciseMotionModel,
        val profile: ExerciseProfile,
        val atMs: Long,
    )

    /** One stretch of counting: a set that was stopped and picked up again has two. */
    private class Segment {
        val trackers = HashMap<ChannelId, SwingTracker>()
        val lobes = HashMap<SensorSourceType, ArrayList<Lobe>>()
        val started = HashSet<SensorSourceType>()
        /** Nothing after this counts (the stop gesture's own movement). */
        var endMs = Long.MAX_VALUE
    }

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
    /** The same detector on the wrist: a nod is a flick of the hand (pitch), a shake a twist of the forearm (roll). */
    private val wristGestures = HeadGestureDetector()
    private val head = Lane(SensorSourceType.AIRPODS)
    private val wrist = Lane(SensorSourceType.BLUETOOTH_LE)
    private val segments = ArrayList<Segment>()

    private var cfg = TrackerConfig()
    private var link = Link.IDLE
    private var linkMessage = null as String?
    private var counting = false
    private var stopped = false
    private var armedCtx = false
    private var exercise: String? = null
    private var profile: ExerciseProfile = ExerciseProfile.GENERIC
    private var model: ExerciseMotionModel? = null
    /** The signal counting this set. Chosen when counting starts; may move while nothing has been learned yet. */
    private var channel: ChannelId? = null
    private var setId: String? = null
    private var lastSampleMs = 0L
    /** Timestamp of the newest sample: "now" on the stream's own clock (equal to wall time on a real stream). */
    private var streamNowMs = 0L
    private var countingSince = 0L
    private var settleUntil = 0L
    private var lastSurveyMs = 0L
    private var headReps: Int? = null
    private var wristReps: Int? = null
    private var tempoMs = 0L
    private var lastGesture: GestureEvent? = null
    private var learnNote: String? = null
    private var lastTaught: Taught? = null
    private var learnNoteFor: String? = null
    private var marks: List<RepMark> = emptyList()
    private var currentHr: Int? = null
    private val retry = Channel<Unit>(Channel.CONFLATED)

    // ------------------------------------------------------------------------------------------ configuration

    fun configure(c: TrackerConfig) = locked {
        val countMoved = c.countSensor != cfg.countSensor
        cfg = c
        for (d in listOf(gestures, wristGestures)) {
            d.strength = c.strength
            d.sensitivity = c.sensitivity
        }
        // A new counting sensor takes over the set on screen at once.
        if (countMoved && channel != null) channel = pickChannel()
        head.customGestures.gestures = c.customGestures
        wrist.customGestures.gestures = c.customGestures
        if (!c.enabled) {
            link = Link.IDLE
            linkMessage = null
            resetSet()
        } else if (counting || stopped) {
            recount()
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
            profile = exercise?.let(ExerciseProfile::forExercise) ?: ExerciseProfile.GENERIC
            model = exercise?.let(source::model)
        }
        armedCtx = armed
    }

    /** Count on the other sensor, and remember that choice for this lift. */
    fun toggleSensor() = locked {
        val current = (channel ?: pickChannel()).source
        pinSensorLocked(if (current == SensorSourceType.BLUETOOTH_LE) SensorSourceType.AIRPODS else SensorSourceType.BLUETOOTH_LE)
    }

    /** Count this lift on [sensor], or let the counter choose again with null. */
    fun pinSensor(sensor: SensorSourceType?) = locked { pinSensorLocked(sensor) }

    private fun pinSensorLocked(sensor: SensorSourceType?) {
        val ex = exercise ?: return
        val updated = (model ?: source.model(ex) ?: ExerciseMotionModel(name = ex)).copy(pinnedSource = sensor?.id)
        model = updated
        source.saveModel(updated)
        if (counting || stopped) {
            channel = pickChannel()
            recount()
        }
    }

    /** The settings changed outside (the training data screen): read this lift's model again. */
    fun refreshModel() = locked {
        model = exercise?.let(source::model)
        if (counting || stopped) recount()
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
     * The set was logged with [confirmedReps]. Teach the counter from what you actually did, then get ready for the
     * next set. [reviewed] is false when nobody looked at the number (a set logged hands-free by a button or a
     * gesture): the counter's own count agreeing with itself teaches nothing, so nothing is learned.
     */
    fun afterLogged(confirmedReps: Int, reviewed: Boolean = true) = locked {
        val ex = exercise
        val recording = recording()
        val tracked = (counting || stopped) && recording.values.any { segs -> segs.any { it.size >= 3 } }
        if (ex != null && confirmedReps > 0 && cfg.learn && tracked && reviewed) {
            val taught = Taught(setId, ex, recording, channel, marks.size, confirmedReps, model ?: ExerciseMotionModel(name = ex), profile, clock())
            lastTaught = taught
            teach(taught, confirmedReps)
        }
        resetSet()
    }

    /**
     * A set that was already logged has had its reps changed to [confirmedReps]. If it is the set the counter last
     * learned from, and nothing has been learned since, learn it again with the right number: the first lesson is
     * taken back, not added to.
     */
    fun correctLogged(setId: String, confirmedReps: Int) = locked {
        val t = lastTaught ?: return@locked
        if (t.setId != setId || confirmedReps <= 0 || confirmedReps == t.confirmed || !cfg.learn) return@locked
        val stored = source.model(t.exercise)
        if (stored?.history?.lastOrNull()?.atMs != t.atMs) return@locked
        lastTaught = t.copy(confirmed = confirmedReps)
        teach(t, confirmedReps)
    }

    private fun teach(t: Taught, confirmedReps: Int) {
        val result = RepLearner.learn(
            model = t.before,
            recording = t.recording,
            used = t.used,
            detected = t.detected,
            confirmed = confirmedReps,
            strictness = cfg.repSensitivity.strictness,
            defaultDir = t.profile::firstDirFor,
            nowMs = t.atMs,
        )
        // A sensor pinned since the set was logged stays pinned.
        val pin = source.model(t.exercise)?.pinnedSource ?: t.before.pinnedSource
        val learned = result.model.copy(pinnedSource = pin)
        source.saveModel(learned)
        if (exercise != null && ExerciseMotionModel.key(exercise!!) == ExerciseMotionModel.key(t.exercise)) model = learned
        source.notifyCalibration(t.exercise, result.message)
        learnNote = result.message
        learnNoteFor = t.exercise
        _events.tryEmit(TrackerEvent.Learned(t.exercise, result.message, result.retuned))
    }

    // ------------------------------------------------------------------------------------------ samples

    /** One motion sample from the stream. Also the entry point for tests. */
    fun ingest(s: HeadMotionSample) = locked {
        val t = s.timestampMs
        lastSampleMs = clock()
        streamNowMs = t
        if (link != Link.CONNECTED) {
            link = Link.CONNECTED
            linkMessage = null
            _events.tryEmit(TrackerEvent.Connected)
        }

        val isWrist = s.source == SensorSourceType.BLUETOOTH_LE
        val lane = if (isWrist) wrist else head
        val dtMs = if (lane.seen) (t - lane.lastStreamMs).coerceIn(1L, 250L) else 40L
        lane.seen = true
        lane.lastWallMs = lastSampleMs
        lane.lastStreamMs = t

        // The three signals this sensor offers.
        lane.counting.feed(s.verticalAccel, dtMs)
        val v = lane.counting.speed
        val pitch = lane.pitch.feed(s.pitchDeg, dtMs)
        val roll = lane.roll.feed(s.rollDeg, dtMs)
        lane.level += (abs(v) - lane.level) * (1f - exp(-dtMs / 400f))

        val active = channel ?: pickChannel()
        val showAxis = if (active.source == lane.source) active.axis else profile.axisFor(lane.source)
        if (showAxis != lane.axis) {
            lane.axis = showAxis
            if (lane.frozen == null) lane.trace.clear()
        }
        val shown = when (showAxis) {
            MotionAxis.VERTICAL -> lane.counting.speed
            MotionAxis.PITCH -> lane.pitch.centred
            MotionAxis.ROLL -> lane.roll.centred
        }
        lane.trace.addLast(VelocityPoint(t, shown))
        while (lane.trace.isNotEmpty() && lane.trace.first().tMs < t - TRACE_KEEP_MS) lane.trace.removeFirst()

        val lobe = lane.lobes.feed(t, v)

        if (counting && t >= settleUntil) {
            val seg = segments.last()
            if (seg.started.add(lane.source)) lane.counting.settle() // the set starts from rest
            seg.trackers.getOrPut(ChannelId(lane.source, MotionAxis.VERTICAL)) { SwingTracker(MotionAxis.VERTICAL) }.feed(t, lane.counting.speed)
            seg.trackers.getOrPut(ChannelId(lane.source, MotionAxis.PITCH)) { SwingTracker(MotionAxis.PITCH) }.feed(t, pitch)
            seg.trackers.getOrPut(ChannelId(lane.source, MotionAxis.ROLL)) { SwingTracker(MotionAxis.ROLL) }.feed(t, roll)
            if (lobe != null && lobe.startMs >= settleUntil) seg.lobes.getOrPut(lane.source) { ArrayList() }.add(lobe)
        }

        val listening = cfg.enabled && cfg.gesturesEnabled && (counting || stopped || (armedCtx && supported()))
        val gestureLane = cfg.gestureSensor.listensTo(lane.source)
        val detector = if (isWrist) wristGestures else gestures
        val g = if (listening && gestureLane) detector.process(if (isWrist) s.copy(yawDeg = s.rollDeg) else s) else null.also { detector.reset() }
        if (g != null) lastGesture = g

        var customTriggered = false
        if (cfg.enabled && cfg.gesturesEnabled && gestureLane) {
            val cg = lane.customGestures.process(s)
            if (cg != null) {
                val learned = if (cfg.learn) lane.customGestures.lastMatch?.takeIf { it.gesture.id == cg.id }?.let(cg::reinforced) else null
                _events.tryEmit(TrackerEvent.CustomGesture(cg, learned))
                val isStart = cg.id == cfg.customStartGestureId || cg.action == app.liftodroid.session.HeadphoneAction.START_SET
                val isStop = cg.id == cfg.customStopGestureId || cg.action == app.liftodroid.session.HeadphoneAction.STOP_SET

                if (isStart) {
                    when {
                        counting -> Unit
                        stopped -> { resume(null); customTriggered = true }
                        armedCtx && supported() -> { begin(null); customTriggered = true }
                    }
                }
                if (!customTriggered && isStop) {
                    when {
                        counting && t - countingSince > MIN_COUNT_MS -> {
                            // The gesture's own movement must not leave a rep behind: cut where it began.
                            end(null, cutMs = t - cg.durationMs.coerceIn(300L, 2500L) - 150L)
                            customTriggered = true
                        }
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
                    if (g != null && cfg.customStopGestureId == null && g.gesture == cfg.stop && t - countingSince > MIN_COUNT_MS) {
                        end(g)
                    } else if (t >= settleUntil) {
                        if (t - lastSurveyMs >= SURVEY_MS) survey(t)
                        if (lane.source == channel?.source || lobe != null) recount()
                    }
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
     * Holds the sensor connection open until cancelled, reconnecting when it drops. Run it only while tracking is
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
                    setLink(Link.ERROR, "Your sensors stopped sending motion data.")
                } catch (e: CancellationException) {
                    throw e
                } catch (e: NoAirPodsException) {
                    setLink(Link.NO_AIRPODS, e.message)
                } catch (e: Throwable) {
                    setLink(Link.ERROR, e.message ?: "Couldn't read your sensors.")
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

    // ------------------------------------------------------------------------------------------ counting

    private fun supported(): Boolean = exercise?.let(source::isLocationAllowed) ?: true

    /** The sensor counting must use: this lift's own pin first, else the lifter's choice for every lift, else any. */
    private fun countPin(): SensorSourceType? = model?.pinned ?: cfg.countSensor.source

    private fun resetGestures() {
        gestures.reset()
        wristGestures.reset()
    }

    private fun isLive(lane: Lane) = lane.seen && clock() - lane.lastWallMs < LIVE_MS

    private fun liveSources(): Set<SensorSourceType> = buildSet {
        if (isLive(head)) add(head.source)
        if (isLive(wrist)) add(wrist.source)
    }

    /**
     * The signal to count on: the one this lift has been learned on, if that sensor is sending (and is the one the
     * lifter pinned, if they pinned one); otherwise the profile's first guess.
     */
    private fun pickChannel(): ChannelId {
        val live = liveSources()
        val m = model
        val pin = countPin()
        fun usable(id: ChannelId) = (pin == null || id.source == pin || pin !in live) && (live.isEmpty() || id.source in live)
        m?.activeChannel?.takeIf(::usable)?.let { return it }
        // Pinned to a sensor other than the learned one: the best signal seen on that sensor so far.
        m?.channels?.entries
            ?.mapNotNull { (k, cm) -> ChannelId.fromKey(k)?.takeIf(::usable)?.takeIf { cm.score > 0f }?.let { it to cm.score } }
            ?.maxByOrNull { it.second }?.let { return it.first }
        return profile.defaultChannel(live, pin)
    }

    private fun tuningFor(id: ChannelId): RepTuning {
        val cm = model?.channels?.get(id.key)
        return RepTuning(
            firstDir = cm?.firstDir?.takeIf { it != 0 } ?: profile.firstDirFor(id),
            frac = cm?.frac ?: RepTuning.DEFAULT_FRAC,
            learnedAmp = cm?.amp?.takeIf { it > 0f },
            strictness = cfg.repSensitivity.strictness,
            minActiveMs = profile.minActiveMs,
        )
    }

    private fun pointsOf(id: ChannelId): List<List<app.liftodroid.sensor.engine.TurningPoint>> =
        segments.map { it.trackers[id]?.points(it.endMs).orEmpty() }

    private fun repsOn(id: ChannelId): List<RepSpan> = RepMath.detect(pointsOf(id), id.axis, tuningFor(id))

    /** Everything the sensors saw this set, as the learner wants it. */
    private fun recording(): SetRecording {
        val ids = segments.flatMap { it.trackers.keys }.toSet()
        return ids.associateWith(::pointsOf)
    }

    /**
     * Every so often while counting: what would each sensor count on its own? That feeds the panel, and lets the
     * counter move to the signal that is plainly doing the lift when the first guess sees nothing or only a
     * ragged mess, as long as nothing has been learned to say otherwise (and only within a pinned sensor).
     */
    private fun survey(t: Long) {
        lastSurveyMs = t
        val current = channel ?: return
        val live = liveSources()
        val pin = countPin()
        // Started on whatever was sending; once the sensor this lift must count on is sending too, hand it over.
        if ((current.source !in live && live.isNotEmpty()) || (pin != null && current.source != pin && pin in live)) channel = pickChannel()

        val counts = HashMap<ChannelId, List<RepSpan>>()
        for (src in live) for (axis in MotionAxis.entries) {
            val id = ChannelId(src, axis)
            counts[id] = repsOn(id)
        }
        fun bestOf(src: SensorSourceType): Int? {
            if (src !in live) return null
            val mine = channel?.takeIf { it.source == src }
            if (mine != null) return counts[mine]?.size ?: 0
            val learned = model?.channels?.entries?.mapNotNull { (k, cm) -> ChannelId.fromKey(k)?.takeIf { it.source == src && cm.score > 0f }?.let { it to cm.score } }
                ?.maxByOrNull { it.second }?.first
            return counts[learned ?: ChannelId(src, profile.axisFor(src))]?.size ?: 0
        }
        headReps = bestOf(head.source)
        wristReps = bestOf(wrist.source)

        val m = model
        val now = channel ?: return
        if (m?.activeChannel == null) {
            val pin = countPin()
            channel = RepMath.pickUnlearned(counts, now) { pin == null || it.source == pin }
        }
    }

    /** Count the set again from its turning points, and rebuild the rep marks. */
    private fun recount() {
        val id = channel ?: return
        val reps = repsOn(id)
        val lobes = segments.flatMap { seg -> seg.lobes[id.source].orEmpty().filter { it.endMs <= seg.endMs } }
        val typical = model?.channels?.get(id.key)?.amp?.takeIf { it > 0f } ?: RepMath.median(reps.map { it.amp })
        val taken = HashSet<Lobe>()
        var best = 0f
        val fresh = reps.mapIndexed { i, r ->
            // The rep's push starts inside it (it may end a moment after the rep is counted).
            val lobe = lobes.filter { it !in taken && it.startMs in r.startMs..r.endMs }.maxByOrNull { it.peak }
            val size = if (typical > 0f) (r.amp / typical * 100f).toInt() else 100
            if (lobe == null) {
                RepMark(i + 1, r.endMs, 0f, 0f, 0f, hasSpeed = false, sizePct = size, activeMs = r.activeMs)
            } else {
                taken += lobe
                val loss = if (best > 0f) VelocityEstimator.lossPercent(max(best, lobe.mean), lobe.mean) else 0f
                best = max(best, lobe.mean)
                RepMark(i + 1, r.endMs, lobe.peak, lobe.mean, loss, hasSpeed = true, sizePct = size, activeMs = r.activeMs)
            }
        }
        if (counting) for (i in marks.size + 1..fresh.size) _events.tryEmit(TrackerEvent.Rep(i))
        marks = fresh
        tempoMs = RepMath.period(reps).toLong()
    }

    private fun begin(g: GestureEvent?) {
        segments.clear()
        marks = emptyList()
        tempoMs = 0L
        headReps = null
        wristReps = null
        head.frozen = null
        wrist.frozen = null
        channel = pickChannel()
        open(g)
    }

    /** Pick counting up again after a stop, keeping what was counted. */
    private fun resume(g: GestureEvent?) {
        head.frozen = null
        wrist.frozen = null
        if (channel == null) channel = pickChannel()
        open(g)
    }

    private fun open(g: GestureEvent?) {
        counting = true
        stopped = false
        segments += Segment()
        val now = g?.endMs ?: streamNow()
        countingSince = now
        settleUntil = now + SETTLE_MS
        lastSurveyMs = now
        resetGestures()
        _events.tryEmit(TrackerEvent.Started)
    }

    private fun streamNow() = if (streamNowMs > 0) streamNowMs else clock()

    private fun end(g: GestureEvent?, cutMs: Long? = null) {
        counting = false
        stopped = true
        // The head/wrist movement of the stop gesture itself must not leave a phantom rep behind.
        val cut = cutMs ?: g?.let { it.startMs - 150 }
        if (cut != null) segments.lastOrNull()?.endMs = cut
        survey(streamNow())
        recount()
        head.frozen = head.trace.toList()
        wrist.frozen = wrist.trace.toList()
        resetGestures()
        _events.tryEmit(TrackerEvent.Stopped(marks.size))
    }

    private fun resetSet() {
        counting = false
        stopped = false
        segments.clear()
        marks = emptyList()
        channel = null
        tempoMs = 0L
        headReps = null
        wristReps = null
        resetGestures()
        head.reset()
        wrist.reset()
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

    private var cachedAvail: List<SensorSourceType> = emptyList()
    private var cachedAvailAtMs: Long = Long.MIN_VALUE
    private var cachedAvailLink: Link? = null

    private fun currentAvailableSensors(): List<SensorSourceType> {
        val now = clock()
        if (cachedAvailAtMs == Long.MIN_VALUE || cachedAvailLink != link || now - cachedAvailAtMs >= 3_000L) {
            cachedAvail = source.availableSensors()
            cachedAvailAtMs = now
            cachedAvailLink = link
        }
        return cachedAvail
    }

    private fun publish() {
        val st = status()
        val active = channel ?: pickChannel()
        val dom = active.source
        val m = model
        val off = st == TrackerStatus.OFF
        _ui.value = TrackerUi(
            status = st,
            reps = marks.size,
            config = cfg,
            exercise = exercise,
            trace = if (off) emptyList() else (head.frozen ?: head.trace.toList()),
            garminTrace = if (off) emptyList() else (wrist.frozen ?: wrist.trace.toList()),
            marks = marks,
            lossPct = marks.lastOrNull { it.hasSpeed }?.lossPct,
            lastSampleMs = lastSampleMs,
            message = when (st) {
                TrackerStatus.UNSUPPORTED -> if (dom == SensorSourceType.BLUETOOTH_LE) {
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
            availableSensors = currentAvailableSensors(),
            dominantSensor = dom,
            airpodsActive = isLive(head),
            garminActive = isLive(wrist),
            headAxis = head.axis,
            wristAxis = wrist.axis,
            headLevel = if (isLive(head)) (head.level / LEVEL_FULL).coerceIn(0f, 1f) else 0f,
            wristLevel = if (isLive(wrist)) (wrist.level / LEVEL_FULL).coerceIn(0f, 1f) else 0f,
            headReps = headReps,
            wristReps = wristReps,
            tempoMs = tempoMs,
            learning = LearningUi(
                stage = m?.stage ?: LearnStage.NEW,
                sets = m?.totalSets ?: 0,
                accuracyPct = m?.accuracyPct,
                channel = RepLearner.describe(active),
                pinned = countPin() != null,
                note = learnNote.takeIf { learnNoteFor != null && learnNoteFor == exercise },
            ),
        )
    }

    private inline fun locked(block: () -> Unit) {
        synchronized(lock) {
            block()
            publish()
        }
    }

    companion object {
        /** How much signal history is kept (the graph shows the last 8 s of it). */
        const val TRACE_KEEP_MS = 10_000L
        /** After the start gesture, ignore the tail of the head movement before counting reps. */
        const val SETTLE_MS = 700L
        /** A stop gesture right after starting is the same gesture still echoing; ignore it. */
        const val MIN_COUNT_MS = 1200L
        /** How often the other signals are counted too, for the panel and for moving to a better one. */
        private const val SURVEY_MS = 400L
        /** A sensor that has been quiet this long isn't sending. */
        private const val LIVE_MS = 4000L
        /** Smoothed speed that fills a sensor's activity bar. */
        private const val LEVEL_FULL = 0.45f
        private const val FIRST_BACKOFF_MS = 2_000L
        private const val MAX_BACKOFF_MS = 15_000L
    }
}
