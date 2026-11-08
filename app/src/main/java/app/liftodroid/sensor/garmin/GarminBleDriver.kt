package app.liftodroid.sensor.garmin

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.os.Build
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.UUID

sealed interface GarminConnectionState {
    data object Disconnected : GarminConnectionState
    data object Connecting : GarminConnectionState
    data object Handshake : GarminConnectionState
    data class Connected(
        val deviceName: String,
        val address: String,
        val model: String? = null,
        val firmware: String? = null
    ) : GarminConnectionState
    data class Error(val message: String) : GarminConnectionState
}

/**
 * Driver managing Bluetooth Low Energy GATT communication with a Garmin watch.
 * Implements the Garmin Fitness Device Interface (GFDI) protocol.
 */
class GarminBleDriver(
    private val context: Context,
    private val scope: CoroutineScope,
) {
    companion object {
        private const val TAG = "GarminBleDriver"
        private const val HEARTBEAT_INTERVAL_MS = 30_000L
    }

    private var gatt: BluetoothGatt? = null
    private var rxCharacteristic: BluetoothGattCharacteristic? = null
    private var txCharacteristic: BluetoothGattCharacteristic? = null

    private val _connectionState = MutableStateFlow<GarminConnectionState>(GarminConnectionState.Disconnected)
    val connectionState: StateFlow<GarminConnectionState> = _connectionState.asStateFlow()

    private val _heartRate = MutableStateFlow<GarminMetrics.HeartRate?>(null)
    val heartRate: StateFlow<GarminMetrics.HeartRate?> = _heartRate.asStateFlow()

    private val _accelSamples = MutableSharedFlow<GarminMetrics.AccelSample>(extraBufferCapacity = 64)
    val accelSamples: SharedFlow<GarminMetrics.AccelSample> = _accelSamples.asSharedFlow()

    // Handle mapping: service code -> assigned handle
    private val handles = mutableMapOf<Int, Int>()
    private val cobsCodec = CobsCodec()

    private var heartbeatJob: Job? = null
    private val writeChannel = Channel<ByteArray>(Channel.UNLIMITED)
    private var writeInProgress = false
    private var currentDevice: BluetoothDevice? = null
    private var deviceInfo: Gfdi.DeviceInfo? = null

    init {
        scope.launch(Dispatchers.IO) {
            processWriteQueue()
        }
    }

    @SuppressLint("MissingPermission")
    fun connect(device: BluetoothDevice) {
        disconnect()
        currentDevice = device
        _connectionState.value = GarminConnectionState.Connecting
        Log.i(TAG, "Connecting to Garmin device: ${device.name ?: device.address}")

        gatt = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            device.connectGatt(context, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
        } else {
            device.connectGatt(context, false, gattCallback)
        }
    }

    @SuppressLint("MissingPermission")
    fun connectAddress(address: String) {
        val adapter = android.bluetooth.BluetoothAdapter.getDefaultAdapter() ?: return
        if (!adapter.isEnabled) return
        val device = runCatching { adapter.getRemoteDevice(address) }.getOrNull() ?: return
        connect(device)
    }

    @SuppressLint("MissingPermission")
    fun disconnect() {
        heartbeatJob?.cancel()
        heartbeatJob = null
        handles.clear()
        cobsCodec.reset()

        gatt?.let {
            runCatching {
                it.disconnect()
                it.close()
            }
        }
        gatt = null
        rxCharacteristic = null
        txCharacteristic = null
        currentDevice = null
        deviceInfo = null
        _connectionState.value = GarminConnectionState.Disconnected
    }

    private fun startHeartbeat() {
        heartbeatJob?.cancel()
        heartbeatJob = scope.launch(Dispatchers.IO) {
            while (isActive && _connectionState.value is GarminConnectionState.Connected) {
                delay(HEARTBEAT_INTERVAL_MS)
                sendTimeSync()
            }
        }
    }

    private fun sendTimeSync() {
        val gfdiHandle = handles[GarminConstants.Service.GFDI] ?: return
        val timeFrame = Gfdi.buildSystemEvent(GarminConstants.SystemEvent.TIME_UPDATED, 0)
        sendGfdi(gfdiHandle, timeFrame)
    }

    private fun sendGfdi(gfdiHandle: Int, frame: ByteArray) {
        val encoded = CobsCodec.encode(frame)
        val chunks = Mlr.fragment(encoded, 20)
        for (chunk in chunks) {
            val packet = Mlr.encodeTx(gfdiHandle, chunk)
            writeChannel.trySend(packet)
        }
    }

    private fun enqueueWrite(handle: Int, payload: ByteArray) {
        val packet = Mlr.encodeTx(handle, payload)
        writeChannel.trySend(packet)
    }

    private suspend fun processWriteQueue() {
        for (packet in writeChannel) {
            val char = txCharacteristic ?: continue
            val g = gatt ?: continue

            writeInProgress = true
            writeCharacteristic(g, char, packet)

            // Rate-limit writes slightly to prevent GATT congestion
            delay(15)
        }
    }

    @SuppressLint("MissingPermission")
    private fun writeCharacteristic(g: BluetoothGatt, char: BluetoothGattCharacteristic, data: ByteArray) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            g.writeCharacteristic(char, data, BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE)
        } else {
            @Suppress("DEPRECATION")
            char.writeType = BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
            @Suppress("DEPRECATION")
            char.value = data
            @Suppress("DEPRECATION")
            g.writeCharacteristic(char)
        }
    }

    private val gattCallback = object : BluetoothGattCallback() {
        @SuppressLint("MissingPermission")
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            when (newState) {
                BluetoothProfile.STATE_CONNECTED -> {
                    Log.i(TAG, "GATT connected, requesting MTU 247...")
                    _connectionState.value = GarminConnectionState.Handshake
                    if (!g.requestMtu(247)) {
                        g.discoverServices()
                    }
                }
                BluetoothProfile.STATE_DISCONNECTED -> {
                    Log.w(TAG, "GATT disconnected (status: $status)")
                    disconnect()
                }
            }
        }

        @SuppressLint("MissingPermission")
        override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) {
            Log.i(TAG, "MTU changed to $mtu, discovering services...")
            g.discoverServices()
        }

        @SuppressLint("MissingPermission")
        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                _connectionState.value = GarminConnectionState.Error("Failed to discover GATT services: $status")
                return
            }

            val service = g.getService(GarminConstants.SERVICE_UUID)
            if (service == null) {
                _connectionState.value = GarminConnectionState.Error("Garmin proprietary GATT service not found.")
                return
            }

            // Probe for RX characteristic (0x2810 to 0x2814)
            var rx: BluetoothGattCharacteristic? = null
            var tx: BluetoothGattCharacteristic? = null

            for (code in GarminConstants.RX_UUID_RANGE) {
                val rxUuid = UUID.fromString(String.format(GarminConstants.UUID_PATTERN, code))
                val foundRx = service.getCharacteristic(rxUuid)
                if (foundRx != null) {
                    val txUuid = UUID.fromString(String.format(GarminConstants.UUID_PATTERN, code + GarminConstants.TX_OFFSET))
                    val foundTx = service.getCharacteristic(txUuid)
                    if (foundTx != null) {
                        rx = foundRx
                        tx = foundTx
                        break
                    }
                }
            }

            if (rx == null || tx == null) {
                _connectionState.value = GarminConnectionState.Error("Garmin RX/TX characteristic pair not found.")
                return
            }

            rxCharacteristic = rx
            txCharacteristic = tx
            Log.i(TAG, "Found RX: ${rx.uuid}, TX: ${tx.uuid}. Enabling notifications...")

            g.setCharacteristicNotification(rx, true)
            val descriptor = rx.getDescriptor(GarminConstants.CCCD_UUID)
            if (descriptor != null) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    g.writeDescriptor(descriptor, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
                } else {
                    @Suppress("DEPRECATION")
                    descriptor.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                    @Suppress("DEPRECATION")
                    g.writeDescriptor(descriptor)
                }
            } else {
                startHandshake()
            }
        }

        override fun onDescriptorWrite(g: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            if (descriptor.uuid == GarminConstants.CCCD_UUID && status == BluetoothGatt.GATT_SUCCESS) {
                Log.i(TAG, "Notifications enabled on RX. Starting protocol handshake...")
                startHandshake()
            }
        }

        private fun startHandshake() {
            // Step 1: Wipe stale handles with CLOSE_ALL
            enqueueWrite(Mlr.CONTROL_HANDLE, Mlr.buildCloseAllRequest())
        }

        override fun onCharacteristicChanged(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            @Suppress("DEPRECATION")
            val data = characteristic.value ?: return
            handleInboundPacket(data)
        }

        @Suppress("DEPRECATION")
        override fun onCharacteristicChanged(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray) {
            handleInboundPacket(value)
        }
    }

    private fun handleInboundPacket(data: ByteArray) {
        val decoded = Mlr.decodePacket(data) ?: return

        when (decoded) {
            is Mlr.DecodedPacket.Control -> {
                if (decoded.type == GarminConstants.RequestType.CLOSE_ALL_RESP) {
                    Log.i(TAG, "Watch ACKed CLOSE_ALL. Registering GFDI service...")
                    handles.clear()
                    enqueueWrite(Mlr.CONTROL_HANDLE, Mlr.buildRegisterMlRequest(GarminConstants.Service.GFDI))
                }
            }
            is Mlr.DecodedPacket.RegisterResponse -> {
                if (!decoded.isAccepted) {
                    Log.w(TAG, "Service ${decoded.service} rejected by watch with status ${decoded.status}")
                    return
                }
                handles[decoded.service] = decoded.handle
                Log.i(TAG, "Registered service ${decoded.service} -> handle ${decoded.handle}")

                when (decoded.service) {
                    GarminConstants.Service.GFDI -> {
                        // Register Real-time Heart Rate
                        enqueueWrite(Mlr.CONTROL_HANDLE, Mlr.buildRegisterMlRequest(GarminConstants.Service.REALTIME_HR))
                    }
                    GarminConstants.Service.REALTIME_HR -> {
                        // Start Heart Rate stream: write 0x01 on its assigned handle
                        enqueueWrite(decoded.handle, byteArrayOf(1))
                        // Register Real-time Accelerometer
                        enqueueWrite(Mlr.CONTROL_HANDLE, Mlr.buildRegisterMlRequest(GarminConstants.Service.REALTIME_ACCELEROMETER))
                    }
                    GarminConstants.Service.REALTIME_ACCELEROMETER -> {
                        // Start Accelerometer stream: write 0x01 on its assigned handle
                        enqueueWrite(decoded.handle, byteArrayOf(1))

                        // Connection and streams are ready!
                        val dev = currentDevice
                        val name = dev?.name ?: "Garmin Venu 2"
                        val addr = dev?.address ?: ""
                        _connectionState.value = GarminConnectionState.Connected(
                            deviceName = name,
                            address = addr,
                            model = deviceInfo?.deviceModel ?: name,
                            firmware = deviceInfo?.firmware
                        )
                        Log.i(TAG, "Garmin streams fully armed and active!")
                        startHeartbeat()
                    }
                }
            }
            is Mlr.DecodedPacket.Data -> {
                val gfdiHandle = handles[GarminConstants.Service.GFDI]
                val hrHandle = handles[GarminConstants.Service.REALTIME_HR]
                val accelHandle = handles[GarminConstants.Service.REALTIME_ACCELEROMETER]

                when (decoded.handle) {
                    gfdiHandle -> {
                        val rawMsg = cobsCodec.receivedBytes(decoded.servicePayload)
                        if (rawMsg != null) {
                            val gfdiMsg = Gfdi.parseMessage(rawMsg)
                            if (gfdiMsg != null) {
                                handleGfdiMessage(gfdiHandle, gfdiMsg)
                            }
                        }
                    }
                    hrHandle -> {
                        val hr = GarminMetrics.parseHeartRate(decoded.servicePayload)
                        if (hr != null) {
                            _heartRate.value = hr
                        }
                    }
                    accelHandle -> {
                        val packet = GarminMetrics.parseAccelerometer(decoded.servicePayload)
                        if (packet != null) {
                            for (sample in packet.samples) {
                                _accelSamples.tryEmit(sample)
                            }
                        }
                    }
                }
            }
        }
    }

    private fun handleGfdiMessage(gfdiHandle: Int, message: Gfdi.Message) {
        // Auto-ack message if not a response
        if (message.type != GarminConstants.Message.RESPONSE) {
            val ack = Gfdi.buildStatusAck(message.type)
            sendGfdi(gfdiHandle, ack)
        }

        when (message.type) {
            GarminConstants.Message.CURRENT_TIME_REQUEST -> {
                val timeResp = Gfdi.buildTimeResponse()
                sendGfdi(gfdiHandle, timeResp)
            }
            GarminConstants.Message.DEVICE_INFORMATION -> {
                val info = Gfdi.parseDeviceInfo(message)
                if (info != null) {
                    deviceInfo = info
                    val cur = _connectionState.value
                    if (cur is GarminConnectionState.Connected) {
                        _connectionState.value = cur.copy(
                            model = info.deviceModel.ifBlank { cur.model },
                            firmware = info.firmware
                        )
                    }
                    Log.i(TAG, "Identified Garmin device: ${info.deviceModel} (firmware ${info.firmware})")
                }
            }
        }
    }
}
