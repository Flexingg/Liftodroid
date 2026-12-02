package app.liftodroid.data

import app.liftodroid.data.local.CacheDao
import app.liftodroid.data.local.CacheEntity
import app.liftodroid.data.remote.ApiException
import app.liftodroid.data.remote.EquipmentDto
import app.liftodroid.data.remote.GymsPayload
import app.liftodroid.data.remote.HistoryRecordDto
import app.liftodroid.data.remote.LiftosaurApi
import app.liftodroid.data.remote.LiftosaurApi.Companion.LiftoJson
import app.liftodroid.data.remote.MeasurementValue
import app.liftodroid.domain.HistoryRecord
import app.liftodroid.domain.Liftohistory
import app.liftodroid.domain.LoadingProfile
import app.liftodroid.domain.PlateCount
import app.liftodroid.domain.Weight
import app.liftodroid.domain.WeightUnit
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Read side: history feed, measurement series, gyms and equipment. Every read is
 * network-then-cache, so the analytics tabs open instantly and still work with no signal.
 */
class InsightsRepository(
    private val api: LiftosaurApi,
    private val cache: CacheDao,
    private val now: () -> Long = System::currentTimeMillis,
) {
    /** Up to [maxPages] × 200 records, newest first, parsed from Liftohistory. */
    suspend fun history(maxPages: Int = 5): List<HistoryRecord> {
        val raw = cached(KEY_HISTORY, ListSerializer(HistoryRecordDto.serializer())) {
            val out = mutableListOf<HistoryRecordDto>()
            var cursor: String? = null
            repeat(maxPages) {
                val page = api.history(limit = 200, cursor = cursor)
                out += page.records
                cursor = (page.nextCursor as? JsonPrimitive)?.contentOrNull
                if (!page.hasMore || cursor == null) return@cached out
            }
            out
        }
        return raw.orEmpty().map { Liftohistory.parse(it.id, it.text) }
    }

    /** The cached raw history records (for handing to the watch in companion mode). */
    suspend fun cachedHistoryRecords(): List<HistoryRecordDto> =
        cache.get(KEY_HISTORY)?.json?.let { runCatching { kotlinx.serialization.json.Json { ignoreUnknownKeys = true }.decodeFromString(ListSerializer(HistoryRecordDto.serializer()), it) }.getOrNull() }.orEmpty()

    suspend fun bodyweight(): List<Pair<Long, Weight>> =
        cached("measure_weight", ListSerializer(MeasurementValue.serializer())) {
            api.measurementSeries("weight").values
        }.orEmpty().mapNotNull { v -> Weight.parse(v.value)?.let { v.timestamp to it } }.sortedBy { it.first }

    /** A measurement series (`weight`, `sleep`, `protein`…), oldest first, up to [maxPages] × 200 values. For dashboards. */
    suspend fun measurement(key: String, maxPages: Int = 5): List<MeasurementValue> =
        cached("measure_full_$key", ListSerializer(MeasurementValue.serializer())) {
            val out = mutableListOf<MeasurementValue>()
            var cursor: String? = null
            repeat(maxPages) {
                val page = api.measurementSeries(key, limit = 200, cursor = cursor)
                out += page.values
                cursor = (page.nextCursor as? JsonPrimitive)?.contentOrNull
                if (!page.hasMore || cursor == null) return@cached out
            }
            out
        }.orEmpty().sortedBy { it.timestamp }

    /** The current (or specified) program and its Liftoscript text, cached for offline use. */
    suspend fun program(programId: String? = null, forceRefresh: Boolean = false): app.liftodroid.data.remote.ProgramDto? {
        val id = programId ?: "current"
        val key = "program_$id"
        if (!forceRefresh) {
            cache.get(key)?.json?.takeIf { it.isNotEmpty() }?.let {
                runCatching { LiftoJson.decodeFromString(app.liftodroid.data.remote.ProgramDto.serializer(), it) }.getOrNull()
            }?.let { return it }
        }
        return cached(key, app.liftodroid.data.remote.ProgramDto.serializer()) { api.program(id) }
    }

    suspend fun cacheProgram(program: app.liftodroid.data.remote.ProgramDto, programId: String? = null) {
        val id = programId ?: program.id ?: "current"
        val encoded = LiftoJson.encodeToString(app.liftodroid.data.remote.ProgramDto.serializer(), program)
        cache.put(CacheEntity("program_$id", encoded, now()))
        cache.put(CacheEntity("program_current", encoded, now()))
    }

    /** The days of a program, from its Liftoscript headings. Cached, so the day picker works offline once seen. */
    suspend fun programDays(programId: String?): List<app.liftodroid.domain.ProgramDay> =
        cached("program_${programId ?: "current"}", app.liftodroid.data.remote.ProgramDto.serializer()) { api.program(programId ?: "current") }
            ?.let { app.liftodroid.domain.ProgramDays.parse(it.text) }.orEmpty()

    /** Preview one day of the program (needs a connection). */
    suspend fun previewDay(programId: String?, week: Int, dayInWeek: Int) = api.next(programId, week, dayInWeek)

    suspend fun gyms(): GymsPayload? = cached("gyms", GymsPayload.serializer()) { api.gyms() }

    /** Switching gyms re-rounds every target to the new equipment, so callers must refetch the workout. */
    suspend fun switchGym(id: String) {
        api.setCurrentGym(id)
        cache.put(CacheEntity("gyms", "", 0)) // invalidate
    }

    /** Raw equipment for a gym, keyed by id. A [LoadingProfile] is built per unit at the point of use. */
    suspend fun equipment(gymId: String): Map<String, EquipmentDto> =
        cached("equipment_$gymId", ListSerializer(EquipmentDto.serializer())) { api.equipment(gymId) }
            .orEmpty()
            .filterNot { it.isDeleted }
            .associateBy { it.id }

    /** The current gym and its equipment (deleted kit left out), barbell-type kit first. */
    suspend fun currentGymEquipment(): Pair<app.liftodroid.data.remote.GymDto?, List<EquipmentDto>>? {
        val gyms = gyms() ?: return null
        val gym = gyms.gyms.firstOrNull { it.id == gyms.currentGymId }
        return gym to equipment(gyms.currentGymId).values.sortedBy { order(it.id) }
    }

    /**
     * Save one piece of equipment's setup (`PUT /gyms/:gymId/equipment/:id`) and refresh the cached list, so the
     * workout picks it up. Needs a connection.
     */
    suspend fun saveEquipment(gymId: String, id: String, setup: kotlinx.serialization.json.JsonObject): EquipmentDto {
        val saved = api.updateEquipment(gymId, id, setup)
        runCatching { api.equipment(gymId) }.getOrNull()?.let {
            cache.put(CacheEntity("equipment_$gymId", LiftoJson.encodeToString(ListSerializer(EquipmentDto.serializer()), it), now()))
        }
        return saved
    }

    private fun order(id: String) = listOf("barbell", "ezbar", "trapbar", "smith", "dumbbell", "kettlebell", "cable", "leverageMachine").indexOf(id).let { if (it < 0) 99 else it }

    private suspend fun <T> cached(key: String, serializer: KSerializer<T>, fetch: suspend () -> T): T? = try {
        fetch().also { cache.put(CacheEntity(key, LiftoJson.encodeToString(serializer, it), now())) }
    } catch (e: ApiException) {
        if (e is ApiException.Http && e.isAuth) throw e
        cache.get(key)?.json?.takeIf { it.isNotEmpty() }?.let { runCatching { LiftoJson.decodeFromString(serializer, it) }.getOrNull() }
    }

    private companion object {
        const val KEY_HISTORY = "history"
    }
}

/** Plate math for this equipment, from its `setup` when it has one. [unit] only fills in when nothing says. */
fun EquipmentDto.toProfile(unit: WeightUnit): LoadingProfile? = Equipment.profile(Equipment.read(this, unit))
