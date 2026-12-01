package app.liftodroid.sensor.engine

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * 1D Dynamic Time Warping (DTW) implementation with Sakoe-Chiba band optimization.
 * Measures temporal and morphological similarity between two motion sequences
 * (e.g. current candidate vs user's personal exercise signature template).
 */
object DynamicTimeWarping {

    /**
     * Resamples an arbitrary-length float series into a normalized fixed-length array (e.g. N = 50 samples)
     * using linear interpolation.
     */
    fun resample(series: FloatArray, targetLength: Int = 50): FloatArray {
        if (series.isEmpty()) return FloatArray(targetLength)
        if (series.size == 1) return FloatArray(targetLength) { series[0] }
        if (series.size == targetLength) return series.copyOf()

        val result = FloatArray(targetLength)
        val step = (series.size - 1).toFloat() / (targetLength - 1).toFloat()

        for (i in 0 until targetLength) {
            val srcIndex = i * step
            val lowIndex = srcIndex.toInt()
            val highIndex = min(lowIndex + 1, series.size - 1)
            val fraction = srcIndex - lowIndex
            result[i] = series[lowIndex] * (1f - fraction) + series[highIndex] * fraction
        }
        return result
    }

    /**
     * Z-score normalizes a sequence so that differences in amplitude / gain don't dominate shape.
     */
    fun zNormalize(series: FloatArray): FloatArray {
        if (series.isEmpty()) return series
        var sum = 0f
        for (v in series) sum += v
        val mean = sum / series.size

        var varianceSum = 0f
        for (v in series) {
            val diff = v - mean
            varianceSum += diff * diff
        }
        val stdDev = kotlin.math.sqrt(varianceSum / series.size)
        if (stdDev < 1e-5f) return FloatArray(series.size) // Flat line

        val normalized = FloatArray(series.size)
        for (i in series.indices) {
            normalized[i] = (series[i] - mean) / stdDev
        }
        return normalized
    }

    /**
     * Computes the normalized DTW distance between two series.
     * Lower distance means higher similarity.
     *
     * @param windowRatio Window constraint for Sakoe-Chiba band (default 15% of length).
     * @return Distance score where 0.0 is an exact shape match.
     */
    fun computeDistance(
        s1: FloatArray,
        s2: FloatArray,
        windowRatio: Float = 0.20f,
    ): Float {
        val n = s1.size
        val m = s2.size
        if (n == 0 || m == 0) return Float.MAX_VALUE

        val w = max((n * windowRatio).toInt(), abs(n - m))

        // Allocate DP table with infinity
        val dtw = Array(n + 1) { FloatArray(m + 1) { Float.POSITIVE_INFINITY } }
        dtw[0][0] = 0f

        for (i in 1..n) {
            val jStart = max(1, i - w)
            val jEnd = min(m, i + w)
            for (j in jStart..jEnd) {
                val cost = abs(s1[i - 1] - s2[j - 1])
                val minPrev = min(dtw[i - 1][j], min(dtw[i][j - 1], dtw[i - 1][j - 1]))
                dtw[i][j] = cost + minPrev
            }
        }

        val totalCost = dtw[n][m]
        return if (totalCost.isInfinite()) Float.MAX_VALUE else totalCost / (n + m)
    }

    /**
     * Converts a DTW distance into a confidence score between 0.0 and 1.0.
     *
     * @param distance Computed DTW distance.
     * @param sensitivity Controls the slope of the sigmoid / decay curve.
     */
    fun distanceToConfidence(distance: Float, sensitivity: Float = 1.8f): Float {
        if (distance >= Float.MAX_VALUE) return 0f
        return (1f / (1f + distance * sensitivity)).coerceIn(0f, 1f)
    }
}
