package app.liftodroid.sensor.engine

import app.liftodroid.sensor.model.HeadMotionSample
import app.liftodroid.sensor.model.SensorSourceType
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

data class Vec3(val x: Float, val y: Float, val z: Float) {
    operator fun plus(o: Vec3) = Vec3(x + o.x, y + o.y, z + o.z)
    operator fun minus(o: Vec3) = Vec3(x - o.x, y - o.y, z - o.z)
    operator fun times(k: Float) = Vec3(x * k, y * k, z * k)
    infix fun dot(o: Vec3) = x * o.x + y * o.y + z * o.z
    infix fun cross(o: Vec3) = Vec3(y * o.z - z * o.y, z * o.x - x * o.z, x * o.y - y * o.x)
    val length: Float get() = sqrt(this dot this)
    fun normalized(): Vec3 = length.let { if (it < 1e-6f) this else this * (1f / it) }

    companion object {
        val ZERO = Vec3(0f, 0f, 0f)
        val UP = Vec3(0f, 1f, 0f)
    }
}

/** A 3×3 rotation, row-major. */
class Mat3(private val a: FloatArray) {
    operator fun times(v: Vec3) = Vec3(
        a[0] * v.x + a[1] * v.y + a[2] * v.z,
        a[3] * v.x + a[4] * v.y + a[5] * v.z,
        a[6] * v.x + a[7] * v.y + a[8] * v.z,
    )

    operator fun times(m: Mat3): Mat3 {
        val b = m.a
        return Mat3(FloatArray(9) { i ->
            val r = i / 3
            val c = i % 3
            a[r * 3] * b[c] + a[r * 3 + 1] * b[3 + c] + a[r * 3 + 2] * b[6 + c]
        })
    }

    /** The nine elements, row by row. */
    fun toFloatArray(): FloatArray = a.copyOf()

    fun transposed() = Mat3(floatArrayOf(a[0], a[3], a[6], a[1], a[4], a[7], a[2], a[5], a[8]))

    companion object {
        val IDENTITY = Mat3(floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f))

        private fun rad(deg: Float) = Math.toRadians(deg.toDouble()).toFloat()

        fun rotX(deg: Float): Mat3 {
            val c = cos(rad(deg)); val s = sin(rad(deg))
            return Mat3(floatArrayOf(1f, 0f, 0f, 0f, c, -s, 0f, s, c))
        }

        fun rotY(deg: Float): Mat3 {
            val c = cos(rad(deg)); val s = sin(rad(deg))
            return Mat3(floatArrayOf(c, 0f, s, 0f, 1f, 0f, -s, 0f, c))
        }

        fun rotZ(deg: Float): Mat3 {
            val c = cos(rad(deg)); val s = sin(rad(deg))
            return Mat3(floatArrayOf(c, -s, 0f, s, c, 0f, 0f, 0f, 1f))
        }

        /** The smallest rotation that turns direction [from] onto direction [to]. */
        fun aligning(from: Vec3, to: Vec3): Mat3 {
            val f = from.normalized()
            val t = to.normalized()
            val v = f cross t
            val c = f dot t
            if (c < -0.9999f) {
                // Opposite: half a turn about any axis at right angles to [from].
                val axis = (if (abs(f.x) < 0.9f) Vec3(1f, 0f, 0f) else Vec3(0f, 0f, 1f)).cross(f).normalized()
                return Mat3(floatArrayOf(
                    2 * axis.x * axis.x - 1, 2 * axis.x * axis.y, 2 * axis.x * axis.z,
                    2 * axis.y * axis.x, 2 * axis.y * axis.y - 1, 2 * axis.y * axis.z,
                    2 * axis.z * axis.x, 2 * axis.z * axis.y, 2 * axis.z * axis.z - 1,
                ))
            }
            // Rodrigues: I + [v]x + [v]x² / (1 + c)
            val k = 1f / (1f + c)
            return Mat3(floatArrayOf(
                1f - k * (v.y * v.y + v.z * v.z), -v.z + k * v.x * v.y, v.y + k * v.x * v.z,
                v.z + k * v.x * v.y, 1f - k * (v.x * v.x + v.z * v.z), -v.x + k * v.y * v.z,
                -v.y + k * v.x * v.z, v.x + k * v.y * v.z, 1f - k * (v.x * v.x + v.y * v.y),
            ))
        }
    }
}

/** Where the moving tip of the model was at a moment, in world space. */
data class TrailPoint(val tMs: Long, val p: Vec3)

