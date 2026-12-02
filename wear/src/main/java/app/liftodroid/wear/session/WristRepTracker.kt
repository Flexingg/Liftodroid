package app.liftodroid.wear.session

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.HandlerThread
import android.os.PowerManager
import app.liftodroid.data.local.CacheDao
import app.liftodroid.data.local.CacheEntity
import app.liftodroid.sensor.engine.AngleFilter
import app.liftodroid.sensor.engine.ChannelId
import app.liftodroid.sensor.engine.ConcentricLobes
import app.liftodroid.sensor.engine.CountingFilter
import app.liftodroid.sensor.engine.ExerciseMotionModel
import app.liftodroid.sensor.engine.ExerciseProfile
import app.liftodroid.sensor.engine.LearnStage
import app.liftodroid.sensor.engine.Lobe
import app.liftodroid.sensor.engine.MotionAxis
import app.liftodroid.sensor.engine.RepLearner
import app.liftodroid.sensor.engine.RepMath
import app.liftodroid.sensor.engine.RepSpan
import app.liftodroid.sensor.engine.RepTuning
import app.liftodroid.sensor.engine.SwingTracker
import app.liftodroid.sensor.engine.VelocityEstimator
import app.liftodroid.sensor.model.SensorSourceType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlin.math.PI
import kotlin.math.max

/** Where a set is in start/stop mode: armed (counting starts at [RepUi.countsFromMs]), counting, or stopped. */
enum class RepPhase { ARMING, COUNTING, STOPPED }

/** What the set card shows while a set is being tracked. Speeds are mean concentric speed per rep, m/s. */
data class RepUi(
    val tracking: Boolean = false,
    val phase: RepPhase = RepPhase.COUNTING,
    /** Wall-clock time counting starts (after the start delay). */
    val countsFromMs: Long = 0L,
    /** Started and stopped by the double pinch (start/stop mode), rather than automatically. */
    val manual: Boolean = false,
    val setId: String? = null,
    val count: Int = 0,
    val speeds: List<Float> = emptyList(),
    /** How much slower the last rep was than the fastest, percent. */
    val lossPct: Int? = null,
    val stage: LearnStage? = null,
) {
    val best: Float? get() = speeds.maxOrNull()?.takeIf { it > 0f }
}

/** The measured edges of a set: first rep's start to last rep's end (wall clock). */
data class SetSpan(val startMs: Long, val endMs: Long)

/**
 * Counts reps and measures bar speed from the watch's own sensors, with the phone app's engine (now in :core):
 * the accelerometer rotated into the world frame gives vertical acceleration → a band-limited speed signal
 * ([CountingFilter]) and its concentric pushes ([ConcentricLobes]); the rotation vector gives forearm pitch and roll
 * ([AngleFilter]). Each signal is reduced to turning points ([SwingTracker]) and counted by [RepMath]; the signal
 * that counts best on each lift is learned from the reps you log ([RepLearner]). A wrist-worn estimate: compare reps
 * against each other (velocity loss) rather than trusting the absolute m/s.
 *
 * Sensors run only while a set is on the card, never during rest.
 */
