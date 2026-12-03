package app.liftodroid.live

import app.liftodroid.data.ActiveWorkout
import app.liftodroid.domain.WeightUnit
import app.liftodroid.ui.workout.SetFlow
import app.liftodroid.ui.workout.SetTarget
import app.liftodroid.wear.LiveData
import kotlinx.serialization.Serializable
import kotlin.math.roundToInt

/** "5 reps × 100 kg", "3–5+ reps × 60 kg", "5 reps", "60 s hold". Unloaded sets show no weight. */
fun SetTarget.prescription(): String {
    val w = weight?.takeIf { it.value > 0 }?.display()
    if (holdSec != null) return listOfNotNull("$holdSec s hold", w).joinToString(" × ")
    val r = when {
        reps == null -> "—"
        minReps != null && minReps != reps -> "$minReps–$reps"
        else -> reps.toString()
    } + if (isAmrap) "+" else ""
    return listOfNotNull(if (r == "1") "1 rep" else "$r reps", w).joinToString(" × ")
}

/** The set after [currentSetId] still to do: the next one down the list, else the first one left above it. */
fun nextAfter(targets: List<SetTarget>, currentSetId: String?): SetTarget? {
    val left = targets.filter { it.completed == null && it.setId != currentSetId }
    val at = targets.indexOfFirst { it.setId == currentSetId }
    return left.firstOrNull { targets.indexOf(it) > at } ?: left.firstOrNull()
}

/** JSON has no NaN or infinity (a browser's JSON.parse rejects the whole answer), so those become 0. */
private fun Float.finite() = if (isFinite()) this else 0f

@Serializable
data class BoardSet(val exercise: String, val label: String, val prescription: String, val warmup: Boolean)

/**
 * Everything another screen needs to show the Live view (the page the phone serves on the local network): the set
 * or the rest, what's next, heart rate with zones and rests, and the set's bar speed. Times are the phone's clock;
 * [now] lets the page line its countdown up with it.
 */
@Serializable
data class Board(
    val now: Long,
    val title: String? = null,
    val started: Long? = null,
    /** "set", "rest", "done" or "none". */
    val phase: String = "none",
    val current: BoardSet? = null,
    val next: BoardSet? = null,
    val restEndsAt: Long = 0,
    val restTotalSec: Int = 0,
    val hr: Int? = null,
    val maxHr: Int = 190,
    val kcal: Int? = null,
    /** [t, bpm] pairs, at most one every 5 s. */
    val hrSeries: List<List<Long>> = emptyList(),
    /** [start, end] rest periods. */
    val rests: List<List<Long>> = emptyList(),
    val reps: Int = 0,
    val speeds: List<Float> = emptyList(),
    val lossPct: Int? = null,
    val trace: List<Float> = emptyList(),
    val counting: Boolean = false,
    val watchStreaming: Boolean = false,
) {
    companion object {
        private fun SetTarget.board() = BoardSet(
            exercise = exerciseName,
            label = (if (isWarmup) "Warm-up " else "Set ") + "$number of $count",
            prescription = prescription(),
            warmup = isWarmup,
        )

        fun build(active: ActiveWorkout?, live: LiveData, maxHr: Int, unit: WeightUnit, now: Long = System.currentTimeMillis()): Board {
            if (active == null) return Board(now = now, maxHr = maxHr)
            val w = active.workout
            val targets = SetFlow.targets(w, unit = unit)
            val left = targets.filter { it.completed == null }
            val resting = active.restEndsAtMs > now
            val current = if (resting) null else left.firstOrNull()
            val next = if (resting) left.firstOrNull() else nextAfter(targets, current?.setId)
            val tracksThis = current != null && live.setId == current.setId
            var lastT = 0L
            val series = live.hr.filter { p -> (p.t - lastT >= 5_000).also { if (it) lastT = p.t } }.map { listOf(it.t, it.bpm.toLong()) }
            return Board(
                now = now,
                title = listOfNotNull(w.dayName, w.programName).joinToString(" · ").ifEmpty { null },
                started = w.startTime,
                phase = when { resting -> "rest"; left.isEmpty() -> "done"; else -> "set" },
                current = current?.board(),
                next = next?.board(),
                restEndsAt = if (resting) active.restEndsAtMs else 0,
                restTotalSec = if (resting) active.restTotalSec else 0,
                hr = live.hr.lastOrNull()?.takeIf { now - it.t < 15_000 }?.bpm,
                maxHr = maxHr,
                kcal = live.kcal?.takeIf { it.isFinite() }?.roundToInt(),
                hrSeries = series,
                rests = live.rests.map { listOf(it.start, it.end) },
                reps = if (tracksThis || resting) live.reps.size else 0,
                speeds = if (tracksThis || resting) live.reps.map { it.speed.finite() } else emptyList(),
                lossPct = if (tracksThis || resting) live.lossPct else null,
                trace = if (tracksThis || resting) live.trace.takeLast(300).map { it.v.finite() } else emptyList(),
                counting = tracksThis && live.tracking,
                watchStreaming = now - live.lastFrameAt < 5_000,
            )
        }
    }
}
