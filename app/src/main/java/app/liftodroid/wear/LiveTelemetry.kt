package app.liftodroid.wear

import android.content.Context
import app.liftodroid.data.WorkoutRepository
import app.liftodroid.wearsync.LiveFrame
import app.liftodroid.wearsync.RepMark
import app.liftodroid.wearsync.TelemetryPaths
import app.liftodroid.wearsync.TracePt
import com.google.android.gms.wearable.CapabilityClient
import com.google.android.gms.wearable.Wearable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

/** The last request to the watch: when, which watches it went to, and the error if it failed. */
data class AskResult(val at: Long, val watches: List<String>, val error: String?)

/** A heart-rate reading. */
data class HrPt(val t: Long, val bpm: Int)

/** A rest period: [start] to [end] (wall clock). */
data class RestSpan(val start: Long, val end: Long)

/** Everything the Live screen draws, gathered from the watch's frames and the workout itself. */
data class LiveData(
    val workoutStart: Long? = null,
    val hr: List<HrPt> = emptyList(),
    val kcal: Double? = null,
    val setId: String? = null,
    val tracking: Boolean = false,
    val phase: String? = null,
    val trace: List<TracePt> = emptyList(),
    val reps: List<RepMark> = emptyList(),
    val lossPct: Int? = null,
    val rests: List<RestSpan> = emptyList(),
    val lastFrameAt: Long = 0L,
) {
    val latestHr: Int? get() = hr.lastOrNull()?.takeIf { System.currentTimeMillis() - it.t < 15_000 }?.bpm
    val watchStreaming: Boolean get() = System.currentTimeMillis() - lastFrameAt < 5_000
}

/**
 * Companion mode, phase B: the phone side of the live link. Collects the watch's [LiveFrame]s (heart rate, the set's
 * reps and speed trace) for the workout, records rest periods from the workout itself, and keeps the watch streaming
 * while the Live screen is open ([keepSubscribed]).
 */
class LiveTelemetry(private val context: Context, private val repo: WorkoutRepository, scope: CoroutineScope) {
    private val _data = MutableStateFlow(LiveData())
    val data: StateFlow<LiveData> = _data

    /** What happened the last time the Live screen asked the watch to stream, for its status line. */
    private val _ask = MutableStateFlow<AskResult?>(null)
    val ask: StateFlow<AskResult?> = _ask

    init {
        scope.launch {
            repo.active.collect { a ->
                if (a == null) { _data.value = LiveData(); return@collect }
                _data.update { d ->
                    val base = if (d.workoutStart != a.workout.startTime) LiveData(workoutStart = a.workout.startTime) else d
                    val now = System.currentTimeMillis()
                    val rests = base.rests.toMutableList()
                    if (a.restEndsAtMs > now) {
                        val span = RestSpan(a.restEndsAtMs - a.restTotalSec * 1000L, a.restEndsAtMs)
                        if (rests.lastOrNull()?.end != span.end) {
                            if (rests.lastOrNull()?.let { it.end > now } == true) rests[rests.lastIndex] = span else rests += span
                        }
                    } else if (rests.lastOrNull()?.let { it.end > now } == true) {
                        // Rest skipped early: it ended now.
                        rests[rests.lastIndex] = rests.last().copy(end = now)
                    }
                    base.copy(rests = rests)
                }
            }
        }
    }

    fun onFrame(f: LiveFrame) {
        _data.update { d ->
            val base = if (f.workoutStart != null && d.workoutStart != null && f.workoutStart != d.workoutStart) d.copy(hr = emptyList()) else d
            val newSet = f.setId != base.setId
            base.copy(
                hr = (base.hr + listOfNotNull(f.hr?.let { HrPt(f.t, it) })).takeLast(4 * 3600),
                kcal = f.kcal ?: base.kcal,
                setId = f.setId,
                tracking = f.tracking,
                phase = f.phase,
                trace = ((if (newSet) emptyList() else base.trace) + f.trace).takeLast(900),
                reps = f.reps,
                lossPct = f.lossPct,
                lastFrameAt = System.currentTimeMillis(),
            )
        }
    }

    /** Ask the watch to stream, and keep asking every 20 s until the caller (the Live screen) is cancelled. */
    suspend fun keepSubscribed() {
        while (kotlinx.coroutines.currentCoroutineContext().isActive) {
            _ask.value = runCatching {
                val nodes = Wearable.getCapabilityClient(context)
                    .getCapability(app.liftodroid.wearsync.CompanionPaths.WATCH_CAPABILITY, CapabilityClient.FILTER_REACHABLE).await().nodes
                nodes.forEach { Wearable.getMessageClient(context).sendMessage(it.id, TelemetryPaths.SUBSCRIBE, ByteArray(0)).await() }
                AskResult(System.currentTimeMillis(), nodes.map { it.displayName }, null)
            }.getOrElse { AskResult(System.currentTimeMillis(), emptyList(), it.message ?: it.javaClass.simpleName) }
            // Ask again soon while nothing comes back; every 20 s once frames are flowing.
            delay(if (_data.value.watchStreaming) 20_000 else 5_000)
        }
    }
}
