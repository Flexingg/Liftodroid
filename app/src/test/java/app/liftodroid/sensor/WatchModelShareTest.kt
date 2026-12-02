package app.liftodroid.sensor

import androidx.test.core.app.ApplicationProvider
import app.liftodroid.sensor.engine.ChannelModel
import app.liftodroid.sensor.engine.ExerciseMotionModel
import app.liftodroid.sensor.hub.MotionSensorManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Companion mode, phase C: what the watch learns about a lift's wrist signals lands in the phone's model. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WatchModelShareTest {
    private fun ch(sets: Int, frac: Float) = ChannelModel(amp = 1f, frac = frac, sets = sets)

    @Test fun watchModelMergesIntoPhoneModel() {
        val m = MotionSensorManager(ApplicationProvider.getApplicationContext(), CoroutineScope(SupervisorJob() + Dispatchers.Unconfined))
        m.saveModel(ExerciseMotionModel(name = "Barbell Curl", active = "airpods:pitch",
            channels = mapOf("airpods:pitch" to ch(8, 0.5f), "ble:pitch" to ch(1, 0.3f))))
        val edits = m.modelsEdited.value
        m.applyShared(ExerciseMotionModel(name = "barbell curl", active = "ble:pitch", channels = mapOf("ble:pitch" to ch(5, 0.55f))))
        val after = m.model("Barbell Curl")!!
        assertEquals(0.55f, after.channels["ble:pitch"]!!.frac)
        assertEquals("airpods:pitch", after.active)
        assertEquals(edits + 1, m.modelsEdited.value) // the live tracker re-reads it

        // A lift the phone hasn't seen: taken as is (wrist only).
        m.applyShared(ExerciseMotionModel(name = "Lateral Raise", active = "ble:roll", channels = mapOf("ble:roll" to ch(4, 0.5f))))
        assertEquals("ble:roll", m.model("Lateral Raise")!!.active)
    }
}
