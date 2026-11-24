package app.liftodroid.data.remote

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement

// Every success body is wrapped as { "data": ... }; every failure as { "error": ... }.
@Serializable
data class Envelope<T>(val data: T)

@Serializable
data class ErrorEnvelope(val error: ApiErrorBody)

@Serializable
data class ApiErrorBody(val code: String, val message: String? = null)

// ---------------------------------------------------------------- workout

@Serializable
data class WorkoutPayload(val workout: WorkoutDto?)

@Serializable
data class DayData(val day: Int, val week: Int? = null, val dayInWeek: Int? = null)

@Serializable
data class WorkoutDto(
    val programId: String? = null,
    val programName: String? = null,
    val dayName: String? = null,
    val dayData: DayData? = null,
    /** Unix ms. Identifies the live workout for finish/DELETE and becomes the history record id. */
    val startTime: Long,
    val entries: List<EntryDto> = emptyList(),
)

@Serializable
data class EntryDto(
    /** NOT unique within a workout. Always address sets by [SetDto.setId]. */
    val entryId: String,
    val exerciseId: String,
    val equipment: String? = null,
    val name: String,
    val imageUrl: String? = null,
    /**
     * Undocumented shape (the docs only ever show null), so it's read as raw JSON and reduced to a grouping key by
     * [supersetKey]. Entries sharing a key are done as a superset.
     */
    val superset: JsonElement? = null,
    val notes: String? = null,
    val description: String? = null,
    /** True: completing a set may rewrite the remaining sets. Adopt the server's list, don't guess. */
    val hasUpdateScript: Boolean = false,
    val promptedVars: List<JsonElement> = emptyList(),
    val warmupSets: List<SetDto> = emptyList(),
    val sets: List<SetDto> = emptyList(),
)

@Serializable
data class PlateDto(val weight: String, val num: Int)

@Serializable
data class SetDto(
    val setId: String,
    val index: Int,
    val isWarmup: Boolean = false,
    val reps: Int? = null,
    val minReps: Int? = null,
    val isAmrap: Boolean = false,
    /** Already resolved and rounded to the current gym's equipment. */
    val weight: String? = null,
    /** Display only, e.g. "80%". */
    val originalWeight: String? = null,
    val plates: List<PlateDto>? = null,
    val rpe: Double? = null,
    val logRpe: Boolean = false,
    val askWeight: Boolean = false,
    val isUnilateral: Boolean = false,
    /** Rest after this set, seconds. */
    val timer: Int? = null,
    /** Non-null for timed holds, seconds. */
    val setTimer: Int? = null,
    val completed: CompletedSet? = null,
)

/** What the lifter actually did. The server decides what it means. */
@Serializable
data class CompletedSet(
    val reps: Int? = null,
    val repsLeft: Int? = null,
    val weight: String? = null,
    val rpe: Double? = null,
    val setTimer: Int? = null,
    val setTimerLeft: Int? = null,
    val userVars: JsonObject? = null,
)

/**
 * One set write. [completed] is a [JsonElement] rather than `CompletedSet?` because the API gives
 * `"completed": null` a meaning (un-complete the set), so it must always be encoded, even as null,
 * while every other absent field is omitted.
 */
@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class SetWrite(
    val setId: String,
    val entryId: String? = null,
    @EncodeDefault(EncodeDefault.Mode.ALWAYS) val completed: JsonElement = JsonNull,
    val append: Boolean? = null,
)

@Serializable
data class SetBatch(val sets: List<SetWrite>)

@Serializable
data class StartRequest(
    val programId: String? = null,
    val week: Int? = null,
    val dayInWeek: Int? = null,
    val startTime: Long? = null,
)

@Serializable
data class FinishRequest(
    val startTime: Long,
    val endTime: Long? = null,
    val notes: String? = null,
    val intervals: List<List<Long>>? = null,
)

@Serializable
data class DiscardRequest(val startTime: Long)

@Serializable
data class FinishPayload(val workout: FinishedWorkoutDto)

@Serializable
data class FinishedWorkoutDto(
    val id: Long,
    val startTime: Long,
    val endTime: Long? = null,
    val programId: String? = null,
    val programName: String? = null,
    val dayName: String? = null,
    val nextDay: NextDayDto? = null,
)

@Serializable
data class NextDayDto(val day: Int, val week: Int? = null, val dayInWeek: Int? = null, val dayName: String? = null)

// ---------------------------------------------------------------- history & analytics

@Serializable
data class HistoryPage(
    val records: List<HistoryRecordDto>,
    val hasMore: Boolean = false,
    val nextCursor: JsonElement? = null,
)

@Serializable
data class HistoryRecordDto(val id: Long, val text: String)

@Serializable
data class HistoryText(val text: String)

