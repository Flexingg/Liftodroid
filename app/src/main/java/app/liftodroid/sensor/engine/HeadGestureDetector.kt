package app.liftodroid.sensor.engine

import app.liftodroid.sensor.model.HeadMotionSample
import kotlin.math.abs

/** A deliberate head gesture. Nod = pitch (yes), shake = yaw (no). */
enum class HeadGesture(val key: String, val label: String) {
    NOD("nod", "Nod"),
    SHAKE("shake", "Shake");

    companion object {
        fun fromKey(k: String?) = entries.firstOrNull { it.key == k }
    }
}

/** One quick movement or two in a row. Two is much harder to do by accident, so it's the default. */
enum class GestureStrength(val key: String, val label: String) {
    SINGLE("single", "Once"),
    DOUBLE("double", "Twice");

    companion object {
        fun fromKey(k: String?) = entries.firstOrNull { it.key == k } ?: DOUBLE
    }
}

/** How big a movement counts. [scale] multiplies every amplitude and speed threshold (lower = lighter touch). */
enum class GestureSensitivity(val key: String, val label: String, val scale: Float) {
    LOW("low", "Firm", 1.4f),
    NORMAL("normal", "Normal", 1.0f),
    HIGH("high", "Light", 0.7f);

    companion object {
        fun fromKey(k: String?) = entries.firstOrNull { it.key == k } ?: NORMAL
    }
}

/**
 * A recognised gesture. [startMs]..[endMs] spans the movement itself (the first stroke to the last), so callers can
 * discard anything that happened inside it, such as a rep "counted" while shaking your head to stop the set.
 * [onAxisDeg]/[offAxisDeg] are the total swing on the gesture's axis and on the other one, for tuning.
 */
data class GestureEvent(
    val gesture: HeadGesture,
    val startMs: Long,
    val endMs: Long,
    val onAxisDeg: Float,
    val offAxisDeg: Float,
)

/**
 * Recognises head nods and shakes from the AirPods' pitch and yaw.
 *
 * A gesture is a run of fast, alternating strokes on one axis ("lobes": the angle sweeping one way past a speed
 * threshold, then the other). That is independent of sign conventions, of slow drift, and of slow movements such as
 * looking down at a phone, because strokes slower than [MAX_STROKE_MS] are ignored. A nod is a down-up (two strokes)
 * and must return to where it started; a shake is left-right-left (three). "Twice" doubles the strokes. The other
 * axis must stay quiet, so a diagonal wobble is neither.
 *
 * Thresholds are in the angle units the driver reports; [sensitivity] scales them all.
 */
