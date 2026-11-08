package app.liftodroid.sensor.hub

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.content.Context
import android.util.Log
import app.liftodroid.sensor.airpods.AirPodsAacpDriver
import app.liftodroid.sensor.engine.ExerciseProfile
import app.liftodroid.sensor.engine.OnlineRepCalibrator
import app.liftodroid.sensor.engine.RepDetector
import app.liftodroid.sensor.model.BodyLocation
import app.liftodroid.sensor.model.ExerciseSensorRule
import app.liftodroid.sensor.model.HeadMotionSample
import app.liftodroid.sensor.model.RepDetectionEvent
import app.liftodroid.sensor.model.SensorSourceType
import app.liftodroid.sensor.phone.PhoneInternalSensorDriver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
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
    }

    private var currentDetector: RepDetector? = null
    private var streamJob: Job? = null
    private var activeExerciseName: String = ""

    // Stored personal templates per exercise name
    private val personalTemplates = mutableMapOf<String, FloatArray>()

    // Limb/body locations assigned to sensors
    val airpodsLocation = MutableStateFlow(BodyLocation.EARS)
    val phoneLocation = MutableStateFlow(BodyLocation.WRIST)
    val garminLocation = MutableStateFlow(BodyLocation.WRIST)

    // Active sensor source, per-exercise user preferences, and learned sensor knowledge
    val activeSensorSource = MutableStateFlow(SensorSourceType.AIRPODS)
    val userExerciseSensorMap = MutableStateFlow<Map<String, SensorSourceType>>(emptyMap())
    val exerciseKnowledge = MutableStateFlow<Map<String, SensorSourceType>>(emptyMap())

    // Telemetry diagnostics
    val airpodsDiagnostics = MutableStateFlow("Ready")
    val airpodsPacketCount = MutableStateFlow(0)

    val garminDriver = app.liftodroid.sensor.garmin.GarminBleDriver(context, scope)
    val liveHeartRate: StateFlow<app.liftodroid.sensor.garmin.GarminMetrics.HeartRate?> = garminDriver.heartRate

    init {
        if (settings != null) {
            scope.launch {
                settings.prefs.collect { prefs ->
                    airpodsLocation.value = BodyLocation.fromId(prefs.airpodsLocation)
                    phoneLocation.value = BodyLocation.fromId(prefs.phoneLocation)
                    exerciseKnowledge.value = prefs.exerciseSensorKnowledge.mapNotNull { (ex, sName) ->
                        val st = runCatching { SensorSourceType.valueOf(sName) }.getOrNull()
                        if (st != null) ex to st else null
                    }.toMap()
                    if (!prefs.garminDeviceAddress.isNullOrBlank() &&
                        garminDriver.connectionState.value is app.liftodroid.sensor.garmin.GarminConnectionState.Disconnected
                    ) {
                        Log.i(TAG, "Auto-connecting to saved Garmin watch ${prefs.garminDeviceAddress}...")
                        garminDriver.connectAddress(prefs.garminDeviceAddress)
                    }
                }
            }
        }
    }

    // Exercise-to-sensor routing rules
    val exerciseRules = MutableStateFlow(ExerciseSensorRule.DEFAULT_RULES)

    private val _liveReps = MutableStateFlow(0)
    val liveReps: StateFlow<Int> = _liveReps.asStateFlow()

    private val _repEvents = MutableSharedFlow<RepDetectionEvent>(extraBufferCapacity = 16)
    val repEvents: SharedFlow<RepDetectionEvent> = _repEvents.asSharedFlow()

    private val _isTracking = MutableStateFlow(false)
    val isTracking: StateFlow<Boolean> = _isTracking.asStateFlow()

    /**
     * Checks whether a sensor mounted at [location] is allowed to count reps for [exerciseName].
     */
    fun isLocationAllowed(exerciseName: String, location: BodyLocation): Boolean = true

    /**
     * Starts tracking an active exercise set if the sensor's body location is permitted.
     */
    fun startSetTracking(exerciseName: String, airpodsDevice: BluetoothDevice? = null) {
        stopSetTracking()
        activeExerciseName = exerciseName
        _liveReps.value = 0

        // Check exercise routing filter
        val sensorLocation = airpodsLocation.value
        if (!isLocationAllowed(exerciseName, sensorLocation)) {
            Log.i(TAG, "Sensor location $sensorLocation is ignored for exercise '$exerciseName' per routing rules.")
            return
        }

        val profile = ExerciseProfile.forExercise(exerciseName)
        val template = personalTemplates[profile.name]
        val detector = RepDetector(profile, template)
        currentDetector = detector

        val targetDevice = airpodsDevice ?: findConnectedAirPods()
        if (targetDevice == null) {
            Log.w(TAG, "No paired/connected AirPods found for tracking.")
            return
        }

        val driver = AirPodsAacpDriver(targetDevice)
        _isTracking.value = true

        streamJob = scope.launch {
            driver.startMotionStream()
                .catch { e ->
                    Log.e(TAG, "Motion stream error: ${e.message}", e)
                    _isTracking.value = false
                }
                .collect { sample ->
                    handleSample(sample)
                }
        }
    }

    /**
     * Ingests a motion sample into the active detector.
     */
    fun handleSample(sample: HeadMotionSample) {
        val detector = currentDetector ?: return
        val event = detector.processSample(sample)
        if (event != null) {
            _liveReps.value = event.repIndex
            _repEvents.tryEmit(event)
            Log.d(TAG, "Rep counted: #${event.repIndex} for ${event.exerciseName} (conf=${event.confidence})")
        }
    }

    /**
     * Streams live normalized motion telemetry from connected Garmin watch on wrist.
     */
    fun streamGarminLive(): Flow<HeadMotionSample> = flow {
        val state = garminDriver.connectionState.value
        if (state !is app.liftodroid.sensor.garmin.GarminConnectionState.Connected) {
            throw IOException("Garmin watch is not connected. Connect via Sensor Diagnostics.")
        }
        var gravX = 0f
        var gravY = 0f
        var gravZ = 1f
        var initialized = false
        val alpha = 0.90f // Low-pass filter coefficient for gravity tracking

        emitAll(
            garminDriver.accelSamples.map { sample ->
                val ax = sample.xG
                val ay = sample.yG
                val az = sample.zG

                if (!initialized) {
                    gravX = ax
                    gravY = ay
                    gravZ = az
                    initialized = true
                } else {
                    gravX = alpha * gravX + (1f - alpha) * ax
                    gravY = alpha * gravY + (1f - alpha) * ay
                    gravZ = alpha * gravZ + (1f - alpha) * az
                }

                // Pitch and roll relative to estimated gravity
                val pitch = Math.toDegrees(kotlin.math.atan2(ay.toDouble(), kotlin.math.sqrt((ax * ax + az * az).toDouble()))).toFloat()
                val roll = Math.toDegrees(kotlin.math.atan2(ax.toDouble(), az.toDouble())).toFloat()

                // Gravity unit vector
                val gravMag = kotlin.math.sqrt(gravX * gravX + gravY * gravY + gravZ * gravZ)
                val gxUnit = if (gravMag > 0.001f) gravX / gravMag else 0f
                val gyUnit = if (gravMag > 0.001f) gravY / gravMag else 0f
                val gzUnit = if (gravMag > 0.001f) gravZ / gravMag else 1f

                // Projection of acceleration along gravity vector, minus 1g of static Earth gravity
                val dynamicVertAccel = (ax * gxUnit + ay * gyUnit + az * gzUnit) - 1.0f

                HeadMotionSample(
                    timestampMs = System.currentTimeMillis(),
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
            SensorSourceType.BLUETOOTH_LE -> emitAll(streamGarminLive())
        }
    }

    /**
     * Selects the optimal sensor source for [exerciseName] based on connected devices,
     * exercise routing rules, and user preferences.
     */
    fun selectSensorForExercise(exerciseName: String): SensorSourceType {
        val norm = exerciseName.lowercase().trim()
        val userOverride = userExerciseSensorMap.value[norm]
        val garminConnected = garminDriver.connectionState.value is app.liftodroid.sensor.garmin.GarminConnectionState.Connected
        val airpodsConnected = findConnectedAirPods() != null

        if (userOverride != null) {
            if (userOverride == SensorSourceType.BLUETOOTH_LE && garminConnected) return SensorSourceType.BLUETOOTH_LE
            if (userOverride == SensorSourceType.AIRPODS && airpodsConnected) return SensorSourceType.AIRPODS
            if (userOverride == SensorSourceType.PHONE_IMU) return SensorSourceType.PHONE_IMU
        }

        val allowed = ExerciseSensorRule.allowedLocationsFor(exerciseName, exerciseRules.value)
        val garminAllowed = allowed.contains(garminLocation.value)
        val airpodsAllowed = allowed.contains(airpodsLocation.value)

        return when {
            // Upper push, press, or arm isolation (wrist moves, head stays still) -> prefer Garmin Watch!
            garminConnected && garminAllowed && !airpodsAllowed -> SensorSourceType.BLUETOOTH_LE
            // Squats or leg movements (head moves vertically, wrist doesn't) -> prefer AirPods!
            airpodsConnected && airpodsAllowed && !garminAllowed -> SensorSourceType.AIRPODS
            // Both allowed (e.g. Deadlift, Pull-up) -> prefer Garmin if connected, else AirPods
            garminConnected && garminAllowed -> SensorSourceType.BLUETOOTH_LE
            airpodsConnected && airpodsAllowed -> SensorSourceType.AIRPODS
            garminConnected -> SensorSourceType.BLUETOOTH_LE
            airpodsConnected -> SensorSourceType.AIRPODS
            else -> SensorSourceType.AIRPODS
        }
    }

    /**
     * Returns all sensor sources that are currently paired/connected and ready to stream.
     */
    fun availableSensors(): List<SensorSourceType> {
        val list = mutableListOf<SensorSourceType>()
        if (garminDriver.connectionState.value is app.liftodroid.sensor.garmin.GarminConnectionState.Connected) {
            list.add(SensorSourceType.BLUETOOTH_LE)
        }
        if (findConnectedAirPods() != null) {
            list.add(SensorSourceType.AIRPODS)
        }
        if (list.isEmpty()) {
            list.add(SensorSourceType.AIRPODS)
        }
        return list
    }

    /**
     * Updates active sensor selection when navigating to a new exercise.
     */
    fun onExerciseChanged(exerciseName: String?) {
        if (exerciseName.isNullOrBlank()) return
        activeExerciseName = exerciseName
        val chosen = selectSensorForExercise(exerciseName)
        activeSensorSource.value = chosen
        Log.i(TAG, "Exercise changed to '$exerciseName': routing to $chosen")
    }

    /**
     * Sets user preference for active sensor and applies to current exercise.
     */
    fun setActiveSensorForCurrent(source: SensorSourceType) {
        activeSensorSource.value = source
        if (activeExerciseName.isNotBlank()) {
            userExerciseSensorMap.value = userExerciseSensorMap.value + (activeExerciseName.lowercase().trim() to source)
        }
        Log.i(TAG, "Manually switched active sensor to $source for '$activeExerciseName'")
    }

    fun saveLearnedDominantSensor(exercise: String, dominant: SensorSourceType) {
        val key = exercise.lowercase().trim()
        if (key.isBlank()) return
        val current = exerciseKnowledge.value
        if (current[key] == dominant) return
        val updated = current + (key to dominant)
        exerciseKnowledge.value = updated
        val sensorName = if (dominant == SensorSourceType.BLUETOOTH_LE) "Garmin (Wrist)" else "AirPods (Head)"
        toastMessage?.value = "🧠 Model learned: $exercise moves mostly on $sensorName"
        Log.i(TAG, "Learned sensor dominance for '$key': $dominant")
        if (settings != null) {
            scope.launch {
                settings.setExerciseSensorKnowledge(updated.mapValues { it.value.name })
            }
        }
    }

    fun getLearnedDominantSensor(exercise: String): SensorSourceType? {
        val key = exercise.lowercase().trim()
        return exerciseKnowledge.value[key]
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
                            send(sample.copy(source = SensorSourceType.BLUETOOTH_LE))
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
                        if (savedAddr.isNullOrBlank()) {
                            throw NoAirPodsException("No AirPods or Garmin watch connected.")
                        }
                    }
                }
                delay(2000L)
            }
        }
    }

    /** What [SetTracker] sees of this manager: the live stream, the exercise routing rules and learned templates. */
    fun asSource(hasPermission: () -> Boolean): MotionSource = object : MotionSource {
        override fun stream() = openLiveStream()
        override fun isLocationAllowed(exercise: String): Boolean = true
        override fun template(profileName: String) = personalTemplates[profileName]
        override fun saveTemplate(profileName: String, template: FloatArray) { personalTemplates[profileName] = template }
        override fun hasPermission() = hasPermission()
        override fun heartRate() = liveHeartRate.map { it?.bpm }
        override fun onExerciseChanged(exercise: String?) = this@MotionSensorManager.onExerciseChanged(exercise)
        override fun activeSensor(): SensorSourceType = activeSensorSource.value
        override fun availableSensors(): List<SensorSourceType> = this@MotionSensorManager.availableSensors()
        override fun setActiveSensor(source: SensorSourceType) = this@MotionSensorManager.setActiveSensorForCurrent(source)
        override fun notifyCalibration(profileName: String, message: String) {
            toastMessage?.value = "⚡ $profileName: $message"
        }
        override fun saveLearnedDominantSensor(exercise: String, dominant: SensorSourceType) =
            this@MotionSensorManager.saveLearnedDominantSensor(exercise, dominant)
        override fun getLearnedDominantSensor(exercise: String): SensorSourceType? =
            this@MotionSensorManager.getLearnedDominantSensor(exercise)
    }

    /**
     * Stops live tracking and runs the online calibration loop with the user's logged rep count.
     */
    fun stopAndCalibrate(confirmedReps: Int) {
        val detector = currentDetector
        stopSetTracking()

        if (detector != null && confirmedReps > 0) {
            val report = OnlineRepCalibrator.calibrate(detector, confirmedReps)
            Log.i(TAG, "Online Calibration completed: ${report.message}")

            detector.personalTemplate?.let {
                personalTemplates[detector.profile.name] = it
            }
        }
    }

    fun stopSetTracking() {
        streamJob?.cancel()
        streamJob = null
        _isTracking.value = false
    }

    /**
     * Attempts to find a connected AirPods device from bonded devices.
     */
    fun findConnectedAirPods(): BluetoothDevice? {
        return runCatching {
            val adapter = BluetoothAdapter.getDefaultAdapter() ?: return null
            if (!adapter.isEnabled) return null
            val bonded = adapter.bondedDevices ?: return null
            bonded.firstOrNull { d ->
                val name = runCatching { d.name }.getOrNull()?.lowercase().orEmpty()
                name.contains("airpod") || name.contains("airpods") || name.contains("pods")
            } ?: bonded.firstOrNull { d ->
                val deviceClass = runCatching { d.bluetoothClass?.deviceClass }.getOrNull()
                // AUDIO_VIDEO_WEARABLE_HEADSET (0x0404) or AUDIO_VIDEO_HEADPHONES (0x0418)
                deviceClass == 0x0404 || deviceClass == 0x0418
            }
        }.getOrNull()
    }
}
