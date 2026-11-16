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
 * One Liftosaur history record per quest day. Sets done all through the day land in a single "Pushup Quest" workout
 * (rewritten in place as the day goes on), so Liftosaur's history, charts and records see every rep without a
 * dozen tiny workouts. No `program:` section, so your program never moves.
 */
object QuestRecord {
    const val DAY_NAME = "Pushup Quest"

    fun dayOf(at: Long, zone: ZoneId): LocalDate = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()

    /** The record's text for [day], or null if nothing was done that day. [state] adds the level line to the notes. */
    fun build(log: List<QuestSet>, day: LocalDate, zone: ZoneId, unit: WeightUnit, state: QuestState? = null): String? {
        val sets = log.filter { !it.imported && dayOf(it.at, zone) == day }.sortedBy { it.at }
        if (sets.isEmpty()) return null
        val exercises = LinkedHashMap<String, MutableList<AdhocSet>>()
        for (s in sets) {
            val node = PushupTree[s.node] ?: continue
            exercises.getOrPut(node.liftosaur) { mutableListOf() } += AdhocSet(s.reps)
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
        state?.let { add("Pushup Quest · Level ${it.level} ${it.title} · ${sets.sumOf { s -> s.reps }} reps today") }
        // Variations saved under another exercise's name, so the record still says what you really did.
        val renamed = sets.filter { s -> s.gauntlet == null && PushupTree[s.node]?.savedAsParent == true }.groupBy { it.node }
        for ((id, list) in renamed) {
            val n = PushupTree.node(id)
            add("${n.name} (as ${n.liftosaur}): ${list.joinToString(", ") { it.reps.toString() }}")
        }
        sets.filter { it.gauntlet != null }.groupBy { it.gauntlet }.values.forEach { links ->
            add("Gauntlet ${QuestEngine.gauntletScore(links)}: " + links.joinToString(" → ") { "${PushupTree.node(it.node).name} ${it.reps}" })
        }
        sets.filter { it.trial }.forEach { add("Trial: ${PushupTree.node(it.node).name} ${it.reps}") }
    }

    /**
     * Your best set of each skill with a Liftosaur exercise of its own, from Liftosaur history, so the tree opens
     * where you really are. Quest records themselves are skipped (they're already in the log).
     */
    fun importBests(records: List<app.liftodroid.domain.HistoryRecord>): List<QuestSet> {
        val byName = PushupTree.nodes.filter { !it.savedAsParent }.associateBy { it.liftosaur.lowercase() }
        val best = mutableMapOf<String, QuestSet>()
        for (r in records) {
            if (r.dayName == DAY_NAME) continue
            val at = r.date?.toEpochMilli() ?: continue
            for (e in r.exercises) {
                val node = byName[e.label.lowercase()] ?: byName[e.name.lowercase()] ?: continue
                val top = e.sets.maxOfOrNull { it.reps } ?: continue
                if (top > (best[node.id]?.reps ?: 0)) best[node.id] = QuestSet(at, node.id, top, imported = true)
            }
        }
        // Distinct timestamps keep the log's ordering stable.
        return best.values.sortedBy { it.at }.mapIndexed { i, s -> s.copy(at = s.at + i) }
    }
}
