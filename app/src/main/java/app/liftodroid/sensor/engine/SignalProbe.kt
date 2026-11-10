package app.liftodroid.sensor.engine

import app.liftodroid.sensor.model.HeadMotionSample
import kotlin.math.exp

/** Unwraps and smooths an angle, and keeps a slow baseline so a trace can show it centred on zero. */
class AngleFilter(private val smoothMs: Float = 120f, private val baselineMs: Float = 8000f) {
    private var has = false
    private var raw = 0f
    private var unwrapped = 0f
    private var baseline = 0f

    /** The smoothed angle, continuous across the ±180° seam. */
    var value = 0f
        private set

    /** [value] with its slow drift taken out. */
    val centred: Float get() = value - baseline

    fun reset() { has = false }

    fun feed(deg: Float, dtMs: Long): Float {
        if (!has) {
            has = true; raw = deg; unwrapped = deg; value = deg; baseline = deg
            return value
        }
        var d = deg - raw
        while (d > 180f) d -= 360f
        while (d < -180f) d += 360f
        raw = deg
        unwrapped += d
        value += (unwrapped - value) * (1f - exp(-dtMs / smoothMs))
        baseline += (value - baseline) * (1f - exp(-dtMs / baselineMs))
        return value
    }
}

/**
 * One sensor's rep signals with their recent history and a running rep count on each: the sensor test screen's
 * view of exactly what the workout tracker listens to. Move the sensor and see which signal picks the movement up.
 */
class SignalProbe(private val keepMs: Long = 10_000L) {
    private val counting = CountingFilter()
    private val pitch = AngleFilter()
    private val roll = AngleFilter()
    private var trackers = fresh()
    private val traces = MotionAxis.entries.associateWith { ArrayDeque<VelocityPoint>() }
    private var lastT = 0L
    private var started = false

    private fun fresh() = MotionAxis.entries.associateWith { SwingTracker(it) }

    /** Start the rep counts again; the traces keep scrolling. */
    fun resetCounts() {
        counting.settle()
        trackers = fresh()
    }

    fun reset() {
        counting.reset(); pitch.reset(); roll.reset()
        traces.values.forEach { it.clear() }
        started = false
        resetCounts()
    }

    fun feed(s: HeadMotionSample) {
        val t = s.timestampMs
        val dt = if (started) (t - lastT).coerceIn(1L, 250L) else 40L
        started = true
        lastT = t
        counting.feed(s.verticalAccel, dt)
        val p = pitch.feed(s.pitchDeg, dt)
        val r = roll.feed(s.rollDeg, dt)
        trackers.getValue(MotionAxis.VERTICAL).feed(t, counting.speed)
        trackers.getValue(MotionAxis.PITCH).feed(t, p)
        trackers.getValue(MotionAxis.ROLL).feed(t, r)
        push(MotionAxis.VERTICAL, t, counting.speed)
        push(MotionAxis.PITCH, t, pitch.centred)
        push(MotionAxis.ROLL, t, roll.centred)
    }

    private fun push(axis: MotionAxis, t: Long, v: Float) {
        val q = traces.getValue(axis)
        q.addLast(VelocityPoint(t, v))
        while (q.isNotEmpty() && q.first().tMs < t - keepMs) q.removeFirst()
    }

    fun trace(axis: MotionAxis): List<VelocityPoint> = traces.getValue(axis).toList()

    /** Reps this signal has seen since the counts were last reset, with nothing learned to go by. */
    fun reps(axis: MotionAxis, strictness: Float = 1f): Int =
        RepMath.detect(listOf(trackers.getValue(axis).points()), axis, RepTuning(strictness = strictness)).size
}