class HeadGestureDetector(
    var strength: GestureStrength = GestureStrength.DOUBLE,
    var sensitivity: GestureSensitivity = GestureSensitivity.NORMAL,
    /** After a gesture fires, ignore everything for this long (the tail of the movement, and accidental repeats). */
    var cooldownMs: Long = 1400L,
) {
    private val pitch = AxisStrokes(wrap = false)
    private val yaw = AxisStrokes(wrap = true)
    private var lastFireMs = Long.MIN_VALUE / 2

    fun reset() {
        pitch.reset()
        yaw.reset()
    }

    /** Feed samples in order. Returns the gesture the moment it completes, otherwise null. */
    fun process(sample: HeadMotionSample): GestureEvent? {
        val t = sample.timestampMs
        // Cooling down: forget the movement as it happens, so a repeat can't fire the moment the cooldown ends.
        if (t - lastFireMs < cooldownMs) {
            reset()
            return null
        }
        val s = sensitivity.scale
        val nodTune = Tune(onOmega = 32f * s, offOmega = 10f, minAmp = 6f * s)
        val shakeTune = Tune(onOmega = 40f * s, offOmega = 12f, minAmp = 8f * s)

        // Both axes always see every sample so their strokes line up in time.
        pitch.feed(t, sample.pitchDeg, nodTune)
        yaw.feed(t, sample.yawDeg, shakeTune)

        val nod = evaluate(HeadGesture.NOD, pitch, yaw)
        val shake = evaluate(HeadGesture.SHAKE, yaw, pitch)
        val hit = when {
            nod != null && shake != null -> if (nod.onAxisDeg >= shake.onAxisDeg) nod else shake
            else -> nod ?: shake
        } ?: return null

        lastFireMs = t
        reset() // a fresh start for whatever comes next
        return hit
    }

    private fun evaluate(g: HeadGesture, on: AxisStrokes, off: AxisStrokes): GestureEvent? {
        val double = strength == GestureStrength.DOUBLE
        val need = when (g) {
            HeadGesture.NOD -> if (double) 4 else 2
            HeadGesture.SHAKE -> if (double) 5 else 3
        }
        val window = when (g) {
            HeadGesture.NOD -> if (double) 2200L else 1100L
            HeadGesture.SHAKE -> if (double) 2600L else 1500L
        }
        val strokes = on.strokes
        if (strokes.size < need) return null
        val run = strokes.takeLast(need)

        // Alternating direction, each stroke following the last without a pause.
        for (i in 1 until run.size) {
            if (run[i].sign == run[i - 1].sign) return null
            if (run[i].startMs - run[i - 1].endMs > MAX_GAP_MS) return null
        }
        val first = run.first()
        val last = run.last()
        if (last.endMs - first.startMs > window) return null

        // Deliberate: the weakest stroke is not much smaller than the strongest.
        val biggest = run.maxOf { it.amplitude }
        val smallest = run.minOf { it.amplitude }
        if (smallest < 0.45f * biggest) return null

        // A nod comes back to where it started.
        if (g == HeadGesture.NOD) {
            val net = abs(run.sumOf { (it.sign * it.amplitude).toDouble() }).toFloat()
            if (net > 0.5f * biggest) return null
        }

        val onTotal = run.sumOf { it.amplitude.toDouble() }.toFloat()
        val offTotal = off.strokes
            .filter { it.endMs >= first.startMs - 120 && it.startMs <= last.endMs + 120 }
            .sumOf { it.amplitude.toDouble() }.toFloat()
        if (offTotal > OFF_AXIS_LIMIT * onTotal) return null

        return GestureEvent(g, first.startMs, last.endMs, onTotal, offTotal)
    }

    private class Tune(val onOmega: Float, val offOmega: Float, val minAmp: Float)

    private class Stroke(val sign: Int, val startMs: Long, val endMs: Long, val amplitude: Float)

    /** Splits one angle's motion into fast strokes. */
    private class AxisStrokes(private val wrap: Boolean) {
        val strokes = ArrayList<Stroke>()
        private var hasPrev = false
        private var prevT = 0L
        private var prevAngle = 0f
        private var omega = 0f
        private var curSign = 0
        private var curStart = 0L
        private var curDelta = 0f

        fun reset() {
            strokes.clear()
            hasPrev = false
            omega = 0f
            curSign = 0
        }

        fun feed(t: Long, angle: Float, tune: Tune) {
            if (!hasPrev) {
                hasPrev = true; prevT = t; prevAngle = angle
                return
            }
            val dtMs = t - prevT
            if (dtMs <= 0) return
            if (dtMs > MAX_SAMPLE_GAP_MS) { // the stream stalled: don't join two separate movements
                strokes.clear(); curSign = 0; omega = 0f
                prevT = t; prevAngle = angle
                return
            }
            var d = angle - prevAngle
            if (wrap) {
                while (d > 180f) d -= 360f
                while (d < -180f) d += 360f
            }
            val raw = d / (dtMs / 1000f)
            omega = 0.5f * raw + 0.5f * omega

            val sign = when {
                omega > tune.onOmega -> 1
                omega < -tune.onOmega -> -1
                else -> 0
            }
            if (curSign == 0) {
                if (sign != 0) { curSign = sign; curStart = prevT; curDelta = d }
            } else if (sign == curSign || omega * curSign > tune.offOmega) {
                curDelta += d
            } else {
                close(t, tune)
                if (sign != 0) { curSign = sign; curStart = prevT; curDelta = d }
            }
            prevT = t
            prevAngle = angle
            strokes.removeAll { it.endMs < t - KEEP_MS }
        }

        private fun close(t: Long, tune: Tune) {
            val amp = abs(curDelta)
            if (amp >= tune.minAmp && t - curStart <= MAX_STROKE_MS) strokes += Stroke(curSign, curStart, t, amp)
            curSign = 0
        }
    }

    companion object {
        /** A stroke slower than this is a look, not a gesture. */
        const val MAX_STROKE_MS = 600L
        /** Strokes of one gesture follow each other within this. */
        const val MAX_GAP_MS = 350L
        private const val MAX_SAMPLE_GAP_MS = 400L
        private const val KEEP_MS = 3000L
        /** The other axis may move at most this share of the gesture's own movement. */
        private const val OFF_AXIS_LIMIT = 0.75f
    }
}
