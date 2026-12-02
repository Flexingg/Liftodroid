package app.liftodroid.health

import app.liftodroid.report.SessionDigest
import app.liftodroid.report.SetTrace
import kotlinx.serialization.Serializable

/** What the phone knows about a workout it finished (or mirrored): the parts Health Connect shows as the title. */
@Serializable
data class WorkoutMeta(val startTime: Long, val endTime: Long, val title: String, val notes: String? = null)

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

        val hr = watch?.heartRate?.takeIf { it.isNotEmpty() } ?: digest?.hr.orEmpty()
        return HealthWorkout(
            startTime = start,
            endTime = end,
            title = meta?.title ?: watch?.title ?: "Strength training",
            notes = listOfNotNull(meta?.notes, watch?.notes).firstOrNull { it.isNotBlank() },
            sets = byKey.values.sortedBy { it.end },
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
