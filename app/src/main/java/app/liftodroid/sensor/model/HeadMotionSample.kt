package app.liftodroid.sensor.model

/**
 * A single raw/derived motion sample received from AirPods over the Apple Accessory Protocol (AAP Opcode 0x17).
 *
 * @param timestampMs The system timestamp when the sample was received.
 * @param pitchDeg Pitch angle in degrees (-90 to +90), derived from AAP orientation registers.
 * @param yawDeg Yaw angle in degrees (-180 to +180), derived from AAP orientation registers.
 * @param rollDeg Roll angle in degrees (-180 to +180), if provided by the device quaternion.
 * @param accelX Raw linear acceleration along the X-axis (lateral).
 * @param accelY Raw linear acceleration along the Y-axis (longitudinal).
 * @param accelZ Raw linear acceleration along the Z-axis (vertical).
 * @param verticalAccel Estimated vertical acceleration in m/s^2 after gravity removal.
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

/**
 * Biomechanical phase of a single repetition.
 */
enum class RepPhase {
    IDLE,
    ECCENTRIC,
    INFLECTION,
    CONCENTRIC,
    LOCKOUT,
}

/**
 * Represents an event emitted when a full rep has been validated by the motion engine.
 *
 * @param repIndex 1-indexed rep number in the current set (1, 2, 3...).
 * @param durationMs Total duration of the repetition in milliseconds.
 * @param peakVelocity Peak concentric velocity (arbitrary units or m/s for velocity-based training).
 * @param confidence Confidence score between 0.0 and 1.0 (based on template matching & feature scoring).
 * @param exerciseName The active exercise being performed (e.g., "Barbell Squat").
 */
data class RepDetectionEvent(
    val repIndex: Int,
    val durationMs: Long,
    val peakVelocity: Float,
    val confidence: Float,
    val exerciseName: String,
)

/**
 * Candidate motion segment extracted from continuous sensor telemetry for classification.
 */
data class RepCandidate(
    val startTimeMs: Long,
    val endTimeMs: Long,
    val samples: List<HeadMotionSample>,
    val durationMs: Long = endTimeMs - startTimeMs,
    val peakPitchChangeDeg: Float,
    val peakVerticalAccel: Float,
    val yawVariance: Float,
)
