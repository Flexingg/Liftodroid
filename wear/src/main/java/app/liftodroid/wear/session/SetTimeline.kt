package app.liftodroid.wear.session

import app.liftodroid.data.local.CacheDao
import app.liftodroid.data.local.CacheEntity
import app.liftodroid.health.HealthSet
import app.liftodroid.health.HealthWorkout.Companion.HealthJson
import app.liftodroid.ui.workout.SetTarget
import app.liftodroid.data.remote.CompletedSet
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer

/**
 * When each set happened, which the Liftosaur API doesn't keep and Health Connect wants (one segment per set).
 * The end is the moment it was logged. The start is estimated: the set can't have begun before the previous one
 * ended, and lifting itself takes about 4 s a rep plus a few seconds to unrack. Everything in between is rest.
 */
class SetTimeline(private val cache: CacheDao, private val now: () -> Long = System::currentTimeMillis) {

    @Serializable
    data class Entry(val setId: String, val set: HealthSet, val speeds: List<Float> = emptyList(), val repEnds: List<Long> = emptyList())

    /** [measured] = the set's edges as the motion sensors saw them; otherwise the start is estimated. */
    suspend fun record(workoutStart: Long, target: SetTarget, completed: CompletedSet, at: Long = now(), measured: SetSpan? = null, speeds: List<Float> = emptyList(), repEnds: List<Long> = emptyList()) {
        val list = entries(workoutStart).toMutableList()
        val existing = list.indexOfFirst { it.setId == target.setId }
        val boundary = list.filter { it.setId != target.setId && it.set.end <= at }.maxOfOrNull { it.set.end } ?: workoutStart
        val start = when {
            existing >= 0 -> list[existing].set.start
            measured != null -> maxOf(boundary, measured.startMs)
            else -> maxOf(boundary, at - estimateMs(completed))
        }
        val set = HealthSet(
            exercise = target.exerciseName,
            exerciseId = target.exerciseKey.substringBefore('_'),
            equipment = target.equipment,
            start = start,
            end = if (existing >= 0) list[existing].set.end else measured?.endMs?.coerceIn(start + 1_000, at) ?: at,
            reps = completed.reps,
            weight = completed.weight,
            isWarmup = target.isWarmup,
            holdSec = completed.setTimer,
            rpe = completed.rpe,
            isAmrap = target.isAmrap,
            setId = target.setId,
        )
        val entry = if (existing >= 0) Entry(target.setId, set, speeds.ifEmpty { list[existing].speeds }, repEnds.ifEmpty { list[existing].repEnds })
            else Entry(target.setId, set, speeds, repEnds)
        if (existing >= 0) list[existing] = entry else list += entry
        save(workoutStart, list)
    }

    suspend fun remove(workoutStart: Long, setId: String) = save(workoutStart, entries(workoutStart).filterNot { it.setId == setId })

    /** Set ids are remapped when a workout started offline gets its real ids; keep times attached to the set. */
    suspend fun remap(workoutStart: Long, map: Map<String, String>) {
        if (map.isEmpty()) return
        save(workoutStart, entries(workoutStart).map { e -> map[e.setId]?.let { e.copy(setId = it) } ?: e })
    }

    /** Each set with its rep speeds and times, for Health Connect (bar power) and the phone. */
    suspend fun sets(workoutStart: Long): List<HealthSet> =
        entries(workoutStart).map { e -> e.set.copy(speeds = e.speeds, repEnds = e.repEnds, setId = e.setId) }.sortedBy { it.end }

    /** Companion mode, phase D: the sets logged here, with their rep speeds, for the phone's session report. */
    suspend fun traces(workoutStart: Long): List<app.liftodroid.report.SetTrace> = entries(workoutStart).map { e ->
        app.liftodroid.report.SetTrace(
            setId = e.setId, exercise = e.set.exercise, weight = e.set.weight, reps = e.set.reps, isWarmup = e.set.isWarmup,
            start = e.set.start, end = e.set.end, speeds = e.speeds, source = "watch",
            exerciseId = e.set.exerciseId, equipment = e.set.equipment, rpe = e.set.rpe, isAmrap = e.set.isAmrap,
            holdSec = e.set.holdSec, repEnds = e.repEnds,
        )
    }

    private suspend fun entries(workoutStart: Long): List<Entry> =
        cache.get(key(workoutStart))?.json?.let { runCatching { HealthJson.decodeFromString(serializer, it) }.getOrNull() }.orEmpty()

    private suspend fun save(workoutStart: Long, list: List<Entry>) =
        cache.put(CacheEntity(key(workoutStart), HealthJson.encodeToString(serializer, list), now()))

    companion object {
        private val serializer = ListSerializer(Entry.serializer())
        private fun key(start: Long) = "wear_timeline_$start"

        fun estimateMs(c: CompletedSet): Long = when {
            c.setTimer != null && c.setTimer!! > 0 -> (c.setTimer!! + (c.setTimerLeft ?: 0)) * 1000L + 5_000
            else -> ((c.reps ?: 0) + (c.repsLeft ?: 0)).coerceIn(1, 50) * 4_000L + 8_000
        }
    }
}
