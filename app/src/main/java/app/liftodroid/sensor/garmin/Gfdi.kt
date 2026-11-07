package app.liftodroid.sensor.garmin

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.util.TimeZone

/**
 * Garmin Fitness Device Interface (GFDI) packet framing, parsing, and building.
 */
object Gfdi {
    /** 1990-01-01 00:00:00 UTC epoch offset in seconds */
    const val GARMIN_EPOCH_OFFSET_SEC = 631065600L

    data class Message(
        val type: Int,
        val payload: ByteArray,
        val raw: ByteArray,
    )

    data class DeviceInfo(
        val protocolVersion: Int,
        val productNumber: Int,
        val unitNumber: Long,
        val softwareVersion: Int,
        val maxPacketSize: Int,
        val bluetoothName: String,
        val deviceName: String,
        val deviceModel: String,
    ) {
        val firmware: String get() = "${softwareVersion / 100}.${(softwareVersion % 100).toString().padStart(2, '0')}"
    }

    /**
     * Builds a GFDI frame: packet_size (uint16 LE) + message_type (uint16 LE) + payload + crc16 (uint16 LE).
     */
    fun buildFrame(messageType: Int, payload: ByteArray): ByteArray {
        val packetSize = 2 + 2 + payload.size + 2
        val body = ByteArray(4 + payload.size)
        val bb = ByteBuffer.wrap(body).order(ByteOrder.LITTLE_ENDIAN)
        bb.putShort(packetSize.toShort())
        bb.putShort(messageType.toShort())
        bb.put(payload)

        val crc = GarminCrc16.compute(body)
        val full = ByteArray(body.size + 2)
        System.arraycopy(body, 0, full, 0, body.size)
        full[full.size - 2] = (crc and 0xFF).toByte()
        full[full.size - 1] = ((crc ushr 8) and 0xFF).toByte()
        return full
    }

    /**
     * Builds a simple status ACK (type 5000, status=0) for a received message type.
     */
    fun buildStatusAck(refMessageType: Int): ByteArray {
        val payload = ByteArray(3)
        val bb = ByteBuffer.wrap(payload).order(ByteOrder.LITTLE_ENDIAN)
        bb.putShort(refMessageType.toShort())
        bb.put(0.toByte())
        return buildFrame(GarminConstants.Message.RESPONSE, payload)
    }

    /**
     * Builds a response to the watch's CURRENT_TIME_REQUEST (5052).
     */
    fun buildTimeResponse(nowEpochSec: Long = System.currentTimeMillis() / 1000L): ByteArray {
        val garminTs = (nowEpochSec - GARMIN_EPOCH_OFFSET_SEC).toInt()
        val tz = TimeZone.getDefault()
        val utcOffsetSec = tz.getOffset(System.currentTimeMillis()) / 1000

        val payload = ByteArray(23)
        val bb = ByteBuffer.wrap(payload).order(ByteOrder.LITTLE_ENDIAN)
        bb.putShort(GarminConstants.Message.CURRENT_TIME_REQUEST.toShort())
        bb.put(0.toByte()) // status = ACK
        bb.putInt(0) // referenceID
        bb.putInt(garminTs)
        bb.putInt(utcOffsetSec)
        bb.putInt(0) // dstEnd
        bb.putInt(0) // dstStart
        return buildFrame(GarminConstants.Message.RESPONSE, payload)
    }

    /**
     * Builds a SYSTEM_EVENT (type 5030) message.
     */
    fun buildSystemEvent(eventType: Int, value: Int = 0): ByteArray {
        val payload = byteArrayOf(eventType.toByte(), value.toByte())
        return buildFrame(GarminConstants.Message.SYSTEM_EVENT, payload)
    }

    /**
     * Parses a decoded COBS message into a GFDI message.
     */
    fun parseMessage(frame: ByteArray): Message? {
        if (frame.size < 4) return null
        val bb = ByteBuffer.wrap(frame).order(ByteOrder.LITTLE_ENDIAN)
        val packetSize = bb.short.toInt() and 0xFFFF
        val messageType = bb.short.toInt() and 0xFFFF
        val payload = if (frame.size > 4) frame.copyOfRange(4, frame.size) else ByteArray(0)
        return Message(messageType, payload, frame)
    }

    /**
     * Decodes DEVICE_INFORMATION (5024).
     */
    fun parseDeviceInfo(message: Message): DeviceInfo? {
        val payload = message.payload
        if (payload.size < 12) return null
        val bb = ByteBuffer.wrap(payload).order(ByteOrder.LITTLE_ENDIAN)
        val protoVer = bb.short.toInt() and 0xFFFF
        val prodNum = bb.short.toInt() and 0xFFFF
        val unitNum = bb.int.toLong() and 0xFFFFFFFFL
        val swVer = bb.short.toInt() and 0xFFFF
        val maxPacket = bb.short.toInt() and 0xFFFF

        var offset = 12
        val (btName, off1) = readPascalString(payload, offset)
        val (devName, off2) = readPascalString(payload, off1)
        val (devModel, _) = readPascalString(payload, off2)

        return DeviceInfo(
            protocolVersion = protoVer,
            productNumber = prodNum,
            unitNumber = unitNum,
            softwareVersion = swVer,
            maxPacketSize = maxPacket,
            bluetoothName = btName,
            deviceName = devName,
            deviceModel = devModel,
        )
    }

    private fun readPascalString(data: ByteArray, offset: Int): Pair<String, Int> {
        if (offset >= data.size) return "" to offset
        val len = data[offset].toInt() and 0xFF
        val start = offset + 1
        val actualLen = len.coerceAtMost((data.size - start).coerceAtLeast(0))
        val str = if (actualLen > 0) String(data, start, actualLen, StandardCharsets.UTF_8) else ""
        return str to (start + len)
    }
}
