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
        // (A gesture is judged the moment it has finished, so the head comes to rest afterwards.)
        for (i in 0 until 68) {
            val t = 1000L + i * 20L
            val phase = (minOf(i, 50).toFloat() / 50f) * Math.PI.toFloat()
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
        // (A gesture is judged the moment it has finished, so the arm comes to rest afterwards.)
        for (i in 0 until 22) {
            val t = 6000L + i * 40L
            val phase = (minOf(i, 12).toFloat() / 12f) * Math.PI.toFloat()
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

    // ------------------------------------------------------------------------------------------ learning

    /** A look to the side and back: [yaw] degrees over [ms], starting at [from]. [skew] bends its timing. */
    private fun look(from: Long, yaw: Float = 28f, ms: Long = 900L, skew: Float = 1f, pitch: Float = 0f, vert: Float = 0f, bothWays: Boolean = false): List<HeadMotionSample> {
        val n = (ms / 20).toInt()
        return (0 until n).map { i ->
            val x = Math.pow(i.toDouble() / n, skew.toDouble()).toFloat()
            val k = sin(x * Math.PI.toFloat() * if (bothWays) 2f else 1f)
            HeadMotionSample(from + i * 20L, pitchDeg = pitch * k, yawDeg = yaw * k, rollDeg = 0f, accelZ = vert * k, verticalAccel = vert * k)
        }
    }

    private fun still(from: Long, ms: Long) = (0 until ms / 20).map { HeadMotionSample(from + it * 20L, 0f, 0f, 0f) }

    private fun fires(d: CustomGestureDetector, samples: List<HeadMotionSample>) = samples.count { d.process(it) != null }

    @Test fun `a gesture is recorded in one call and recognised afterwards`() {
        val g = CustomHeadGesture.record("Look left", HeadphoneAction.LOG_SET.key, still(0, 400) + look(400) + still(1300, 400))
        assertEquals(1, g.templates.size)
        val d = CustomGestureDetector(listOf(g))
        assertEquals(1, fires(d, still(5000, 800) + look(5800, yaw = 26f) + still(6700, 600)))
        assertNotNull(d.lastMatch)
        assertTrue(d.lastMatch!!.distance < g.threshold)
    }

    @Test fun `lifting does not set off a gesture that never moved that way`() {
        val g = CustomHeadGesture.record("Look left", HeadphoneAction.LOG_SET.key, look(0)).copy(threshold = 0.85f)
        val d = CustomGestureDetector(listOf(g))
        // Squats: a big dip in pitch and vertical acceleration, with the head turning a little as it goes.
        val reps = (0 until 5).flatMap { look(10_000L + it * 2400L, yaw = 9f, ms = 2000, pitch = 35f, vert = 0.7f) + still(12_000L + it * 2400L, 400) }
        assertEquals(0, fires(d, reps))
        // And a movement three times too big on the gesture's own axis is something else too.
        assertEquals(0, fires(CustomGestureDetector(listOf(g)), still(30_000, 600) + look(30_600, yaw = 120f) + still(31_500, 600)))
    }

    @Test fun `a second recording teaches a different way of doing the same gesture`() {
        val g = CustomHeadGesture.record("Look left", HeadphoneAction.LOG_SET.key, look(0)).copy(threshold = 0.40f)
        // Some days it comes out as a look one way and then the other.
        val lazy = { from: Long -> look(from, bothWays = true, ms = 1300) }
        assertEquals("too different from the one recording", 0, fires(CustomGestureDetector(listOf(g)), still(5000, 600) + lazy(5600) + still(6900, 600)))

        val taught = g.withExample(lazy(0))
        assertEquals(2, taught.templates.size)
        assertEquals(1, fires(CustomGestureDetector(listOf(taught)), still(5000, 600) + lazy(5600) + still(6900, 600)))
        assertEquals("the first way still works", 1, fires(CustomGestureDetector(listOf(taught)), still(5000, 600) + look(5600) + still(6500, 600)))
    }

    @Test fun `the threshold is set from how much your own recordings differ`() {
        val g = CustomHeadGesture.record("Look left", HeadphoneAction.LOG_SET.key, look(0))
        val tight = g.withExample(look(0, yaw = 27f))
        val loose = g.withExample(look(0, bothWays = true, ms = 1300))
        assertTrue("near-identical recordings make a strict gesture: ${tight.threshold}", tight.threshold <= 0.45f)
        assertTrue("varied recordings make a looser one: ${loose.threshold} vs ${tight.threshold}", loose.threshold > tight.threshold)
        assertTrue(loose.threshold in CustomHeadGesture.MIN_THRESHOLD..CustomHeadGesture.MAX_THRESHOLD)
        assertNull(g.spread())
        assertNotNull(loose.spread())
    }

    @Test fun `recordings are capped, the oldest making way`() {
        var g = CustomHeadGesture.record("Look left", HeadphoneAction.LOG_SET.key, look(0))
        repeat(CustomHeadGesture.MAX_EXAMPLES + 3) { g = g.withExample(look(0, yaw = 24f + it)) }
        assertEquals(CustomHeadGesture.MAX_EXAMPLES, g.examples.size)
    }

    @Test fun `using a gesture counts it and a confident match pulls the template towards how you do it`() {
        val g = CustomHeadGesture.record("Look left", HeadphoneAction.LOG_SET.key, look(0)).copy(threshold = 0.6f)
        val d = CustomGestureDetector(listOf(g))
        // A slightly different habit: a little slower on the way back.
        val habit = { from: Long -> look(from, skew = 1.25f, ms = 1000) }
        assertEquals(1, fires(d, still(5000, 600) + habit(5600) + still(6600, 600)))
        val match = d.lastMatch!!
        val learned = g.reinforced(match)
        assertEquals(1, learned.matches)
        assertEquals(g.id, learned.id)

        val before = CustomGestureDetector.distance(match.candidate, g.primary)!!.first
        val after = CustomGestureDetector.distance(match.candidate, learned.primary)!!.first
        assertTrue("closer after learning: $before -> $after", after < before)

        // A marginal match is counted but never learned from.
        val marginal = app.liftodroid.sensor.gesture.GestureMatch(g, g.threshold * 0.95f, match.candidate)
        val counted = g.reinforced(marginal)
        assertEquals(1, counted.matches)
        assertEquals(g.yawSeries, counted.yawSeries)
    }

    @Test fun `a gesture with its recordings survives a round trip through JSON, and old ones still load`() {
        val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
        val g = CustomHeadGesture.record("Look left", HeadphoneAction.LOG_SET.key, look(0)).withExample(look(0, yaw = 30f)).copy(matches = 7)
        val text = json.encodeToString(kotlinx.serialization.builtins.ListSerializer(CustomHeadGesture.serializer()), listOf(g))
        assertEquals(listOf(g), json.decodeFromString(kotlinx.serialization.builtins.ListSerializer(CustomHeadGesture.serializer()), text))
        // Saved before recordings and match counts existed.
        val old = json.decodeFromString(CustomHeadGesture.serializer(), """{"id":"x","name":"Old","yawSeries":[0.0,1.0],"yawSpan":20.0}""")
        assertTrue(old.examples.isEmpty())
        assertEquals(0, old.matches)
    }
}
