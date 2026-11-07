package app.liftodroid.sensor.garmin

import java.io.ByteArrayOutputStream

/**
 * Consistent Overhead Byte Stuffing (COBS) encoder and decoder for Garmin framing.
 * Garmin frames start and end with 0x00.
 */
class CobsCodec(
    private val bufferTimeoutMs: Long = 1500L,
    private val clock: () -> Long = System::currentTimeMillis
) {
    private val buffer = ByteArrayOutputStream()
    private var lastUpdateMs: Long = 0L
    private var decodedMessage: ByteArray? = null

    @Synchronized
    fun receivedBytes(data: ByteArray): ByteArray? {
        val now = clock()
        if (now - lastUpdateMs > bufferTimeoutMs) {
            reset()
        }
        lastUpdateMs = now

        buffer.write(data, 0, data.size)
        decode()
        return retrieveMessage()
    }

    @Synchronized
    fun reset() {
        decodedMessage = null
        buffer.reset()
    }

    @Synchronized
    fun retrieveMessage(): ByteArray? {
        val res = decodedMessage
        decodedMessage = null
        return res
    }

    private fun decode() {
        if (decodedMessage != null) return
        val raw = buffer.toByteArray()
        if (raw.size < 4) return
        if (raw[0] != 0.toByte() || raw[raw.size - 1] != 0.toByte()) return

        val frame = raw.copyOfRange(1, raw.size - 1)
        val decoded = ByteArrayOutputStream()
        var i = 0
        while (i < frame.size) {
            val code = frame[i].toInt() and 0xFF
            i++
            if (code == 0) break
            val payloadSize = code - 1
            if (i + payloadSize > frame.size) break // Malformed frame
            decoded.write(frame, i, payloadSize)
            i += payloadSize
            if (code != 0xFF && i < frame.size) {
                decoded.write(0)
            }
        }
        decodedMessage = decoded.toByteArray()
        buffer.reset()
    }

    companion object {
        fun encode(data: ByteArray): ByteArray {
            val encoded = ByteArrayOutputStream()
            encoded.write(0x00)

            var startPos = 0
            var lastByteWasZero = false

            while (startPos < data.size) {
                var zeroIndex = startPos
                while (zeroIndex < data.size && data[zeroIndex] != 0.toByte()) {
                    zeroIndex++
                }

                lastByteWasZero = (zeroIndex < data.size)
                var payloadSize = zeroIndex - startPos

                while (payloadSize >= 0xFE) {
                    encoded.write(0xFF)
                    encoded.write(data, startPos, 0xFE)
                    payloadSize -= 0xFE
                    startPos += 0xFE
                }

                encoded.write(payloadSize + 1)
                encoded.write(data, startPos, payloadSize)
                startPos = zeroIndex + 1
            }

            if (lastByteWasZero) {
                encoded.write(0x01)
            }

            encoded.write(0x00)
            return encoded.toByteArray()
        }
    }
}
