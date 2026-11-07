package app.liftodroid.sensor.hub

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.content.Context
import android.util.Log
import app.liftodroid.sensor.airpods.AirPodsAacpDriver
import app.liftodroid.sensor.engine.ExerciseProfile
import app.liftodroid.sensor.engine.OnlineRepCalibrator
import app.liftodroid.sensor.engine.RepDetector
import app.liftodroid.sensor.model.HeadMotionSample
import app.liftodroid.sensor.model.RepDetectionEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch

/**
 * High-level coordinator managing motion sensor bindings and live rep counting.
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

    private val _liveReps = MutableStateFlow(0)
    val liveReps: StateFlow<Int> = _liveReps.asStateFlow()

    private val _repEvents = MutableSharedFlow<RepDetectionEvent>(extraBufferCapacity = 16)
    val repEvents: SharedFlow<RepDetectionEvent> = _repEvents.asSharedFlow()

    private val _isTracking = MutableStateFlow(false)
    val isTracking: StateFlow<Boolean> = _isTracking.asStateFlow()

    /**
     * Starts tracking an active exercise set.
     */
    fun startSetTracking(exerciseName: String, airpodsDevice: BluetoothDevice? = null) {
        stopSetTracking()
        activeExerciseName = exerciseName
        _liveReps.value = 0

        val profile = ExerciseProfile.forExercise(exerciseName)
        val template = personalTemplates[profile.name]
        val detector = RepDetector(profile, template)
        currentDetector = detector

        val targetDevice = airpodsDevice ?: findConnectedAirPods()
        if (targetDevice == null) {
            Log.w(TAG, "No paired/connected AirPods found for head tracking.")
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
        val adapter = runCatching { BluetoothAdapter.getDefaultAdapter() }.getOrNull() ?: return null
        return adapter.bondedDevices?.firstOrNull { d ->
            val name = d.name?.lowercase() ?: ""
            name.contains("airpod") || name.contains("airpods")
        }
    }
}
