package app.liftodroid.health

import app.liftodroid.report.SessionDigest
import app.liftodroid.report.SetTrace
import kotlinx.serialization.Serializable

/** What the phone knows about a workout it finished (or mirrored): the parts Health Connect shows as the title. */
@Serializable
data class WorkoutMeta(
    val startTime: Long,
    val endTime: Long,
    val title: String,
    val notes: String? = null,
    /**
     * Every completed set of the finished workout, in workout order, with what was done but not when. The source of
     * truth for *which* sets go to Health Connect: sets logged by an NFC tag, a headphone gesture, "+ Set" or the other
     * device count too. Their times come from whichever device timed them ([HealthMerge.fillTimes]).
     */
    val sets: List<HealthSet> = emptyList(),
)

/**
 * One workout, as complete as the two devices can make it together: the phone's sets and rep speeds, the watch's
 * sets, heart rate, calories and steps. Whichever parts exist are used; a set logged on both counts once (by set id),
 * keeping the copy that has rep speeds.
 */
object HealthMerge {
    fun merge(
        meta: WorkoutMeta?,
        watch: HealthWorkout?,
        phoneSets: List<SetTrace>,
        digest: SessionDigest?,
        version: Long,
        phoneModel: String? = null,
        phoneMaker: String? = null,
    ): HealthWorkout? {
        val start = meta?.startTime ?: watch?.startTime ?: digest?.workoutStart ?: return null
        val end = maxOf(meta?.endTime ?: 0L, watch?.endTime ?: 0L).takeIf { it > 0 } ?: return null

        val byKey = LinkedHashMap<String, HealthSet>()
        fun add(s: HealthSet) {
            val key = s.setId ?: "${s.exercise}@${s.end / 5_000}"
            val have = byKey[key]
            if (have == null || (have.speeds.isEmpty() && s.speeds.isNotEmpty())) byKey[key] = s
        }
        watch?.sets?.forEach(::add)
        digest?.sets?.forEach { add(it.toHealthSet()) }
        phoneSets.forEach { add(it.toHealthSet()) }
        val timed = byKey.values.toList()
        val sets = if (meta?.sets?.isNotEmpty() == true) fillTimes(meta.sets, timed, start, end) else timed.sortedBy { it.end }

        val hr = watch?.heartRate?.takeIf { it.isNotEmpty() } ?: digest?.hr.orEmpty()
        return HealthWorkout(
            startTime = start,
            endTime = end,
            title = meta?.title ?: watch?.title ?: "Strength training",
            notes = listOfNotNull(meta?.notes, watch?.notes).firstOrNull { it.isNotBlank() },
            sets = sets,
            heartRate = hr,
            totalKcal = watch?.totalKcal,
            avgHr = watch?.avgHr ?: hr.takeIf { it.isNotEmpty() }?.let { h -> h.sumOf { it.bpm } / h.size },
            maxHr = watch?.maxHr ?: hr.maxOfOrNull { it.bpm },
            // Recorded by the watch when it measured the body; otherwise it's the phone's workout.
            recordedOn = if (watch != null || hr.isNotEmpty()) "watch" else "phone",
            deviceModel = watch?.deviceModel ?: phoneModel,
            deviceManufacturer = watch?.deviceManufacturer ?: phoneMaker,
            steps = watch?.steps,
            version = version,
        )
    }

    /**
     * [all] (every completed set, in workout order, untimed) with times: a set some device timed keeps its times,
     * rep speeds and rep times (the numbers come from [all], which has any later edits); the rest get ends spread
     * between their timed neighbours (or the session's edges), and starts estimated back from those (about 4 s a rep
     * plus unracking, or the hold time), never before the previous set ended.
     */
    fun fillTimes(all: List<HealthSet>, timed: List<HealthSet>, start: Long, end: Long): List<HealthSet> {
        if (all.isEmpty()) return timed.sortedBy { it.end }
        val byId = timed.filter { it.setId != null }.associateBy { it.setId }
        val known = all.map { s -> byId[s.setId] }
        val ends = LongArray(all.size)
        var i = 0
        while (i < all.size) {
            val k = known[i]
            if (k != null) { ends[i] = k.end; i++; continue }
            // A run of untimed sets, from i to j-1: spread between the anchors around it.
            var j = i
            while (j < all.size && known[j] == null) j++
            val from = if (i > 0) ends[i - 1] else start
            val to = if (j < all.size) known[j]!!.end else end
            val n = j - i
            for (x in 0 until n) ends[i + x] = from + (to - from) * (x + 1) / (n + 1)
            i = j
        }
        var prevEnd = start
        return all.mapIndexed { idx, s ->
            val k = known[idx]
            val e = ends[idx].coerceIn(start, end)
            val st = if (k != null) k.start.coerceIn(start, e) else maxOf(prevEnd, e - estimateMs(s)).coerceAtMost(e)
            prevEnd = maxOf(prevEnd, e)
            s.copy(
                start = st, end = e,
                speeds = k?.speeds ?: s.speeds, repEnds = k?.repEnds ?: s.repEnds,
                exerciseId = s.exerciseId.ifBlank { k?.exerciseId ?: s.exercise },
                equipment = s.equipment ?: k?.equipment,
            )
        }.sortedBy { it.end }
    }

    /** About how long a set took: 4 s a rep plus unracking, or the hold plus a few seconds. */
    fun estimateMs(s: HealthSet): Long = when {
        (s.holdSec ?: 0) > 0 -> s.holdSec!! * 1000L + 5_000
        else -> (s.reps ?: 0).coerceIn(1, 50) * 4_000L + 8_000
    }

    /** A completed set of a Liftosaur workout, as Health Connect sees it (no times yet). */
    fun fromTarget(t: app.liftodroid.ui.workout.SetTarget): HealthSet? {
        val c = t.completed ?: return null
        return HealthSet(
            exercise = t.exerciseName,
            exerciseId = t.exerciseKey.substringBefore('_'),
            equipment = t.equipment,
            start = 0, end = 0,
            reps = (c.reps ?: 0) + (c.repsLeft ?: 0),
            weight = c.weight ?: t.weight?.toApi(),
            isWarmup = t.isWarmup,
            holdSec = c.setTimer,
            rpe = c.rpe,
            isAmrap = t.isAmrap,
            setId = t.setId,
        )
    }

    fun SetTrace.toHealthSet() = HealthSet(
        exercise = exercise,
        exerciseId = exerciseId ?: exercise,
        equipment = equipment,
        start = start,
        end = end,
        reps = reps,
        weight = weight,
        isWarmup = isWarmup,
        holdSec = holdSec,
        rpe = rpe,
        isAmrap = isAmrap,
        speeds = speeds,
        repEnds = repEnds,
        setId = setId,
    )
}
