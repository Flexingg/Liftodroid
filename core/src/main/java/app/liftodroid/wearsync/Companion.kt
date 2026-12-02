package app.liftodroid.wearsync

import app.liftodroid.data.remote.CompletedSet
import app.liftodroid.data.remote.FinishedWorkoutDto
import app.liftodroid.data.remote.WorkoutDto
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Companion mode: the phone and watch apps working as one, over the Wearable Data Layer. Each app still works on
 * its own; with companion mode on (phone Settings) and the other device reachable, they share one live workout.
 *
 * The device that started a workout owns it: its outbox is the only one that talks to Liftosaur for that workout.
 * It publishes the live state ([LiveState], a DataItem at `/liftodroid/live/<role>`), and the other device mirrors it
 * and sends its taps back as [CompanionCommand]s (MessageClient, `/liftodroid/cmd`). Nothing is ever logged twice.
 */
object CompanionPaths {
    const val LIVE_PREFIX = "/liftodroid/live/"
    const val CMD = "/liftodroid/cmd"
    const val HISTORY = "/liftodroid/history"
    const val KEY_STATE = "state"
    const val KEY_RECORDS = "records"
    const val WATCH_CAPABILITY = "liftodroid_watch"
    const val ROLE_PHONE = "phone"
    const val ROLE_WATCH = "watch"

    /** Config keys (on the phone's `/liftodroid/config` item). */
    const val KEY_COMPANION = "companion"
    const val KEY_BUZZ = "buzz"
    const val KEY_AUTO_REST = "auto_rest"

    val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; explicitNulls = false; allowSpecialFloatingPointValues = true }
}

/** Which device buzzes for rest while companion mode is on and both are connected (phone Settings). */
enum class BuzzOn(val key: String, val label: String) {
    WATCH("watch", "Watch only"), PHONE("phone", "Phone only"), BOTH("both", "Both");

    fun includes(role: String) = this == BOTH || key == role

    companion object { fun fromKey(k: String?) = entries.firstOrNull { it.key == k } ?: WATCH }
}

/** The live workout, as its owner sees it. [active] = false means it just ended ([finished] if it was finished). */
@Serializable
data class LiveState(
    val owner: String,
    val active: Boolean,
    val workout: WorkoutDto? = null,
    val restEndsAtMs: Long = 0,
    val restTotalSec: Int = 0,
    val finishing: Boolean = false,
    val finished: FinishedWorkoutDto? = null,
    /** Start time of the workout that ended (so the follower ends the right one). */
    val endedStartTime: Long? = null,
    val protocol: Int = PROTOCOL,
    val sentAtMs: Long = 0,
) {
    companion object {
        const val PROTOCOL = 1
    }
}

/** A tap on the device that mirrors the workout, carried out by the device that owns it. */
@Serializable
sealed interface CompanionCommand {
    /** The workout it's for: a command for another workout is ignored. */
    val startTime: Long

    @Serializable @SerialName("log")
    data class LogSet(override val startTime: Long, val setId: String, val entryId: String?, val completed: CompletedSet, val restSec: Int?) : CompanionCommand

    @Serializable @SerialName("undo")
    data class Uncomplete(override val startTime: Long, val setId: String, val entryId: String?) : CompanionCommand

    @Serializable @SerialName("append")
    data class Append(override val startTime: Long, val setId: String, val entryId: String, val completed: CompletedSet, val restSec: Int?) : CompanionCommand

    @Serializable @SerialName("rest_adjust")
    data class AdjustRest(override val startTime: Long, val deltaSec: Int) : CompanionCommand

    @Serializable @SerialName("rest_start")
    data class StartRest(override val startTime: Long, val sec: Int) : CompanionCommand

    @Serializable @SerialName("rest_skip")
    data class SkipRest(override val startTime: Long) : CompanionCommand

    @Serializable @SerialName("finish")
    data class Finish(override val startTime: Long, val notes: String?, val endTime: Long) : CompanionCommand

    @Serializable @SerialName("discard")
    data class Discard(override val startTime: Long) : CompanionCommand

    @Serializable @SerialName("warmup")
    data class ExtraWarmup(override val startTime: Long, val entryIndex: Int, val exercise: String, val reps: Int, val weight: String?) : CompanionCommand

    companion object {
        fun encode(c: CompanionCommand): ByteArray = CompanionPaths.json.encodeToString(serializer(), c).toByteArray()
        fun decode(b: ByteArray): CompanionCommand? = runCatching { CompanionPaths.json.decodeFromString(serializer(), b.decodeToString()) }.getOrNull()
    }
}

/** Phase B: what the watch streams to the phone's Live screen, about once a second, while it's open. */
object TelemetryPaths {
    /** Watch → phone: a [LiveFrame]. */
    const val FRAME = "/liftodroid/telemetry"
    /** Phone → watch: "keep streaming" (sent every ~20 s while the Live screen is open). */
    const val SUBSCRIBE = "/liftodroid/telemetry-sub"
    /** The watch stops streaming this long after the last subscribe. */
    const val SUBSCRIPTION_MS = 45_000L
}

/** One point of the live bar-speed trace (m/s, up positive). */
@Serializable
data class TracePt(val t: Long, val v: Float)

/** One counted rep: when it happened and its mean concentric speed (m/s, 0 = not measured). */
@Serializable
data class RepMark(val startMs: Long, val endMs: Long, val speed: Float)

@Serializable
data class LiveFrame(
    val t: Long,
    val workoutStart: Long? = null,
    val hr: Int? = null,
    val kcal: Double? = null,
    /** The set the wrist is on, and what it saw. */
    val setId: String? = null,
    val tracking: Boolean = false,
    val phase: String? = null,
    val reps: List<RepMark> = emptyList(),
    val lossPct: Int? = null,
    /** Trace points since the previous frame. */
    val trace: List<TracePt> = emptyList(),
) {
    fun encode(): ByteArray = CompanionPaths.json.encodeToString(serializer(), this).toByteArray()

    companion object {
        fun decode(b: ByteArray): LiveFrame? = runCatching { CompanionPaths.json.decodeFromString(serializer(), b.decodeToString()) }.getOrNull()
    }
}
