package app.liftodroid.sensor

import app.liftodroid.sensor.gesture.CustomGestureDetector
import app.liftodroid.sensor.gesture.CustomHeadGesture
import app.liftodroid.sensor.model.HeadMotionSample
import app.liftodroid.session.HeadphoneAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.math.sin

class CustomGestureTest {

    @Test
    fun testCustomGestureExtractionAndDetection() {
        // Synthesize a deliberate "head tilt left and back" motion stroke (1000ms @ 50Hz = 50 samples)
        val strokeSamples = mutableListOf<HeadMotionSample>()
        for (i in 0 until 50) {
            val t = i * 20L
            val phase = (i.toFloat() / 50f) * Math.PI.toFloat()
            val pitch = 5f * sin(phase)
            val yaw = 25f * sin(phase) // Strong swing to the side and back
            val roll = 15f * sin(phase)
            strokeSamples.add(HeadMotionSample(timestampMs = t, pitchDeg = pitch, yawDeg = yaw, rollDeg = roll))
        }

        val (pitchSig, yawSig, rollSig) = CustomHeadGesture.extractTemplate(strokeSamples)
        assertEquals(CustomHeadGesture.TEMPLATE_LENGTH, pitchSig.size)
        assertEquals(CustomHeadGesture.TEMPLATE_LENGTH, yawSig.size)

        val tiltGesture = CustomHeadGesture(
            id = "test_tilt",
            name = "Tilt Left",
            actionKey = HeadphoneAction.ADD_30.key,
            pitchSeries = pitchSig,
            yawSeries = yawSig,
            rollSeries = rollSig,
            threshold = 0.65f
        )

        val detector = CustomGestureDetector(gestures = listOf(tiltGesture))

        // 1. Feed quiet/flat samples -> should NOT trigger
        for (i in 0 until 40) {
            val hit = detector.process(HeadMotionSample(i * 20L, 0f, 0f, 0f))
            assertNull("Quiet motion should not trigger gesture", hit)
        }

        // 2. Feed the actual gesture motion (with small noise) -> should trigger!
        var triggeredGesture: CustomHeadGesture? = null
        for (i in 0 until 50) {
            val t = 1000L + i * 20L
            val phase = (i.toFloat() / 50f) * Math.PI.toFloat()
            val pitch = 5.2f * sin(phase)
            val yaw = 24.5f * sin(phase)
            val roll = 14.8f * sin(phase)
            val sample = HeadMotionSample(timestampMs = t, pitchDeg = pitch, yawDeg = yaw, rollDeg = roll)
            val hit = detector.process(sample)
            if (hit != null) {
                triggeredGesture = hit
                break
            }
        }

        assertNotNull("Recorded custom gesture should trigger", triggeredGesture)
        assertEquals("test_tilt", triggeredGesture!!.id)
        assertEquals(HeadphoneAction.ADD_30, triggeredGesture.action)
    }
}
