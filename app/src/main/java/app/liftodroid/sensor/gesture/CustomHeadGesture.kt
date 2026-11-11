package app.liftodroid.sensor.gesture

import app.liftodroid.sensor.engine.DynamicTimeWarping
import app.liftodroid.sensor.model.HeadMotionSample
import app.liftodroid.session.HeadphoneAction
import kotlinx.serialization.Serializable
import java.util.UUID
import kotlin.math.abs

/**
 * 6-channel gesture signature containing resampled, normalized curves and dynamic spans.
 */
data class GestureTemplateData(
    val pitchSeries: List<Float>,
    val yawSeries: List<Float>,
    val rollSeries: List<Float>,
    val accelXSeries: List<Float>,
    val accelYSeries: List<Float>,
    val accelZSeries: List<Float>,
    val pitchSpan: Float,
    val yawSpan: Float,
    val rollSpan: Float,
    val accelXSpan: Float,
    val accelYSpan: Float,
    val accelZSpan: Float,
    val durationMs: Long,
)

/** One more recording of the same gesture: the detector accepts a movement that matches any of them. */
@Serializable
data class GestureExample(
    val pitchSeries: List<Float> = emptyList(),
    val yawSeries: List<Float> = emptyList(),
    val rollSeries: List<Float> = emptyList(),
    val accelXSeries: List<Float> = emptyList(),
    val accelYSeries: List<Float> = emptyList(),
    val accelZSeries: List<Float> = emptyList(),
    val pitchSpan: Float = 0f,
    val yawSpan: Float = 0f,
    val rollSpan: Float = 0f,
    val accelXSpan: Float = 0f,
    val accelYSpan: Float = 0f,
    val accelZSpan: Float = 0f,
    val durationMs: Long = 1000L,
) {
    fun toTemplate() = GestureTemplateData(
        pitchSeries, yawSeries, rollSeries, accelXSeries, accelYSeries, accelZSeries,
        pitchSpan, yawSpan, rollSpan, accelXSpan, accelYSpan, accelZSpan, durationMs,
    )
}

fun GestureTemplateData.toExample() = GestureExample(
    pitchSeries, yawSeries, rollSeries, accelXSeries, accelYSeries, accelZSeries,
    pitchSpan, yawSpan, rollSpan, accelXSpan, accelYSpan, accelZSpan, durationMs,
)

/** A recognised custom gesture: which one, how close the movement was (0 = identical), and the movement itself. */
class GestureMatch(val gesture: CustomHeadGesture, val distance: Float, val candidate: GestureTemplateData)

/**
 * A user-defined gesture template recorded from motion sensors (AirPods head motion or Garmin wrist motion).
 */
