package app.liftodroid.sensor

import app.liftodroid.sensor.engine.ExerciseProfile
import app.liftodroid.sensor.engine.RepDetector
import app.liftodroid.sensor.model.HeadMotionSample
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import kotlin.math.sin

class RepDetectorTest {

    @Test
    fun testProcessSample_simulatedSquatReps_detectsCorrectCount() {
        val detector = RepDetector(ExerciseProfile.SQUAT)
        var repsDetected = 0

        var currentTimeMs = 1000L
        val sampleIntervalMs = 40L // 25 Hz

        // Initial 1s standing still to establish baseline
        for (i in 0 until 25) {
            val sample = HeadMotionSample(
                timestampMs = currentTimeMs,
                pitchDeg = 0f,
                yawDeg = 0f,
                verticalAccel = 0f,
            )
            detector.processSample(sample)
            currentTimeMs += sampleIntervalMs
        }

        // Perform 3 reps (each rep ~2 seconds = 50 samples)
        for (rep in 1..3) {
            for (i in 0 until 50) {
                val progress = (i.toFloat() / 50f) * 2f * Math.PI.toFloat()
                // Sinusoidal vertical acceleration: downward dip (-0.5g) followed by concentric upward push (+0.5g)
                val vertAccel = -0.55f * sin(progress)

                val sample = HeadMotionSample(
                    timestampMs = currentTimeMs,
                    pitchDeg = 5f * sin(progress), // slight head pitch change
                    yawDeg = 1f, // stable forward-looking head
                    verticalAccel = vertAccel,
                )
                val event = detector.processSample(sample)
                if (event != null) {
                    repsDetected++
                    assertEquals(repsDetected, event.repIndex)
                }
                currentTimeMs += sampleIntervalMs
            }

            // Brief pause between reps (600ms)
            for (i in 0 until 15) {
                val event = detector.processSample(
                    HeadMotionSample(
                        timestampMs = currentTimeMs,
                        pitchDeg = 0f,
                        yawDeg = 0f,
                        verticalAccel = 0f,
                    )
                )
                if (event != null) {
                    repsDetected++
                    assertEquals(repsDetected, event.repIndex)
                }
                currentTimeMs += sampleIntervalMs
            }
        }

        assertEquals(3, repsDetected)
    }

    @Test
    fun testProcessSample_headTurningNoise_rejected() {
        val detector = RepDetector(ExerciseProfile.SQUAT)
        var repsDetected = 0
        var currentTimeMs = 1000L
        val sampleIntervalMs = 40L

        // Baseline
        for (i in 0 until 25) {
            detector.processSample(HeadMotionSample(currentTimeMs, pitchDeg = 0f, yawDeg = 0f, verticalAccel = 0f))
            currentTimeMs += sampleIntervalMs
        }

        // User shaking head or looking side to side (high yaw variance, low vertical accel)
        for (i in 0 until 60) {
            val yaw = 45f * sin((i.toFloat() / 60f) * 4f * Math.PI.toFloat())
            val sample = HeadMotionSample(
                timestampMs = currentTimeMs,
                pitchDeg = 0f,
                yawDeg = yaw,
                verticalAccel = -0.1f, // minimal
            )
            val event = detector.processSample(sample)
            if (event != null) repsDetected++
            currentTimeMs += sampleIntervalMs
        }

        // High yaw variance should never trigger a squat rep
        assertEquals(0, repsDetected)
    }

    @Test
    fun testProcessSample_rapidFootstepNoise_rejected() {
        val detector = RepDetector(ExerciseProfile.SQUAT)
        var repsDetected = 0
        var currentTimeMs = 1000L
        val sampleIntervalMs = 40L

        // Baseline
        for (i in 0 until 25) {
            detector.processSample(HeadMotionSample(currentTimeMs, pitchDeg = 0f, yawDeg = 0f, verticalAccel = 0f))
            currentTimeMs += sampleIntervalMs
        }

        // Quick 300ms impulse (step/stomp), way below minRepDurationMs (900ms)
        for (i in 0 until 7) {
            val sample = HeadMotionSample(
                timestampMs = currentTimeMs,
                pitchDeg = 0f,
                yawDeg = 0f,
                verticalAccel = if (i < 3) -0.8f else 0.8f,
            )
            val event = detector.processSample(sample)
            if (event != null) repsDetected++
            currentTimeMs += sampleIntervalMs
        }

        assertEquals(0, repsDetected)
    }
}
