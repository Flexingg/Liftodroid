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
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import java.io.IOException

/**
 * High-level coordinator managing motion sensor bindings, limb assignments,
 * exercise routing, and live rep counting.
 */
class MotionSensorManager(
    private val context: Context,
    private val scope: CoroutineScope,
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

    // Telemetry diagnostics
    val airpodsDiagnostics = MutableStateFlow("Ready")
    val airpodsPacketCount = MutableStateFlow(0)

    val garminDriver = app.liftodroid.sensor.garmin.GarminBleDriver(context, scope)
    val liveHeartRate: StateFlow<app.liftodroid.sensor.garmin.GarminMetrics.HeartRate?> = garminDriver.heartRate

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
    fun isLocationAllowed(exerciseName: String, location: BodyLocation): Boolean {
        val allowed = ExerciseSensorRule.allowedLocationsFor(exerciseName, exerciseRules.value)
        return allowed.contains(location)
    }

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
     * Returns a live diagnostic stream from the selected sensor source for real-time testing.
     */
    fun testMotionStream(sourceType: SensorSourceType): Flow<HeadMotionSample> = flow {
        when (sourceType) {
            SensorSourceType.AIRPODS -> {
                airpodsDiagnostics.value = "Searching for paired AirPods..."
                airpodsPacketCount.value = 0
                val target = findConnectedAirPods()
                    ?: throw IOException("No connected AirPods found. Please ensure your AirPods are paired and connected in Bluetooth settings.")
                airpodsDiagnostics.value = "Connecting to ${runCatching { target.name }.getOrNull() ?: "AirPods"}..."
                val driver = AirPodsAacpDriver(target) { pkts, bytes, status ->
                    airpodsPacketCount.value = pkts
                    airpodsDiagnostics.value = status
                }
                emitAll(driver.startMotionStream())
            }
            SensorSourceType.PHONE_IMU -> {
                emitAll(PhoneInternalSensorDriver(context).startMotionStream())
            }
            SensorSourceType.BLUETOOTH_LE -> {
                val state = garminDriver.connectionState.value
                if (state !is app.liftodroid.sensor.garmin.GarminConnectionState.Connected) {
                    throw IOException("Garmin watch is not connected. Please connect your Garmin watch in Sensor Diagnostics.")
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
                        // Yields ~0.0g when stationary at any wrist angle, and real dynamic acceleration during movement
                        val dynamicVertAccel = (ax * gxUnit + ay * gyUnit + az * gzUnit) - 1.0f

                        HeadMotionSample(
                            timestampMs = System.currentTimeMillis(),
                            pitchDeg = pitch,
                            yawDeg = 0f,
                            rollDeg = roll,
                            accelX = ax,
                            accelY = ay,
                            accelZ = az,
                            verticalAccel = dynamicVertAccel
                        )
                    }
                )
            }
        }
    }

    /**
     * The motion stream for live workout tracking. Unlike [testMotionStream] it is meant to stay open for a whole
     * workout and says clearly when there are simply no AirPods to connect to.
     */
    fun openLiveStream(): Flow<HeadMotionSample> = flow {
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

    /** What [SetTracker] sees of this manager: the live stream, the exercise routing rules and learned templates. */
    fun asSource(hasPermission: () -> Boolean): MotionSource = object : MotionSource {
        override fun stream() = openLiveStream()
        override fun isLocationAllowed(exercise: String) = this@MotionSensorManager.isLocationAllowed(exercise, airpodsLocation.value)
        override fun template(profileName: String) = personalTemplates[profileName]
        override fun saveTemplate(profileName: String, template: FloatArray) { personalTemplates[profileName] = template }
        override fun hasPermission() = hasPermission()
        override fun heartRate() = liveHeartRate.map { it?.bpm }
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