/** The docs show `data: {id, text}`; accept a `{record: …}` wrapper too. */
@Serializable
data class CreatedHistory(val id: Long? = null, val text: String? = null, val record: HistoryRecordDto? = null)

@Serializable
data class ExerciseDataPayload(val exerciseData: List<ExerciseDataDto>)

@Serializable
data class WarmupDefaultSetDto(
    val numberOfSets: Int = 1,
    val reps: Int,
    val weight: String? = null,
    val percentage: Double? = null,
    val timer: Int? = null,
    val threshold: String? = null,
)

@Serializable
data class ExerciseDataDto(
    val key: String,
    val exerciseName: String? = null,
    val rm1: String? = null,
    val rounding: Double? = null,
    val isUnilateral: Boolean? = null,
    val notes: String? = null,
    val warmups: List<WarmupDefaultSetDto>? = null,
)

/**
 * Partial update helper for `PUT /api/v1/exercise-data/:key`.
 * The API treats omitted keys as "keep" and explicit `null` as "clear", so callers pass
 * [JsonObject] built with only the fields they intend to set or clear.
 */
object ExerciseDataUpdate {
    fun rm1(value: String?): JsonObject = buildJsonObject {
        put("rm1", value?.let(::JsonPrimitive) ?: JsonNull)
    }

    fun warmups(value: List<WarmupDefaultSetDto>?): JsonObject = buildJsonObject {
        put(
            "warmups",
            if (value == null) JsonNull else LiftosaurApi.LiftoJson.encodeToJsonElement(value),
        )
    }

    fun notes(value: String?): JsonObject = buildJsonObject {
        put("notes", value?.let(::JsonPrimitive) ?: JsonNull)
    }

    fun build(
        rm1: String? = null,
        setRm1: Boolean = false,
        warmups: List<WarmupDefaultSetDto>? = null,
        setWarmups: Boolean = false,
        notes: String? = null,
        setNotes: Boolean = false,
        rounding: Double? = null,
        setRounding: Boolean = false,
        isUnilateral: Boolean? = null,
        setIsUnilateral: Boolean = false,
    ): JsonObject = buildJsonObject {
        if (setRm1) put("rm1", rm1?.let(::JsonPrimitive) ?: JsonNull)
        if (setWarmups) put("warmups", if (warmups == null) JsonNull else LiftosaurApi.LiftoJson.encodeToJsonElement(warmups))
        if (setNotes) put("notes", notes?.let(::JsonPrimitive) ?: JsonNull)
        if (setRounding) put("rounding", rounding?.let(::JsonPrimitive) ?: JsonNull)
        if (setIsUnilateral) put("isUnilateral", isUnilateral?.let(::JsonPrimitive) ?: JsonNull)
    }
}

@Serializable
data class MeasurementsOverview(val measurements: List<MeasurementSummary>)

@Serializable
data class MeasurementSummary(val key: String, val category: String, val count: Int, val latest: MeasurementValue? = null)

@Serializable
data class MeasurementValue(val timestamp: Long, val date: String? = null, val value: String)

@Serializable
data class MeasurementSeries(
    val key: String,
    val category: String,
    val values: List<MeasurementValue>,
    val hasMore: Boolean = false,
    val nextCursor: JsonElement? = null,
)

// ---------------------------------------------------------------- gyms & settings

@Serializable
data class GymsPayload(val currentGymId: String, val gyms: List<GymDto>)

@Serializable
data class GymDto(val id: String, val name: String, val isCurrent: Boolean = false, val equipmentCount: Int = 0)

@Serializable
data class GymUpdate(val name: String? = null, val setCurrent: Boolean? = null)

@Serializable
data class EquipmentPayload(val equipment: List<EquipmentDto>)

@Serializable
data class EquipmentDto(
    val id: String,
    val name: String? = null,
    val bar: BarDto? = null,
    val multiplier: Int = 2,
    val isFixed: Boolean = false,
    val plates: List<PlateDto> = emptyList(),
    val fixed: List<String> = emptyList(),
    val isDeleted: Boolean = false,
    /** What Liftosaur actually rounds with (one unit, plain numbers). The fields above are an older view derived from it. */
    val setup: JsonObject? = null,
    val unit: String? = null,
)

@Serializable
data class EquipmentUpdate(val setup: JsonObject)

@Serializable
data class EquipmentItemPayload(val equipment: EquipmentDto? = null)

@Serializable
data class BarDto(val lb: String? = null, val kg: String? = null)

@Serializable
data class SettingsTimersDto(
    val warmup: Int? = null,
    val workout: Int? = null,
    val superset: Int? = null,
)

@Serializable
data class SettingsPayload(val settings: SettingsDto? = null)

