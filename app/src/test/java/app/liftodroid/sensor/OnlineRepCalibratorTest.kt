package app.liftodroid.sensor

import app.liftodroid.sensor.engine.ExerciseProfile
import app.liftodroid.sensor.engine.OnlineRepCalibrator
import app.liftodroid.sensor.engine.RepDetector
import app.liftodroid.sensor.model.HeadMotionSample
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sin

class OnlineRepCalibratorTest {

    private fun generateSquatSet(repsToPerform: Int): RepDetector {
        val detector = RepDetector(ExerciseProfile.SQUAT.copy())
        var currentTimeMs = 1000L
        val sampleIntervalMs = 40L

        // Baseline
        for (i in 0 until 25) {
            detector.processSample(HeadMotionSample(currentTimeMs, 0f, 0f, verticalAccel = 0f))
            currentTimeMs += sampleIntervalMs
        }

        for (rep in 1..repsToPerform) {
            for (i in 0 until 50) {
                val progress = (i.toFloat() / 50f) * 2f * Math.PI.toFloat()
                val vertAccel = -0.55f * sin(progress)
                detector.processSample(
                    HeadMotionSample(
                        timestampMs = currentTimeMs,
                        pitchDeg = 0f,
                        yawDeg = 0f,
                        verticalAccel = vertAccel,
                    )
                )
                currentTimeMs += sampleIntervalMs
            }
            // Pause
            for (i in 0 until 15) {
                detector.processSample(HeadMotionSample(currentTimeMs, 0f, 0f, verticalAccel = 0f))
                currentTimeMs += sampleIntervalMs
            }
        }
        return detector
    }

    @Test
    fun testCalibrate_exactMatch_createsPersonalTemplate() {
        val detector = generateSquatSet(3)
        assertEquals(3, detector.evaluations.count { it.isValidRep })

        val report = OnlineRepCalibrator.calibrate(detector, confirmedReps = 3)
        assertTrue(report.templateUpdated)
        assertNotNull(detector.personalTemplate)
        assertEquals(50, detector.personalTemplate!!.size)
    }

    @Test
    fun testCalibrate_underCounting_lowersThreshold() {
        val detector = generateSquatSet(3)
        val initialThreshold = detector.profile.dynamicThreshold

        // Suppose user actually hit 4 reps (a 4th grinding rep was missed)
        val report = OnlineRepCalibrator.calibrate(detector, confirmedReps = 4)
        assertTrue(report.newThreshold < initialThreshold)
        assertEquals(report.newThreshold, detector.profile.dynamicThreshold, 0.001f)
    }

    @Test
    fun testCalibrate_overCounting_raisesThreshold() {
        val detector = generateSquatSet(3)
        val initialThreshold = detector.profile.dynamicThreshold

        // Suppose user only counted 2 reps
        val report = OnlineRepCalibrator.calibrate(detector, confirmedReps = 2)
        assertTrue(report.newThreshold > initialThreshold)
        assertEquals(report.newThreshold, detector.profile.dynamicThreshold, 0.001f)
    }
}
