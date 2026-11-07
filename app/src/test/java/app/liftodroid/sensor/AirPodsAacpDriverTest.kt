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
        // Verify start has enable flag 0x01
        assertEquals(0x01.toByte(), AirPodsAacpDriver.START_MOTION_PACKET[23])

        assertEquals(0x04.toByte(), AirPodsAacpDriver.STOP_MOTION_PACKET[0])
        assertEquals(0x17.toByte(), AirPodsAacpDriver.STOP_MOTION_PACKET[4])
        // Verify stop has disable flag 0x00
        assertEquals(0x00.toByte(), AirPodsAacpDriver.STOP_MOTION_PACKET[23])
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
}
