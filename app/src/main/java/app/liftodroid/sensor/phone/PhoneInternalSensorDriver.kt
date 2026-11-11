package app.liftodroid.sensor.phone

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import app.liftodroid.sensor.model.HeadMotionSample
import app.liftodroid.sensor.model.SensorSourceType
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlin.math.atan2
import kotlin.math.sqrt

/**
 * Streams the phone's own motion: held in the hand for custom gestures, or for trying the sensors out without
 * earbuds or a watch.
 *
 * Orientation comes from the gyro-fused game rotation vector where the phone has one, so tilt holds steady while the
 * phone is being moved (an accelerometer alone reads every flick as a change of tilt) and there is a heading as well.
 * Without it, tilt falls back to a low-passed accelerometer and heading stays at zero.
 *
 * Angles follow the watch's conventions so the same code reads both: pitch is how far the phone's top edge points
 * above the horizon, roll its rotation about that edge (screen up is 0), yaw its heading (relative, not compass).
 * Accelerations are in g with gravity removed; [HeadMotionSample.verticalAccel] is along true vertical.
 */
class PhoneInternalSensorDriver(
    private val context: Context,
) {
    fun startMotionStream(): Flow<HeadMotionSample> = callbackFlow {
        val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        if (sensorManager == null) {
            close(IllegalStateException("SensorManager not available on this device"))
            return@callbackFlow
        }

        val accelSensor = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        if (accelSensor == null) {
            close(IllegalStateException("Accelerometer sensor not found on this device"))
            return@callbackFlow
        }
        val rotationSensor = sensorManager.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)

        // "Up" in the phone's own axes (unit vector), and the heading, from whichever source is available.
        var upX = 0f
        var upY = 0f
        var upZ = 1f
        var yawDeg = 0f
        var hasFused = false
        val rot = FloatArray(9)
        val orientation = FloatArray(3)

        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                if (event.sensor.type == Sensor.TYPE_GAME_ROTATION_VECTOR) {
                    SensorManager.getRotationMatrixFromVector(rot, event.values)
                    // World is (east, north, up); the third row of the matrix is world-up in the phone's axes.
                    upX = rot[6]; upY = rot[7]; upZ = rot[8]
                    SensorManager.getOrientation(rot, orientation)
                    yawDeg = Math.toDegrees(orientation[0].toDouble()).toFloat()
                    hasFused = true
                    return
                }
                if (event.sensor.type != Sensor.TYPE_ACCELEROMETER) return

                val g = SensorManager.GRAVITY_EARTH
                val ax = event.values[0]
                val ay = event.values[1]
                val az = event.values[2]

                if (!hasFused) {
                    // No fused orientation: gravity is the slow part of the accelerometer.
                    val m = sqrt(ax * ax + ay * ay + az * az).coerceAtLeast(0.1f)
                    val k = 0.15f
                    upX += (ax / m - upX) * k
                    upY += (ay / m - upY) * k
                    upZ += (az / m - upZ) * k
                }

                // The accelerometer reads +1 g along "up" at rest: take that away to leave the phone's own movement.
                val lx = (ax - upX * g) / g
                val ly = (ay - upY * g) / g
                val lz = (az - upZ * g) / g

                val pitch = Math.toDegrees(atan2(upY.toDouble(), sqrt((upX * upX + upZ * upZ).toDouble()))).toFloat()
                val roll = Math.toDegrees(atan2(upX.toDouble(), upZ.toDouble())).toFloat()

                trySend(
                    HeadMotionSample(
                        timestampMs = System.currentTimeMillis(),
                        pitchDeg = pitch,
                        yawDeg = yawDeg,
                        rollDeg = roll,
                        accelX = lx,
                        accelY = ly,
                        accelZ = lz,
                        verticalAccel = lx * upX + ly * upY + lz * upZ,
                        source = SensorSourceType.PHONE_IMU,
                    ),
                )
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
        }

        // SENSOR_DELAY_GAME is about 50 Hz.
        sensorManager.registerListener(listener, accelSensor, SensorManager.SENSOR_DELAY_GAME)
        rotationSensor?.let { sensorManager.registerListener(listener, it, SensorManager.SENSOR_DELAY_GAME) }

        awaitClose { sensorManager.unregisterListener(listener) }
    }
}
