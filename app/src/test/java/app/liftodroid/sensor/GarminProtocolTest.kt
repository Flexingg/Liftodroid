package app.liftodroid.sensor

import app.liftodroid.sensor.garmin.CobsCodec
import app.liftodroid.sensor.garmin.GarminConstants
import app.liftodroid.sensor.garmin.GarminCrc16
import app.liftodroid.sensor.garmin.GarminMetrics
import app.liftodroid.sensor.garmin.Gfdi
import app.liftodroid.sensor.garmin.Mlr
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class GarminProtocolTest {

    @Test
    fun testCrcKnownValues() {
        assertEquals(0x0000, GarminCrc16.compute(byteArrayOf()))
        assertEquals(0x0000, GarminCrc16.compute(byteArrayOf(0)))
        assertEquals(12480, GarminCrc16.compute("A".toByteArray()))
        assertEquals(16448, GarminCrc16.compute(byteArrayOf(0xFF.toByte())))
        assertEquals(62291, GarminCrc16.compute("Hello".toByteArray()))
        assertEquals(0x0000, GarminCrc16.compute(ByteArray(10)))

        val range256 = ByteArray(256) { it.toByte() }
        assertEquals(0xBAD3, GarminCrc16.compute(range256))
    }

    @Test
    fun testCrcIncrementalVsSingle() {
        val data = "The quick brown fox jumps over the lazy dog".toByteArray()
        val full = GarminCrc16.compute(data)

        val part1 = "The quick ".toByteArray()
        val part2 = "brown fox ".toByteArray()
        val part3 = "jumps over the lazy dog".toByteArray()

        var incremental = GarminCrc16.compute(part1, initialCrc = 0)
        incremental = GarminCrc16.compute(part2, initialCrc = incremental)
        incremental = GarminCrc16.compute(part3, initialCrc = incremental)

        assertEquals(full, incremental)
    }

    @Test
    fun testCobsRoundTrip() {
        val testCases = listOf(
            byteArrayOf(0),
            "Hello".toByteArray(),
            "Hello\u0000World".toByteArray(Charsets.ISO_8859_1),
            byteArrayOf(0, 0, 0),
            byteArrayOf(1, 2, 3, 0xFF.toByte(), 0xFE.toByte()),
            ByteArray(256) { it.toByte() },
            ByteArray(512) { 'A'.code.toByte() }
        )

        for (data in testCases) {
            val encoded = CobsCodec.encode(data)
            assertEquals(0.toByte(), encoded[0])
            assertEquals(0.toByte(), encoded[encoded.size - 1])

            val codec = CobsCodec()
            val decoded = codec.receivedBytes(encoded)
            assertNotNull(decoded)
            assertArrayEquals(data, decoded)
        }
    }

    @Test
    fun testHeartRateParser() {
        val hr = GarminMetrics.parseHeartRate(byteArrayOf(0, 72, 55))
        assertNotNull(hr)
        assertEquals(72, hr!!.bpm)
        assertEquals(55, hr.restingBpm)

        val zeroResting = GarminMetrics.parseHeartRate(byteArrayOf(0, 72, 0))
        assertNotNull(zeroResting)
        assertEquals(72, zeroResting!!.bpm)
        assertEquals(null, zeroResting.restingBpm)
    }

    @Test
    fun testAccelerometerParserHardwareVectors() {
        fun hexToBytes(hex: String): ByteArray {
            val len = hex.length
            val data = ByteArray(len / 2)
            var i = 0
            while (i < len) {
                data[i / 2] = ((Character.digit(hex[i], 16) shl 4) + Character.digit(hex[i + 1], 16)).toByte()
                i += 2
            }
            return data
        }

        // Test vector 1: Flat on desk face up (captured from real Garmin Fenix / Venu)
        // 104f71000000010f00fd1ff002e0ff021f (sliced off first byte 0x10)
        val flatFaceUp = hexToBytes("104f71000000010f00fd1ff002e0ff021f").copyOfRange(1, 17)
        val p1 = GarminMetrics.parseAccelerometer(flatFaceUp)
        assertNotNull(p1)
        assertEquals(3, p1!!.samples.size)
        assertEquals(0x714F, p1.timestampMs)
        val s0 = p1.samples[0]
        assertEquals(0.0f, s0.xG, 0.01f)
        assertEquals(-0.996f, s0.zG, 0.01f)
        assertTrue(s0.magnitudeG in 0.95f..1.05f)

        // Test vector 2: Flat on desk face down
        val flatFaceDown = hexToBytes("10a16604d0ff015100fe0f1005f0fffe10").copyOfRange(1, 17)
        val p2 = GarminMetrics.parseAccelerometer(flatFaceDown)
        assertNotNull(p2)
        val sDown = p2!!.samples[0]
        assertTrue(abs(sDown.xG) < 0.05f)
        assertTrue(abs(sDown.yG) < 0.05f)
        assertEquals(1.004f, sDown.zG, 0.01f)
        assertTrue(sDown.magnitudeG in 0.95f..1.05f)
    }

    @Test
    fun testMlrAndGfdiBuilders() {
        val closeAll = Mlr.buildCloseAllRequest()
        assertEquals(12, closeAll.size)

        val regGfdi = Mlr.buildRegisterMlRequest(1)
        assertEquals(12, regGfdi.size)

        val ack = Gfdi.buildStatusAck(5024)
        val msg = Gfdi.parseMessage(ack)
        assertNotNull(msg)
        assertEquals(GarminConstants.Message.RESPONSE, msg!!.type)
    }
}