@Serializable
data class CustomHeadGesture(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val actionKey: String = HeadphoneAction.LOG_SET.key,
    val pitchSeries: List<Float> = emptyList(),
    val yawSeries: List<Float> = emptyList(),
    val rollSeries: List<Float> = emptyList(),
    val accelXSeries: List<Float> = emptyList(),
    val accelYSeries: List<Float> = emptyList(),
    val accelZSeries: List<Float> = emptyList(),
    val pitchSpan: Float = 0f,
    val yawSpan: Float = 0f,
    val rollSpan: Float = 0f,
    val accelXSpan: Float = 0f,
    val accelYSpan: Float = 0f,
    val accelZSpan: Float = 0f,
    val durationMs: Long = 1000L,
    val threshold: Float = 0.50f,
    val isEnabled: Boolean = true,
    /** Extra recordings of the same gesture, so it is recognised however you happen to do it that day. */
    val examples: List<GestureExample> = emptyList(),
    /** How many times it has been recognised in a workout. */
    val matches: Int = 0,
    /**
     * [app.liftodroid.sensor.model.SensorSourceType.id] of the sensor it was recorded with; it is only looked for on
     * that sensor. Null for gestures recorded before this was kept: those are looked for on the head and the wrist.
     */
    val source: String? = null,
) {
    val action: HeadphoneAction get() = HeadphoneAction.fromKey(actionKey)

    val sensor: app.liftodroid.sensor.model.SensorSourceType?
        get() = app.liftodroid.sensor.model.SensorSourceType.entries.firstOrNull { it.id == source }

    /** Is this gesture looked for on [s]? */
    fun recognisedOn(s: app.liftodroid.sensor.model.SensorSourceType): Boolean =
        if (source == null) s != app.liftodroid.sensor.model.SensorSourceType.PHONE_IMU else source == s.id

    /** The first recording. It is the one that follows you as the gesture is used ([reinforced]). */
    val primary: GestureTemplateData
        get() = GestureTemplateData(
            pitchSeries, yawSeries, rollSeries, accelXSeries, accelYSeries, accelZSeries,
            pitchSpan, yawSpan, rollSpan, accelXSpan, accelYSpan, accelZSpan, durationMs,
        )

    /** Every recording a movement may match. */
    val templates: List<GestureTemplateData> get() = listOf(primary) + examples.map { it.toTemplate() }

    /**
     * Adds another recording of this gesture, and sets the threshold from how much your own recordings differ from
     * each other: loose enough to take all of them, no looser.
     */
    fun withExample(samples: List<HeadMotionSample>): CustomHeadGesture {
        val added = extractTemplate(samples)
        val all = (examples + added.toExample()).takeLast(MAX_EXAMPLES)
        val next = copy(examples = all)
        val spread = next.spread() ?: return next
        return next.copy(threshold = (spread * 1.5f + 0.12f).coerceIn(MIN_THRESHOLD, MAX_THRESHOLD))
    }

    /** The largest distance between any two of this gesture's recordings; null with only one. */
    fun spread(): Float? {
        val t = templates
        if (t.size < 2) return null
        var worst = 0f
        for (i in t.indices) for (j in i + 1 until t.size) {
            val d = CustomGestureDetector.distance(t[j], t[i])?.first ?: continue
            if (d > worst) worst = d
        }
        return worst
    }

    /**
     * The gesture after being recognised once more. A confident match pulls the first recording a little towards
     * how you just did it, so the template follows your habit as it settles; a marginal one is only counted, so a
     * near miss can never drag the template towards something else.
     */
    fun reinforced(match: GestureMatch): CustomHeadGesture {
        val counted = copy(matches = matches + 1)
        if (match.distance > CONFIDENT_SHARE * threshold) return counted
        val c = match.candidate
        fun blend(mine: List<Float>, theirs: List<Float>, span: Float, minSpan: Float): List<Float> {
            if (mine.size != theirs.size || span < minSpan || theirs.all { it == 0f }) return mine
            val mixed = FloatArray(mine.size) { mine[it] * (1f - FOLLOW) + theirs[it] * FOLLOW }
            return DynamicTimeWarping.zNormalize(mixed).toList()
        }
        fun mix(mine: Float, theirs: Float) = mine * (1f - FOLLOW) + theirs * FOLLOW
        return counted.copy(
            pitchSeries = blend(pitchSeries, c.pitchSeries, pitchSpan, ANGLE_ACTIVE),
            yawSeries = blend(yawSeries, c.yawSeries, yawSpan, ANGLE_ACTIVE),
            rollSeries = blend(rollSeries, c.rollSeries, rollSpan, ANGLE_ACTIVE),
            accelXSeries = blend(accelXSeries, c.accelXSeries, accelXSpan, ACCEL_ACTIVE),
            accelYSeries = blend(accelYSeries, c.accelYSeries, accelYSpan, ACCEL_ACTIVE),
            accelZSeries = blend(accelZSeries, c.accelZSeries, accelZSpan, ACCEL_ACTIVE),
            pitchSpan = if (pitchSpan >= ANGLE_ACTIVE) mix(pitchSpan, c.pitchSpan) else pitchSpan,
            yawSpan = if (yawSpan >= ANGLE_ACTIVE) mix(yawSpan, c.yawSpan) else yawSpan,
            rollSpan = if (rollSpan >= ANGLE_ACTIVE) mix(rollSpan, c.rollSpan) else rollSpan,
            accelXSpan = if (accelXSpan >= ACCEL_ACTIVE) mix(accelXSpan, c.accelXSpan) else accelXSpan,
            accelYSpan = if (accelYSpan >= ACCEL_ACTIVE) mix(accelYSpan, c.accelYSpan) else accelYSpan,
            accelZSpan = if (accelZSpan >= ACCEL_ACTIVE) mix(accelZSpan, c.accelZSpan) else accelZSpan,
            durationMs = mix(durationMs.toFloat(), c.durationMs.toFloat()).toLong(),
        )
    }

    companion object {
        const val TEMPLATE_LENGTH = 32
        const val MAX_EXAMPLES = 4
        const val MIN_THRESHOLD = 0.40f
        const val MAX_THRESHOLD = 0.85f
        /** A channel takes part in matching when the recording moved at least this much on it. */
        const val ANGLE_ACTIVE = 6f
        const val ACCEL_ACTIVE = 0.15f
        /** A match closer than this share of the threshold is confident enough to learn from. */
        private const val CONFIDENT_SHARE = 0.7f
        /** How far one confident match moves the template towards it. */
        private const val FOLLOW = 0.15f

        /** A new gesture from its first recording, made with [samples] from one sensor. */
        fun record(name: String, actionKey: String, samples: List<HeadMotionSample>): CustomHeadGesture {
            val t = extractTemplate(samples)
            return CustomHeadGesture(
                name = name, actionKey = actionKey, source = samples.firstOrNull()?.source?.id,
                pitchSeries = t.pitchSeries, yawSeries = t.yawSeries, rollSeries = t.rollSeries,
                accelXSeries = t.accelXSeries, accelYSeries = t.accelYSeries, accelZSeries = t.accelZSeries,
                pitchSpan = t.pitchSpan, yawSpan = t.yawSpan, rollSpan = t.rollSpan,
                accelXSpan = t.accelXSpan, accelYSpan = t.accelYSpan, accelZSpan = t.accelZSpan,
                durationMs = t.durationMs,
            )
        }

        /**
         * Normalizes a recorded list of raw motion samples into a 6-channel gesture signature.
         * Automatically trims leading and trailing stillness so the template captures the actual
         * gesture stroke without being diluted by stationary periods.
         */
        fun extractTemplate(
            samples: List<HeadMotionSample>,
            trimStillness: Boolean = true,
        ): GestureTemplateData {
            if (samples.isEmpty()) {
                val flat = List(TEMPLATE_LENGTH) { 0f }
                return GestureTemplateData(
                    pitchSeries = flat, yawSeries = flat, rollSeries = flat,
                    accelXSeries = flat, accelYSeries = flat, accelZSeries = flat,
                    pitchSpan = 0f, yawSpan = 0f, rollSpan = 0f,
                    accelXSpan = 0f, accelYSpan = 0f, accelZSpan = 0f,
                    durationMs = 0L
                )
            }

            var strokeSamples = samples
            if (trimStillness && samples.size >= 8) {
                val p0 = samples.first().pitchDeg
                val y0 = samples.first().yawDeg
                val r0 = samples.first().rollDeg
                val ax0 = samples.first().accelX
                val ay0 = samples.first().accelY
                val az0 = samples.first().accelZ

                fun energy(s: HeadMotionSample): Float {
                    val angleDev = (abs(s.pitchDeg - p0) + abs(s.yawDeg - y0) + abs(s.rollDeg - r0)) / 10f
                    val accelDev = (abs(s.accelX - ax0) + abs(s.accelY - ay0) + abs(s.accelZ - az0)) / 0.20f
                    return angleDev + accelDev
                }

                val maxEnergy = samples.maxOf { energy(it) }
                if (maxEnergy >= 1.0f) {
                    val threshold = maxOf(0.40f, maxEnergy * 0.18f)
                    val startIdx = samples.indexOfFirst { energy(it) >= threshold }.coerceAtLeast(0)
                    val endIdx = samples.indexOfLast { energy(it) >= threshold }.coerceAtLeast(startIdx)

                    val startTime = samples[startIdx].timestampMs - 120L
                    val endTime = samples[endIdx].timestampMs + 120L
                    val trimmed = samples.filter { it.timestampMs in startTime..endTime }
                    if (trimmed.size >= 6) {
                        strokeSamples = trimmed
                    }
                }
            }

            val duration = (strokeSamples.last().timestampMs - strokeSamples.first().timestampMs).coerceAtLeast(300L)

            val basePitch = strokeSamples.first().pitchDeg
            val baseYaw = strokeSamples.first().yawDeg
            val baseRoll = strokeSamples.first().rollDeg
            val baseAx = strokeSamples.first().accelX
            val baseAy = strokeSamples.first().accelY
            val baseAz = strokeSamples.first().accelZ

            val rawPitch = FloatArray(strokeSamples.size) { strokeSamples[it].pitchDeg - basePitch }
            val rawYaw = FloatArray(strokeSamples.size) { strokeSamples[it].yawDeg - baseYaw }
            val rawRoll = FloatArray(strokeSamples.size) { strokeSamples[it].rollDeg - baseRoll }
            val rawAx = FloatArray(strokeSamples.size) { strokeSamples[it].accelX - baseAx }
            val rawAy = FloatArray(strokeSamples.size) { strokeSamples[it].accelY - baseAy }
            val rawAz = FloatArray(strokeSamples.size) { strokeSamples[it].accelZ - baseAz }

            val pSpan = (rawPitch.maxOrNull() ?: 0f) - (rawPitch.minOrNull() ?: 0f)
            val ySpan = (rawYaw.maxOrNull() ?: 0f) - (rawYaw.minOrNull() ?: 0f)
            val rSpan = (rawRoll.maxOrNull() ?: 0f) - (rawRoll.minOrNull() ?: 0f)
            val axSpan = (rawAx.maxOrNull() ?: 0f) - (rawAx.minOrNull() ?: 0f)
            val aySpan = (rawAy.maxOrNull() ?: 0f) - (rawAy.minOrNull() ?: 0f)
            val azSpan = (rawAz.maxOrNull() ?: 0f) - (rawAz.minOrNull() ?: 0f)

            fun resampleAndNormalize(raw: FloatArray, span: Float, minSpan: Float): List<Float> {
                val resampled = DynamicTimeWarping.resample(raw, TEMPLATE_LENGTH)
                return if (span >= minSpan) {
                    DynamicTimeWarping.zNormalize(resampled).toList()
                } else {
                    List(TEMPLATE_LENGTH) { 0f }
                }
            }

            val normPitch = resampleAndNormalize(rawPitch, pSpan, 4f)
            val normYaw = resampleAndNormalize(rawYaw, ySpan, 4f)
            val normRoll = resampleAndNormalize(rawRoll, rSpan, 4f)
            val normAx = resampleAndNormalize(rawAx, axSpan, 0.08f)
            val normAy = resampleAndNormalize(rawAy, aySpan, 0.08f)
            val normAz = resampleAndNormalize(rawAz, azSpan, 0.08f)

            return GestureTemplateData(
                pitchSeries = normPitch,
                yawSeries = normYaw,
                rollSeries = normRoll,
                accelXSeries = normAx,
                accelYSeries = normAy,
                accelZSeries = normAz,
                pitchSpan = pSpan,
                yawSpan = ySpan,
                rollSpan = rSpan,
                accelXSpan = axSpan,
                accelYSpan = aySpan,
                accelZSpan = azSpan,
                durationMs = duration
            )
        }
    }
}

