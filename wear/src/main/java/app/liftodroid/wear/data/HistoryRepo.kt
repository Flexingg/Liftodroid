package app.liftodroid.wear.data

import app.liftodroid.data.local.CacheDao
import app.liftodroid.data.local.CacheEntity
import app.liftodroid.data.remote.HistoryRecordDto
import app.liftodroid.data.remote.LiftosaurApi
import app.liftodroid.domain.ExerciseHistory
import app.liftodroid.domain.HistoryRecord
import app.liftodroid.domain.Liftohistory
import app.liftodroid.domain.ProgressAnalytics
import app.liftodroid.domain.WeightUnit
import app.liftodroid.domain.historyFor
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * Your Liftosaur history on the watch, for "last time" and bests at a glance. The API has no per-exercise endpoint,
 * so the watch pulls the most recent records (as Liftohistory text, a few hundred KB at most) and parses them with the
 * phone's parser. Cached in Room, so it works offline and opens instantly; refreshed at most every few hours.
 */
class HistoryRepo(private val api: LiftosaurApi, private val cache: CacheDao, private val now: () -> Long = System::currentTimeMillis) {
    private val lock = Mutex()
    private val _records = MutableStateFlow<List<HistoryRecord>?>(null)
    val records: StateFlow<List<HistoryRecord>?> = _records

    /** Loads the cache, then refreshes from the network if it's stale (or [force]). Never throws. */
    suspend fun refresh(force: Boolean = false) = lock.withLock {
        val cached = cache.get(KEY)
        if (_records.value == null && cached != null) _records.value = decode(cached.json)
        if (!force && cached != null && now() - cached.fetchedAtMs < STALE_MS) return@withLock
        runCatching {
            val out = ArrayList<HistoryRecordDto>()
            var cursor: String? = null
            repeat(PAGES) {
                val page = api.history(limit = 200, cursor = cursor)
                out += page.records
                cursor = page.nextCursor?.let { c -> (c as? kotlinx.serialization.json.JsonPrimitive)?.content ?: c.toString() }
                if (!page.hasMore || cursor == null) return@repeat
            }
            cache.put(CacheEntity(KEY, json.encodeToString(listSer, out), now()))
            _records.value = parse(out)
        }
    }

    /** Companion mode: the phone handed over its history (an Asset). Used when it's newer than what's cached. */
    suspend fun fromPhone(context: android.content.Context, item: com.google.android.gms.wearable.DataItem) = lock.withLock {
        val map = com.google.android.gms.wearable.DataMapItem.fromDataItem(item).dataMap
        val asset = map.getAsset(app.liftodroid.wearsync.CompanionPaths.KEY_RECORDS) ?: return@withLock
        val at = map.getLong("at")
        val cached = cache.get(KEY)
        if (cached != null && cached.fetchedAtMs >= at) return@withLock
        runCatching {
            val text = com.google.android.gms.wearable.Wearable.getDataClient(context).getFdForAsset(asset).await()
                .inputStream.use { it.readBytes().decodeToString() }
            val dtos = json.decodeFromString(listSer, text)
            cache.put(CacheEntity(KEY, text, at))
            _records.value = parse(dtos)
        }
    }

    fun historyFor(name: String, equipment: String?, unit: WeightUnit): ExerciseHistory? {
        val recs = _records.value ?: return null
        return ProgressAnalytics.historyFor(recs, name, equipment, unit).takeUnless { it.isEmpty }
    }

    private fun decode(s: String): List<HistoryRecord>? = runCatching { parse(json.decodeFromString(listSer, s)) }.getOrNull()
    private fun parse(dtos: List<HistoryRecordDto>) = dtos.mapNotNull { runCatching { Liftohistory.parse(it.id, it.text) }.getOrNull() }

    private companion object {
        const val KEY = "wear_history"
        const val PAGES = 2
        const val STALE_MS = 3 * 3600_000L
        val json = Json { ignoreUnknownKeys = true }
        val listSer = ListSerializer(HistoryRecordDto.serializer())
    }
}
