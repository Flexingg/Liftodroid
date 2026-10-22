package app.liftodroid.data

import app.liftodroid.data.local.CacheDao
import app.liftodroid.data.local.CacheEntity
import app.liftodroid.data.remote.ApiException
import app.liftodroid.data.remote.LiftosaurApi
import app.liftodroid.data.remote.LiftosaurApi.Companion.LiftoJson
import app.liftodroid.domain.AdhocExercise
import app.liftodroid.domain.AdhocSet
import app.liftodroid.domain.AdhocText
import app.liftodroid.domain.AdhocWorkout
import app.liftodroid.domain.HistoryRecord
import app.liftodroid.domain.Liftohistory
import app.liftodroid.domain.LoggedSet
import app.liftodroid.domain.WeightUnit
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer

/** A finished quick workout waiting to reach Liftosaur. [error] is set when Liftosaur refused it (it won't be retried). */
@Serializable
data class PendingHistory(val startTime: Long, val text: String, val error: String? = null, val recordId: Long? = null) {
    /** An edit to an existing record (PUT) rather than a new one (POST). */
    val isEdit: Boolean get() = recordId != null
}

/**
 * Quick workouts: built entirely on the phone (kept in the cache table, so it survives the app being killed) and sent
 * once, on Finish, as a history record. Sending goes through a small outbox that the sync worker also drains, so a
 * workout finished with no signal is saved once the phone is back online.
 *
 * Duplicate-safe: if a send times out after Liftosaur saved it, the retry first looks for a record starting at the
 * same second and skips the POST when it finds one.
 */
