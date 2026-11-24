package app.liftodroid.data

import app.liftodroid.data.local.CacheDao
import app.liftodroid.data.local.CacheEntity
import app.liftodroid.data.remote.ApiException
import app.liftodroid.data.remote.ExerciseDataDto
import app.liftodroid.data.remote.ExerciseDataUpdate
import app.liftodroid.data.remote.LiftosaurApi
import app.liftodroid.data.remote.LiftosaurApi.Companion.LiftoJson
import app.liftodroid.data.remote.SettingsTimersDto
import app.liftodroid.data.remote.WarmupDefaultSetDto
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer

/**
 * Offline-first repository for per-exercise metadata (1RMs, default warm-ups, notes) and
 * Liftosaur account timer settings. Reads are network-then-cache (`exercise_data` in [CacheDao]).
 */
class ExerciseDataRepository(
    private val api: LiftosaurApi,
    private val cache: CacheDao,
    private val now: () -> Long = System::currentTimeMillis,
) {
    suspend fun all(forceRefresh: Boolean = false): List<ExerciseDataDto> {
        if (!forceRefresh) {
            readCache(KEY_EXERCISE_DATA, ListSerializer(ExerciseDataDto.serializer()))?.let { return it }
        }
        return cached(KEY_EXERCISE_DATA, ListSerializer(ExerciseDataDto.serializer())) {
            api.exerciseData()
        }.orEmpty()
    }

    suspend fun findByNameOrKey(
        name: String,
        equipment: String? = null,
        forceRefresh: Boolean = false,
    ): ExerciseDataDto? {
        val list = all(forceRefresh)
        val normalizedName = name.trim()
        val normalizedEquip = equipment?.trim()?.takeIf { it.isNotEmpty() }
        val candidateKeys = buildList {
            if (normalizedEquip != null) {
                add("${normalizedName}_${normalizedEquip}")
                add("${normalizedName.lowercase()}_${normalizedEquip.lowercase()}")
            }
            add(normalizedName)
            add(normalizedName.lowercase())
        }
        return list.firstOrNull { dto -> candidateKeys.any { it.equals(dto.key, ignoreCase = true) } }
            ?: list.firstOrNull { dto ->
                dto.exerciseName?.equals(normalizedName, ignoreCase = true) == true &&
                    (normalizedEquip == null || dto.key.contains(normalizedEquip, ignoreCase = true))
            }
            ?: list.firstOrNull { dto -> dto.exerciseName?.equals(normalizedName, ignoreCase = true) == true }
    }

    suspend fun updateRm1(key: String, rm1: String?): ExerciseDataDto {
        val updated = api.updateExerciseData(key, ExerciseDataUpdate.rm1(rm1))
        upsertCachedItem(updated)
        return updated
    }

    suspend fun updateWarmups(key: String, warmups: List<WarmupDefaultSetDto>?): ExerciseDataDto {
        val updated = api.updateExerciseData(key, ExerciseDataUpdate.warmups(warmups))
        upsertCachedItem(updated)
        return updated
    }

    suspend fun syncSettingsTimers(): SettingsTimersDto? =
        cached(KEY_SETTINGS_TIMERS, SettingsTimersDto.serializer()) {
            api.settings()?.parsedTimers ?: SettingsTimersDto()
        }

    private suspend fun upsertCachedItem(updated: ExerciseDataDto) {
        val existing = readCache(KEY_EXERCISE_DATA, ListSerializer(ExerciseDataDto.serializer())).orEmpty()
        val next = if (existing.any { it.key == updated.key }) {
            existing.map { if (it.key == updated.key) updated else it }
        } else {
            existing + updated
        }
        cache.put(CacheEntity(KEY_EXERCISE_DATA, LiftoJson.encodeToString(ListSerializer(ExerciseDataDto.serializer()), next), now()))
    }

    private suspend fun <T> cached(key: String, serializer: KSerializer<T>, fetch: suspend () -> T): T? = try {
        fetch().also { cache.put(CacheEntity(key, LiftoJson.encodeToString(serializer, it), now())) }
    } catch (e: ApiException) {
        if (e is ApiException.Http && e.isAuth) throw e
        readCache(key, serializer)
    }

    private suspend fun <T> readCache(key: String, serializer: KSerializer<T>): T? =
        cache.get(key)?.json?.takeIf { it.isNotEmpty() }?.let {
            runCatching { LiftoJson.decodeFromString(serializer, it) }.getOrNull()
        }

    private companion object {
        const val KEY_EXERCISE_DATA = "exercise_data"
        const val KEY_SETTINGS_TIMERS = "settings_timers"
    }
}
