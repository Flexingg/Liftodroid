package app.liftodroid.data

import app.liftodroid.data.local.CacheDao
import app.liftodroid.data.local.CacheEntity
import app.liftodroid.data.remote.ApiException
import app.liftodroid.data.remote.LiftosaurApi
import app.liftodroid.data.remote.LiftosaurApi.Companion.LiftoJson
import app.liftodroid.domain.AdhocText
import app.liftodroid.domain.HistoryRecord
import app.liftodroid.domain.WeightUnit
import app.liftodroid.domain.quest.QuestEngine
import app.liftodroid.domain.quest.QuestRecord
import app.liftodroid.domain.quest.QuestSet
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import java.time.LocalDate
import java.time.ZoneId

/**
 * The quest's save file. [records] maps a day (ISO date) to its Liftosaur history record id; [dirty] lists days whose
 * record needs writing. [focus] is the old single log-card skill (push-ups only); [focusByTree] replaces it.
 * [imported] / [importVersion] say how far Liftosaur history has been read for starting ranks.
 */
@Serializable
data class QuestSave(
    val sets: List<QuestSet> = emptyList(),
    val records: Map<String, Long> = emptyMap(),
    val dirty: Set<String> = emptySet(),
    val errors: Map<String, String> = emptyMap(),
    val focus: String? = null,
    val imported: Boolean = false,
    /** Which history import has run: 1 read the push-ups, 2 every tree. */
    val importVersion: Int = 0,
    /** The tree on screen. */
    val tree: String? = null,
    /** The skill on each tree's log card, by tree name. */
    val focusByTree: Map<String, String> = emptyMap(),
) {
    val importedVersion: Int get() = maxOf(importVersion, if (imported) 1 else 0)
}

/**
 * Calisthenics Quest storage and Liftosaur sync. Everything is saved on the phone first (the cache table, so it survives the
 * app being killed and works with no signal). Each day's sets then go to Liftosaur as ONE history record, created on
 * the day's first set and rewritten (`PUT /history/:id`) as more sets come in.
 */
