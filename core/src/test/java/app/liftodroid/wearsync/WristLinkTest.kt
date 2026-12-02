package app.liftodroid.wearsync

import app.liftodroid.sensor.engine.ChannelModel
import app.liftodroid.sensor.engine.ExerciseMotionModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WristLinkTest {
    @Test fun batchRoundTrips() {
        val s = List(10) { WristSample(1_700_000_000_000L + it * 20L, 1f + it * 0.01f, -30f + it, 12.5f) }
        val back = WristBatch.decode(WristBatch(142, s).encode())!!
        assertEquals(142, back.heartRate)
        assertEquals(s, back.samples)
    }

    @Test fun batchWithoutHeartRateOrSamples() {
        val back = WristBatch.decode(WristBatch(null, emptyList()).encode())!!
        assertNull(back.heartRate)
        assertEquals(0, back.samples.size)
        assertNull(WristBatch.decode(byteArrayOf(9, 9)))
    }

    private fun ch(sets: Int, frac: Float = 0.5f) = ChannelModel(amp = 1f, frac = frac, sets = sets)

    @Test fun mergeTakesBetterTrainedWristChannelsOnly() {
        val phone = ExerciseMotionModel(
            name = "Curl", active = "airpods:pitch", totalSets = 9,
            channels = mapOf("airpods:pitch" to ch(9), "ble:pitch" to ch(2, 0.4f)),
        )
        val watch = ExerciseMotionModel(name = "Curl", active = "ble:pitch", totalSets = 6, channels = mapOf("ble:pitch" to ch(6, 0.6f)))
        val merged = MotionModelSync.merge(phone, watch)!!
        assertEquals(0.6f, merged.channels["ble:pitch"]!!.frac)
        assertEquals(ch(9), merged.channels["airpods:pitch"])
        assertEquals("airpods:pitch", merged.active) // the phone keeps its own choice
        // And back: the watch only ever sees wrist channels, and nothing new means no change.
        assertNull(MotionModelSync.merge(watch, merged))
    }

    @Test fun mergeIntoNothingKeepsOnlyTheWrist() {
        val phone = ExerciseMotionModel(name = "Bench", active = "airpods:vertical", channels = mapOf("airpods:vertical" to ch(5), "ble:vertical" to ch(3)))
        val onWatch = MotionModelSync.merge(null, phone)!!
        assertEquals(setOf("ble:vertical"), onWatch.channels.keys)
        assertNull(onWatch.active)
        assertNull(MotionModelSync.merge(null, ExerciseMotionModel(name = "Squat", channels = mapOf("airpods:vertical" to ch(5)))))
    }
}
