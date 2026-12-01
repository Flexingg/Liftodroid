package app.liftodroid.domain

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters
import java.time.temporal.WeekFields
import java.util.Locale

enum class RecordKind { E1RM, REPS }

/** A record beaten on [date]: a new best estimated 1RM, or the heaviest weight for a rep count done before. */
data class RecordEvent(
    val date: Instant,
    val exercise: String,
    val equipment: String?,
    val kind: RecordKind,
    val value: Weight,
    val reps: Int,
    val previous: Weight,
)

/** The best estimated 1RM ever for one exercise. */
data class ExerciseBest(val name: String, val equipment: String?, val bestE1rm: Weight, val at: Instant, val sessions: Int)

object Records {

    /**
     * Replays history oldest-first and reports every time a record was beaten, newest first. The first time an
     * exercise appears only sets the baseline; a "record" means beating something you'd already done.
     */
    fun timeline(
        records: List<HistoryRecord>,
        unit: WeightUnit,
        formula: Rm1Formula = Rm1Formula.EPLEY,
    ): List<RecordEvent> {
        val bestE1rm = HashMap<String, Double>()
        val repBests = HashMap<String, MutableMap<Int, Double>>()
        val events = mutableListOf<RecordEvent>()
        for (r in records.filter { it.date != null }.sortedBy { it.date }) {
            for (e in r.exercises) {
                if (e.sets.isEmpty()) continue
                val key = e.label
                val seenBefore = key in bestE1rm || key in repBests
                val sessionBest = e.sets.mapNotNull { s -> s.e1rm(formula)?.to(unit)?.let { it to s.reps } }.maxByOrNull { it.first.value }
                if (sessionBest != null) {
                    val prev = bestE1rm[key]
                    if (prev != null && sessionBest.first.value > prev + 1e-6) {
                        events += RecordEvent(r.date!!, e.name, e.equipment, RecordKind.E1RM, sessionBest.first, sessionBest.second, Weight(prev, unit))
                    }
                    if (prev == null || sessionBest.first.value > prev) bestE1rm[key] = sessionBest.first.value
                }
                val bests = repBests.getOrPut(key) { mutableMapOf() }
                e.sets.mapNotNull { s -> s.weight?.to(unit)?.takeIf { it.value > 0 && s.reps > 0 }?.let { s.reps to it.value } }
                    .groupBy({ it.first }, { it.second }).mapValues { (_, ws) -> ws.max() }
                    .forEach { (reps, w) ->
                        val prev = bests[reps]
                        if (seenBefore && prev != null && w > prev + 1e-6) {
                            events += RecordEvent(r.date!!, e.name, e.equipment, RecordKind.REPS, Weight(w, unit), reps, Weight(prev, unit))
                        }
                        if (prev == null || w > prev) bests[reps] = w
                    }
            }
        }
        return events.sortedByDescending { it.date }
    }

    /** Current best estimated 1RM per exercise, most-trained first. */
    fun currentBests(
        records: List<HistoryRecord>,
        unit: WeightUnit,
        formula: Rm1Formula = Rm1Formula.EPLEY,
    ): List<ExerciseBest> =
        records.filter { it.date != null }
            .flatMap { r -> r.exercises.filter { it.sets.isNotEmpty() }.map { r to it } }
            .groupBy { (_, e) -> e.label }
            .mapNotNull { (_, list) ->
                val best = list.flatMap { (r, e) -> e.sets.mapNotNull { s -> s.e1rm(formula)?.to(unit)?.let { it to r.date!! } } }.maxByOrNull { it.first.value }
                    ?: return@mapNotNull null
                val e = list.first().second
                ExerciseBest(e.name, e.equipment, best.first, best.second, list.map { it.first.id }.distinct().size)
            }
            .sortedByDescending { it.sessions }

    /** Workouts by local calendar day. */
    fun byDay(records: List<HistoryRecord>, zone: ZoneId = ZoneId.systemDefault()): Map<LocalDate, List<HistoryRecord>> =
        records.filter { it.date != null }.groupBy { it.date!!.atZone(zone).toLocalDate() }

    /**
     * Consecutive weeks (ending this week, or last week if this one has no workout yet) with at least one workout.
     */
    fun weekStreak(days: Set<LocalDate>, today: LocalDate, firstDay: DayOfWeek = WeekFields.of(Locale.getDefault()).firstDayOfWeek): Int {
        fun weekStart(d: LocalDate) = d.with(TemporalAdjusters.previousOrSame(firstDay))
        val weeks = days.map(::weekStart).toSet()
        var week = weekStart(today)
        if (week !in weeks) week = week.minusWeeks(1) // this week isn't over yet
        var streak = 0
        while (week in weeks) { streak++; week = week.minusWeeks(1) }
        return streak
    }
}
