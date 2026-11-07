package app.liftodroid.sensor

import app.liftodroid.sensor.engine.DynamicTimeWarping
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DynamicTimeWarpingTest {

    @Test
    fun testResample_interpolatesToTargetLength() {
        val original = floatArrayOf(0f, 10f, 20f)
        val resampled = DynamicTimeWarping.resample(original, targetLength = 5)

        assertEquals(5, resampled.size)
        assertEquals(0f, resampled[0], 0.001f)
        assertEquals(5f, resampled[1], 0.001f)
        assertEquals(10f, resampled[2], 0.001f)
        assertEquals(15f, resampled[3], 0.001f)
        assertEquals(20f, resampled[4], 0.001f)
    }

    @Test
    fun testZNormalize_zeroMeanUnitVariance() {
        val series = floatArrayOf(2f, 4f, 6f, 8f)
        val normalized = DynamicTimeWarping.zNormalize(series)

        var sum = 0f
        for (v in normalized) sum += v
        assertEquals(0f, sum / normalized.size, 0.001f)
    }

    @Test
    fun testComputeDistance_identicalSeries_returnsZero() {
        val s1 = floatArrayOf(1f, 2f, 3f, 4f, 5f)
        val s2 = floatArrayOf(1f, 2f, 3f, 4f, 5f)

        val dist = DynamicTimeWarping.computeDistance(s1, s2)
        assertEquals(0f, dist, 0.0001f)

        val conf = DynamicTimeWarping.distanceToConfidence(dist)
        assertEquals(1.0f, conf, 0.001f)
    }

    @Test
    fun testComputeDistance_differentShapes_returnsSignificantDistance() {
        // Curve 1: downward dip (squat profile)
        val squat = floatArrayOf(0f, -1f, -2f, -1f, 0f)
        // Curve 2: upward peak
        val peak = floatArrayOf(0f, 1f, 2f, 1f, 0f)

        val dist = DynamicTimeWarping.computeDistance(squat, peak)
        assertTrue(dist >= 0.8f)

        val conf = DynamicTimeWarping.distanceToConfidence(dist)
        assertTrue(conf < 0.5f)
    }
}
