package app.liftodroid.wear

import app.liftodroid.data.local.CacheDao
import app.liftodroid.data.local.CacheEntity
import app.liftodroid.report.SessionDigest
import app.liftodroid.report.SetTrace
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * Companion mode, phase D: what the session report is built from, per workout. The phone keeps the sets logged on
 * it (when, and each rep's speed from its counter); the watch hands over its heart rate and its own sets when the
 * workout ends ([SessionDigest]).
 */
class SessionStore(private val cache: CacheDao, private val now: () -> Long = System::currentTimeMillis) {
    private val json = Json { ignoreUnknownKeys = true }
    private val listSer = ListSerializer(SetTrace.serializer())

    suspend fun phoneSets(start: Long): List<SetTrace> =
        cache.get(phoneKey(start))?.json?.let { runCatching { json.decodeFromString(listSer, it) }.getOrNull() }.orEmpty()

    /** A set logged on the phone; logging the same set again (an edit) keeps its original times and speeds. */
    suspend fun recordPhoneSet(start: Long, s: SetTrace) {
        val list = phoneSets(start).toMutableList()
        val i = list.indexOfFirst { it.setId == s.setId }
        if (i >= 0) list[i] = list[i].copy(weight = s.weight, reps = s.reps) else list += s
        cache.put(CacheEntity(phoneKey(start), json.encodeToString(listSer, list), now()))
    }

    /** Where the previous phone set ended, to estimate when this one started when the counter wasn't running. */
    suspend fun lastPhoneEnd(start: Long): Long? = phoneSets(start).maxOfOrNull { it.end }

    suspend fun saveDigest(d: SessionDigest) =
        cache.put(CacheEntity(watchKey(d.workoutStart), json.encodeToString(SessionDigest.serializer(), d), now()))

    fun observe(start: Long): Flow<Pair<List<SetTrace>, SessionDigest?>> =
        combine(cache.observe(phoneKey(start)), cache.observe(watchKey(start))) { p, w ->
            val phone = p?.json?.let { runCatching { json.decodeFromString(listSer, it) }.getOrNull() }.orEmpty()
            val watch = w?.json?.let { runCatching { json.decodeFromString(SessionDigest.serializer(), it) }.getOrNull() }
            phone to watch
        }

    private fun phoneKey(start: Long) = "session_phone_$start"
    private fun watchKey(start: Long) = "session_watch_$start"
}