class WristRepTracker(context: Context, private val cache: CacheDao, private val scope: CoroutineScope) : SensorEventListener {
    private val sm = context.getSystemService(SensorManager::class.java)
    private val accel = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val rotation = sm.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR) ?: sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
    private val power = context.getSystemService(PowerManager::class.java)
    private var wake: PowerManager.WakeLock? = null
    private var thread: HandlerThread? = null

    private val _ui = MutableStateFlow(RepUi())
    val ui: StateFlow<RepUi> = _ui
    /** Fires once per newly counted rep (for a haptic tick). */
    var onRep: ((Int) -> Unit)? = null
    /** Fires when counting actually starts after the start delay (for a "go" buzz). */
    var onCountingStarted: (() -> Unit)? = null

    /** Samples before this are only used to settle the filters (the start delay). */
    @Volatile private var countFromMs = 0L
    /** Samples after this are thrown away (the stop trim). */
    @Volatile private var cutoffMs = Long.MAX_VALUE
    @Volatile private var counting0 = true

    val available: Boolean get() = accel != null && rotation != null

    // ---- per-set state (touched only on the sensor thread, or after it's stopped)
    private val src = SensorSourceType.BLUETOOTH_LE // "the wrist" to the engine
    private var exercise: String? = null
    private var profile: ExerciseProfile = ExerciseProfile.forExercise("")
    private var model: ExerciseMotionModel? = null
    private var channel: ChannelId? = null
    private val counting = CountingFilter()
    private val pitch = AngleFilter()
    private val roll = AngleFilter()
    private var lobesFinder = ConcentricLobes()
    private var trackers = HashMap<ChannelId, SwingTracker>()
    private val lobes = ArrayList<Lobe>()
    private val rot = FloatArray(9)
    private val orient = FloatArray(3)
    private var hasRot = false
    private var lastT = 0L
    private var lastRecount = 0L
    private var reps: List<RepSpan> = emptyList()
    /** The live speed trace at ~10 Hz, for the phone's Live screen (companion mode). Newest last. */
    private val trace = java.util.concurrent.ConcurrentLinkedDeque<app.liftodroid.wearsync.TracePt>()
    private var lastTraceT = 0L

    /** Trace points after [t] (at most the last 30 s). */
    fun traceSince(t: Long): List<app.liftodroid.wearsync.TracePt> = trace.filter { it.t > t }

    /** The set's reps with their speeds, for the phone. */
    fun repMarks(): List<app.liftodroid.wearsync.RepMark> {
        val u = _ui.value
        return reps.mapIndexed { i, r -> app.liftodroid.wearsync.RepMark(r.startMs, r.endMs, u.speeds.getOrNull(i) ?: 0f) }
    }

    /**
     * Start tracking the set [setId] of [exercise]. Idempotent for the same set. [startDelayMs] = counting starts
     * that long from now (the sensors run meanwhile, so the filters are settled); [manual] = started by the pinch.
     */
    fun begin(exercise: String, setId: String, batterySaver: Boolean, startDelayMs: Long = 0L, manual: Boolean = false) {
        if (!available) return
        if (_ui.value.tracking && _ui.value.setId == setId) return
        end()
        reset(exercise, setId, countFrom = if (startDelayMs > 0) System.currentTimeMillis() + startDelayMs else 0L, manual = manual)
        val t = HandlerThread("wrist-reps").also { it.start() }
        thread = t
        val handler = Handler(t.looper)
        val period = if (batterySaver) 40_000 else 20_000 // 25 Hz or 50 Hz
        val latency = if (batterySaver) 1_000_000 else 0 // batched in saver mode: fewer wakeups, count lags ~1 s
        sm.registerListener(this, accel, period, latency, handler)
        sm.registerListener(this, rotation, period, latency, handler)
        // The wrist goes down mid-set and the screen with it: keep counting, but never longer than a set could last.
        wake = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "liftodroid:reps").apply { acquire(4 * 60_000L) }
    }

    /** Fresh per-set state (also the entry point for tests, which feed samples directly). */
    internal fun reset(exercise: String, setId: String, countFrom: Long = 0L, manual: Boolean = false) {
        countFromMs = countFrom
        cutoffMs = Long.MAX_VALUE
        counting0 = countFrom == 0L
        this.exercise = exercise
        profile = ExerciseProfile.forExercise(exercise)
        model = loadModel(exercise)
        channel = model?.activeChannel?.takeIf { it.source == src } ?: profile.defaultChannel(setOf(src))
        counting.reset(); pitch.reset(); roll.reset(); lobesFinder = ConcentricLobes()
        trackers = HashMap(MotionAxis.entries.associate { ChannelId(src, it) to SwingTracker(it) })
        lobes.clear(); reps = emptyList(); hasRot = false; lastT = 0L
        trace.clear(); lastTraceT = 0L
        _ui.value = RepUi(
            tracking = true, setId = setId, stage = model?.stage ?: LearnStage.NEW, manual = manual,
            phase = if (countFrom > 0L) RepPhase.ARMING else RepPhase.COUNTING, countsFromMs = countFrom,
        )
    }

    /**
     * Stop counting (start/stop mode). Everything from the last [trimMs] is dropped (re-racking the bar, the pinch
     * itself) before the set is counted for good. The count and speeds stay on the card until the set is logged.
     */
    fun stop(trimMs: Long, at: Long = System.currentTimeMillis()) {
        if (!_ui.value.tracking) return
        cutoffMs = at - trimMs
        sm.unregisterListener(this)
        thread?.quitSafely()
        thread = null
        wake?.let { if (it.isHeld) it.release() }
        wake = null
        recount()
        _ui.value = _ui.value.copy(tracking = false, phase = RepPhase.STOPPED)
    }

    /** Stop the sensors. What was counted stays readable until the next [begin]. */
    fun end() {
        if (!_ui.value.tracking) return
        sm.unregisterListener(this)
        thread?.quitSafely()
        thread = null
        wake?.let { if (it.isHeld) it.release() }
        wake = null
        _ui.value = _ui.value.copy(tracking = false)
    }

    /** The counted reps, if any, and the set's measured edges. */
    fun result(setId: String): Pair<Int, SetSpan?>? {
        val u = _ui.value
        if (u.setId != setId || u.count <= 0) return null
        val span = reps.takeIf { it.isNotEmpty() }?.let { SetSpan(it.first().startMs - 600, it.last().endMs + 300) }
        return u.count to span
    }

    /** Teach the counter what the set really was (call after [end], with the reps that were logged). */
    fun learn(setId: String, confirmed: Int) {
        val ex = exercise ?: return
        if (_ui.value.setId != setId || confirmed <= 0) return
        val recording = trackers.mapValues { (_, tr) -> listOf(tr.points(cutoffMs)) }
        val before = model ?: ExerciseMotionModel(name = ex)
        val result = RepLearner.learn(
            model = before, recording = recording, used = channel, detected = _ui.value.count, confirmed = confirmed,
            strictness = 1f, defaultDir = profile::firstDirFor, nowMs = System.currentTimeMillis(),
        )
        model = result.model
        scope.launch { cache.put(CacheEntity(key(ex), json.encodeToString(ExerciseMotionModel.serializer(), result.model), System.currentTimeMillis())) }
        onLearned?.invoke(result.model)
    }

    /** Companion mode: called with what was just learned, to share it with the phone. */
    @Volatile var onLearned: ((ExerciseMotionModel) -> Unit)? = null

    /** Companion mode: the phone learned something about a lift; keep its better-trained wrist settings. */
    fun applyShared(theirs: ExerciseMotionModel) {
        val merged = app.liftodroid.wearsync.MotionModelSync.merge(loadModel(theirs.name), theirs) ?: return
        scope.launch { cache.put(CacheEntity(key(theirs.name), json.encodeToString(ExerciseMotionModel.serializer(), merged), System.currentTimeMillis())) }
        if (exercise?.let { ExerciseMotionModel.key(it) } == ExerciseMotionModel.key(theirs.name)) model = merged
    }

    override fun onSensorChanged(e: SensorEvent) {
        when (e.sensor.type) {
            Sensor.TYPE_GAME_ROTATION_VECTOR, Sensor.TYPE_ROTATION_VECTOR -> {
                SensorManager.getRotationMatrixFromVector(rot, e.values)
                hasRot = true
            }
            Sensor.TYPE_ACCELEROMETER -> if (hasRot) sample(e)
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private fun sample(e: SensorEvent) {
        // Wall-clock time of the sample (events carry boot-time nanos; batched ones arrive late).
        val t = System.currentTimeMillis() - (android.os.SystemClock.elapsedRealtimeNanos() - e.timestamp) / 1_000_000
        val dt = if (lastT == 0L) 20L else (t - lastT).coerceIn(1L, 250L)
        lastT = t
        val (ax, ay, az) = Triple(e.values[0], e.values[1], e.values[2])
        // World-frame vertical (the rotation matrix's third row), in g. The constant 1 g is removed by the filter.
        val vertG = (rot[6] * ax + rot[7] * ay + rot[8] * az) / SensorManager.GRAVITY_EARTH
        SensorManager.getOrientation(rot, orient)
        val pitchDeg = (orient[1] * 180.0 / PI).toFloat()
        val rollDeg = (orient[2] * 180.0 / PI).toFloat()
        feed(t, dt, vertG, pitchDeg, rollDeg)
    }

    /** One world-frame sample: vertical acceleration in g (1 g offset is fine), forearm pitch and roll in degrees. */
    internal fun feed(t: Long, dt: Long, vertG: Float, pitchDeg: Float, rollDeg: Float) {
        if (t > cutoffMs) return
        counting.feed(vertG, dt)
        val p = pitch.feed(pitchDeg, dt)
        val r = roll.feed(rollDeg, dt)
        if (t < countFromMs) return // the start delay: settle the filters, count nothing
        if (!counting0) {
            // Counting starts now, from rest: whatever built up while you got ready mustn't look like movement.
            counting0 = true
            counting.settle()
            _ui.value = _ui.value.copy(phase = RepPhase.COUNTING)
            onCountingStarted?.invoke()
        }
        val v = counting.speed
        trackers[ChannelId(src, MotionAxis.VERTICAL)]?.feed(t, v)
        trackers[ChannelId(src, MotionAxis.PITCH)]?.feed(t, p)
        trackers[ChannelId(src, MotionAxis.ROLL)]?.feed(t, r)
        lobesFinder.feed(t, v)?.let(lobes::add)
        if (t - lastTraceT >= 100) {
            lastTraceT = t
            trace.addLast(app.liftodroid.wearsync.TracePt(t, v))
            while (trace.size > 300) trace.pollFirst()
        }
        if (t - lastRecount >= 250) { lastRecount = t; recount() }
    }

    private fun tuningFor(id: ChannelId): RepTuning {
        val cm = model?.channels?.get(id.key)
        return RepTuning(
            firstDir = cm?.firstDir?.takeIf { it != 0 } ?: profile.firstDirFor(id),
            frac = cm?.frac ?: RepTuning.DEFAULT_FRAC,
            learnedAmp = cm?.amp?.takeIf { it > 0f },
            minActiveMs = profile.minActiveMs,
        )
    }

    private fun recount() {
        val counts = trackers.mapValues { (id, tr) -> RepMath.detect(listOf(tr.points(cutoffMs)), id.axis, tuningFor(id)) }
        val current = channel ?: return
        // Nothing learned for this lift yet: go with whichever signal is plainly doing the lift.
        if (model?.activeChannel == null) channel = RepMath.pickUnlearned(counts, current)
        val fresh = counts[channel] ?: emptyList()
        val before = _ui.value.count
        reps = fresh
        // Each rep's speed: the strongest concentric push that starts inside it.
        val taken = HashSet<Lobe>()
        val speeds = fresh.map { rep ->
            lobes.filter { it !in taken && it.endMs <= cutoffMs && it.startMs in rep.startMs..rep.endMs }.maxByOrNull { it.peak }?.also { taken += it }?.mean ?: 0f
        }
        var best = 0f
        speeds.forEach { best = max(best, it) }
        val loss = speeds.lastOrNull()?.takeIf { it > 0f && best > 0f }?.let { VelocityEstimator.lossPercent(best, it).toInt() }
        _ui.value = _ui.value.copy(count = fresh.size, speeds = speeds, lossPct = loss)
        if (fresh.size > before) onRep?.invoke(fresh.size)
    }

    private fun loadModel(exercise: String): ExerciseMotionModel? = kotlinx.coroutines.runBlocking {
        cache.get(key(exercise))?.json?.let { runCatching { json.decodeFromString(ExerciseMotionModel.serializer(), it) }.getOrNull() }
    }

    private companion object {
        val json = Json { ignoreUnknownKeys = true }
        fun key(exercise: String) = "wear_motion_" + ExerciseMotionModel.key(exercise)
    }
}
