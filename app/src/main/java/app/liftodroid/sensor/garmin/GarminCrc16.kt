package app.liftodroid.sensor.garmin

/**
 * Garmin CRC16 algorithm implementation.
 * Uses a custom 16-entry lookup table matching Garmin fitness devices.
 */
object GarminCrc16 {
    val CONSTANTS = intArrayOf(
        0x0000, 0xCC01, 0xD801, 0x1400, 0xF001, 0x3C00, 0x2800, 0xE401,
        0xA001, 0x6C00, 0x7800, 0xB401, 0x5000, 0x9C01, 0x8801, 0x4400
    )

    fun compute(data: ByteArray, offset: Int = 0, length: Int = data.size, initialCrc: Int = 0): Int {
        var crc = initialCrc
        val end = offset + length
        for (i in offset until end) {
            val b = data[i].toInt() and 0xFF
            crc = (((crc ushr 4) and 4095) xor CONSTANTS[crc and 15]) xor CONSTANTS[b and 15]
            crc = (((crc ushr 4) and 4095) xor CONSTANTS[crc and 15]) xor CONSTANTS[(b ushr 4) and 15]
        }
        return crc and 0xFFFF
    }
}
