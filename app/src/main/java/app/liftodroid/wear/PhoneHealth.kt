package app.liftodroid.wear

import android.content.Context
import android.os.Build
import app.liftodroid.data.local.CacheDao
import app.liftodroid.data.local.CacheEntity
import app.liftodroid.data.local.SettingsStore
import app.liftodroid.health.HealthConnectWriter
import app.liftodroid.health.HealthMerge
import app.liftodroid.health.HealthWorkout
import app.liftodroid.health.HealthWriteResult
import app.liftodroid.health.WorkoutMeta
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

/** One attempt to write a workout, for Settings: what was sent and what Health Connect said. */
@kotlinx.serialization.Serializable
data class HealthLogEntry(
    val start: Long,
    val title: String,
    val at: Long,
    /** "saved", "permission", "unavailable" or "failed". */
    val outcome: String,
    val records: Int = 0,
    val sets: Int = 0,
    val heartRate: Int = 0,
    val kcal: Int? = null,
    val steps: Long? = null,
    val powerReps: Int = 0,
    val message: String? = null,
)

/**
 * The phone writes every workout to Health Connect, whichever device it was done on, as one merged record: its own
 * sets and rep speeds ([SessionStore]), and the watch's sets, heart rate, calories and steps when the watch was
 * there. Each piece can arrive at a different time (the phone finishes first, the watch's heart rate lands later),
 * so it rewrites the workout every time something new arrives; Health Connect keeps the newest copy.
 */
class PhoneHealth(
    private val context: Context,
    private val cache: CacheDao,
    private val sessions: SessionStore,
    private val settings: SettingsStore,
    private val writer: HealthConnectWriter = HealthConnectWriter(context),
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()
    private val json = Json { ignoreUnknownKeys = true }
    private val longs = ListSerializer(Long.serializer())

    suspend fun saveMeta(meta: WorkoutMeta) =
        cache.put(CacheEntity(metaKey(meta.startTime), json.encodeToString(WorkoutMeta.serializer(), meta), System.currentTimeMillis()))

    suspend fun saveWatch(w: HealthWorkout) = cache.put(CacheEntity(watchKey(w.startTime), w.encode(), System.currentTimeMillis()))

    /** Everything known about the workout that started at [start], merged; null if there's nothing to write yet. */
    suspend fun merged(start: Long): HealthWorkout? {
        val meta = cache.get(metaKey(start))?.json?.let { runCatching { json.decodeFromString(WorkoutMeta.serializer(), it) }.getOrNull() }
        val watch = cache.get(watchKey(start))?.json?.let { runCatching { HealthWorkout.decode(it) }.getOrNull() }
        val (phoneSets, digest) = sessions.observe(start).first()
        return HealthMerge.merge(meta, watch, phoneSets, digest, System.currentTimeMillis(), Build.MODEL, Build.MANUFACTURER)
    }

    /** Write the workout now. Without permission it waits (see [syncPending]) and a notification asks for it. */
    suspend fun sync(start: Long): HealthWriteResult? = lock.withLock {
        if (!settings.prefs.first().syncHealthConnect) return null
        val w = merged(start) ?: return null
        val r = writer.write(w)
        log(HealthLogEntry(
            start = start, title = w.title, at = System.currentTimeMillis(),
            outcome = when (r) { is HealthWriteResult.Saved -> "saved"; HealthWriteResult.NeedsPermission -> "permission"; HealthWriteResult.Unavailable -> "unavailable"; is HealthWriteResult.Failed -> "failed" },
            records = (r as? HealthWriteResult.Saved)?.records ?: 0,
            sets = w.sets.size, heartRate = w.heartRate.size, kcal = w.totalKcal?.toInt(), steps = w.steps,
            powerReps = HealthConnectWriter.powerSamples(w.sets).size,
            message = (r as? HealthWriteResult.Failed)?.message,
        ))
        when (r) {
            is HealthWriteResult.Saved -> setPending(pending() - start)
            HealthWriteResult.NeedsPermission -> { setPending(pending() + start); WatchHealthSync.askPermission(context, w.title) }
            HealthWriteResult.Unavailable, is HealthWriteResult.Failed -> setPending(pending() + start)
        }
        r
    }

    fun syncLater(start: Long) { scope.launch { runCatching { sync(start) } } }

    /** The last few attempts, newest first. */
    val log: kotlinx.coroutines.flow.Flow<List<HealthLogEntry>> = cache.observe(LOG).let { f ->
        kotlinx.coroutines.flow.flow { f.collect { e -> emit(e?.json?.let { runCatching { json.decodeFromString(logSer, it) }.getOrNull() }.orEmpty()) } }
    }
    private val logSer = ListSerializer(HealthLogEntry.serializer())

    private suspend fun log(e: HealthLogEntry) {
        val old = cache.get(LOG)?.json?.let { runCatching { json.decodeFromString(logSer, it) }.getOrNull() }.orEmpty()
        // One line per workout: a rewrite (the watch's heart rate arriving) replaces the earlier line.
        val list = (listOf(e) + old.filter { it.start != e.start }).take(10)
        cache.put(CacheEntity(LOG, json.encodeToString(logSer, list), System.currentTimeMillis()))
    }

    /** Workouts that couldn't be written yet. */
    suspend fun pendingCount(): Int = pending().size

    /** On app start: try again whatever is waiting (Health Connect was busy, updating, or just allowed). */
    fun retryPendingLater() { scope.launch { runCatching { syncPending() } } }

    /** After permission is granted (or Health Connect installed): write whatever was waiting. */
    suspend fun syncPending(): Int = pending().count { sync(it) is HealthWriteResult.Saved }

    private suspend fun pending(): Set<Long> =
        cache.get(PENDING)?.json?.let { runCatching { json.decodeFromString(longs, it) }.getOrNull() }.orEmpty().toSet()

    private suspend fun setPending(s: Set<Long>) =
        cache.put(CacheEntity(PENDING, json.encodeToString(longs, s.sorted().takeLast(50)), System.currentTimeMillis()))

    private companion object {
        const val PENDING = "health_pending"
        const val LOG = "health_log"
        fun metaKey(s: Long) = "health_meta_$s"
        fun watchKey(s: Long) = "health_watch_$s"
    }
}
