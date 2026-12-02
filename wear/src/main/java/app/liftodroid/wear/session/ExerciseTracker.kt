package app.liftodroid.wear.session

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.health.services.client.ExerciseUpdateCallback
import androidx.health.services.client.HealthServices
import androidx.health.services.client.data.Availability
import androidx.health.services.client.data.DataType
import androidx.health.services.client.data.ExerciseConfig
import androidx.health.services.client.data.ExerciseLapSummary
import androidx.health.services.client.data.ExerciseState
import androidx.health.services.client.data.ExerciseTrackedStatus
import androidx.health.services.client.data.ExerciseType
import androidx.health.services.client.data.ExerciseUpdate
import app.liftodroid.data.local.CacheDao
import app.liftodroid.data.local.CacheEntity
import app.liftodroid.health.HealthWorkout.Companion.HealthJson
import app.liftodroid.health.HrSample
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.builtins.ListSerializer
import java.time.Instant

data class LiveHealth(
    val tracking: Boolean = false,
    val heartRate: Int? = null,
    val kcal: Double? = null,
    /** Why there's no heart rate, if there isn't: "No permission", "Not supported", "Acquiring". */
    val note: String? = null,
)

data class HealthTotals(val samples: List<HrSample>, val kcal: Double?, val steps: Long? = null) {
    val avg: Int? get() = samples.takeIf { it.isNotEmpty() }?.let { s -> s.sumOf { it.bpm } / s.size }
    val max: Int? get() = samples.maxOfOrNull { it.bpm }
}

/**
 * A Health Services exercise (strength training) running for the length of the workout. It's what gives the
 * watch continuous heart rate and calories, keeps the sensors on with the screen off, and makes Wear OS treat the
 * app as an active workout. Samples are kept in Room as they arrive, so a process restart loses nothing.
 */