/**
 * Real-time detector that compares sliding motion windows against user-defined gesture recordings. A movement
 * is recognised when it matches any one of a gesture's recordings.
 */
class CustomGestureDetector(
    var gestures: List<CustomHeadGesture> = emptyList(),
    var cooldownMs: Long = 1200L,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val buffer = ArrayDeque<HeadMotionSample>()
    private var lastFireMs = Long.MIN_VALUE / 2
    private var lastEvaluatedMs = 0L
    /** Set when a gesture fires: stays set while the body rests, cleared by the next movement. */
    private var waitingForQuiet = false

    /** The most recent recognition: how close it was and what the movement looked like, for learning from. */
    var lastMatch: GestureMatch? = null
        private set

    fun reset() {
        buffer.clear()
        lastFireMs = Long.MIN_VALUE / 2
        lastEvaluatedMs = 0L
        waitingForQuiet = false
    }

    /**
     * Ingests a new sample. Returns the matched gesture if recognized, null otherwise.
     */
    fun process(sample: HeadMotionSample): CustomHeadGesture? {
        val t = sample.timestampMs
        buffer.addLast(sample)

        // Keep 2.5 seconds of motion history
        while (buffer.isNotEmpty() && buffer.first().timestampMs < t - 2500L) {
            buffer.removeFirst()
        }

        if (t - lastFireMs < cooldownMs) return null
        val activeGestures = gestures.filter { it.isEnabled }
        if (activeGestures.isEmpty()) return null

        // Evaluate every 100ms to conserve CPU
        if (t - lastEvaluatedMs < 100L) return null
        lastEvaluatedMs = t

        // A gesture is judged when it is over, not halfway through: the last moment must be quiet. Otherwise the
        // first half of a big movement can pass for a small one, and the tail of one gesture for the start of another.
        val tail = buffer.filter { it.timestampMs >= t - SETTLED_MS }
        if (tail.size < 3 || motion(tail) > SETTLED_MOTION) {
            waitingForQuiet = false
            return null
        }
        // After firing, the body has to have moved again before anything else can fire.
        if (waitingForQuiet) return null

        if (buffer.size < 8) return null

        for (g in activeGestures) for (templ in g.templates) {
            // Test candidate window sizes matching the recording's duration
            val baseDur = if (templ.durationMs in 300L..2200L) templ.durationMs else 1000L
            for (winMs in longArrayOf((baseDur * 0.80f).toLong(), baseDur, (baseDur * 1.25f).toLong())) {
                val window = buffer.filter { it.timestampMs >= t - winMs }
                if (window.size < 6) continue
                if (!plausible(window, templ)) continue

                // The movement is over (see above), so trim the candidate to its stroke exactly as the recording
                // was trimmed: the two then line up start to end instead of being offset by however much rest the
                // window happened to catch.
                val cand = CustomHeadGesture.extractTemplate(window, trimStillness = true)
                if (!endsAlike(cand, templ)) continue
                val d = distance(cand, templ)

                // A recording with no channel that moved enough to judge by (very old templates): shapes only.
                if (d == null) {
                    val legacy = legacyDistance(cand, templ) ?: continue
                    if (legacy < g.threshold) return fire(g, legacy, cand, t)
                    continue
                }

                // The average over the channels that moved must be close, and none of them may be badly off.
                val (avg, worst) = d
                if (avg < g.threshold && worst < g.threshold * 1.45f) return fire(g, avg, cand, t)
            }
        }

        return null
    }

    private fun fire(g: CustomHeadGesture, distance: Float, cand: GestureTemplateData, t: Long): CustomHeadGesture {
        lastFireMs = t
        buffer.clear()
        waitingForQuiet = true
        lastMatch = GestureMatch(g, distance, cand)
        return g
    }

    /**
     * Cheap checks before any shape matching: is this window the right kind of movement at all? It must move, move
     * about as much as the recording did on the channels the recording used, and stay quiet on the ones it didn't.
     * That last part is what keeps a rep from setting off a gesture: a squat is a big swing in vertical acceleration
     * and pitch, which a recorded look-to-the-side never had.
     */
    private fun plausible(window: List<HeadMotionSample>, g: GestureTemplateData): Boolean {
        fun span(f: (HeadMotionSample) -> Float) = window.maxOf(f) - window.minOf(f)
        val ax = span { it.accelX }
        val ay = span { it.accelY }
        val az = span { it.accelZ }
        val pitch = span { it.pitchDeg }
        val roll = span { it.rollDeg }
        val yaw = span { it.yawDeg }
        if (motion(window) < 0.20f) return false // practically still

        fun fits(cand: Float, templ: Float, strong: Float, active: Float, quietLimit: Float): Boolean = when {
            // A channel the recording leaned on: at least a third of it, at most three times it.
            templ > strong -> cand >= templ * 0.35f && cand <= templ * 3f
            // A channel the recording barely touched: it must not be the star of this window.
            templ < active -> cand <= quietLimit
            else -> true
        }
        return fits(ax, g.accelXSpan, 0.30f, CustomHeadGesture.ACCEL_ACTIVE, QUIET_ACCEL) &&
            fits(ay, g.accelYSpan, 0.30f, CustomHeadGesture.ACCEL_ACTIVE, QUIET_ACCEL) &&
            fits(az, g.accelZSpan, 0.30f, CustomHeadGesture.ACCEL_ACTIVE, QUIET_ACCEL) &&
            fits(pitch, g.pitchSpan, 12f, CustomHeadGesture.ANGLE_ACTIVE, QUIET_ANGLE) &&
            fits(roll, g.rollSpan, 12f, CustomHeadGesture.ANGLE_ACTIVE, QUIET_ANGLE) &&
            fits(yaw, g.yawSpan, 12f, CustomHeadGesture.ANGLE_ACTIVE, QUIET_ANGLE)
    }

    /**
     * Does the movement end where the recording ended, relative to where each began? A look to the side and back
     * ends where it started; the first half of it, caught at the moment the head pauses at the far end, does not,
     * however well its shape can be stretched to fit. Compared on the normalised curves, so size doesn't matter.
     */
    private fun endsAlike(cand: GestureTemplateData, g: GestureTemplateData): Boolean {
        fun ok(c: List<Float>, t: List<Float>, span: Float, active: Float): Boolean {
            if (span < active || t.size < 2 || c.size < 2) return true
            return kotlin.math.abs((c.last() - c.first()) - (t.last() - t.first())) <= END_TOLERANCE
        }
        return ok(cand.pitchSeries, g.pitchSeries, g.pitchSpan, CustomHeadGesture.ANGLE_ACTIVE) &&
            ok(cand.yawSeries, g.yawSeries, g.yawSpan, CustomHeadGesture.ANGLE_ACTIVE) &&
            ok(cand.rollSeries, g.rollSeries, g.rollSpan, CustomHeadGesture.ANGLE_ACTIVE) &&
            ok(cand.accelXSeries, g.accelXSeries, g.accelXSpan, CustomHeadGesture.ACCEL_ACTIVE) &&
            ok(cand.accelYSeries, g.accelYSeries, g.accelYSpan, CustomHeadGesture.ACCEL_ACTIVE) &&
            ok(cand.accelZSeries, g.accelZSeries, g.accelZSpan, CustomHeadGesture.ACCEL_ACTIVE)
    }

    private fun legacyDistance(cand: GestureTemplateData, g: GestureTemplateData): Float? {
        fun d(a: List<Float>, b: List<Float>) =
            if (b.any { it != 0f }) DynamicTimeWarping.computeDistance(a.toFloatArray(), b.toFloatArray()) else null
        val ds = listOfNotNull(d(cand.pitchSeries, g.pitchSeries), d(cand.yawSeries, g.yawSeries), d(cand.rollSeries, g.rollSeries))
        return if (ds.isEmpty()) null else ds.average().toFloat()
    }

    /** How much a stretch of samples moves, all channels together (g of acceleration plus degrees / 50). */
    private fun motion(w: List<HeadMotionSample>): Float {
        fun span(f: (HeadMotionSample) -> Float) = w.maxOf(f) - w.minOf(f)
        return span { it.accelX } + span { it.accelY } + span { it.accelZ } +
            (span { it.pitchDeg } + span { it.rollDeg } + span { it.yawDeg }) / 50f
    }

    companion object {
        /** The last stretch of a window that must be quiet for the gesture to count as finished. */
        private const val SETTLED_MS = 140L
        private const val SETTLED_MOTION = 0.14f
        /** How far apart, in standard deviations of the curve, the two end-to-start offsets may be. */
        private const val END_TOLERANCE = 1.0f
        /** How much a channel the recording never used may move before the window is something else entirely. */
        private const val QUIET_ANGLE = 22f
        private const val QUIET_ACCEL = 0.55f

        /**
         * How far a movement is from a recording, over the channels the recording moved on: the average and the
         * worst channel. Null when the recording has no such channel.
         */
        fun distance(cand: GestureTemplateData, templ: GestureTemplateData): Pair<Float, Float>? {
            val dists = ArrayList<Float>(6)
            fun check(c: List<Float>, t: List<Float>, span: Float, minSpan: Float) {
                if (span >= minSpan && t.isNotEmpty() && c.size == t.size) dists += DynamicTimeWarping.computeDistance(c.toFloatArray(), t.toFloatArray())
            }
            check(cand.pitchSeries, templ.pitchSeries, templ.pitchSpan, CustomHeadGesture.ANGLE_ACTIVE)
            check(cand.yawSeries, templ.yawSeries, templ.yawSpan, CustomHeadGesture.ANGLE_ACTIVE)
            check(cand.rollSeries, templ.rollSeries, templ.rollSpan, CustomHeadGesture.ANGLE_ACTIVE)
            check(cand.accelXSeries, templ.accelXSeries, templ.accelXSpan, CustomHeadGesture.ACCEL_ACTIVE)
            check(cand.accelYSeries, templ.accelYSeries, templ.accelYSpan, CustomHeadGesture.ACCEL_ACTIVE)
            check(cand.accelZSeries, templ.accelZSeries, templ.accelZSpan, CustomHeadGesture.ACCEL_ACTIVE)
            if (dists.isEmpty()) return null
            return dists.average().toFloat() to dists.max()
        }
    }
}
