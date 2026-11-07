package app.liftodroid.sensor.garmin

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Multi-Link Routing (MLR) framing for Garmin BLE communication.
 */
object Mlr {
    const val CONTROL_HANDLE = 0
    private const val MLR_FLAG = 0x80
    private const val HANDLE_MASK = 0x70
    private const val HANDLE_SHIFT = 4

    sealed interface DecodedPacket {
        data class Data(val handle: Int, val payload: ByteArray) : DecodedPacket {
            /** Service payload starts after the routing byte at index 0 */
            val servicePayload: ByteArray get() = if (payload.size > 1) payload.copyOfRange(1, payload.size) else ByteArray(0)
        }
        data class Control(val type: Byte) : DecodedPacket
        data class RegisterResponse(val service: Int, val status: Int, val handle: Int) : DecodedPacket {
            val isAccepted: Boolean get() = status == 0
        }
    }

    /**
     * Frames a payload for transmission from the Android host to the watch.
     * The host addresses a handle with a bare handle byte.
     */
    fun encodeTx(handle: Int, payload: ByteArray): ByteArray {
        val result = ByteArray(payload.size + 1)
        result[0] = (handle and 0xFF).toByte()
        System.arraycopy(payload, 0, result, 1, payload.size)
        return result
    }

    /**
     * Decodes a raw notification packet received from the watch.
     */
    fun decodePacket(data: ByteArray): DecodedPacket? {
        if (data.isEmpty()) return null
        val b0 = data[0].toInt() and 0xFF

        if ((b0 and MLR_FLAG) != 0) {
            val handle = (b0 and HANDLE_MASK) ushr HANDLE_SHIFT
            return DecodedPacket.Data(handle, data)
        }

        if (b0 != CONTROL_HANDLE || data.size < 2) {
            return if (data.size >= 2) DecodedPacket.Data(b0, data) else null
        }

        val msgType = data[1]
        if (msgType == GarminConstants.RequestType.REGISTER_ML_RESP) {
            if (data.size < 14) return null
            val bb = ByteBuffer.wrap(data, 10, 4).order(ByteOrder.LITTLE_ENDIAN)
            val service = bb.short.toInt() and 0xFFFF
            val status = data[12].toInt() and 0xFF
            val handle = data[13].toInt() and 0xFF
            return DecodedPacket.RegisterResponse(service, status, handle)
        }

        return DecodedPacket.Control(msgType)
    }

    /**
     * Builds the CLOSE_ALL request: <bhqb (12 bytes)
     * [RequestType.CLOSE_ALL_REQ (byte), 0 (short), CLIENT_ID (long), 0 (byte)]
     */
    fun buildCloseAllRequest(clientId: Long = GarminConstants.CLIENT_ID): ByteArray {
        val bb = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN)
        bb.put(GarminConstants.RequestType.CLOSE_ALL_REQ)
        bb.putShort(0)
        bb.putLong(clientId)
        bb.put(0.toByte())
        return bb.array()
    }

    /**
     * Builds the REGISTER_ML request: <bqhb (12 bytes)
     * [RequestType.REGISTER_ML_REQ (byte), CLIENT_ID (long), service_code (short), 0 (byte)]
     */
    fun buildRegisterMlRequest(serviceCode: Int, clientId: Long = GarminConstants.CLIENT_ID): ByteArray {
        val bb = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN)
        bb.put(GarminConstants.RequestType.REGISTER_ML_REQ)
        bb.putLong(clientId)
        bb.putShort(serviceCode.toShort())
        bb.put(0.toByte())
        return bb.array()
    }

    /**
     * Splits a payload into chunks suitable for BLE writes (taking into account the 1-byte MLR header).
     */
    fun fragment(payload: ByteArray, maxChunk: Int): List<ByteArray> {
        val bodySize = (maxChunk - 1).coerceAtLeast(1)
        val result = mutableListOf<ByteArray>()
        var offset = 0
        while (offset < payload.size) {
            val chunkLen = (payload.size - offset).coerceAtMost(bodySize)
            val chunk = ByteArray(chunkLen)
            System.arraycopy(payload, offset, chunk, 0, chunkLen)
            result.add(chunk)
            offset += chunkLen
        }
        if (result.isEmpty()) result.add(ByteArray(0))
        return result
    }
}
