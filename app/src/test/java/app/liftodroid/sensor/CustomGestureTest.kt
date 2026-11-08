package app.liftodroid.sensor

import app.liftodroid.sensor.gesture.CustomGestureDetector
import app.liftodroid.sensor.gesture.CustomHeadGesture
import app.liftodroid.sensor.model.HeadMotionSample
import app.liftodroid.session.HeadphoneAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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

        val template = CustomHeadGesture.extractTemplate(strokeSamples)
        assertEquals(CustomHeadGesture.TEMPLATE_LENGTH, template.pitchSeries.size)
        assertEquals(CustomHeadGesture.TEMPLATE_LENGTH, template.yawSeries.size)

        val tiltGesture = CustomHeadGesture(
            id = "test_tilt",
            name = "Tilt Left",
            actionKey = HeadphoneAction.ADD_30.key,
            pitchSeries = template.pitchSeries,
            yawSeries = template.yawSeries,
            rollSeries = template.rollSeries,
            pitchSpan = template.pitchSpan,
            yawSpan = template.yawSpan,
            rollSpan = template.rollSpan,
            durationMs = template.durationMs,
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

    @Test
    fun testGarminWristFlickDetectionAndStillnessRejection() {
        // Simulate a recording session: 1000ms of dead stillness, followed by 500ms wrist flick, followed by 500ms stillness
        val recording = mutableListOf<HeadMotionSample>()

        // 1000ms stillness (rest on table / bench)
        for (i in 0 until 25) {
            val t = i * 40L
            recording.add(HeadMotionSample(t, pitchDeg = 0f, yawDeg = 0f, rollDeg = 0f, accelX = 0.01f, accelY = 0f, accelZ = 0.98f))
        }

        // 500ms wrist flick (25Hz = 12 samples): sharp Az spike up to 1.8g and pitch tilt 30 deg
        for (i in 0 until 12) {
            val t = 1000L + i * 40L
            val phase = (i.toFloat() / 12f) * Math.PI.toFloat()
            val az = 0.98f + 1.2f * sin(phase)
            val pitch = 30f * sin(phase)
            recording.add(HeadMotionSample(t, pitchDeg = pitch, yawDeg = 0f, rollDeg = 0f, accelX = 0f, accelY = 0f, accelZ = az))
        }

        // 500ms stillness
        for (i in 0 until 12) {
            val t = 1500L + i * 40L
            recording.add(HeadMotionSample(t, pitchDeg = 0f, yawDeg = 0f, rollDeg = 0f, accelX = 0f, accelY = 0f, accelZ = 0.98f))
        }

        // Extract template: verify stillness was trimmed!
        val template = CustomHeadGesture.extractTemplate(recording, trimStillness = true)
        assertTrue("Trimming should isolate the ~500ms active flick, got ${template.durationMs}ms", template.durationMs in 400L..800L)
        assertTrue("Accel Z span should capture flick", template.accelZSpan > 0.8f)

        val wristFlick = CustomHeadGesture(
            id = "wrist_flick",
            name = "Wrist Flick Up",
            actionKey = HeadphoneAction.START_SET.key,
            pitchSeries = template.pitchSeries,
            yawSeries = template.yawSeries,
            rollSeries = template.rollSeries,
            accelXSeries = template.accelXSeries,
            accelYSeries = template.accelYSeries,
            accelZSeries = template.accelZSeries,
            pitchSpan = template.pitchSpan,
            yawSpan = template.yawSpan,
            rollSpan = template.rollSpan,
            accelXSpan = template.accelXSpan,
            accelYSpan = template.accelYSpan,
            accelZSpan = template.accelZSpan,
            durationMs = template.durationMs,
            threshold = 0.50f
        )

        val detector = CustomGestureDetector(gestures = listOf(wristFlick))

        // 1. Stillness (resting arm for 3 seconds) -> MUST NOT TRIGGER
        for (i in 0 until 75) {
            val hit = detector.process(HeadMotionSample(i * 40L, 0f, 0f, 0f, 0f, 0f, 0.98f))
            assertNull("Stillness must never trigger wrist gesture", hit)
        }

        // 2. Random wrong movement (e.g. slow roll or gentle arm swing without Az spike) -> MUST NOT TRIGGER
        for (i in 0 until 30) {
            val t = 4000L + i * 40L
            val phase = (i.toFloat() / 30f) * Math.PI.toFloat()
            val roll = 45f * sin(phase)
            val hit = detector.process(HeadMotionSample(t, pitchDeg = 0f, yawDeg = 0f, rollDeg = roll, accelX = 0f, accelY = 0.1f, accelZ = 0.98f))
            assertNull("Wrong axis motion must not trigger", hit)
        }

        // 3. Deliberate wrist flick -> MUST TRIGGER!
        var hitFlick: CustomHeadGesture? = null
        for (i in 0 until 12) {
            val t = 6000L + i * 40L
            val phase = (i.toFloat() / 12f) * Math.PI.toFloat()
            val az = 0.98f + 1.15f * sin(phase)
            val pitch = 29f * sin(phase)
            val hit = detector.process(HeadMotionSample(t, pitchDeg = pitch, yawDeg = 0f, rollDeg = 0f, accelX = 0f, accelY = 0f, accelZ = az))
            if (hit != null) {
                hitFlick = hit
                break
            }
        }

        assertNotNull("True wrist flick must trigger!", hitFlick)
        assertEquals("wrist_flick", hitFlick!!.id)
    }
}
