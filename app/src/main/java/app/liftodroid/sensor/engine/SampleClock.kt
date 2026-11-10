package app.liftodroid.sensor.engine

/**
 * Gives evenly spaced timestamps to samples that arrive in bursts.
 *
 * A watch sends its accelerometer over Bluetooth several samples to a packet, so stamping each with the time it
 * arrived puts a whole packet at one instant and nothing in between. Integrating that into a speed is badly wrong.
 * This learns the real sample period from how many arrive per second and lays the samples out along it, never ahead
 * of the wall clock and never far behind it.
 */
class SampleClock(private var periodMs: Float = 40f, private val maxLagMs: Long = 400L) {
    private var last = 0.0
    private var started = false
    private var windowStart = 0L
    private var windowCount = 0

    /** The estimated time between samples. */
    val period: Float get() = periodMs

    fun stamp(nowMs: Long): Long {
        if (!started) {
            started = true
            last = nowMs.toDouble()
            windowStart = nowMs
            return nowMs
        }
        windowCount++
        val elapsed = nowMs - windowStart
        if (elapsed >= 1000L) {
            val measured = (elapsed.toFloat() / windowCount).coerceIn(5f, 250f)
            periodMs += (measured - periodMs) * 0.3f
            windowStart = nowMs
            windowCount = 0
        }
        var t = last + periodMs
        if (t > nowMs) t = maxOf(nowMs.toDouble(), last + 1.0)
        if (t < nowMs - maxLagMs) t = (nowMs - maxLagMs).toDouble() // the stream stalled: catch up
        last = t
        return t.toLong()
    }
}