class AdhocRepository(
    private val api: LiftosaurApi,
    private val cache: CacheDao,
    private val scheduler: SyncScheduler,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val lock = Mutex()
    private val drainLock = Mutex()

    val current: Flow<AdhocWorkout?> = cache.observe(KEY_CURRENT).map { e -> e?.json?.takeIf { it.isNotEmpty() }?.let(::decode) }

    /** Quick workouts not yet saved, including ones Liftosaur refused ([PendingHistory.error] set). */
    val pending: Flow<List<PendingHistory>> = cache.observe(KEY_OUTBOX).map { e -> decodeOutbox(e?.json) }

    private val _saved = kotlinx.coroutines.flow.MutableStateFlow(0)
    /** Counts records saved to Liftosaur this session; history screens reload when it changes. */
    val saved: kotlinx.coroutines.flow.StateFlow<Int> = _saved

    /**
     * Open a past workout for editing or adding to. Its exercises and sets load into the logger; nothing is sent until
     * Save, which replaces the record (`PUT /history/:id`). Returns false if another quick workout or edit is open.
     */
    suspend fun startEdit(record: HistoryRecord): Boolean = lock.withLock {
        if (read() != null) return@withLock false
        val lines = Liftohistory.exerciseLineIndexes(record.raw)
        val exercises = record.exercises.mapIndexed { k, e ->
            fun LoggedSet.toAdhoc(warm: Boolean) = AdhocSet(reps, weight?.toApi(), warm, repsLeft, rpe, isAmrap, holdSec)
            AdhocExercise(e.label, e.warmups.map { it.toAdhoc(true) } + e.sets.map { it.toAdhoc(false) }, source = lines.getOrNull(k))
        }
        writeBlocking(
            AdhocWorkout(
                now(), record.dayName ?: record.program ?: "Workout", exercises,
                editOf = record.id, original = record.raw, recordDate = record.date?.toEpochMilli(),
            ),
        )
        true
    }

    suspend fun start(name: String = "Quick workout"): AdhocWorkout = lock.withLock {
        read() ?: AdhocWorkout(now(), name).also { writeBlocking(it) }
    }

    suspend fun addExercise(name: String): Int = update { w ->
        w.copy(exercises = w.exercises + AdhocExercise(name))
    }.exercises.lastIndex

    suspend fun removeExercise(index: Int) = update { w -> w.copy(exercises = w.exercises.filterIndexed { i, _ -> i != index }) }

    suspend fun logSet(index: Int, set: AdhocSet, restSec: Int) = update { w ->
        w.copy(
            exercises = w.exercises.mapIndexed { i, e -> if (i == index) e.copy(sets = e.sets + set, dirty = true) else e },
            restEndsAt = if (restSec > 0 && !set.warmup) now() + restSec * 1000L else w.restEndsAt,
            restTotalSec = if (restSec > 0 && !set.warmup) restSec else w.restTotalSec,
        )
    }

    /** Correct a logged set in place (no rest restart). */
    suspend fun updateSet(index: Int, setIndex: Int, set: AdhocSet) = update { w ->
        w.copy(exercises = w.exercises.mapIndexed { i, e -> if (i == index) e.copy(sets = e.sets.mapIndexed { j, x -> if (j == setIndex) set else x }, dirty = true) else e })
    }

    suspend fun removeSet(index: Int, setIndex: Int) = update { w ->
        w.copy(exercises = w.exercises.mapIndexed { i, e -> if (i == index) e.copy(sets = e.sets.filterIndexed { j, _ -> j != setIndex }, dirty = true) else e })
    }

    suspend fun skipRest() = update { it.copy(restEndsAt = 0, restTotalSec = 0) }

    suspend fun rename(name: String) = update { it.copy(name = name.ifBlank { "Quick workout" }) }

    suspend fun discard() = lock.withLock { cache.put(CacheEntity(KEY_CURRENT, "", now())) }

    /**
     * Queue the workout for Liftosaur and clear it. Returns what was finished, or null if nothing was logged (then
     * it's simply discarded).
     */
    suspend fun finish(notes: String?, unit: WeightUnit): AdhocWorkout? {
        val w = lock.withLock {
            val w = read() ?: return null
            cache.put(CacheEntity(KEY_CURRENT, "", now()))
            w
        }
        if (!w.isEdit && w.exercises.none { it.sets.isNotEmpty() }) return null
        val pending = if (w.isEdit) PendingHistory(w.startTime, AdhocText.patch(w, unit), recordId = w.editOf)
        else PendingHistory(w.startTime, AdhocText.build(w, now(), notes, unit))
        lock.withLock { writeOutbox(readOutbox() + pending) }
        scheduler.schedule()
        drain()
        return w
    }

    /** Remove a refused workout from the queue (the lifter has seen the error). */
    suspend fun dismiss(startTime: Long) = lock.withLock { writeOutbox(readOutbox().filterNot { it.startTime == startTime }) }

    /** Send what's queued. Returns false if something is still waiting for the network. */
    suspend fun drain(): Boolean = drainLock.withLock {
        for (p in lock.withLock { readOutbox() }.filter { it.error == null }) {
            try {
                // An edit replaces the record, so sending it twice is harmless; a new record checks first.
                if (p.recordId != null) api.updateHistory(p.recordId, p.text)
                else if (!alreadySaved(p)) api.createHistory(p.text)
                lock.withLock { writeOutbox(readOutbox().filterNot { it.startTime == p.startTime }) }
                _saved.value++
            } catch (e: ApiException.Offline) {
                return@withLock false
            } catch (e: ApiException.Http) {
                if (e.isAuth || e.status >= 500 || e.status == 429) return@withLock false
                // 4xx: Liftosaur won't take it as written (e.g. an exercise name it doesn't know). Retrying won't help.
                lock.withLock {
                    writeOutbox(readOutbox().map { if (it.startTime == p.startTime) it.copy(error = e.message ?: "Liftosaur refused this workout") else it })
                }
            }
        }
        true
    }

    private suspend fun alreadySaved(p: PendingHistory): Boolean {
        val stamp = AdhocText.stamp(p.startTime)
        return api.history(limit = 20).records.any { it.text.lineSequence().map(String::trim).firstOrNull { l -> !l.startsWith("//") && l.isNotEmpty() }?.startsWith(stamp) == true }
    }

    private suspend fun update(block: (AdhocWorkout) -> AdhocWorkout): AdhocWorkout = lock.withLock {
        val w = block(read() ?: AdhocWorkout(now()))
        writeBlocking(w)
        w
    }

    private suspend fun read(): AdhocWorkout? = cache.get(KEY_CURRENT)?.json?.takeIf { it.isNotEmpty() }?.let(::decode)
    private suspend fun writeBlocking(w: AdhocWorkout) = cache.put(CacheEntity(KEY_CURRENT, LiftoJson.encodeToString(AdhocWorkout.serializer(), w), now()))
    private suspend fun readOutbox(): List<PendingHistory> = decodeOutbox(cache.get(KEY_OUTBOX)?.json)
    private suspend fun writeOutbox(list: List<PendingHistory>) = cache.put(CacheEntity(KEY_OUTBOX, LiftoJson.encodeToString(outboxSerializer, list), now()))

    private fun decode(json: String): AdhocWorkout? = runCatching { LiftoJson.decodeFromString(AdhocWorkout.serializer(), json) }.getOrNull()
    private fun decodeOutbox(json: String?): List<PendingHistory> =
        json?.takeIf { it.isNotEmpty() }?.let { runCatching { LiftoJson.decodeFromString(outboxSerializer, it) }.getOrNull() }.orEmpty()

    private companion object {
        const val KEY_CURRENT = "adhoc_current"
        const val KEY_OUTBOX = "adhoc_outbox"
        val outboxSerializer = ListSerializer(PendingHistory.serializer())
    }
}
