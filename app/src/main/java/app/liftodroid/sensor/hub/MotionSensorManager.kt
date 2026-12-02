package app.liftodroid.sensor.hub

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.content.Context
import android.util.Log
import app.liftodroid.sensor.airpods.AirPodsAacpDriver
import app.liftodroid.sensor.engine.ExerciseMotionModel
import app.liftodroid.sensor.engine.SampleClock
import app.liftodroid.sensor.model.BodyLocation
import app.liftodroid.sensor.model.ExerciseSensorRule
import app.liftodroid.sensor.model.HeadMotionSample
import app.liftodroid.sensor.model.SensorSourceType
import app.liftodroid.sensor.phone.PhoneInternalSensorDriver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.IOException

/**
 * High-level coordinator managing motion sensor bindings, limb assignments,
 * exercise routing, and live rep counting.
 */
class MotionSensorManager(
    private val context: Context,
    private val scope: CoroutineScope,
    private val settings: app.liftodroid.data.local.SettingsStore? = null,
    private val toastMessage: MutableStateFlow<String?>? = null,
) {
    companion object {
        private const val TAG = "MotionSensorManager"
        private const val GRAVITY_TAU_MS = 1500f
        private const val TILT_TAU_MS = 200f
    }

    // Limb/body locations assigned to sensors
    val airpodsLocation = MutableStateFlow(BodyLocation.EARS)
    val phoneLocation = MutableStateFlow(BodyLocation.WRIST)
    val garminLocation = MutableStateFlow(BodyLocation.WRIST)

    /** The earbuds the lifter chose as the head sensor (Bluetooth address), or null to find AirPods by name. */
    val preferredHeadAddress = MutableStateFlow<String?>(null)

    /**
     * What the rep counter has learned, per exercise (keyed by [ExerciseMotionModel.key]). Kept here in memory for
     * the tracker and the training-data screen, and written through to settings on every change.
     */
    val models = MutableStateFlow<Map<String, ExerciseMotionModel>>(emptyMap())
    /** Bumped when training data is edited by hand, so the live tracker reads it again. */
    val modelsEdited = MutableStateFlow(0)

    // Telemetry diagnostics
    val airpodsDiagnostics = MutableStateFlow("Ready")
    val airpodsPacketCount = MutableStateFlow(0)

    /** Companion mode: the LiftoDroid watch as the wrist sensor (set by the app container). */
    @Volatile var watchWrist: app.liftodroid.wear.WatchWrist? = null

    val garminDriver = app.liftodroid.sensor.garmin.GarminBleDriver(context, scope)
    val liveHeartRate: StateFlow<app.liftodroid.sensor.garmin.GarminMetrics.HeartRate?> = garminDriver.heartRate

    init {
        if (settings != null) {
            scope.launch {
                settings.prefs.collect { prefs ->
                    airpodsLocation.value = BodyLocation.fromId(prefs.airpodsLocation)
                    phoneLocation.value = BodyLocation.fromId(prefs.phoneLocation)
                    preferredHeadAddress.value = prefs.headDeviceAddress
                    if (!prefs.garminDeviceAddress.isNullOrBlank() &&
                        garminDriver.connectionState.value is app.liftodroid.sensor.garmin.GarminConnectionState.Disconnected
                    ) {
                        Log.i(TAG, "Auto-connecting to saved Garmin watch ${prefs.garminDeviceAddress}...")
                        garminDriver.connectAddress(prefs.garminDeviceAddress)
                    }
                }
            }
            scope.launch {
                // Anything learned before the stored models were read wins over what was stored.
                val stored = settings.motionModels.first()
                models.update { stored + it }
            }
        }
    }

    // Exercise-to-sensor routing rules
    val exerciseRules = MutableStateFlow(ExerciseSensorRule.DEFAULT_RULES)

    /**
     * Checks whether a sensor mounted at [location] is allowed to count reps for [exerciseName]. Every sensor is
     * recorded on every lift: which one counts is learned, not ruled out up front.
     */
    fun isLocationAllowed(exerciseName: String, location: BodyLocation): Boolean = true

    // ------------------------------------------------------------------------------------------ training data

    fun model(exercise: String): ExerciseMotionModel? = models.value[ExerciseMotionModel.key(exercise)]

    fun saveModel(model: ExerciseMotionModel) {
        val key = ExerciseMotionModel.key(model.name)
        if (key.isBlank()) return
        models.update { it + (key to model) }
        persist { it + (key to model) }
        watchWrist?.share(model)
    }

    /** Companion mode: the watch learned something about a lift; keep its better-trained wrist settings. */
    fun applyShared(theirs: ExerciseMotionModel) {
        val key = ExerciseMotionModel.key(theirs.name)
        if (key.isBlank()) return
        val merged = app.liftodroid.wearsync.MotionModelSync.merge(models.value[key], theirs) ?: return
        models.update { it + (key to merged) }
        persist { it + (key to merged) }
        modelsEdited.update { it + 1 }
    }

    /** Count [exercise] on [sensor] from now on, or let the counter choose again with null. */
    fun pinSensor(exercise: String, sensor: SensorSourceType?) {
        val current = model(exercise) ?: ExerciseMotionModel(name = exercise)
        saveModel(current.copy(pinnedSource = sensor?.id))
        modelsEdited.update { it + 1 }
    }

    /** Forget what was learned about one exercise. */
    fun resetModel(exercise: String) {
        val key = ExerciseMotionModel.key(exercise)
        models.update { it - key }
        persist { it - key }
        modelsEdited.update { it + 1 }
    }

    /** Forget everything the rep counter has learned. */
    fun resetAllModels() {
        models.value = emptyMap()
        persist { emptyMap() }
        modelsEdited.update { it + 1 }
    }

    private fun persist(change: (Map<String, ExerciseMotionModel>) -> Map<String, ExerciseMotionModel>) {
        if (settings != null) scope.launch { settings.editMotionModels(change) }
    }

    /**
     * Streams live normalized motion telemetry from connected Garmin watch on wrist.
     */
    fun streamGarminLive(): Flow<HeadMotionSample> = flow {
        val state = garminDriver.connectionState.value
        if (state !is app.liftodroid.sensor.garmin.GarminConnectionState.Connected) {
            throw IOException("Garmin watch is not connected. Connect via Sensor Diagnostics.")
        }
        // Slow: what "down" is. Fast enough to follow the arm turning over, slow enough that a rep's own
        // acceleration isn't mistaken for gravity (which would flatten the very signal reps are counted on).
        var gravX = 0f
        var gravY = 0f
        var gravZ = 1f
        // Quick: the forearm's tilt against gravity, for lifts that turn the wrist rather than move it (curls).
        var tiltX = 0f
        var tiltY = 0f
        var tiltZ = 1f
        var initialized = false
        var lastT = 0L
        val sampleClock = SampleClock()

        emitAll(
            garminDriver.accelSamples.map { sample ->
                val ax = sample.xG
                val ay = sample.yG
                val az = sample.zG
                // Samples arrive several to a packet: space them out instead of stamping a burst with one instant.
                val t = sampleClock.stamp(System.currentTimeMillis())

                if (!initialized) {
                    gravX = ax; gravY = ay; gravZ = az
                    tiltX = ax; tiltY = ay; tiltZ = az
                    initialized = true
                } else {
                    val dt = (t - lastT).coerceIn(1L, 250L).toFloat()
                    val kg = 1f - kotlin.math.exp(-dt / GRAVITY_TAU_MS)
                    gravX += (ax - gravX) * kg
                    gravY += (ay - gravY) * kg
                    gravZ += (az - gravZ) * kg
                    val kt = 1f - kotlin.math.exp(-dt / TILT_TAU_MS)
                    tiltX += (ax - tiltX) * kt
                    tiltY += (ay - tiltY) * kt
                    tiltZ += (az - tiltZ) * kt
                }
                lastT = t

                val pitch = Math.toDegrees(kotlin.math.atan2(tiltY.toDouble(), kotlin.math.sqrt((tiltX * tiltX + tiltZ * tiltZ).toDouble()))).toFloat()
                val roll = Math.toDegrees(kotlin.math.atan2(tiltX.toDouble(), tiltZ.toDouble())).toFloat()

                // Gravity unit vector
                val gravMag = kotlin.math.sqrt(gravX * gravX + gravY * gravY + gravZ * gravZ)
                val gxUnit = if (gravMag > 0.001f) gravX / gravMag else 0f
                val gyUnit = if (gravMag > 0.001f) gravY / gravMag else 0f
                val gzUnit = if (gravMag > 0.001f) gravZ / gravMag else 1f

                // Projection of acceleration along gravity vector, minus 1g of static Earth gravity
                val dynamicVertAccel = (ax * gxUnit + ay * gyUnit + az * gzUnit) - 1.0f

                HeadMotionSample(
                    timestampMs = t,
                    pitchDeg = pitch,
                    yawDeg = 0f,
                    rollDeg = roll,
                    accelX = ax,
                    accelY = ay,
                    accelZ = az,
                    verticalAccel = dynamicVertAccel,
                    source = SensorSourceType.BLUETOOTH_LE
                )
            }
        )
    }

    /**
     * Streams live motion telemetry from connected AirPods.
     */
    fun streamAirPodsLive(): Flow<HeadMotionSample> = flow {
        val target = findConnectedAirPods()
            ?: throw NoAirPodsException("No AirPods found. Pair them in Bluetooth settings and put them in.")
        airpodsPacketCount.value = 0
        airpodsDiagnostics.value = "Connecting to ${runCatching { target.name }.getOrNull() ?: "AirPods"}..."
        val driver = AirPodsAacpDriver(target) { pkts, _, status ->
            airpodsPacketCount.value = pkts
            airpodsDiagnostics.value = status
        }
        emitAll(driver.startMotionStream())
    }

    /**
     * Returns a live diagnostic stream from the selected sensor source for real-time testing.
     */
    fun testMotionStream(sourceType: SensorSourceType): Flow<HeadMotionSample> = flow {
        when (sourceType) {
            SensorSourceType.AIRPODS -> emitAll(streamAirPodsLive())
            SensorSourceType.PHONE_IMU -> emitAll(PhoneInternalSensorDriver(context).startMotionStream())
            SensorSourceType.BLUETOOTH_LE -> {
                val w = watchWrist
                val garminUp = garminDriver.connectionState.value is app.liftodroid.sensor.garmin.GarminConnectionState.Connected
                if (!garminUp && w != null && w.available()) emitAll(w.stream()) else emitAll(streamGarminLive())
            }
        }
    }

    @Volatile private var cachedAvailSensors: List<SensorSourceType> = emptyList()
    @Volatile private var cachedAvailAtMs: Long = 0L
    @Volatile private var cachedAvailGarminConnected: Boolean = false
    @Volatile private var cachedAvailPreferredAddr: String? = null
    @Volatile private var cachedAvailWatch: Boolean = false

    /**
     * Returns all sensor sources that are currently paired/connected and ready to stream.
     * Cached briefly so hot-path callers never flood the Bluetooth system service with Binder IPCs.
     */
    fun availableSensors(): List<SensorSourceType> {
        val now = System.currentTimeMillis()
        val garminUp = garminDriver.connectionState.value is app.liftodroid.sensor.garmin.GarminConnectionState.Connected
        val pref = preferredHeadAddress.value
        val watchUp = watchWrist?.available() == true
        if (cachedAvailSensors.isNotEmpty() &&
            watchUp == cachedAvailWatch &&
            now - cachedAvailAtMs < 3_000L &&
            garminUp == cachedAvailGarminConnected &&
            pref == cachedAvailPreferredAddr
        ) {
            return cachedAvailSensors
        }
        val list = mutableListOf<SensorSourceType>()
        if (garminUp || watchUp) {
            list.add(SensorSourceType.BLUETOOTH_LE)
        }
        if (findConnectedAirPods() != null) {
            list.add(SensorSourceType.AIRPODS)
        }
        if (list.isEmpty()) {
            list.add(SensorSourceType.AIRPODS)
        }
        cachedAvailSensors = list
        cachedAvailAtMs = now
        cachedAvailGarminConnected = garminUp
        cachedAvailPreferredAddr = pref
        cachedAvailWatch = watchUp
        return list
    }

    /**
     * The motion stream for live workout tracking. Concurrently ingests all available sensors
     * (Garmin watch on wrist + AirPods on head) so all lifts benefit from multi-sensor intelligence.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun openLiveStream(): Flow<HeadMotionSample> = channelFlow {
        val garminState = garminDriver.connectionState.value
        val garminConnected = garminState is app.liftodroid.sensor.garmin.GarminConnectionState.Connected
        val airpodsFound = findConnectedAirPods() != null

        Log.i(TAG, "Opening live multi-sensor stream (Garmin: $garminConnected, AirPods: $airpodsFound)")

        // 1. Concurrently stream Garmin watch: auto-connect if saved watch is disconnected, and keep streaming
        launch {
            while (isActive) {
                val savedAddr = settings?.prefs?.first()?.garminDeviceAddress
                val conn = garminDriver.connectionState.value
                if (!savedAddr.isNullOrBlank() && conn is app.liftodroid.sensor.garmin.GarminConnectionState.Disconnected) {
                    Log.i(TAG, "Live workout stream: auto-connecting to saved Garmin $savedAddr")
                    garminDriver.connectAddress(savedAddr)
                }

                if (garminDriver.connectionState.value is app.liftodroid.sensor.garmin.GarminConnectionState.Connected) {
                    try {
                        streamGarminLive().collect { sample ->
                            // One wrist: while the LiftoDroid watch is streaming, it is the wrist.
                            if (watchWrist?.streaming() != true) send(sample.copy(source = SensorSourceType.BLUETOOTH_LE))
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Throwable) {
                        Log.w(TAG, "Garmin live stream dropped: ${e.message}")
                    }
                }
                delay(2000L)
            }
        }

        // 1b. Companion mode: the LiftoDroid watch, while it's linked.
        launch {
            while (isActive) {
                val w = watchWrist
                if (w != null && w.available()) {
                    try {
                        w.stream().collect { send(it) }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Throwable) {
                        Log.w(TAG, "Watch wrist stream dropped: ${e.message}")
                    }
                }
                delay(2000L)
            }
        }

        // 2. Concurrently stream AirPods: continuously look for connected AirPods and stream motion
        launch {
            while (isActive) {
                val target = findConnectedAirPods()
                if (target != null) {
                    try {
                        streamAirPodsLive().collect { sample ->
                            send(sample.copy(source = SensorSourceType.AIRPODS))
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Throwable) {
                        Log.w(TAG, "AirPods live stream dropped: ${e.message}")
                    }
                } else {
                    val isGarminLive = garminDriver.connectionState.value is app.liftodroid.sensor.garmin.GarminConnectionState.Connected
                    if (!isGarminLive && garminDriver.connectionState.value is app.liftodroid.sensor.garmin.GarminConnectionState.Disconnected) {
                        val savedAddr = settings?.prefs?.first()?.garminDeviceAddress
                        if (savedAddr.isNullOrBlank() && watchWrist?.available() != true) {
                            throw NoAirPodsException("No AirPods or watch connected.")
                        }
                    }
                }
                delay(2000L)
            }
        }
    }

    /** What [SetTracker] sees of this manager: the live stream and what has been learned about each lift. */
    fun asSource(hasPermission: () -> Boolean): MotionSource = object : MotionSource {
        override fun stream() = openLiveStream()
        override fun isLocationAllowed(exercise: String): Boolean = true
        override fun hasPermission() = hasPermission()
        override fun heartRate() = kotlinx.coroutines.flow.combine(
            liveHeartRate.map { it?.bpm },
            watchWrist?.heartRate ?: kotlinx.coroutines.flow.flowOf(null),
        ) { garmin, watch -> garmin ?: watch }
        override fun availableSensors(): List<SensorSourceType> = this@MotionSensorManager.availableSensors()
        override fun model(exercise: String): ExerciseMotionModel? = this@MotionSensorManager.model(exercise)
        override fun saveModel(model: ExerciseMotionModel) = this@MotionSensorManager.saveModel(model)
        override fun notifyCalibration(exercise: String, message: String) {
            toastMessage?.value = "$exercise: $message"
        }
    }

    /** Every device paired with the phone, with whether it's connected right now. Empty without permission. */
    fun pairedDevices(): List<Pair<BluetoothDevice, PairedDevice>> = runCatching {
        val adapter = BluetoothAdapter.getDefaultAdapter() ?: return emptyList()
        if (!adapter.isEnabled) return emptyList()
        adapter.bondedDevices.orEmpty().map { d ->
            val cls = runCatching { d.bluetoothClass?.majorDeviceClass }.getOrNull()
            d to PairedDevice(
                address = d.address,
                name = runCatching { d.name }.getOrNull() ?: d.address,
                isAudio = cls == android.bluetooth.BluetoothClass.Device.Major.AUDIO_VIDEO,
                connected = isConnected(d),
            )
        }
    }.getOrDefault(emptyList())

    /** BluetoothDevice.isConnected() is hidden API, but present on every Android version this app runs on. */
    private val isConnectedMethod by lazy {
        runCatching { BluetoothDevice::class.java.getMethod("isConnected") }.getOrNull()
    }

    private fun isConnected(d: BluetoothDevice): Boolean =
        runCatching { (isConnectedMethod?.invoke(d) as? Boolean) ?: false }.getOrDefault(false)

    /** The earbuds the head sensor will stream from: see [HeadDevices.pick]. */
    fun headDevice(): Pair<BluetoothDevice, PairedDevice>? {
        val paired = pairedDevices()
        val chosen = HeadDevices.pick(paired.map { it.second }, preferredHeadAddress.value) ?: return null
        return paired.first { it.second.address == chosen.address }
    }

    /** The AirPods (or other earbuds) to stream head motion from: the chosen pair, else the best guess. */
    fun findConnectedAirPods(): BluetoothDevice? = headDevice()?.first
}
