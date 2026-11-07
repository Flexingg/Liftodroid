package app.liftodroid.sensor.engine

import app.liftodroid.sensor.model.HeadMotionSample
import app.liftodroid.sensor.model.RepCandidate
import app.liftodroid.sensor.model.RepDetectionEvent
import app.liftodroid.sensor.model.RepPhase
import kotlin.math.abs
import kotlin.math.max

/**
 * Result of evaluating a candidate motion window.
 */
data class CandidateEvaluation(
    val candidate: RepCandidate,
    val isValidRep: Boolean,
    val confidence: Float,
    val rejectionReason: String? = null,
)

/**
 * Biomechanical Rep Detection Engine for strength training exercises.
 */
class RepDetector(
    val profile: ExerciseProfile,
    var personalTemplate: FloatArray? = null,
) {
    private var phase: RepPhase = RepPhase.IDLE
    private var phaseStartMs: Long = 0L
    private var candidateStartMs: Long = 0L

    // Signal smoothing filters
    private var filteredPitch: Float = 0f
    private var filteredVertAccel: Float = 0f
    private var baselinePitch: Float = 0f
    private var hasBaseline: Boolean = false

    // Sliding window buffer
    private val buffer = mutableListOf<HeadMotionSample>()
    private var currentRepIndex: Int = 0

    // History of all evaluated candidate segments during the active set (for online learning)
    val evaluations = mutableListOf<CandidateEvaluation>()

    // Peak tracker
    private var inflectionValue: Float = 0f
    private var peakConcentricVelocity: Float = 0f

    /**
     * Resets the detector for a new set.
     */
    fun reset() {
        phase = RepPhase.IDLE
        phaseStartMs = 0L
        candidateStartMs = 0L
        buffer.clear()
        evaluations.clear()
        currentRepIndex = 0
        hasBaseline = false
    }

    /**
     * Ingests a new sensor sample and returns a [RepDetectionEvent] if a rep completed.
     */
    fun processSample(sample: HeadMotionSample): RepDetectionEvent? {
        val now = sample.timestampMs

        // Initialize baseline or smooth
        if (!hasBaseline) {
            baselinePitch = sample.pitchDeg
            filteredPitch = sample.pitchDeg
            filteredVertAccel = sample.verticalAccel
            hasBaseline = true
            return null
        }

        // Low-pass filter (alpha ~ 0.25 at 25Hz ~ 2.5Hz cutoff)
        val alpha = 0.25f
        filteredPitch = alpha * sample.pitchDeg + (1f - alpha) * filteredPitch
        filteredVertAccel = alpha * sample.verticalAccel + (1f - alpha) * filteredVertAccel

        // Primary signal depending on exercise
        val primarySignal = when (profile.primaryAxis) {
            PrimaryAxis.VERTICAL_ACCELERATION -> filteredVertAccel
            PrimaryAxis.PITCH_ANGLE -> filteredPitch - baselinePitch
            PrimaryAxis.COMBINED_TRANSLATION -> filteredVertAccel + (filteredPitch - baselinePitch) * 0.05f
        }

        buffer.add(sample)
        // Keep at most 7 seconds of buffer history
        while (buffer.isNotEmpty() && now - buffer.first().timestampMs > 7000L) {
            buffer.removeAt(0)
        }

        // State Machine
        when (phase) {
            RepPhase.IDLE -> {
                // Check for eccentric initiation
                val triggerThreshold = profile.minPeakProminence * 0.35f
                val isInitiated = when (profile.primaryAxis) {
                    PrimaryAxis.VERTICAL_ACCELERATION -> primarySignal < -triggerThreshold
                    PrimaryAxis.PITCH_ANGLE -> abs(primarySignal) > 12f // 12 deg tilt
                    PrimaryAxis.COMBINED_TRANSLATION -> primarySignal < -triggerThreshold
                }

                if (isInitiated) {
                    phase = RepPhase.ECCENTRIC
                    phaseStartMs = now
                    candidateStartMs = now
                    inflectionValue = primarySignal
                    peakConcentricVelocity = 0f
                } else {
                    // Slowly drift baseline pitch when standing still
                    baselinePitch = 0.05f * sample.pitchDeg + 0.95f * baselinePitch
                }
            }

            RepPhase.ECCENTRIC -> {
                // Tracking descent to inflection/bottom
                if (profile.primaryAxis == PrimaryAxis.VERTICAL_ACCELERATION) {
                    if (primarySignal < inflectionValue) inflectionValue = primarySignal
                    // Turnaround: acceleration rebounds positive
                    if (primarySignal > 0.05f) {
                        phase = RepPhase.INFLECTION
                        phaseStartMs = now
                    }
                } else {
                    if (abs(primarySignal) > abs(inflectionValue)) inflectionValue = primarySignal
                    // Turnaround towards upright
                    val delta = abs(primarySignal) - abs(inflectionValue)
                    if (delta < -8f) { // Rebounding toward upright
                        phase = RepPhase.INFLECTION
                        phaseStartMs = now
                    }
                }

                // Timeout check
                if (now - candidateStartMs > profile.maxRepDurationMs) {
                    phase = RepPhase.IDLE
                }
            }

            RepPhase.INFLECTION -> {
                // Bottom turnaround point transition to concentric drive
                phase = RepPhase.CONCENTRIC
                phaseStartMs = now
            }

            RepPhase.CONCENTRIC -> {
                // Concentric drive back to lockout
                val velocityEstimate = abs(primarySignal)
                if (velocityEstimate > peakConcentricVelocity) {
                    peakConcentricVelocity = velocityEstimate
                }

                // Check for completion/lockout return
                val isNearBaseline = when (profile.primaryAxis) {
                    PrimaryAxis.VERTICAL_ACCELERATION -> abs(primarySignal) < 0.12f
                    PrimaryAxis.PITCH_ANGLE -> abs(primarySignal) < 8f
                    PrimaryAxis.COMBINED_TRANSLATION -> abs(primarySignal) < 0.12f
                }

                val repDuration = now - candidateStartMs

                if (isNearBaseline && repDuration >= profile.minRepDurationMs) {
                    // Rep completed! Evaluate candidate segment
                    phase = RepPhase.LOCKOUT
                    return evaluateAndEmit(candidateStartMs, now)
                }

                // Timeout check
                if (repDuration > profile.maxRepDurationMs) {
                    recordFailedCandidate(candidateStartMs, now, "Exceeded max duration ${profile.maxRepDurationMs}ms")
                    phase = RepPhase.IDLE
                }
            }

            RepPhase.LOCKOUT -> {
                // Refractory period: hold idle for at least 300ms before starting next rep
                phase = RepPhase.IDLE
            }
        }

        return null
    }

    private fun evaluateAndEmit(startTimeMs: Long, endTimeMs: Long): RepDetectionEvent? {
        val candidateSamples = buffer.filter { it.timestampMs in startTimeMs..endTimeMs }
        if (candidateSamples.size < 10) {
            recordFailedCandidate(startTimeMs, endTimeMs, "Insufficient samples: ${candidateSamples.size}")
            return null
        }

        val duration = endTimeMs - startTimeMs

        // 1. Calculate axis isolation (yaw variance)
        var yawSum = 0f
        for (s in candidateSamples) yawSum += s.yawDeg
        val meanYaw = yawSum / candidateSamples.size

        var yawVar = 0f
        for (s in candidateSamples) {
            val d = s.yawDeg - meanYaw
            yawVar += d * d
        }
        val yawStdDev = kotlin.math.sqrt(yawVar / candidateSamples.size)

        if (yawStdDev > profile.maxYawVariance) {
            recordFailedCandidate(startTimeMs, endTimeMs, "Yaw variance too high: $yawStdDev > ${profile.maxYawVariance}")
            return null
        }

        // 2. Feature-based prominence
        val peakPitchChange = candidateSamples.maxOf { abs(it.pitchDeg - baselinePitch) }
        val peakVertAccel = candidateSamples.maxOf { abs(it.verticalAccel) }

        val candidate = RepCandidate(
            startTimeMs = startTimeMs,
            endTimeMs = endTimeMs,
            samples = candidateSamples,
            durationMs = duration,
            peakPitchChangeDeg = peakPitchChange,
            peakVerticalAccel = peakVertAccel,
            yawVariance = yawStdDev,
        )

        // 3. Compute score via DTW (if template present) or Kinematic Heuristics
        val primarySeries = when (profile.primaryAxis) {
            PrimaryAxis.VERTICAL_ACCELERATION -> candidateSamples.map { it.verticalAccel }.toFloatArray()
            PrimaryAxis.PITCH_ANGLE -> candidateSamples.map { it.pitchDeg - baselinePitch }.toFloatArray()
            PrimaryAxis.COMBINED_TRANSLATION -> candidateSamples.map { it.verticalAccel }.toFloatArray()
        }

        val template = personalTemplate
        val confidence = if (template != null && template.isNotEmpty()) {
            val resampled = DynamicTimeWarping.resample(primarySeries, template.size)
            val normalized = DynamicTimeWarping.zNormalize(resampled)
            val dist = DynamicTimeWarping.computeDistance(normalized, template)
            DynamicTimeWarping.distanceToConfidence(dist)
        } else {
            // Kinematic baseline confidence score
            val prominenceScore = (peakVertAccel / (profile.minPeakProminence + 0.1f)).coerceIn(0f, 1f)
            val durationScore = if (duration in profile.minRepDurationMs..profile.maxRepDurationMs) 0.9f else 0.5f
            val axisScore = (1f - (yawStdDev / profile.maxYawVariance)).coerceIn(0f, 1f)
            (prominenceScore * 0.45f + durationScore * 0.35f + axisScore * 0.20f)
        }

        val isValid = confidence >= profile.dynamicThreshold
        evaluations.add(
            CandidateEvaluation(
                candidate = candidate,
                isValidRep = isValid,
                confidence = confidence,
                rejectionReason = if (!isValid) "Confidence $confidence < threshold ${profile.dynamicThreshold}" else null,
            )
        )

        return if (isValid) {
            currentRepIndex++
            RepDetectionEvent(
                repIndex = currentRepIndex,
                durationMs = duration,
                peakVelocity = max(peakConcentricVelocity, 0.5f),
                confidence = confidence,
                exerciseName = profile.name,
            )
        } else {
            null
        }
    }

    private fun recordFailedCandidate(startTimeMs: Long, endTimeMs: Long, reason: String) {
        val samples = buffer.filter { it.timestampMs in startTimeMs..endTimeMs }
        val candidate = RepCandidate(
            startTimeMs = startTimeMs,
            endTimeMs = endTimeMs,
            samples = samples,
            peakPitchChangeDeg = 0f,
            peakVerticalAccel = 0f,
            yawVariance = 0f,
        )
        evaluations.add(CandidateEvaluation(candidate, isValidRep = false, confidence = 0f, rejectionReason = reason))
    }
}