class QuestRepository(
    private val api: LiftosaurApi,
    private val cache: CacheDao,
    private val scheduler: SyncScheduler,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val lock = Mutex()
    private val syncLock = Mutex()

    val save: Flow<QuestSave> = cache.observe(KEY).map { decode(it?.json) }

    suspend fun current(): QuestSave = lock.withLock { read() }

    /** Log one set. Returns its timestamp (the key for what it earned). */
    suspend fun log(node: String, reps: Int, trial: Boolean = false): Long = edit { s ->
        val at = uniqueAt(s, now())
        s.copy(sets = s.sets + QuestSet(at, node, reps, trial = trial)).markDirty(at)
    }.let { it.sets.last().at }

    /** Log an unbroken multi-skill set; links keep their order. Returns the run's start time. */
    suspend fun logGauntlet(links: List<Pair<String, Int>>): Long {
        var start = 0L
        edit { s ->
            start = uniqueAt(s, now() - links.size)
            val added = links.mapIndexed { i, (node, reps) -> QuestSet(start + i, node, reps, gauntlet = start) }
            s.copy(sets = s.sets + added).markDirty(start)
        }
        return start
    }

    suspend fun undo(at: Long) = edit { s ->
        val gone = s.sets.firstOrNull { it.at == at } ?: return@edit s
        val drop = if (gone.gauntlet != null) s.sets.filter { it.gauntlet == gone.gauntlet }.toSet() else setOf(gone)
        s.copy(sets = s.sets - drop).markDirty(at)
    }

    suspend fun setFocus(node: String) = edit { s ->
        val tree = app.liftodroid.domain.quest.Skills[node]?.tree?.name ?: return@edit s
        s.copy(focusByTree = s.focusByTree + (tree to node))
    }

    suspend fun setTree(tree: app.liftodroid.domain.quest.Tree) = edit { it.copy(tree = tree.name) }

    /**
     * Seed starting ranks from Liftosaur history. Runs once per [IMPORT_VERSION]: a newer version only adds skills
     * the earlier import didn't cover (new trees), so nothing is counted twice.
     */
    suspend fun importFrom(records: List<HistoryRecord>) = edit { s ->
        if (s.importedVersion >= IMPORT_VERSION) return@edit s
        val done = s.sets.filter { it.imported }.map { it.node }.toSet() +
            if (s.importedVersion >= 1) app.liftodroid.domain.quest.Skills.of(app.liftodroid.domain.quest.Tree.PUSH).map { it.id } else emptyList()
        val taken = s.sets.map { it.at }.toHashSet()
        val added = QuestRecord.importBests(records, done).map { q -> var t = q.at; while (t in taken) t++; taken += t; q.copy(at = t) }
        s.copy(sets = s.sets + added, imported = true, importVersion = IMPORT_VERSION)
    }

    /**
     * Write every changed day to Liftosaur. Returns false if something is still waiting for the network. Safe to call
     * any time; the outbox worker calls it too.
     */
    suspend fun sync(unit: WeightUnit): Boolean = syncLock.withLock {
        val z = zone()
        for (key in lock.withLock { read() }.dirty.sorted()) {
            val s = lock.withLock { read() }
            val day = LocalDate.parse(key)
            val state = QuestEngine.replay(s.sets, z, now())
            val text = QuestRecord.build(s.sets, day, z, unit, state)
            try {
                var id = s.records[key]
                when {
                    text == null && id != null -> {
                        // Every set of that day was undone. The API can't delete a record, so leave a note in it.
                        // If Liftosaur won't take an empty workout, the record keeps its old sets; nothing else to do.
                        try {
                            api.updateHistory(id, emptyDay(s, key, z, unit))
                        } catch (e: ApiException.Http) {
                            if (e.status !in 400..499 || e.isAuth) throw e
                        }
                    }
                    text == null -> Unit
                    id != null -> try {
                        api.updateHistory(id, text)
                    } catch (e: ApiException.Http) {
                        if (e.status != 404) throw e
                        id = api.createHistory(text).id.takeIf { it > 0 } ?: findByStamp(text)
                    }
                    else -> id = findByStamp(text) ?: api.createHistory(text).id.takeIf { it > 0 } ?: findByStamp(text)
                }
                lock.withLock {
                    val cur = read()
                    // A set logged meanwhile for this day keeps it dirty only if the text changed; simplest is to re-check.
                    val again = QuestRecord.build(cur.sets, day, z, unit, QuestEngine.replay(cur.sets, z, now())) != text
                    write(
                        cur.copy(
                            records = if (id != null) cur.records + (key to id) else cur.records,
                            dirty = if (again) cur.dirty else cur.dirty - key,
                            errors = cur.errors - key,
                        ),
                    )
                }
            } catch (e: ApiException.Offline) {
                scheduler.schedule()
                return@withLock false
            } catch (e: ApiException.Http) {
                if (e.isAuth || e.status >= 500 || e.status == 429) {
                    scheduler.schedule()
                    return@withLock false
                }
                lock.withLock { val cur = read(); write(cur.copy(dirty = cur.dirty - key, errors = cur.errors + (key to (e.message ?: "Liftosaur refused it")))) }
            }
        }
        true
    }

    /** A record whose day was emptied: keep its header so it stays valid, and say why it has no sets. */
    private fun emptyDay(s: QuestSave, key: String, z: ZoneId, unit: WeightUnit): String {
        val start = LocalDate.parse(key).atTime(12, 0).atZone(z).toInstant().toEpochMilli()
        return "// Pushup Quest: every set of this day was undone.\n" +
            AdhocText.stamp(start) + " / dayName: \"${QuestRecord.DAY_NAME}\" / duration: 0s / exercises: {\n}"
    }

    /** The record already saved for this text's start second, if a send timed out after Liftosaur stored it. */
    private suspend fun findByStamp(text: String): Long? {
        val stamp = text.lineSequence().map(String::trim).firstOrNull { it.isNotEmpty() && !it.startsWith("//") }?.substringBefore(' ') ?: return null
        return api.history(limit = 20).records.firstOrNull { r ->
            r.text.lineSequence().map(String::trim).firstOrNull { it.isNotEmpty() && !it.startsWith("//") }?.startsWith(stamp) == true
        }?.id
    }

    private fun QuestSave.markDirty(at: Long): QuestSave = copy(dirty = dirty + QuestRecord.dayOf(at, zone()).toString())

    private fun uniqueAt(s: QuestSave, at: Long): Long {
        val taken = s.sets.map { it.at }.toHashSet()
        var t = at
        while (t in taken) t++
        return t
    }

    private suspend fun edit(block: (QuestSave) -> QuestSave): QuestSave = lock.withLock {
        val next = block(read())
        write(next)
        next
    }

    private suspend fun read(): QuestSave = decode(cache.get(KEY)?.json)
    private suspend fun write(s: QuestSave) = cache.put(CacheEntity(KEY, LiftoJson.encodeToString(QuestSave.serializer(), s), now()))
    private fun decode(json: String?): QuestSave =
        json?.takeIf { it.isNotEmpty() }?.let { runCatching { LiftoJson.decodeFromString(QuestSave.serializer(), it) }.getOrNull() } ?: QuestSave()

    companion object {
        const val IMPORT_VERSION = 2
        private const val KEY = "pushup_quest" // kept: it's where existing saves live
    }
}
