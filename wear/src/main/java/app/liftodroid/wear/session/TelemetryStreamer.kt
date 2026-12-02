package app.liftodroid.wear.session

import android.content.Context
import app.liftodroid.wearsync.CompanionLink
import app.liftodroid.wearsync.LiveFrame
import app.liftodroid.wearsync.TelemetryPaths
import com.google.android.gms.wearable.Wearable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

/**
 * Companion mode, phase B: while the phone's Live screen is open (it re-subscribes every ~20 s), stream it a
 * [LiveFrame] a second: heart rate, the set's reps and speeds, and the speed trace since the last frame. Nothing is
 * sent when nobody's watching.
 */
class TelemetryStreamer(
    private val context: Context,
    private val scope: CoroutineScope,
    private val link: CompanionLink,
    private val health: ExerciseTracker,
    private val reps: WristRepTracker,
    private val workouts: app.liftodroid.data.WorkoutRepository,
) {
    @Volatile private var subscribedUntil = 0L
    @Volatile private var node: String? = null
    private var job: Job? = null

    fun onSubscribe(fromNode: String) {
        node = fromNode
        subscribedUntil = System.currentTimeMillis() + TelemetryPaths.SUBSCRIPTION_MS
        if (job?.isActive == true) return
        job = scope.launch {
            var lastTrace = 0L
            while (isActive && System.currentTimeMillis() < subscribedUntil) {
                runCatching { sendFrame(lastTrace) }.onSuccess { lastTrace = it }
                delay(1_000)
            }
        }
    }

    /** One frame to the phone; returns the newest trace time sent. Never throws out of the loop. */
    private suspend fun sendFrame(since: Long): Long {
        var lastTrace = since
        val r = reps.ui.value
        val trace = reps.traceSince(lastTrace)
        trace.lastOrNull()?.let { lastTrace = it.t }
        val live = health.live.value
        val frame = LiveFrame(
            t = System.currentTimeMillis(),
            workoutStart = workouts.active.first()?.workout?.startTime,
            hr = live.heartRate, kcal = live.kcal,
            setId = r.setId, tracking = r.tracking, phase = r.phase.name,
            reps = reps.repMarks(), lossPct = r.lossPct, trace = trace,
        )
        node?.let { n -> Wearable.getMessageClient(context).sendMessage(n, TelemetryPaths.FRAME, frame.encode()).await() }
        return lastTrace
    }
}
