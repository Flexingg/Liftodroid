package app.liftodroid.sensor.engine

import app.liftodroid.sensor.model.HeadMotionSample
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max

/** One point of the live trace. [tMs] is when the sample arrived; [v] is vertical speed, up positive. */
data class VelocityPoint(val tMs: Long, val v: Float)

/** What one counted rep looked like. Speeds in m/s, up positive. */
data class RepMetrics(val peak: Float, val meanConcentric: Float, val durationMs: Long)

/**
 * Vertical speed from head acceleration.
 *
 * Integrating acceleration drifts, so the live trace is kept honest three ways: a small leak pulls it back to zero,
 * a slowly tracked baseline removes any constant offset (sensor bias, leftover gravity), and whenever the head holds
 * still (lockout, standing between reps) the speed is snapped back to zero. That makes it a fair picture of how
 * fast each rep moved, but it is an estimate from a sensor on your head: compare reps against each other (velocity
 * loss) rather than trusting an absolute m/s.
 *
 * Positive is up, matching [RepDetector]: a rep starts with a downward (negative) push.
 */
class VelocityEstimator(
    private val gToMs2: Float = 9.80665f,
    private val leakTauS: Float = 4f,
    private val stillAccelMs2: Float = 0.30f,
    private val stillHoldMs: Long = 180L,
) {
    var velocity: Float = 0f
        private set

    private var lastT = 0L
    private var slow = 0f
    private var bias = 0f
    private var stillSince = -1L
    private var started = false

    fun reset() {
        velocity = 0f
        started = false
        stillSince = -1L
    }

    fun process(s: HeadMotionSample): Float {
        val a = s.verticalAccel * gToMs2
        if (!started) {
            started = true
            lastT = s.timestampMs
            slow = a
            bias = a
            return 0f
        }
        val dt = ((s.timestampMs - lastT).coerceIn(1L, 200L)) / 1000f
        lastT = s.timestampMs

        // Is the head still? Compare with a half-second average, so a constant offset doesn't read as motion.
        slow += (a - slow) * (dt / (0.5f + dt))
        if (abs(a - slow) < stillAccelMs2) {
            if (stillSince < 0) stillSince = s.timestampMs
        } else {
            stillSince = -1L
        }
        val still = stillSince >= 0 && s.timestampMs - stillSince >= stillHoldMs
        if (still) bias += (slow - bias) * 0.2f

        velocity += (a - bias) * dt
        velocity *= exp(-dt / leakTauS)
        if (still) velocity = 0f
        return velocity
    }

    companion object {
        /** How much slower than the fastest rep so far, in percent (0 when this is the fastest). */
        fun lossPercent(best: Float, current: Float): Float = if (best <= 0f) 0f else max(0f, (best - current) / best * 100f)
    }
}

/** One upward push: a stretch of positive speed. [mean] is the mean concentric speed, [peak] the fastest moment. */
data class Lobe(val startMs: Long, val endMs: Long, val peak: Float, val mean: Float)

/**
 * Finds the concentric (upward) phases in the live speed trace. The rep detector decides *that* a rep happened; this
 * measures *how fast* its push was, without depending on where the detector happens to put the rep's edges.
 */
class ConcentricLobes(
    private val on: Float = 0.06f,
    private val off: Float = 0.025f,
    private val minPeak: Float = 0.10f,
    private val minMs: Long = 250L,
) {
    private var inLobe = false
    private var start = 0L
    private var peak = 0f
    private var sum = 0f
    private var n = 0

    fun reset() {
        inLobe = false
    }

    /** Feed the trace in order; returns a lobe when one finishes. */
    fun feed(tMs: Long, v: Float): Lobe? {
        if (!inLobe) {
            if (v > on) { inLobe = true; start = tMs; peak = v; sum = v; n = 1 }
            return null
        }
        if (v > off) {
            if (v > peak) peak = v
            sum += v
            n++
            return null
        }
        inLobe = false
        return if (peak >= minPeak && tMs - start >= minMs) Lobe(start, tMs, peak, sum / n) else null
    }
}
