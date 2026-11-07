package app.liftodroid.sensor.phone

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import app.liftodroid.sensor.model.HeadMotionSample
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlin.math.atan2
import kotlin.math.sqrt

/**
 * Driver that streams motion samples from the phone's internal accelerometer and gyroscope/orientation sensors.
 * Useful for in-app diagnostics, testing without earbuds, or pocket/body tracking.
 */
class PhoneInternalSensorDriver(
    private val context: Context,
) {
    /**
     * Emits continuous [HeadMotionSample] objects from the phone's hardware sensors.
     */
    fun startMotionStream(): Flow<HeadMotionSample> = callbackFlow {
        val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        if (sensorManager == null) {
            close(IllegalStateException("SensorManager not available on this device"))
            return@callbackFlow
        }

        val accelSensor = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        val gravitySensor = sensorManager.getDefaultSensor(Sensor.TYPE_GRAVITY)

        if (accelSensor == null) {
            close(IllegalStateException("Accelerometer sensor not found on this device"))
            return@callbackFlow
        }

        var gravityX = 0f
        var gravityY = 9.8f
        var gravityZ = 0f

        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                val now = System.currentTimeMillis()

                if (event.sensor.type == Sensor.TYPE_GRAVITY) {
                    gravityX = event.values[0]
                    gravityY = event.values[1]
                    gravityZ = event.values[2]
                    return
                }

                if (event.sensor.type == Sensor.TYPE_ACCELEROMETER) {
                    val ax = event.values[0]
                    val ay = event.values[1]
                    val az = event.values[2]

                    // Low-pass filter for gravity if gravity sensor not present
                    if (gravitySensor == null) {
                        val alpha = 0.8f
                        gravityX = alpha * gravityX + (1 - alpha) * ax
                        gravityY = alpha * gravityY + (1 - alpha) * ay
                        gravityZ = alpha * gravityZ + (1 - alpha) * az
                    }

                    // Linear acceleration after removing gravity
                    val linearX = ax - gravityX
                    val linearY = ay - gravityY
                    val linearZ = az - gravityZ

                    // Estimate tilt angles (degrees)
                    val pitch = (atan2(ay.toDouble(), sqrt((ax * ax + az * az).toDouble())) * (180.0 / Math.PI)).toFloat()
                    val roll = (atan2(-ax.toDouble(), az.toDouble()) * (180.0 / Math.PI)).toFloat()

                    // Vertical acceleration relative to phone's Y/Z orientation in m/s^2 or g
                    val vertAccel = linearY / 9.80665f

                    val sample = HeadMotionSample(
                        timestampMs = now,
                        pitchDeg = pitch.coerceIn(-90f, 90f),
                        yawDeg = 0f,
                        rollDeg = roll.coerceIn(-180f, 180f),
                        accelX = linearX / 9.80665f,
                        accelY = linearY / 9.80665f,
                        accelZ = linearZ / 9.80665f,
                        verticalAccel = vertAccel,
                    )

                    trySend(sample)
                }
            }

            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
        }

        // Register at 25-50Hz (SENSOR_DELAY_GAME ~ 20ms = 50Hz)
        sensorManager.registerListener(listener, accelSensor, SensorManager.SENSOR_DELAY_GAME)
        gravitySensor?.let { sensorManager.registerListener(listener, it, SensorManager.SENSOR_DELAY_GAME) }

        awaitClose {
            sensorManager.unregisterListener(listener)
        }
    }
}