/**
 * The pose of one sensor, for drawing it in 3D: how it is turned, how far it has bobbed up or down, and the path its
 * tip has traced over the last couple of seconds.
 *
 * World axes: x to the right, y up, z out of the screen toward you. Every model faces you at rest.
 *
 * A head (AirPods) is shown relative to how it was held when the view started or was last recentred: AirPods report
 * where they point, not which way is down. A watch or a phone knows which way is down, so it is shown truly tilted
 * (a phone flat on the table lies flat) and only its heading is taken relative.
 *
 * Model axes are the sensor's own: for a watch x runs along the forearm toward the hand and z out of the dial; for a
 * phone y runs up the screen and z out of it; for a head z points out of the face.
 */
class MotionPose(
    val source: SensorSourceType,
    private val trailMs: Long = 2_500L,
) {
    /** Model to world. */
    var rotation: Mat3 = Mat3.IDENTITY
        private set

    /** How far the sensor has moved up or down lately, in model units (about one per 45 cm). */
    var lift: Float = 0f
        private set

    /** Vertical acceleration, smoothed, in g (up positive). */
    var accelUp: Float = 0f
        private set

    private val _trail = ArrayDeque<TrailPoint>()
    val trail: List<TrailPoint> get() = _trail.toList()

    private var neutral: Mat3? = null
    private var neutralYaw: Float? = null
    private var lastT = 0L
    private val speed = CountingFilter()
    private var travel = 0f

    /** Where the trail is drawn from, in model coordinates. */
    val tip: Vec3 = when (source) {
        SensorSourceType.AIRPODS -> Vec3(0f, 0.045f, 1.3f) // the tip of the nose
        SensorSourceType.BLUETOOTH_LE -> Vec3(1.25f, 0f, -0.2f)
        SensorSourceType.PHONE_IMU -> Vec3(0f, 1.15f, 0f)
    }

    /** Take the current pose as the neutral one from the next sample on. */
    fun recenter() {
        neutral = null
        neutralYaw = null
        travel = 0f
        speed.settle()
        _trail.clear()
    }

    fun feed(s: HeadMotionSample) {
        val t = s.timestampMs
        val dt = if (lastT == 0L) 20L else (t - lastT).coerceIn(1L, 250L)
        lastT = t

        rotation = when (source) {
            SensorSourceType.AIRPODS -> {
                // Turn left = nose to your left of the screen (a mirror), nod down = nose down, tilt = roll.
                val abs = Mat3.rotY(-s.yawDeg) * Mat3.rotX(-s.pitchDeg) * Mat3.rotZ(s.rollDeg)
                // Relative to neutral in the head's own frame, so a nod is a nod whichever way you were facing.
                val n = neutral ?: abs.also { neutral = it }
                n.transposed() * abs
            }
            else -> {
                val y0 = neutralYaw ?: s.yawDeg.also { neutralYaw = it }
                val heading = Mat3.rotY(-wrap(s.yawDeg - y0))
                heading * Mat3.aligning(upInSensor(s.pitchDeg, s.rollDeg), Vec3.UP)
            }
        }

        // Up and down: band-passed speed, integrated with a leak so the model drifts back to where it was.
        speed.feed(s.verticalAccel, dt)
        travel = (travel + speed.speed * dt / 1000f) * exp(-dt / LIFT_TAU_MS)
        lift = (travel * METRES_TO_UNITS).coerceIn(-MAX_LIFT, MAX_LIFT)
        accelUp += (s.verticalAccel - accelUp) * (1f - exp(-dt / 120f))

        _trail.addLast(TrailPoint(t, rotation * tip + Vec3(0f, lift, 0f)))
        while (_trail.isNotEmpty() && _trail.first().tMs < t - trailMs) _trail.removeFirst()
    }

    companion object {
        private const val LIFT_TAU_MS = 1500f
        private const val METRES_TO_UNITS = 2.2f
        private const val MAX_LIFT = 1.1f

        /** "Up" in a sensor's own axes, from the pitch and roll it reports (both measured against gravity). */
        fun upInSensor(pitchDeg: Float, rollDeg: Float): Vec3 {
            val p = Math.toRadians(pitchDeg.toDouble())
            val r = Math.toRadians(rollDeg.toDouble())
            return Vec3((cos(p) * sin(r)).toFloat(), sin(p).toFloat(), (cos(p) * cos(r)).toFloat())
        }

        private fun wrap(d: Float): Float {
            var x = d
            while (x > 180f) x -= 360f
            while (x < -180f) x += 360f
            return x
        }
    }
}
