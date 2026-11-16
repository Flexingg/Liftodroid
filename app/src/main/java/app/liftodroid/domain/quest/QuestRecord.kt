package app.liftodroid.domain.quest

import app.liftodroid.domain.AdhocExercise
import app.liftodroid.domain.AdhocSet
import app.liftodroid.domain.AdhocText
import app.liftodroid.domain.AdhocWorkout
import app.liftodroid.domain.WeightUnit
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * One Liftosaur history record per quest day. Sets done all through the day land in a single "Calisthenics Quest"
 * workout (rewritten in place as the day goes on), so Liftosaur's history, charts and records see every rep without a
 * dozen tiny workouts. No `program:` section, so your program never moves. Holds are saved as timed sets.
 */
object QuestRecord {
    const val DAY_NAME = "Calisthenics Quest"

    /** Earlier versions' name for the same record, so imports still skip those days. */
    private val OLD_NAMES = setOf("Pushup Quest")

    fun dayOf(at: Long, zone: ZoneId): LocalDate = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()

    /** The record's text for [day], or null if nothing was done that day. [state] adds the level line to the notes. */
    fun build(log: List<QuestSet>, day: LocalDate, zone: ZoneId, unit: WeightUnit, state: QuestState? = null): String? {
        val sets = log.filter { !it.imported && dayOf(it.at, zone) == day }.sortedBy { it.at }
        if (sets.isEmpty()) return null
        val exercises = LinkedHashMap<String, MutableList<AdhocSet>>()
        for (s in sets) {
            val node = Skills[s.node] ?: continue
            exercises.getOrPut(node.liftosaur) { mutableListOf() } += if (node.hold) AdhocSet(1, holdSec = s.reps) else AdhocSet(s.reps)
        }
        val workout = AdhocWorkout(
            startTime = sets.first().at,
            name = DAY_NAME,
            exercises = exercises.map { (name, s) -> AdhocExercise(name, s) },
        )
        val end = maxOf(sets.last().at + 60_000, sets.first().at)
        return AdhocText.build(workout, end, notes(sets, state).joinToString("\n"), unit)
    }

    private fun notes(sets: List<QuestSet>, state: QuestState?): List<String> = buildList {
        state?.let { add("Calisthenics Quest · Level ${it.level} ${it.title} · +${it.today.xp} XP today") }
        // Variations saved under another exercise's name, so the record still says what you really did.
        val renamed = sets.filter { s -> s.gauntlet == null && Skills[s.node]?.savedAsParent == true }.groupBy { it.node }
        for ((id, list) in renamed) {
            val n = Skills.node(id)
            add("${n.name} (as ${n.liftosaur}): ${list.joinToString(", ") { n.amount(it.reps) }}")
        }
        sets.filter { it.gauntlet != null }.groupBy { it.gauntlet }.values.forEach { links ->
            add("Gauntlet ${QuestEngine.gauntletScore(links)}: " + links.joinToString(" → ") { "${Skills.node(it.node).name} ${Skills.node(it.node).amount(it.reps)}" })
        }
        sets.filter { it.trial }.forEach { add("Trial: ${Skills.node(it.node).name} ${Skills.node(it.node).amount(it.reps)}") }
    }

    /**
     * Your best set of each skill from Liftosaur history, so the trees open where you really are. A Liftosaur exercise
     * used by one skill maps to it; one shared by several (Push Up) maps to the skill named the same. Quest records
     * themselves are skipped (they're already in the log). [skip] lists skills already imported.
     */
    fun importBests(records: List<app.liftodroid.domain.HistoryRecord>, skip: Set<String> = emptySet()): List<QuestSet> {
        val byName = Skills.nodes.groupBy { it.liftosaur.lowercase() }
            .mapValues { (_, ns) -> ns.singleOrNull() ?: ns.firstOrNull { !it.savedAsParent } }
            .filterValues { it != null && it.id !in skip }
        val best = mutableMapOf<String, QuestSet>()
        for (r in records) {
            if (r.dayName == DAY_NAME || r.dayName in OLD_NAMES) continue
            val at = r.date?.toEpochMilli() ?: continue
            for (e in r.exercises) {
                val node = byName[e.label.lowercase()] ?: continue
                val top = e.sets.maxOfOrNull { if (node.hold) it.holdSec ?: 0 else it.reps } ?: continue
                if (top > (best[node.id]?.reps ?: 0)) best[node.id] = QuestSet(at, node.id, top, imported = true)
            }
        }
        // Distinct timestamps keep the log's ordering stable.
        return best.values.sortedBy { it.at }.mapIndexed { i, s -> s.copy(at = s.at + i) }
    }
}
