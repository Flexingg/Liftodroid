package app.liftodroid.sensor.model

/**
 * A single motion sample from a body-worn sensor: AirPods on the head, a watch on the wrist, or the phone itself.
 *
 * @param timestampMs The system timestamp when the sample was received.
 * @param pitchDeg Pitch angle in degrees (-90 to +90), derived from AAP orientation registers.
 * @param yawDeg Yaw angle in degrees (-180 to +180), derived from AAP orientation registers.
 * @param rollDeg Roll angle in degrees (-180 to +180), if provided by the device quaternion.
 * @param accelX Raw linear acceleration along the X-axis (lateral).
 * @param accelY Raw linear acceleration along the Y-axis (longitudinal).
 * @param accelZ Raw linear acceleration along the Z-axis (vertical).
 * @param verticalAccel Acceleration along the vertical, in g (up positive). A constant offset is fine: the velocity
 *   estimator tracks and removes it.
 * @param source Which sensor sent it.
 */
data class HeadMotionSample(
    val timestampMs: Long,
    val pitchDeg: Float,
    val yawDeg: Float,
    val rollDeg: Float = 0f,
    val accelX: Float = 0f,
    val accelY: Float = 0f,
    val accelZ: Float = 0f,
    val verticalAccel: Float = 0f,
    val source: SensorSourceType = SensorSourceType.AIRPODS,
)
