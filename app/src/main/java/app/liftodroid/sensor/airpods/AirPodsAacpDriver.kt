package app.liftodroid.sensor.airpods

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import android.os.ParcelUuid
import android.util.Log
import app.liftodroid.sensor.model.HeadMotionSample
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Driver communicating with Apple AirPods over Apple Accessory Protocol (AAP / AACP)
 * via Bluetooth Classic L2CAP on PSM 0x1001 (4097), based on LibrePods v2.0.0-alpha.4.
 */
class AirPodsAacpDriver(
    private val device: BluetoothDevice? = null,
    private val onDiagnostics: ((packets: Int, bytes: Int, status: String) -> Unit)? = null,
) {
    companion object {
        private const val TAG = "AirPodsAacpDriver"
        const val AAP_PSM = 0x1001 // Decimal 4097
        const val AAP_UUID_STRING = "74ec2172-0bad-4d01-8f77-997b2be0722a"
        val AAP_UUID: ParcelUuid get() = ParcelUuid.fromString(AAP_UUID_STRING)

        // 1. connectService4 (16 bytes) - initiates AACP service 4 connection
        val CONNECT_SERVICE_4 = byteArrayOf(
            0x00, 0x00, 0x04, 0x00, 0x01, 0x00, 0x03, 0x00,
            0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00
        )

        // 2. sendSourceFeatureCapabilities (14 bytes) - announces host feature capabilities
        val SOURCE_FEATURE_CAPABILITIES = byteArrayOf(
            0x04, 0x00, 0x04, 0x00, 0x4D, 0x00, 0xD7.toByte(), 0x00,
            0x00, 0x00, 0x00, 0x00, 0x00, 0x00
        )

        // 3. sendNotificationRequest (10 bytes) - requests all notifications
        val NOTIFICATION_REQUEST = byteArrayOf(
            0x04, 0x00, 0x04, 0x00, 0x0F, 0x00,
            0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte()
        )

        // 4. sendCountryCode (14 bytes)
        val COUNTRY_CODE = byteArrayOf(
            0x04, 0x00, 0x04, 0x00, 0x29, 0x00, 0x00,
            0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte(),
            0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte()
        )

        // 5. sendRequestMagicKeys (8 bytes) - requests IRK and encryption keys
        val REQUEST_MAGIC_KEYS = byteArrayOf(
            0x04, 0x00, 0x04, 0x00, 0x30, 0x00, 0x05, 0x00
        )

        // AirPods 5 & AirPods 5 WCC: LibrePods 2.0.0-alpha.4 uses SensorServiceType.CMA_COMMAND (79 = 0x4F)
        // Interval: 40ms = 40,000 µs (0x00009C40 LE)
        val START_MOTION_AIRPODS_5_CMA = byteArrayOf(
            0x04, 0x00, 0x04, 0x00, 0x17, 0x00,
            0x00, 0x00, 0x10, 0x00, // Descriptor: SENSOR_DATA_WX (0x00100000)
            0x0F, 0x00,             // Payload length = 15 bytes LE
            0x08, 0x00,             // seq = 0
            0x42, 0x0B,             // service_settings: length 11
            0x08, 0x4F,             // service = CMA_COMMAND (79)
            0x10, 0x02,             // setting = 2
            0x1A, 0x05,             // configuration: length 5
            0x01, 0x40, 0x9C.toByte(), 0x00, 0x00 // enable=1, 40,000 µs
        )

        // DEVMOTION6 (service 16 = 0x10) - Used for AirPods Pro 2 / firmware >= 8
        val START_MOTION_DEVMOTION_16 = byteArrayOf(
            0x04, 0x00, 0x04, 0x00, 0x17, 0x00,
            0x00, 0x00, 0x10, 0x00,
            0x0F, 0x00,
            0x08, 0x00,
            0x42, 0x0B,
            0x08, 0x10,             // service = DEVMOTION6 (16)
            0x10, 0x02,
            0x1A, 0x05,
            0x01, 0x40, 0x9C.toByte(), 0x00, 0x00
        )

        // ACTIVITY (service 14 = 0x0E) - Used for legacy AirPods Pro 1
        val START_MOTION_ACTIVITY_14 = byteArrayOf(
            0x04, 0x00, 0x04, 0x00, 0x17, 0x00,
            0x00, 0x00, 0x10, 0x00,
            0x0F, 0x00,
            0x08, 0x00,
            0x42, 0x0B,
            0x08, 0x0E,             // service = ACTIVITY (14)
            0x10, 0x02,
            0x1A, 0x05,
            0x01, 0x40, 0x9C.toByte(), 0x00, 0x00
        )

        // RemoteHID HostConnect & SetReport (RTBuddy descriptor 0x00000800) for Non-Pro AirPods (AirPods 3)
        val REMOTE_HID_HOST_CONNECT = byteArrayOf(
            0x04, 0x00, 0x04, 0x00, 0x17, 0x00, 0x00, 0x08,
            0x00, 0x00, 0x08, 0x00, 0x00, 0x00, 0x00, 0x00,
            0x00, 0x02, 0x00, 0x00
        )

        val REMOTE_HID_START_DEVMOTION = byteArrayOf(
            0x04, 0x00, 0x04, 0x00, 0x17, 0x00, 0x00, 0x08,
            0x00, 0x00, 0x0E, 0x00, 0x00, 0x00, 0x00, 0x00,
            0x07, 0x05, 0x06, 0x00, 0x02, 0x01, 0x10, 0x27, 0x00, 0x00
        )

        // Stop motion packet (service 79 / CMA_COMMAND interval 0)
        val STOP_MOTION_AIRPODS_5_CMA = byteArrayOf(
            0x04, 0x00, 0x04, 0x00, 0x17, 0x00,
            0x00, 0x00, 0x10, 0x00,
            0x0F, 0x00,
            0x08, 0x00,
            0x42, 0x0B,
            0x08, 0x4F,
            0x10, 0x02,
            0x1A, 0x05,
            0x01, 0x00, 0x00, 0x00, 0x00
        )

        val STOP_MOTION_PACKET = byteArrayOf(
            0x04, 0x00, 0x04, 0x00, 0x17, 0x00,
            0x00, 0x00, 0x10, 0x00,
            0x0F, 0x00,
            0x08, 0x00,
            0x42, 0x0B,
            0x08, 0x0E,
            0x10, 0x02,
            0x1A, 0x05,
            0x01, 0x00, 0x00, 0x00, 0x00
        )

        // Backward compatibility alias
        val START_MOTION_PACKET = START_MOTION_AIRPODS_5_CMA

        /**
         * Parses a raw AAP byte buffer and extracts a [HeadMotionSample].
         * Implements LibrePods v2.0.0-alpha.4 parsing for 58-byte SensorDataWX payloads
         * (services CMA_COMMAND 79, DEVMOTION6 16, CMA 15, ACTIVITY 14) and RemoteHID devmotion6.
         */
        fun parsePacket(bytes: ByteArray, length: Int = bytes.size, timestampMs: Long = System.currentTimeMillis()): HeadMotionSample? {
            if (length < 24) return null

            // Fast Path 1: Search for protobuf payload tag `0x1A 0x3A` (Field 3 bytes, length 58)
            for (i in 0 until length - 1) {
                if (bytes[i] == 0x1A.toByte() && bytes[i + 1] == 0x3A.toByte() && i + 2 + 58 <= length) {
                    val payload = bytes.copyOfRange(i + 2, i + 2 + 58)
                    val sample = decode58BytePayload(payload, timestampMs)
                    if (sample != null) return sample
                }
            }

            // Path 2: Search for Opcode 0x17 (Opcode 23 in uint16 LE: 0x17, 0x00)
            var opcodeIdx = -1
            for (i in 0 until minOf(length - 16, 24)) {
                if (bytes[i] == 0x17.toByte() && bytes[i + 1] == 0x00.toByte()) {
                    opcodeIdx = i
                    break
                }
            }

            if (opcodeIdx != -1) {
                // Try Candidate A: Fixed offset (41 relative to header, meaning opcodeIdx + 37)
                val candA = opcodeIdx + 37
                if (candA + 6 <= length) {
                    val s = decodeCandidate(ByteBuffer.wrap(bytes, 0, length).order(ByteOrder.LITTLE_ENDIAN), candA, length, timestampMs)
                    if (s != null) return s
                }

                // Try Candidate B: Protobuf-relative offset (payload around opcodeIdx + 20)
                val candB = opcodeIdx + 20
                if (candB + 6 <= length) {
                    val s = decodeCandidate(ByteBuffer.wrap(bytes, 0, length).order(ByteOrder.LITTLE_ENDIAN), candB, length, timestampMs)
                    if (s != null) return s
                }
            }

            // Path 3: RemoteHID devmotion device 7 report (subpacket header 0x07, 0x05)
            for (i in 0 until minOf(length - 12, 32)) {
                if (bytes[i] == 0x07.toByte() && bytes[i + 1] == 0x05.toByte()) {
                    val pos = i + 6
                    if (pos + 6 <= length) {
                        val s = decodeCandidate(ByteBuffer.wrap(bytes, 0, length).order(ByteOrder.LITTLE_ENDIAN), pos, length, timestampMs)
                        if (s != null) return s
                    }
                }
            }

            return null
        }

        /**
         * Decodes the standard 58-byte motion payload used by LibrePods v2.0.0-alpha.4.
         * Vertical acceleration is at offset 30, horizontal at offset 28 (or 26).
         * Orientation angles (o1, o2, o3) are at offsets 20, 22, 24.
         */
        fun decode58BytePayload(payload: ByteArray, timestampMs: Long = System.currentTimeMillis()): HeadMotionSample? {
            if (payload.size != 58) return null

            fun i16(offset: Int): Short {
                val b0 = payload[offset].toInt() and 0xFF
                val b1 = payload[offset + 1].toInt() and 0xFF
                return ((b1 shl 8) or b0).toShort()
            }

            val o1 = i16(20)
            val o2 = i16(22)
            val o3 = i16(24)

            val ax = i16(26)
            val ay = i16(28) // Horizontal axis
            val az = i16(30) // Vertical axis

            // Zero check: drop completely uninitialized motion frames
            if (o1 == 0.toShort() && o2 == 0.toShort() && o3 == 0.toShort() &&
                ax == 0.toShort() && ay == 0.toShort() && az == 0.toShort()) {
                return null
            }

            val pitch = if (o2 != 0.toShort() || o3 != 0.toShort()) {
                ((o2.toFloat() + o3.toFloat()) / 2f / 32000f * 180f).coerceIn(-90f, 90f)
            } else 0f

            val yaw = if (o2 != 0.toShort() || o3 != 0.toShort()) {
                ((o2.toFloat() - o3.toFloat()) / 2f / 32000f * 180f).coerceIn(-180f, 180f)
            } else 0f

            val roll = if (o1 != 0.toShort()) {
                (o1.toFloat() / 32000f * 180f).coerceIn(-180f, 180f)
            } else 0f

            // Acceleration: scale raw LSBs (~1000 per g) to m/s^2 or g
            val accelX = ax.toFloat() / 1000f
            val accelY = ay.toFloat() / 1000f
            val accelZ = az.toFloat() / 1000f

            // Vertical acceleration: az (offset 30) is LibrePods primary vertical axis
            val verticalAccel = if (az != 0.toShort()) accelZ else accelY

            return HeadMotionSample(
                timestampMs = timestampMs,
                pitchDeg = pitch,
                yawDeg = yaw,
                rollDeg = roll,
                accelX = accelX,
                accelY = accelY,
                accelZ = accelZ,
                verticalAccel = verticalAccel,
            )
        }

        private fun decodeCandidate(buffer: ByteBuffer, pos: Int, length: Int, timestampMs: Long): HeadMotionSample? {
            return try {
                val o1 = buffer.getShort(pos)
                val o2 = buffer.getShort(pos + 2)
                val o3 = buffer.getShort(pos + 4)

                if (o1 == 0.toShort() && o2 == 0.toShort() && o3 == 0.toShort()) return null

                val pitch = ((o2.toFloat() + o3.toFloat()) / 2f / 32000f * 180f).coerceIn(-90f, 90f)
                val yaw = ((o2.toFloat() - o3.toFloat()) / 2f / 32000f * 180f).coerceIn(-180f, 180f)
                val roll = (o1.toFloat() / 32000f * 180f).coerceIn(-180f, 180f)

                val ax = if (pos + 8 <= length) buffer.getShort(pos + 6).toFloat() / 1000f else 0f
                val ay = if (pos + 10 <= length) buffer.getShort(pos + 8).toFloat() / 1000f else 0f
                val az = if (pos + 12 <= length) buffer.getShort(pos + 10).toFloat() / 1000f else 0f

                val verticalAccel = if (ay != 0f) ay else az

                HeadMotionSample(
                    timestampMs = timestampMs,
                    pitchDeg = pitch,
                    yawDeg = yaw,
                    rollDeg = roll,
                    accelX = ax,
                    accelY = ay,
                    accelZ = az,
                    verticalAccel = verticalAccel,
                )
            } catch (e: Exception) {
                null
            }
        }
    }

    /**
     * Creates a BluetoothSocket to the device on Classic L2CAP PSM 0x1001.
     * Incorporates LibrePods v2.0.0-alpha.4 constructor signatures (including Android 16/17 A16QPR3)
     * with auth=true, encrypt=true, and UUID 74ec2172-0bad-4d01-8f77-997b2be0722a.
     */
    fun createL2capSocket(targetDevice: BluetoothDevice): BluetoothSocket? {
        val adapter: BluetoothAdapter? = try {
            BluetoothAdapter.getDefaultAdapter()
        } catch (_: Throwable) {
            null
        }
        val type = 3 // L2CAP
        val psm = AAP_PSM // 4097
        val uuid = AAP_UUID

        // Constructor signatures matching LibrePods v2.0.0-alpha.4 Utils.kt
        val constructorSpecs: List<Array<Any?>> = buildList {
            if (adapter != null) {
                add(arrayOf(adapter, targetDevice, type, true, true, psm, uuid)) // Android 16/17 (A16QPR3)
                add(arrayOf(adapter, targetDevice, type, false, false, psm, uuid))
            }
            add(arrayOf(targetDevice, type, true, true, psm, uuid))
            add(arrayOf(targetDevice, type, 1, true, true, psm, uuid))
            add(arrayOf(type, 1, true, true, targetDevice, psm, uuid))
            add(arrayOf(type, true, true, targetDevice, psm, uuid))
            add(arrayOf(targetDevice, type, false, false, psm, uuid))
            add(arrayOf(type, false, false, targetDevice, psm, uuid))
        }

        val constructors = BluetoothSocket::class.java.declaredConstructors
        Log.d(TAG, "BluetoothSocket has ${constructors.size} constructors:")

        for ((index, params) in constructorSpecs.withIndex()) {
            try {
                Log.d(TAG, "Trying constructor signature #${index + 1}")
                val paramTypes = params.map {
                    when (it) {
                        is Int -> Int::class.javaPrimitiveType ?: Int::class.java
                        is Boolean -> Boolean::class.javaPrimitiveType ?: Boolean::class.java
                        null -> Any::class.java
                        else -> it::class.java
                    }
                }.toTypedArray()

                // Try finding matching constructor by parameter types
                val matchingCtor = constructors.firstOrNull { ctor ->
                    val ctorParams = ctor.parameterTypes
                    if (ctorParams.size != paramTypes.size) return@firstOrNull false
                    ctorParams.indices.all { i ->
                        ctorParams[i].isAssignableFrom(paramTypes[i]) ||
                            (ctorParams[i] == Int::class.javaPrimitiveType && paramTypes[i] == Int::class.javaPrimitiveType) ||
                            (ctorParams[i] == Boolean::class.javaPrimitiveType && paramTypes[i] == Boolean::class.javaPrimitiveType)
                    }
                }

                if (matchingCtor != null) {
                    matchingCtor.isAccessible = true
                    val socket = matchingCtor.newInstance(*params) as BluetoothSocket
                    Log.d(TAG, "Successfully created BluetoothSocket with signature #${index + 1}")
                    return socket
                }
            } catch (e: Exception) {
                Log.w(TAG, "Constructor signature #${index + 1} failed: ${e.message}")
            }
        }

        // Fallback: BluetoothDevice.createInsecureL2capSocket / createL2capSocket
        for (methodName in listOf("createInsecureL2capSocket", "createL2capSocket")) {
            try {
                val method = targetDevice.javaClass.getMethod(methodName, Int::class.javaPrimitiveType)
                method.isAccessible = true
                val socket = method.invoke(targetDevice, AAP_PSM) as? BluetoothSocket
                if (socket != null) {
                    Log.d(TAG, "Created L2CAP socket via BluetoothDevice.$methodName")
                    return socket
                }
            } catch (t: Throwable) {
                Log.d(TAG, "Method $methodName failed: ${t.message}")
            }
        }

        return null
    }

    /**
     * Connects to the AirPods and emits a continuous stream of [HeadMotionSample] objects.
     * Executes the LibrePods v2.0.0-alpha.4 session initialization and motion activation.
     */
    fun startMotionStream(): Flow<HeadMotionSample> = flow {
        val target = device ?: throw IOException("No BluetoothDevice provided to AirPodsAacpDriver")
        val socket = try {
            createL2capSocket(target)
        } catch (t: Throwable) {
            throw IOException("Failed to create L2CAP socket: ${t.message}", t)
        } ?: throw IOException("Could not initialize Classic L2CAP channel for ${runCatching { target.name }.getOrNull() ?: "AirPods"}. Ensure device is paired.")

        try {
            Log.i(TAG, "Connecting Classic L2CAP socket to ${target.address} PSM 0x1001...")
            socket.connect()
            Log.i(TAG, "Connected to AirPods L2CAP control channel successfully.")

            val outStream: OutputStream = socket.outputStream
            val inStream: InputStream = socket.inputStream

            var totalPackets = 0
            var totalBytes = 0

            onDiagnostics?.invoke(0, 0, "Connected (PSM 4097). Initializing AACP session...")

            // Helper to send a packet over L2CAP
            fun send(packet: ByteArray, desc: String) {
                try {
                    outStream.write(packet)
                    outStream.flush()
                    Log.d(TAG, "Sent $desc: ${packet.take(12).joinToString(" ") { "%02X".format(it) }}")
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to send $desc: ${e.message}")
                }
            }

            // Execute LibrePods v2.0.0-alpha.4 sendDelayedInitPackets sequence:
            withContext(Dispatchers.IO) {
                send(CONNECT_SERVICE_4, "connectService4")
                Thread.sleep(200)

                send(SOURCE_FEATURE_CAPABILITIES, "sendSourceFeatureCapabilities")
                Thread.sleep(200)

                send(NOTIFICATION_REQUEST, "sendNotificationRequest")
                Thread.sleep(200)

                send(COUNTRY_CODE, "sendCountryCode")
                Thread.sleep(200)

                send(REQUEST_MAGIC_KEYS, "sendRequestMagicKeys")
                Thread.sleep(200)

                // Start head tracking:
                // Primary for AirPods 5: CMA_COMMAND (Service 79)
                send(START_MOTION_AIRPODS_5_CMA, "START_MOTION_AIRPODS_5_CMA (Service 79)")
                Thread.sleep(100)

                // Secondary for AirPods Pro 2 / Max: DEVMOTION6 (Service 16)
                send(START_MOTION_DEVMOTION_16, "START_MOTION_DEVMOTION_16 (Service 16)")
                Thread.sleep(100)

                // Legacy for AirPods Pro 1: ACTIVITY (Service 14)
                send(START_MOTION_ACTIVITY_14, "START_MOTION_ACTIVITY_14 (Service 14)")
                Thread.sleep(100)

                // RemoteHID HostConnect & SetReport (for AirPods 3 / Non-Pro HID channel)
                send(REMOTE_HID_HOST_CONNECT, "REMOTE_HID_HOST_CONNECT")
                Thread.sleep(100)
                send(REMOTE_HID_START_DEVMOTION, "REMOTE_HID_START_DEVMOTION")
            }

            // LibrePods "delayed init again after 3 seconds // just android stuff ig"
            CoroutineScope(Dispatchers.IO).launch {
                try {
                    delay(3000)
                    if (socket.isConnected) {
                        Log.d(TAG, "Executing secondary 3s init pass...")
                        send(SOURCE_FEATURE_CAPABILITIES, "re-sendSourceFeatureCapabilities")
                        delay(200)
                        send(NOTIFICATION_REQUEST, "re-sendNotificationRequest")
                        delay(200)
                        send(START_MOTION_AIRPODS_5_CMA, "re-START_MOTION_AIRPODS_5_CMA")
                        delay(100)
                        send(START_MOTION_DEVMOTION_16, "re-START_MOTION_DEVMOTION_16")
                        delay(100)
                        send(REMOTE_HID_START_DEVMOTION, "re-REMOTE_HID_START_DEVMOTION")
                    }
                } catch (_: Throwable) {}
            }

            onDiagnostics?.invoke(0, 0, "Listening for motion frames... (Place in ear)")

            val buffer = ByteArray(2048)
            var lastKeepAliveMs = System.currentTimeMillis()

            while (true) {
                val bytesRead = inStream.read(buffer)
                if (bytesRead <= 0) break

                totalPackets++
                totalBytes += bytesRead

                val hex = buffer.take(minOf(bytesRead, 12)).joinToString(" ") { "%02X".format(it) }
                onDiagnostics?.invoke(totalPackets, totalBytes, "Rx ${totalPackets} pkts (${totalBytes}B) • [$hex]")

                val sample = parsePacket(buffer, bytesRead)
                if (sample != null) {
                    emit(sample)
                }

                // Apple firmware keepalive refresh (every 2.5s)
                val now = System.currentTimeMillis()
                if (now - lastKeepAliveMs > 2500) {
                    send(START_MOTION_AIRPODS_5_CMA, "keepalive CMA")
                    send(START_MOTION_DEVMOTION_16, "keepalive devmotion6")
                    send(REMOTE_HID_START_DEVMOTION, "keepalive RemoteHID")
                    lastKeepAliveMs = now
                }
            }
        } catch (e: CancellationException) {
            Log.d(TAG, "Motion stream cancelled by caller.")
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Error in AirPods L2CAP motion stream: ${e.message}", e)
            throw IOException("AirPods L2CAP error: ${e.message ?: "Connection closed"}", e)
        } finally {
            runCatching {
                socket.outputStream?.run {
                    write(STOP_MOTION_AIRPODS_5_CMA)
                    write(STOP_MOTION_PACKET)
                    flush()
                }
            }
            runCatching { socket.close() }
            Log.i(TAG, "Closed AirPods L2CAP socket.")
        }
    }.flowOn(Dispatchers.IO)
}

