package app.liftodroid.health

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * A finished workout as Health Connect should see it: the session, one timed span per set, and the heart rate and
 * calories the watch measured. Built on the watch, written to Health Connect on the watch when it has it, otherwise
 * sent to the phone over the Wearable Data Layer and written there. Pure data, so both sides agree on it.
 */
@Serializable
data class HealthWorkout(
    /** The Liftosaur workout's startTime (unix ms). Also the idempotency key: writing it twice replaces, never duplicates. */
    val startTime: Long,
    val endTime: Long,
    val title: String,
    val notes: String? = null,
    val sets: List<HealthSet> = emptyList(),
    val heartRate: List<HrSample> = emptyList(),
    /** Calories burned during the session as measured by Health Services (includes resting energy). */
    val totalKcal: Double? = null,
    val avgHr: Int? = null,
    val maxHr: Int? = null,
    /** "watch" or "phone": which device recorded it, for Health Connect's device metadata. */
    val recordedOn: String = "watch",
    val deviceModel: String? = null,
    val deviceManufacturer: String? = null,
    /** Steps taken during the session (walking between stations), when the watch counted them. */
    val steps: Long? = null,
    /**
     * Health Connect's clientRecordVersion: a later write of the same workout replaces an earlier one only if this is
     * higher. Each device sets it to when it built this copy, so the most complete (latest merged) copy wins.
     */
    val version: Long = 0,
) {
    fun encode(): String = HealthJson.encodeToString(serializer(), this)

    companion object {
        val HealthJson = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        fun decode(s: String): HealthWorkout = HealthJson.decodeFromString(serializer(), s)
    }
}

/** One logged set: when it was done and what was done. Weight is in the API's wire format ("102.5kg"). */
@Serializable
data class HealthSet(
    val exercise: String,
    val exerciseId: String,
    val equipment: String? = null,
    val start: Long,
    val end: Long,
    val reps: Int? = null,
    val weight: String? = null,
    val isWarmup: Boolean = false,
    /** Seconds held, for timed sets. */
    val holdSec: Int? = null,
    val rpe: Double? = null,
    val isAmrap: Boolean = false,
    /** Each rep's mean concentric bar speed (m/s), from the rep counter, and when each rep ended (unix ms). */
    val speeds: List<Float> = emptyList(),
    val repEnds: List<Long> = emptyList(),
    /** The Liftosaur set id, so the phone's and the watch's copies of a workout can be merged set by set. */
    val setId: String? = null,
)

@Serializable
data class HrSample(val t: Long, val bpm: Int)
