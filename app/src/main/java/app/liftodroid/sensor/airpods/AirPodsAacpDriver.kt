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

        // Opcode 0x17: Start streaming motion / devmotion reports
        val START_MOTION_PACKET = byteArrayOf(
            0x04, 0x00, 0x04, 0x00, 0x17, 0x00, 0x00, 0x00,
            0x10, 0x00, 0x10, 0x00, 0x08, 0xA1.toByte(), 0x02, 0x42,
            0x0B, 0x08, 0x0E, 0x10, 0x02, 0x1A, 0x05, 0x01,
            0x40, 0x9C.toByte(), 0x00, 0x00
        )

        // Opcode 0x17: Stop streaming motion reports
        val STOP_MOTION_PACKET = byteArrayOf(
            0x04, 0x00, 0x04, 0x00, 0x17, 0x00, 0x00, 0x00,
            0x10, 0x00, 0x10, 0x00, 0x08, 0xA1.toByte(), 0x02, 0x42,
            0x0B, 0x08, 0x0E, 0x10, 0x02, 0x1A, 0x05, 0x00,
            0x40, 0x9C.toByte(), 0x00, 0x00
        )

        /**
         * Parses a raw AAP byte buffer and extracts a [HeadMotionSample] if it matches Opcode 0x17 motion frame.
         */
        fun parsePacket(bytes: ByteArray, length: Int = bytes.size, timestampMs: Long = System.currentTimeMillis()): HeadMotionSample? {
            if (length < 48) return null

            // Validate header prefix: 04 00 04 00
            if (bytes[0] != 0x04.toByte() || bytes[1] != 0x00.toByte() ||
                bytes[2] != 0x04.toByte() || bytes[3] != 0x00.toByte()) {
                return null
            }

            // Opcode is bytes[4..5] in Little-Endian. Opcode 0x17 = 23
            val opcode = (bytes[4].toInt() and 0xFF) or ((bytes[5].toInt() and 0xFF) shl 8)
            if (opcode != 0x17) return null

            val buffer = ByteBuffer.wrap(bytes, 0, length).order(ByteOrder.LITTLE_ENDIAN)

            // In AAP motion reports, orientation offsets are typically at bytes 43, 45, 47 (or 42/44/46 depending on descriptor)
            // Or within the RTBuddy devmotion payload.
            return try {
                val o1 = buffer.getShort(41)
                val o2 = buffer.getShort(43)
                val o3 = buffer.getShort(45)

                // Linear acceleration values (horizontal & vertical)
                val ax = if (length >= 51) buffer.getShort(47).toFloat() / 1000f else 0f
                val ay = if (length >= 53) buffer.getShort(49).toFloat() / 1000f else 0f
                val az = if (length >= 55) buffer.getShort(51).toFloat() / 1000f else 0f

                // Convert orientation registers to degrees:
                // pitch = ((o2 + o3) / 2 / 32000) * 180
                // yaw = ((o2 - o3) / 2 / 32000) * 180
                val pitch = ((o2.toFloat() + o3.toFloat()) / 2f / 32000f * 180f).coerceIn(-90f, 90f)
                val yaw = ((o2.toFloat() - o3.toFloat()) / 2f / 32000f * 180f).coerceIn(-180f, 180f)
                val roll = (o1.toFloat() / 32000f * 180f).coerceIn(-180f, 180f)

                // Vertical acceleration relative to gravity baseline
                val verticalAccel = ay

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
                Log.w(TAG, "Error decoding motion payload: ${e.message}")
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

            // Step 1: Handshake
            outStream.write(HANDSHAKE_PACKET)
            outStream.flush()
            withContext(Dispatchers.IO) { Thread.sleep(150) }

            // Step 2: Set feature flags
            outStream.write(FEATURE_FLAGS_PACKET)
            outStream.flush()
            withContext(Dispatchers.IO) { Thread.sleep(150) }

            // Step 3: Start motion reporting
            outStream.write(START_MOTION_PACKET)
            outStream.flush()
            Log.i(TAG, "Sent devmotion start command to AirPods.")

            val buffer = ByteArray(512)
            var lastKeepAliveMs = System.currentTimeMillis()

            while (true) {
                val bytesRead = inStream.read(buffer)
                if (bytesRead <= 0) break

                val sample = parsePacket(buffer, bytesRead)
                if (sample != null) {
                    emit(sample)
                }

                // Apple requires periodic keepalive resend of motion start (every 2.5s)
                val now = System.currentTimeMillis()
                if (now - lastKeepAliveMs > 2500) {
                    outStream.write(START_MOTION_PACKET)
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