@Serializable
data class SettingsDto(val units: String? = null, @SerialName("timers") val timers: JsonElement? = null) {
    /** Parses [timers] as [SettingsTimersDto] when it's a JSON object. */
    val parsedTimers: SettingsTimersDto?
        get() = (timers as? JsonObject)?.let {
            runCatching { LiftosaurApi.LiftoJson.decodeFromJsonElement(SettingsTimersDto.serializer(), it) }.getOrNull()
        }
}

/** A stable grouping key for [EntryDto.superset] whatever its JSON shape: a name, a number, or an object with a name/id. */
val EntryDto.supersetKey: String?
    get() = when (val v = superset) {
        null, is JsonNull -> null
        is JsonPrimitive -> v.content.takeIf { it.isNotBlank() && it != "false" && it != "null" }
        is JsonObject -> (v["name"] ?: v["id"] ?: v["key"])?.let { (it as? JsonPrimitive)?.content } ?: v.toString()
        else -> v.toString()
    }

@Serializable
data class ProgramDto(val id: String? = null, val name: String? = null, val text: String = "", val isCurrent: Boolean = false)

@Serializable
data class ProgramUpdate(val text: String, val name: String? = null)

// ---------------------------------------------------------------- friends

@Serializable
data class FriendsPayload(val friends: List<FriendDto> = emptyList())

@Serializable
data class FriendDto(
    val userId: String,
    val nickname: String? = null,
    val canSeeNotes: Boolean = false,
    val canEditPrograms: Boolean = false,
)

@Serializable
data class FriendHistoryPage(
    val ownerId: String = "",
    val records: List<HistoryRecordDto> = emptyList(),
    val nextCursor: String? = null,
)

@Serializable
data class FriendProgramsPayload(
    val ownerId: String = "",
    val programs: List<FriendProgramSummaryDto> = emptyList(),
)

@Serializable
data class FriendProgramSummaryDto(
    val id: String,
    val name: String,
    val isCurrent: Boolean = false,
)

@Serializable
data class FriendProgramDto(
    val ownerId: String = "",
    val id: String,
    val name: String,
    val isCurrent: Boolean = false,
    val text: String,
    val base: String,
)

@Serializable
data class FriendProgramUpdate(val text: String, val base: String)

@Serializable
data class FriendProgramUpdatedDto(
    val ownerId: String = "",
    val id: String,
    val base: String,
)

// ---------------------------------------------------------------- dashboards

@Serializable
data class DashboardsPayload(val dashboards: List<DashboardSummaryDto> = emptyList())

@Serializable
data class DashboardSummaryDto(
    val id: String,
    val name: String,
    val isCurrent: Boolean = false,
)

@Serializable
data class DashboardDto(
    val id: String,
    val name: String,
    val text: String,
    val isCurrent: Boolean = false,
)

@Serializable
data class DashboardCreate(
    val text: String,
    val name: String? = null,
    val makeCurrent: Boolean? = null,
)

@Serializable
data class DashboardUpdate(
    val name: String? = null,
    val text: String? = null,
    val makeCurrent: Boolean? = null,
)

@Serializable
data class DashboardDeletedDto(val id: String, val deleted: Boolean = true)

@Serializable
data class DashboardPreviewRequest(val text: String)

@Serializable
data class DashboardPreviewError(
    val line: Int = 0,
    val offset: Int = 0,
    val message: String = "",
)

@Serializable
data class DashboardPreviewPoint(val x: JsonPrimitive, val y: Double)

@Serializable
data class DashboardPreviewSeries(
    val name: String? = null,
    val status: String = "ready",
    val pointCount: Int = 0,
    val unit: String? = null,
    val first: DashboardPreviewPoint? = null,
    val last: DashboardPreviewPoint? = null,
    val message: String? = null,
)

@Serializable
data class DashboardPreviewWindow(val from: String = "", val to: String = "")

@Serializable
data class DashboardPreviewMuscleGroup(
    val key: String = "",
    val name: String = "",
    val sets: Double = 0.0,
)

@Serializable
data class DashboardPreviewWidget(
    val kind: String = "",
    val row: Int = 1,
    val rowCaption: String? = null,
    val caption: String? = null,
    val name: String? = null,
    val value: Double? = null,
    val delta: Double? = null,
    val unit: String? = null,
    val isEmpty: Boolean = false,
    val error: String? = null,
    val xMode: String? = null,
    val series: List<DashboardPreviewSeries> = emptyList(),
    val window: DashboardPreviewWindow? = null,
    val groups: List<DashboardPreviewMuscleGroup> = emptyList(),
    val truncated: Boolean = false,
    val total: Int = 0,
    val streakWeeks: Int = 0,
    val markdown: String? = null,
    val message: String? = null,
)

@Serializable
data class DashboardPreviewDto(
    val evaluatedAt: String = "",
    val errors: List<DashboardPreviewError> = emptyList(),
    val widgets: List<DashboardPreviewWidget> = emptyList(),
)
