package app.liftodroid.sensor

import app.liftodroid.sensor.engine.ChannelId
import app.liftodroid.sensor.engine.ExerciseMotionModel
import app.liftodroid.sensor.engine.ExerciseProfile
import app.liftodroid.sensor.engine.LearnStage
import app.liftodroid.sensor.engine.MotionAxis
import app.liftodroid.sensor.engine.RepLearner
import app.liftodroid.sensor.engine.RepMath
import app.liftodroid.sensor.engine.RepTuning
import app.liftodroid.sensor.engine.SetRecording
import app.liftodroid.sensor.model.HeadMotionSample
import app.liftodroid.sensor.model.SensorSourceType
import kotlinx.serialization.encodeToString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RepLearnerTest {
    private val head = SensorSourceType.AIRPODS
    private val wrist = SensorSourceType.BLUETOOTH_LE
    private val headV = ChannelId(head, MotionAxis.VERTICAL)
    private val headP = ChannelId(head, MotionAxis.PITCH)
    private val wristV = ChannelId(wrist, MotionAxis.VERTICAL)

    private fun record(headSamples: List<HeadMotionSample>?, wristSamples: List<HeadMotionSample>? = null): SetRecording = buildMap {
        for ((src, samples) in listOf(head to headSamples, wrist to wristSamples)) {
            if (samples == null) continue
            for (axis in MotionAxis.entries) put(ChannelId(src, axis), listOf(pointsOf(samples, axis)))
        }
    }

    private fun counted(rec: SetRecording, id: ChannelId, m: ExerciseMotionModel, profile: ExerciseProfile): Int {
        val cm = m.channels[id.key]
        return RepMath.detect(
            rec.getValue(id), id.axis,
            RepTuning(cm?.firstDir?.takeIf { it != 0 } ?: profile.firstDirFor(id), cm?.frac ?: RepTuning.DEFAULT_FRAC, cm?.amp?.takeIf { it > 0f }),
        ).size
    }

    private fun learn(
        m: ExerciseMotionModel, rec: SetRecording, used: ChannelId, detected: Int, confirmed: Int,
        profile: ExerciseProfile = ExerciseProfile.forExercise(m.name), at: Long = 1L,
    ) = RepLearner.learn(m, rec, used, detected, confirmed, 1f, profile::firstDirFor, at)

    @Test fun `a set counted right is remembered as this lift's typical rep`() {
        val rec = record(Signal().apply { still(1000); repeat(5) { squatRep() } }.samples.noisy())
        val r = learn(ExerciseMotionModel("Squat"), rec, headV, detected = 5, confirmed = 5)
        val cm = r.model.channels.getValue(headV.key)
        assertEquals(headV, r.channel)
        assertTrue("typical swing learned: ${cm.amp}", cm.amp > 0.5f)
        assertTrue("rhythm learned: ${cm.periodMs}", cm.periodMs in 2000f..3200f)
        assertEquals(-1, cm.firstDir)
        assertEquals(1, r.model.totalSets)
        assertEquals(LearnStage.LEARNING, r.model.stage)
        assertTrue(r.message, r.message.startsWith("Counted all 5"))
    }

    @Test fun `counting the wrong way round is found and fixed from one corrected set`() {
        // A press starts by going up. Told it starts by going down, the counter comes up one short.
        val rec = record(null, Signal(source = wrist).apply { still(1000); repeat(5) { upFirstRep() } }.samples)
        val wrong = ExerciseProfile.BENCH // down first
        val before = counted(rec, wristV, ExerciseMotionModel("Odd Press"), wrong)
        assertEquals(4, before)

        val r = RepLearner.learn(ExerciseMotionModel("Odd Press"), rec, wristV, before, 5, 1f, wrong::firstDirFor, 1L)
        assertEquals(1, r.model.channels.getValue(wristV.key).firstDir)
        assertEquals("the same set now counts right", 5, counted(rec, wristV, r.model, wrong))
        assertTrue(r.retuned)
    }

    @Test fun `the counter moves to the sensor that actually saw the reps`() {
        // Curls: the head sits still, the wrist does all the work.
        val headSamples = Signal().apply { still(14_000) }.samples.noisy()
        val wristSamples = Signal(source = wrist).apply { still(1000); repeat(5) { upFirstRep() } }.samples.noisy()
        val rec = record(headSamples, wristSamples)

        val r = learn(ExerciseMotionModel("Mystery Lift"), rec, used = headV, detected = 0, confirmed = 5, profile = ExerciseProfile.GENERIC)
        assertEquals(wrist, r.channel?.source)
        assertEquals(wristV.key, r.model.active)
        assertTrue(r.message, r.message.contains("Switching to wrist"))
    }

    @Test fun `on a hinge the head's tilt wins over its up and down`() {
        val samples = Signal().apply { still(1000); repeat(5) { tiltRep(45f) } }.samples.noisy()
        val r = learn(ExerciseMotionModel("Good Morning"), record(samples), used = headV, detected = 0, confirmed = 5)
        assertEquals(headP, r.channel)
    }

    @Test fun `a pinned sensor is never left, whatever the other one saw`() {
        val headSamples = Signal().apply { still(14_000) }.samples.noisy()
        val wristSamples = Signal(source = wrist).apply { still(1000); repeat(5) { upFirstRep() } }.samples
        val pinned = ExerciseMotionModel("Curl", pinnedSource = head.id)
        val r = learn(pinned, record(headSamples, wristSamples), used = headV, detected = 0, confirmed = 5)
        assertTrue("stays on the head: ${r.channel}", r.channel == null || r.channel!!.source == head)
        assertTrue("but still learns the wrist in the background", r.model.channels.getValue(wristV.key).score > 0f)
    }

    @Test fun `undercounting that no setting explains makes the counter more forgiving`() {
        val rec = record(Signal().apply { still(1000); repeat(3) { squatRep() } }.samples)
        val r = learn(ExerciseMotionModel("Squat"), rec, headV, detected = 3, confirmed = 9)
        assertNull("nothing matched, so nothing is in charge yet", r.model.active)
        assertEquals(1, r.model.history.size)
        // The channel had no model yet, so there is nothing to nudge: learning a second time from a model does.
        val seeded = r.model.copy(channels = r.model.channels + (headV.key to r.model.channels.getValue(headV.key).copy(frac = 0.45f)))
        val r2 = learn(seeded, rec, headV, detected = 3, confirmed = 9)
        assertTrue(r2.model.channels.getValue(headV.key).frac < 0.45f)
        assertTrue(r2.message, r2.message.contains("more forgiving"))
    }

    @Test fun `overcounting from small movements is tuned out`() {
        // Six "reps" counted, but two were half-hearted re-grips: the lifter logs four.
        val samples = Signal().apply {
            still(1000); squatRep(0.26f); repeat(4) { squatRep() }; squatRep(0.26f)
        }.samples
        val rec = record(samples)
        val m0 = ExerciseMotionModel("Squat")
        assertEquals(6, counted(rec, headV, m0, ExerciseProfile.SQUAT))
        val r = learn(m0, rec, headV, detected = 6, confirmed = 4)
        assertEquals(4, counted(rec, headV, r.model, ExerciseProfile.SQUAT))
        assertTrue(r.model.channels.getValue(headV.key).frac > 0.45f)
    }

    @Test fun `accuracy and stage follow the logged history`() {
        var m = ExerciseMotionModel("Squat")
        val rec = record(Signal().apply { still(1000); repeat(5) { squatRep() } }.samples)
        repeat(4) { m = learn(m, rec, headV, 5, 5, at = it.toLong()).model }
        assertEquals(100, m.accuracyPct)
        assertEquals(LearnStage.TUNED, m.stage)
        assertEquals(4, m.totalSets)
        assertTrue("reliability grows with every matching set", m.channels.getValue(headV.key).score > 0.6f)

        // A run of misses drags it back to learning.
        repeat(4) { m = learn(m, rec, headV, 3, 5, at = 10L + it).model }
        assertTrue(m.accuracyPct!! < 80)
        assertEquals(LearnStage.LEARNING, m.stage)
        assertEquals(0.5f, m.meanError, 0.6f)
    }

    @Test fun `history is capped`() {
        var m = ExerciseMotionModel("Squat")
        val rec = record(Signal().apply { still(1000); repeat(3) { squatRep() } }.samples)
        repeat(ExerciseMotionModel.KEEP + 12) { m = learn(m, rec, headV, 3, 3, at = it.toLong()).model }
        assertEquals(ExerciseMotionModel.KEEP, m.history.size)
        assertEquals(ExerciseMotionModel.KEEP + 12, m.totalSets)
    }

    @Test fun `a model survives a round trip through JSON`() {
        val rec = record(Signal().apply { still(1000); repeat(5) { squatRep() } }.samples)
        val m = learn(ExerciseMotionModel("Squat", pinnedSource = head.id), rec, headV, 5, 5).model
        val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
        val back = json.decodeFromString<Map<String, ExerciseMotionModel>>(json.encodeToString(mapOf(ExerciseMotionModel.key(m.name) to m)))
        assertEquals(m, back.getValue("squat"))
        assertNotNull(back.getValue("squat").activeChannel)
        assertEquals(head, back.getValue("squat").pinned)
    }
}
