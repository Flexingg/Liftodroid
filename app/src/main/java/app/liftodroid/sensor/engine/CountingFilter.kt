package app.liftodroid.sensor.engine

import kotlin.math.exp

/**
 * Turns vertical acceleration into the speed signal reps are counted on.
 *
 * Counting needs a signal that swings once per rep and never has to be right in absolute terms, so this trades
 * accuracy for steadiness. The acceleration's slow average is taken out (a sensor offset, gravity, a head held at a
 * tilt), and the integration leaks, so nothing can drift away and nothing is ever snapped back to zero: a slow,
 * grinding push keeps its shape instead of being mistaken for standing still. What is left is the movement between
 * roughly a rep every eight seconds and a few a second. Whatever constant error remains only shifts the signal up or
 * down, which the swing detector doesn't see.
 *
 * Each rep's push is measured on this signal too. [VelocityEstimator], which snaps to zero whenever the body seems
 * still, was tried for that and lost: on slow pushes it reads standing still, and its bias tracking then invents a
 * push during the next descent.
 */
class CountingFilter(
    private val gToMs2: Float = 9.80665f,
    private val meanTauMs: Float = 5000f,
    private val speedTauMs: Float = 3000f,
) {
    private var started = false
    private var mean = 0f

    /** Band-limited vertical speed, m/s, up positive. */
    var speed = 0f
        private set

    fun reset() {
        started = false
        speed = 0f
    }

    /** Stop where you are: the set starts from rest, so whatever built up before it must not look like movement. */
    fun settle() {
        speed = 0f
    }

    fun feed(accelG: Float, dtMs: Long) {
        val a = accelG * gToMs2
        if (!started) {
            started = true
            mean = a
            return
        }
        val dt = dtMs.coerceIn(1L, 250L).toFloat()
        mean += (a - mean) * (1f - exp(-dt / meanTauMs))
        speed = (speed + (a - mean) * dt / 1000f) * exp(-dt / speedTauMs)
    }
}
