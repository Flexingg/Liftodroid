package app.liftodroid.sensor.airpods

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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext

/**
 * Driver communicating with Apple AirPods over Apple Accessory Protocol (AAP / AACP)
 * via Bluetooth Classic L2CAP on PSM 0x1001 (4097).
 */
class AirPodsAacpDriver(
    private val device: BluetoothDevice? = null,
    private val onDiagnostics: ((packets: Int, bytes: Int, status: String) -> Unit)? = null,
) {
    companion object {
        private const val TAG = "AirPodsAacpDriver"
        const val AAP_PSM = 0x1001 // Decimal 4097

        // AAP Magic Prefixes
        val FRAME_PREFIX = byteArrayOf(0x04, 0x00, 0x04, 0x00)
        val HANDSHAKE_PREFIX = byteArrayOf(0x00, 0x00, 0x04, 0x00)

        // Handshake packet (16 bytes)
        val HANDSHAKE_PACKET = byteArrayOf(
            0x00, 0x00, 0x04, 0x00, 0x01, 0x00, 0x02, 0x00,
            0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00
        )

        // Opcode 0x4D: Set Feature Flags to unlock enhanced features
        val FEATURE_FLAGS_PACKET = byteArrayOf(
            0x04, 0x00, 0x04, 0x00, 0x4D, 0x00, 0x01, 0x00,
            0x01, 0x00, 0x00, 0x00
        )

        // Opcode 0x0F: Subscribe to active notifications (status, in-ear, stem events)
        val NOTIFICATION_SUBSCRIBE_PACKET = byteArrayOf(
            0x04, 0x00, 0x04, 0x00, 0x0F, 0x00, 0x01, 0x00,
            0x01, 0x00, 0x00, 0x00
        )

        // Opcode 0x17: SensorDataWX service 14 (Standard AirPods Pro / Pro 2)
        val START_MOTION_PACKET = byteArrayOf(
            0x04, 0x00, 0x04, 0x00, 0x17, 0x00, 0x00, 0x00,
            0x10, 0x00, 0x10, 0x00, 0x08, 0xA1.toByte(), 0x02, 0x42,
            0x0B, 0x08, 0x0E, 0x10, 0x02, 0x1A, 0x05, 0x01,
            0x40, 0x9C.toByte(), 0x00, 0x00
        )

        // Opcode 0x17: SensorDataWX service 6 (devmotion6 on AirPods 4 / Max 2)
        val START_MOTION_SERVICE_6 = byteArrayOf(
            0x04, 0x00, 0x04, 0x00, 0x17, 0x00, 0x00, 0x00,
            0x10, 0x00, 0x10, 0x00, 0x08, 0xA1.toByte(), 0x02, 0x42,
            0x0B, 0x08, 0x06, 0x10, 0x02, 0x1A, 0x05, 0x01,
            0x40, 0x9C.toByte(), 0x00, 0x00
        )

        // Opcode 0x17: SensorDataWX service 16
        val START_MOTION_SERVICE_16 = byteArrayOf(
            0x04, 0x00, 0x04, 0x00, 0x17, 0x00, 0x00, 0x00,
            0x10, 0x00, 0x10, 0x00, 0x08, 0xA1.toByte(), 0x02, 0x42,
            0x0B, 0x08, 0x10, 0x10, 0x02, 0x1A, 0x05, 0x01,
            0x40, 0x9C.toByte(), 0x00, 0x00
        )

        // RemoteHID HostConnect for non-pro AirPods (AirPods 3, AirPods 4/5 non-pro)
        val REMOTE_HID_HOST_CONNECT = byteArrayOf(
            0x04, 0x00, 0x04, 0x00, 0x17, 0x00, 0x00, 0x08,
            0x00, 0x00, 0x08, 0x00, 0x00, 0x00, 0x00, 0x00,
            0x00, 0x02, 0x00, 0x00
        )

        // RemoteHID SetReport for device 7 (devmotion6) with 10ms / 100Hz interval
        val REMOTE_HID_START_DEVMOTION = byteArrayOf(
            0x04, 0x00, 0x04, 0x00, 0x17, 0x00, 0x00, 0x08,
            0x00, 0x00, 0x0E, 0x00, 0x00, 0x00, 0x00, 0x00,
            0x07, 0x05, 0x06, 0x00, 0x02, 0x01, 0x10, 0x27, 0x00, 0x00
        )

        // Opcode 0x17: Stop streaming motion reports
        val STOP_MOTION_PACKET = byteArrayOf(
            0x04, 0x00, 0x04, 0x00, 0x17, 0x00, 0x00, 0x00,
            0x10, 0x00, 0x10, 0x00, 0x08, 0xA1.toByte(), 0x02, 0x42,
            0x0B, 0x08, 0x0E, 0x10, 0x02, 0x1A, 0x05, 0x00,
            0x40, 0x9C.toByte(), 0x00, 0x00
        )

        /**
         * Parses a raw AAP byte buffer and extracts a [HeadMotionSample] if it matches motion frames
         * from either SensorDataWX or RemoteHID protocols across Pro and Non-Pro AirPods.
         */
        fun parsePacket(bytes: ByteArray, length: Int = bytes.size, timestampMs: Long = System.currentTimeMillis()): HeadMotionSample? {
            if (length < 24) return null

            val buffer = ByteBuffer.wrap(bytes, 0, length).order(ByteOrder.LITTLE_ENDIAN)

            // Strategy 1: Find Opcode 0x17 (Opcode 23 in uint16 LE: 0x17, 0x00)
            var opcodeIdx = -1
            for (i in 0 until minOf(length - 16, 24)) {
                if (bytes[i] == 0x17.toByte() && bytes[i + 1] == 0x00.toByte()) {
                    opcodeIdx = i
                    break
                }
            }

            if (opcodeIdx != -1) {
                // Try Candidate A: Standard SensorDataWX offset (41 relative to header, meaning opcodeIdx + 37)
                val candA = opcodeIdx + 37
                if (candA + 6 <= length) {
                    val s = decodeCandidate(buffer, candA, length, timestampMs)
                    if (s != null) return s
                }

                // Try Candidate B: Protobuf-relative offset (payload around opcodeIdx + 20)
                val candB = opcodeIdx + 20
                if (candB + 6 <= length) {
                    val s = decodeCandidate(buffer, candB, length, timestampMs)
                    if (s != null) return s
                }
            }

            // Strategy 2: Check for RemoteHID devmotion device 7 report (subpacket header 0x07, 0x05)
            for (i in 0 until minOf(length - 12, 32)) {
                if (bytes[i] == 0x07.toByte() && bytes[i + 1] == 0x05.toByte()) {
                    val pos = i + 6
                    if (pos + 6 <= length) {
                        val s = decodeCandidate(buffer, pos, length, timestampMs)
                        if (s != null) return s
                    }
                }
            }

            return null
        }

        private fun decodeCandidate(buffer: ByteBuffer, pos: Int, length: Int, timestampMs: Long): HeadMotionSample? {
            return try {
                val o1 = buffer.getShort(pos)
                val o2 = buffer.getShort(pos + 2)
                val o3 = buffer.getShort(pos + 4)

                // Non-zero check: motion frame registers shouldn't be all zero
                if (o1 == 0.toShort() && o2 == 0.toShort() && o3 == 0.toShort()) return null

                // Compute orientation angles
                val pitch = ((o2.toFloat() + o3.toFloat()) / 2f / 32000f * 180f).coerceIn(-90f, 90f)
                val yaw = ((o2.toFloat() - o3.toFloat()) / 2f / 32000f * 180f).coerceIn(-180f, 180f)
                val roll = (o1.toFloat() / 32000f * 180f).coerceIn(-180f, 180f)

                // Acceleration values (next 6 bytes if available)
                val ax = if (pos + 8 <= length) buffer.getShort(pos + 6).toFloat() / 1000f else 0f
                val ay = if (pos + 10 <= length) buffer.getShort(pos + 8).toFloat() / 1000f else 0f
                val az = if (pos + 12 <= length) buffer.getShort(pos + 10).toFloat() / 1000f else 0f

                // Use vertical axis acceleration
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
     * Uses Android BluetoothDevice hidden methods and reflection fallback for Android 10-17 compatibility.
     */
    fun createL2capSocket(targetDevice: BluetoothDevice): BluetoothSocket? {
        // Attempt 1: BluetoothDevice.createInsecureL2capSocket / createL2capSocket (Android 10+)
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

        // Attempt 2: BluetoothSocket constructors via reflection
        val clazz = BluetoothSocket::class.java
        for (ctor in clazz.declaredConstructors) {
            try {
                ctor.isAccessible = true
                val paramTypes = ctor.parameterTypes
                when (paramTypes.size) {
                    7 -> {
                        // BluetoothSocket(type, fd, auth, encrypt, device, port, uuid)
                        if (paramTypes[0] == Int::class.javaPrimitiveType &&
                            paramTypes[4] == BluetoothDevice::class.java &&
                            paramTypes[5] == Int::class.javaPrimitiveType) {
                            return ctor.newInstance(3 /* TYPE_L2CAP */, -1, false, false, targetDevice, AAP_PSM, null) as BluetoothSocket
                        }
                    }
                    6 -> {
                        // BluetoothSocket(type, fd, auth, encrypt, device, port)
                        if (paramTypes[0] == Int::class.javaPrimitiveType &&
                            paramTypes[4] == BluetoothDevice::class.java &&
                            paramTypes[5] == Int::class.javaPrimitiveType) {
                            return ctor.newInstance(3, -1, false, false, targetDevice, AAP_PSM) as BluetoothSocket
                        }
                    }
                    5 -> {
                        // BluetoothSocket(type, fd, auth, encrypt, port)
                        if (paramTypes[0] == Int::class.javaPrimitiveType &&
                            paramTypes[4] == Int::class.javaPrimitiveType) {
                            return ctor.newInstance(3, -1, false, false, AAP_PSM) as BluetoothSocket
                        }
                    }
                }
            } catch (t: Throwable) {
                Log.d(TAG, "Constructor attempt failed: ${t.message}")
            }
        }
        return null
    }

    /**
     * Connects to the AirPods and emits a continuous stream of [HeadMotionSample] objects.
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

            onDiagnostics?.invoke(0, 0, "Connected to ${runCatching { target.name }.getOrNull() ?: "AirPods"} (PSM 4097). Activating...")

            // Step 1: Handshake
            outStream.write(HANDSHAKE_PACKET)
            outStream.flush()
            withContext(Dispatchers.IO) { Thread.sleep(80) }

            // Step 2: Set feature flags
            outStream.write(FEATURE_FLAGS_PACKET)
            outStream.flush()
            withContext(Dispatchers.IO) { Thread.sleep(80) }

            // Step 3: Subscribe to notifications
            outStream.write(NOTIFICATION_SUBSCRIBE_PACKET)
            outStream.flush()
            withContext(Dispatchers.IO) { Thread.sleep(80) }

            // Step 4: Multi-variant devmotion start commands:
            // 4a. SensorDataWX Service 14 (AirPods Pro / Pro 2)
            outStream.write(START_MOTION_PACKET)
            outStream.flush()
            withContext(Dispatchers.IO) { Thread.sleep(50) }

            // 4b. SensorDataWX Service 6 (AirPods 4 / Max 2 devmotion6)
            outStream.write(START_MOTION_SERVICE_6)
            outStream.flush()
            withContext(Dispatchers.IO) { Thread.sleep(50) }

            // 4c. SensorDataWX Service 16
            outStream.write(START_MOTION_SERVICE_16)
            outStream.flush()
            withContext(Dispatchers.IO) { Thread.sleep(50) }

            // 4d. RemoteHID HostConnect & SetReport (AirPods 3 / 4 / 5 Non-Pro)
            outStream.write(REMOTE_HID_HOST_CONNECT)
            outStream.flush()
            withContext(Dispatchers.IO) { Thread.sleep(50) }
            outStream.write(REMOTE_HID_START_DEVMOTION)
            outStream.flush()

            Log.i(TAG, "Sent multi-variant devmotion start commands to AirPods.")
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

                // Apple requires periodic keepalive resend of motion start (every 2.5s)
                val now = System.currentTimeMillis()
                if (now - lastKeepAliveMs > 2500) {
                    outStream.write(START_MOTION_PACKET)
                    outStream.write(START_MOTION_SERVICE_6)
                    outStream.write(REMOTE_HID_START_DEVMOTION)
                    outStream.flush()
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
                    write(STOP_MOTION_PACKET)
                    flush()
                }
            }
            runCatching { socket.close() }
            Log.i(TAG, "Closed AirPods L2CAP socket.")
        }
    }.flowOn(Dispatchers.IO)
}
