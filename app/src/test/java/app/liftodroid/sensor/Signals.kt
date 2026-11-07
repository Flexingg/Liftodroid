package app.liftodroid.sensor

import app.liftodroid.sensor.model.HeadMotionSample
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Synthetic 25 Hz head-motion streams for the gesture, velocity and tracker tests. */
class Signal(var t: Long = 1000L, private val stepMs: Long = 40L) {
    val samples = mutableListOf<HeadMotionSample>()

    private fun add(pitch: Float = 0f, yaw: Float = 0f, vert: Float = 0f) {
        samples += HeadMotionSample(timestampMs = t, pitchDeg = pitch, yawDeg = yaw, verticalAccel = vert)
        t += stepMs
    }

    fun still(ms: Long, pitch: Float = 0f, yaw: Float = 0f) = repeat((ms / stepMs).toInt()) { add(pitch, yaw) }

    /** One nod: down and back up (raised cosine), [amp] degrees over [ms]. */
    fun nod(amp: Float, ms: Long = 500L, yawAlong: Float = 0f) {
        val n = (ms / stepMs).toInt()
        for (i in 0..n) {
            val k = (1f - cos(2f * PI.toFloat() * i / n)) / 2f
            add(pitch = -amp * k, yaw = yawAlong * k)
        }
    }

    /** [cycles] left-right-left head shakes at [hz], ±[amp] degrees, around [centre] yaw. */
    fun shake(amp: Float, cycles: Float = 1f, hz: Float = 3f, centre: Float = 0f) {
        val n = (cycles * 1000f / hz / stepMs).toInt()
        for (i in 0..n) {
            val a = 2f * PI.toFloat() * i / n * cycles
            var y = centre + amp * sin(a)
            if (y > 180f) y -= 360f
            if (y < -180f) y += 360f
            add(yaw = y)
        }
    }

    /** A slow tilt down and back, like glancing at the phone. */
    fun glance(amp: Float, ms: Long) = nod(amp, ms)

    /** A squat-like slow oscillation of the head angle. */
    fun sway(amp: Float, periodMs: Long, cycles: Int) {
        val n = (periodMs / stepMs).toInt() * cycles
        for (i in 0..n) add(pitch = amp * sin(2f * PI.toFloat() * i / (periodMs / stepMs)))
    }

    /** The existing rep-detector fixture: -0.55 g sine over 2 s, then a 600 ms pause. */
    fun squatRep(vertPeak: Float = 0.55f) {
        for (i in 0 until 50) {
            val p = i / 50f * 2f * PI.toFloat()
            add(pitch = 5f * sin(p), yaw = 1f, vert = -vertPeak * sin(p))
        }
        for (i in 0 until 15) add(vert = 0f)
    }

    /**
     * A physically shaped rep: speed dips to -[ve] over [downMs], rests, then climbs to +[vc] over [upMs]; vertical
     * acceleration is that speed's derivative, in g.
     */
    fun physicalRep(ve: Float = 0.5f, vc: Float = 0.6f, downMs: Long = 900L, upMs: Long = 800L, g: Float = 9.80665f) {
        val nd = (downMs / stepMs).toInt()
        for (i in 0..nd) {
            val x = PI.toFloat() * i / nd
            add(vert = -ve * PI.toFloat() / (downMs / 1000f) * cos(x) / g)
        }
        val nu = (upMs / stepMs).toInt()
        for (i in 0..nu) {
            val x = PI.toFloat() * i / nu
            add(vert = vc * PI.toFloat() / (upMs / 1000f) * cos(x) / g)
        }
        still(400)
    }
}
