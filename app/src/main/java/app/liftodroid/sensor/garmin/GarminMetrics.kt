package app.liftodroid.sensor.garmin

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

/**
 * Metric models and parsers for Garmin real-time streams.
 */
object GarminMetrics {

    data class HeartRate(
        val bpm: Int,
        val restingBpm: Int? = null,
    )

    data class AccelSample(
        val xCounts: Int,
        val yCounts: Int,
        val zCounts: Int,
    ) {
        val xG: Float get() = xCounts / 256.0f
        val yG: Float get() = yCounts / 256.0f
        val zG: Float get() = zCounts / 256.0f
        val magnitudeG: Float get() = sqrt(xG * xG + yG * yG + zG * zG)
    }

    data class AccelPacket(
        val timestampMs: Int,
        val samples: List<AccelSample>,
    )

    /**
     * Parses real-time heart rate payload (service payload after MLR routing byte).
     * Format: [padding, bpm, resting_bpm]
     */
    fun parseHeartRate(data: ByteArray): HeartRate? {
        if (data.size < 3) return null
        val bpm = data[1].toInt() and 0xFF
        val resting = data[2].toInt() and 0xFF
        return HeartRate(
            bpm = bpm,
            restingBpm = if (resting > 0) resting else null
        )
    }

    /**
     * Parses real-time accelerometer payload (service payload after MLR routing byte).
     * Format: [timestamp (uint16 LE), 14-byte packed sample block]
     */
    fun parseAccelerometer(data: ByteArray): AccelPacket? {
        if (data.size < 16) return null
        val bb = ByteBuffer.wrap(data, 0, 2).order(ByteOrder.LITTLE_ENDIAN)
        val timestampMs = bb.short.toInt() and 0xFFFF

        val block = data.copyOfRange(2, 16)
        val raw = IntArray(9)
        var outIdx = 0

        for (i in 0 until 4) {
            val b0 = block[3 * i].toInt() and 0xFF
            val b1 = block[3 * i + 1].toInt() and 0xFF
            val b2 = block[3 * i + 2].toInt() and 0xFF

            val v0 = b0 or ((b1 and 0x0F) shl 8)
            val v1 = (b1 ushr 4) or (b2 shl 4)

            raw[outIdx++] = if (v0 >= 2048) v0 - 4096 else v0
            raw[outIdx++] = if (v1 >= 2048) v1 - 4096 else v1
        }

        val b0 = block[12].toInt() and 0xFF
        val b1 = block[13].toInt() and 0xFF
        val v8 = b0 or ((b1 and 0x0F) shl 8)
        raw[8] = if (v8 >= 2048) v8 - 4096 else v8

        val samples = listOf(
            AccelSample(raw[0], raw[1], raw[2]),
            AccelSample(raw[3], raw[4], raw[5]),
            AccelSample(raw[6], raw[7], raw[8])
        )

        return AccelPacket(timestampMs = timestampMs, samples = samples)
    }
}