class ExerciseTracker(
    private val context: Context,
    private val cache: CacheDao,
    private val scope: CoroutineScope,
) {
    private val client by lazy { HealthServices.getClient(context).exerciseClient }
    private val lock = Mutex()
    private val _live = MutableStateFlow(LiveHealth())
    val live: StateFlow<LiveHealth> = _live

    private var workoutStart = 0L
    private val samples = mutableListOf<HrSample>()
    private var unsaved = 0
    private var lastKcal: Double? = null
    private var lastSteps: Long? = null
    private var ended: CompletableDeferred<Unit>? = null

    private val callback = object : ExerciseUpdateCallback {
        override fun onExerciseUpdateReceived(update: ExerciseUpdate) {
            val boot = Instant.ofEpochMilli(System.currentTimeMillis() - SystemClock.elapsedRealtime())
            val hr = update.latestMetrics.getData(DataType.HEART_RATE_BPM)
            val newSamples = hr.mapNotNull { p ->
                val bpm = p.value.toInt()
                if (bpm <= 0) null else HrSample(p.getTimeInstant(boot).toEpochMilli(), bpm)
            }
            update.latestMetrics.getData(DataType.CALORIES_TOTAL)?.total?.let { lastKcal = it }
            update.latestMetrics.getData(DataType.STEPS_TOTAL)?.total?.let { lastSteps = it }
            scope.launch {
                lock.withLock {
                    samples += newSamples
                    unsaved += newSamples.size
                    if (unsaved >= 20) flush()
                }
            }
            _live.value = _live.value.copy(
                tracking = update.exerciseStateInfo.state.isEnded.not(),
                heartRate = newSamples.lastOrNull()?.bpm ?: _live.value.heartRate,
                kcal = lastKcal,
                note = null,
            )
            if (update.exerciseStateInfo.state == ExerciseState.ENDED) ended?.complete(Unit)
        }

        override fun onLapSummaryReceived(lapSummary: ExerciseLapSummary) = Unit
        override fun onRegistered() = Unit
        override fun onRegistrationFailed(throwable: Throwable) {
            _live.value = _live.value.copy(note = "Sensors unavailable")
        }
        override fun onAvailabilityChanged(dataType: DataType<*, *>, availability: Availability) {
            if (dataType == DataType.HEART_RATE_BPM && _live.value.heartRate == null) _live.value = _live.value.copy(note = "Acquiring…")
        }
    }

    fun hasSensorPermission(): Boolean {
        val perm = if (Build.VERSION.SDK_INT >= 36) "android.permission.health.READ_HEART_RATE" else Manifest.permission.BODY_SENSORS
        return ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED
    }

    /** Starts (or, after a process restart, re-attaches to) the exercise for the workout that began at [start]. */
    suspend fun start(start: Long, batterySaver: Boolean = false): Boolean = lock.withLock {
        workoutStart = start
        if (samples.isEmpty()) samples += loadSamples(start)
        if (!hasSensorPermission()) {
            _live.value = LiveHealth(note = "Heart rate off: no permission")
            return false
        }
        runCatching {
            val info = client.getCurrentExerciseInfoAsync().await()
            client.setUpdateCallback(callback)
            if (info.exerciseTrackedStatus != ExerciseTrackedStatus.OWNED_EXERCISE_IN_PROGRESS) {
                val caps = client.getCapabilitiesAsync().await()
                val type = listOf(ExerciseType.STRENGTH_TRAINING, ExerciseType.WEIGHTLIFTING).firstOrNull { it in caps.supportedExerciseTypes }
                    ?: return@runCatching false
                val supported = caps.getExerciseTypeCapabilities(type).supportedDataTypes
                val wanted = setOf(DataType.HEART_RATE_BPM, DataType.CALORIES_TOTAL, DataType.STEPS_TOTAL).filter { it in supported }.toSet()
                val builder = ExerciseConfig.builder(type)
                    .setDataTypes(wanted)
                    .setIsAutoPauseAndResumeEnabled(false)
                    .setIsGpsEnabled(false)
                // Battery saver: heart rate delivered in 5 s batches (fewer wakeups; the readings themselves are unchanged).
                if (batterySaver && androidx.health.services.client.data.BatchingMode.HEART_RATE_5_SECONDS in caps.supportedBatchingModeOverrides) {
                    builder.setBatchingModeOverrides(setOf(androidx.health.services.client.data.BatchingMode.HEART_RATE_5_SECONDS))
                }
                client.startExerciseAsync(builder.build()).await()
            }
            _live.value = _live.value.copy(tracking = true, note = _live.value.heartRate?.let { null } ?: "Acquiring…")
            true
        }.getOrElse {
            _live.value = LiveHealth(note = "Sensors unavailable")
            false
        }
    }

    /** Ends the exercise and returns everything measured. Safe to call when nothing is running. */
    suspend fun end(): HealthTotals {
        val wait = CompletableDeferred<Unit>().also { ended = it }
        val running = runCatching {
            client.getCurrentExerciseInfoAsync().await().exerciseTrackedStatus == ExerciseTrackedStatus.OWNED_EXERCISE_IN_PROGRESS
        }.getOrDefault(false)
        if (running) {
            runCatching { client.endExerciseAsync().await() }
            withTimeoutOrNull(6_000) { wait.await() }
        }
        runCatching { client.clearUpdateCallbackAsync(callback).await() }
        return lock.withLock {
            flush()
            val totals = HealthTotals(samples.filter { it.t >= workoutStart }.toList(), lastKcal, lastSteps)
            _live.value = LiveHealth()
            totals
        }
    }

    /** Throw away what was measured (the workout was discarded). */
    suspend fun discard() {
        end()
        lock.withLock { samples.clear(); lastKcal = null; lastSteps = null; cache.put(CacheEntity(key(workoutStart), "[]", System.currentTimeMillis())) }
    }

    private suspend fun flush() {
        if (workoutStart == 0L) return
        cache.put(CacheEntity(key(workoutStart), HealthJson.encodeToString(listSer, samples.toList()), System.currentTimeMillis()))
        unsaved = 0
    }

    private suspend fun loadSamples(start: Long): List<HrSample> =
        cache.get(key(start))?.json?.let { runCatching { HealthJson.decodeFromString(listSer, it) }.getOrNull() }.orEmpty()

    private companion object {
        val listSer = ListSerializer(HrSample.serializer())
        fun key(start: Long) = "wear_hr_$start"
    }
}
