package app.liftodroid.sensor

import app.liftodroid.sensor.airpods.AirPodsAacpDriver
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AirPodsAacpDriverTest {

    @Test
    fun testParsePacket_validMotionFrame() {
        // Construct a synthetic AAP motion report (length 56)
        val packet = ByteArray(56)
        packet[0] = 0x04
        packet[1] = 0x00
        packet[2] = 0x04
        packet[3] = 0x00

        // Opcode 0x0017 in little endian
        packet[4] = 0x17
        packet[5] = 0x00

        val buffer = ByteBuffer.wrap(packet).order(ByteOrder.LITTLE_ENDIAN)

        // Set orientation values:
        // o1 = 0
        // o2 = 8000, o3 = 8000 -> pitch = ((8000 + 8000) / 2 / 32000) * 180 = (8000/32000)*180 = 45 degrees
        // yaw = ((8000 - 8000) / 2 / 32000) * 180 = 0 degrees
        buffer.putShort(41, 0.toShort())
        buffer.putShort(43, 8000.toShort())
        buffer.putShort(45, 8000.toShort())

        // Set acceleration: ay = 1200 -> 1.2 m/s^2
        buffer.putShort(47, 50.toShort())
        buffer.putShort(49, 1200.toShort())
        buffer.putShort(51, 9800.toShort())

        val sample = AirPodsAacpDriver.parsePacket(packet, packet.size, 1000L)
        assertNotNull(sample)
        assertEquals(1000L, sample!!.timestampMs)
        assertEquals(45f, sample.pitchDeg, 0.1f)
        assertEquals(0f, sample.yawDeg, 0.1f)
        assertEquals(1.2f, sample.verticalAccel, 0.01f)
    }

    @Test
    fun testParsePacket_invalidPrefix_returnsNull() {
        val packet = ByteArray(56)
        packet[0] = 0x01 // Wrong magic prefix
        val sample = AirPodsAacpDriver.parsePacket(packet, packet.size)
        assertNull(sample)
    }

    @Test
    fun testParsePacket_wrongOpcode_returnsNull() {
        val packet = ByteArray(56)
        packet[0] = 0x04
        packet[1] = 0x00
        packet[2] = 0x04
        packet[3] = 0x00
        packet[4] = 0x09 // Opcode 0x09 (ANC toggle) instead of 0x17
        packet[5] = 0x00

        val sample = AirPodsAacpDriver.parsePacket(packet, packet.size)
        assertNull(sample)
    }

    @Test
    fun testStartAndStopPackets_correctOpcode() {
        assertEquals(0x04.toByte(), AirPodsAacpDriver.START_MOTION_PACKET[0])
        assertEquals(0x17.toByte(), AirPodsAacpDriver.START_MOTION_PACKET[4])
        // Verify start has 40,000 µs interval (0x00009C40 -> bytes 23..24 are 0x40, 0x9C)
        assertEquals(0x40.toByte(), AirPodsAacpDriver.START_MOTION_PACKET[23])
        assertEquals(0x9C.toByte(), AirPodsAacpDriver.START_MOTION_PACKET[24])

        assertEquals(0x04.toByte(), AirPodsAacpDriver.STOP_MOTION_PACKET[0])
        assertEquals(0x17.toByte(), AirPodsAacpDriver.STOP_MOTION_PACKET[4])
        // Verify stop has 0 µs interval
        assertEquals(0x00.toByte(), AirPodsAacpDriver.STOP_MOTION_PACKET[23])
        assertEquals(0x00.toByte(), AirPodsAacpDriver.STOP_MOTION_PACKET[24])
    }

    @Test
    fun testParsePacket_remoteHidDevmotionFrame() {
        val packet = ByteArray(40)
        // Subpacket header for device 7 (devmotion6): 0x07, 0x05
        packet[4] = 0x07
        packet[5] = 0x05

        val buffer = ByteBuffer.wrap(packet).order(ByteOrder.LITTLE_ENDIAN)
        // pos = 4 + 6 = 10
        buffer.putShort(10, 0.toShort()) // o1
        buffer.putShort(12, 16000.toShort()) // o2
        buffer.putShort(14, 16000.toShort()) // o3 -> pitch = 90 deg, yaw = 0 deg
        buffer.putShort(16, 0.toShort()) // ax
        buffer.putShort(18, 980.toShort()) // ay -> 0.98g
        buffer.putShort(20, 0.toShort()) // az

        val sample = AirPodsAacpDriver.parsePacket(packet, packet.size, 2000L)
        assertNotNull(sample)
        assertEquals(2000L, sample!!.timestampMs)
        assertEquals(90f, sample.pitchDeg, 0.1f)
        assertEquals(0f, sample.yawDeg, 0.1f)
        assertEquals(0.98f, sample.verticalAccel, 0.01f)
    }

    @Test
    fun testParsePacket_airPods5_58BytePayloadFastPath() {
        // Construct full packet wrapping a 58-byte payload inside protobuf tag `1A 3A`
        val payload = ByteArray(58)
        val buffer = ByteBuffer.wrap(payload).order(ByteOrder.LITTLE_ENDIAN)
        buffer.putShort(20, 0.toShort()) // o1
        buffer.putShort(22, 16000.toShort()) // o2
        buffer.putShort(24, 16000.toShort()) // o3 -> pitch = 90 deg
        buffer.putShort(26, 100.toShort()) // ax
        buffer.putShort(28, 200.toShort()) // ay
        buffer.putShort(30, 980.toShort()) // az (vertical) -> 0.98g

        val packet = byteArrayOf(
            0x04, 0x00, 0x04, 0x00, 0x17, 0x00,
            0x00, 0x00, 0x10, 0x00,
            0x42, 0x00,
            0x08, 0x01,
            0x3A, 0x3E,
            0x08, 0x4F, // CMA_COMMAND (79)
            0x1A, 0x3A // Tag 0x1A, length 58 (0x3A)
        ) + payload

        val sample = AirPodsAacpDriver.parsePacket(packet, packet.size, 3000L)
        assertNotNull(sample)
        assertEquals(3000L, sample!!.timestampMs)
        assertEquals(90f, sample.pitchDeg, 0.1f)
        assertEquals(0f, sample.yawDeg, 0.1f)
        assertEquals(0.98f, sample.verticalAccel, 0.01f)
        assertEquals(0.98f, sample.accelZ, 0.01f)
    }

    @Test
    fun testDecode58BytePayload_direct() {
        val payload = ByteArray(58)
        val buffer = ByteBuffer.wrap(payload).order(ByteOrder.LITTLE_ENDIAN)
        buffer.putShort(20, 3200.toShort()) // o1 -> roll = 18 deg
        buffer.putShort(22, 8000.toShort()) // o2
        buffer.putShort(24, 0.toShort())    // o3 -> pitch = 22.5 deg, yaw = 22.5 deg
        buffer.putShort(26, 50.toShort())
        buffer.putShort(28, 150.toShort())
        buffer.putShort(30, 1200.toShort()) // az -> 1.2g

        val sample = AirPodsAacpDriver.decode58BytePayload(payload, 4000L)
        assertNotNull(sample)
        assertEquals(4000L, sample!!.timestampMs)
        assertEquals(22.5f, sample.pitchDeg, 0.1f)
        assertEquals(22.5f, sample.yawDeg, 0.1f)
        assertEquals(18f, sample.rollDeg, 0.1f)
        assertEquals(1.2f, sample.verticalAccel, 0.01f)
    }

    @Test
    fun testInitPackets_matchLibrePodsAlpha4() {
        // connectService4: starts with 00 00 04 00 01 00 03 00
        assertEquals(0x00.toByte(), AirPodsAacpDriver.CONNECT_SERVICE_4[0])
        assertEquals(0x04.toByte(), AirPodsAacpDriver.CONNECT_SERVICE_4[2])
        assertEquals(0x01.toByte(), AirPodsAacpDriver.CONNECT_SERVICE_4[4])
        assertEquals(0x03.toByte(), AirPodsAacpDriver.CONNECT_SERVICE_4[6])

        // sourceFeatureCapabilities: opcode 0x4D, payload starts with 0xD7
        assertEquals(0x4D.toByte(), AirPodsAacpDriver.SOURCE_FEATURE_CAPABILITIES[4])
        assertEquals(0xD7.toByte(), AirPodsAacpDriver.SOURCE_FEATURE_CAPABILITIES[6])

        // notificationRequest: opcode 0x0F
        assertEquals(0x0F.toByte(), AirPodsAacpDriver.NOTIFICATION_REQUEST[4])

        // countryCode: opcode 0x29
        assertEquals(0x29.toByte(), AirPodsAacpDriver.COUNTRY_CODE[4])

        // requestMagicKeys: opcode 0x30, payload 0x05
        assertEquals(0x30.toByte(), AirPodsAacpDriver.REQUEST_MAGIC_KEYS[4])
        assertEquals(0x05.toByte(), AirPodsAacpDriver.REQUEST_MAGIC_KEYS[6])

        // AirPods 5 CMA service 79 (0x4F)
        assertEquals(0x4F.toByte(), AirPodsAacpDriver.START_MOTION_AIRPODS_5_CMA[17])
    }

    @Test
    fun testDescribePacket_earDetection() {
        val driver = AirPodsAacpDriver()
        // In-ear: Left=0 (in-ear), Right=0 (in-ear)
        val inEarPkt = byteArrayOf(0x04, 0x00, 0x04, 0x00, 0x06, 0x00, 0x00, 0x00)
        val descIn = driver.describePacket(inEarPkt, inEarPkt.size)
        assertTrue("Expected In-Ear description, got: $descIn", descIn.contains("In-Ear"))

        // Out-of-ear: Left=1 (out), Right=1 (out)
        val outEarPkt = byteArrayOf(0x04, 0x00, 0x04, 0x00, 0x06, 0x00, 0x01, 0x01)
        val descOut = driver.describePacket(outEarPkt, outEarPkt.size)
        assertTrue("Expected Out-of-ear description, got: $descOut", descOut.contains("Out-of-ear"))
    }

    @Test
    fun testParseAllPackets_extractsMultipleSamples() {
        val driver = AirPodsAacpDriver()

        fun make58BytePayload(vertG: Short): ByteArray {
            val payload = ByteArray(58)
            val buffer = ByteBuffer.wrap(payload).order(ByteOrder.LITTLE_ENDIAN)
            buffer.putShort(20, 0.toShort())
            buffer.putShort(22, 16000.toShort())
            buffer.putShort(24, 16000.toShort()) // 90 deg pitch
            buffer.putShort(30, vertG)           // az
            return byteArrayOf(0x1A, 0x3A) + payload
        }

        val frame1 = make58BytePayload(800)
        val frame2 = make58BytePayload(1200)
        val combined = frame1 + frame2

        val samples = driver.parseAllPackets(combined, combined.size, 5000L)
        assertEquals(2, samples.size)
        assertEquals(0.8f, samples[0].verticalAccel, 0.01f)
        assertEquals(1.2f, samples[1].verticalAccel, 0.01f)
    }
}

