package app.liftodroid.domain

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters
import java.time.temporal.WeekFields
import java.util.Locale

/** One calendar week of training. [tonnage] is weight × reps over work sets (warm-ups excluded), in the shown unit. */
data class WeekStat(val weekStart: LocalDate, val workouts: Int, val sets: Int, val tonnage: Double)

/** Tonnage on one lift over the last [Trends.SHARE_DAYS] days, and the same span before that. */
data class LiftTonnage(val label: String, val recent: Double, val previous: Double) {
    /** Change versus the previous span, as a fraction; null when there was nothing before. */
    val change: Double? get() = if (previous > 0) (recent - previous) / previous else null
}

/** One row of the rep-record table. */
data class RepRow(
    val reps: Int,
    /** Heaviest weight ever done for exactly [reps], and when; null if never done. */
    val best: Weight?,
    val at: Instant?,
    /** What your best estimated 1RM says you should manage for [reps]. Null without an e1RM. */
    val predicted: Weight?,
) {
    /**
     * A rep count where your record lags your strength by more than 5 %: the easiest record to take.
     * Counts never done aren't records yet, so they aren't flagged.
     */
    val isSoftSpot: Boolean get() = best != null && predicted != null && best.value < predicted.value * 0.95
}

object Trends {
    const val SHARE_DAYS = 28L

    fun weekStart(d: LocalDate, firstDay: DayOfWeek): LocalDate = d.with(TemporalAdjusters.previousOrSame(firstDay))

    /** The last [weeks] weeks up to and including this one, oldest first; weeks with no training are zeros. */
    fun weekly(
        records: List<HistoryRecord>,
        unit: WeightUnit,
        today: LocalDate,
        weeks: Int = 12,
        zone: ZoneId = ZoneId.systemDefault(),
        firstDay: DayOfWeek = WeekFields.of(Locale.getDefault()).firstDayOfWeek,
    ): List<WeekStat> {
        val thisWeek = weekStart(today, firstDay)
        val byWeek = records.filter { it.date != null }.groupBy { weekStart(it.date!!.atZone(zone).toLocalDate(), firstDay) }
        return (weeks - 1 downTo 0).map { back ->
            val start = thisWeek.minusWeeks(back.toLong())
            val recs = byWeek[start].orEmpty()
            val sets = recs.flatMap { r -> r.exercises.flatMap { it.sets } }
            WeekStat(start, recs.size, sets.size, sets.sumOf { tonnage(it, unit) })
        }
    }

    /** Lifts by tonnage over the last [SHARE_DAYS] days, biggest first, with the span before for comparison. */
    fun liftShare(records: List<HistoryRecord>, unit: WeightUnit, now: Instant, limit: Int = 6): List<LiftTonnage> {
        val span = java.time.Duration.ofDays(SHARE_DAYS)
        val recentFrom = now.minus(span)
        val previousFrom = recentFrom.minus(span)
        val totals = HashMap<String, DoubleArray>()
        for (r in records) {
            val d = r.date ?: continue
            val slot = when {
                d.isAfter(recentFrom) && !d.isAfter(now) -> 0
                d.isAfter(previousFrom) && !d.isAfter(recentFrom) -> 1
                else -> continue
            }
            for (e in r.exercises) totals.getOrPut(e.label) { DoubleArray(2) }[slot] += e.sets.sumOf { tonnage(it, unit) }
        }
        return totals.filterValues { it[0] > 0 }.map { (k, v) -> LiftTonnage(k, v[0], v[1]) }
            .sortedByDescending { it.recent }.take(limit)
    }

    /** Best weight for every rep count from 1 to [maxReps] on one lift (matched by history label). */
    fun repTable(
        records: List<HistoryRecord>,
        label: String,
        unit: WeightUnit,
        maxReps: Int = 12,
        formula: Rm1Formula = Rm1Formula.EPLEY,
    ): List<RepRow> {
        val best = HashMap<Int, Pair<Double, Instant>>()
        var bestE1rm = 0.0
        for (r in records.filter { it.date != null }.sortedBy { it.date }) {
            for (s in r.exercises.filter { it.label == label }.flatMap { it.sets }) {
                val w = s.weight?.to(unit)?.value ?: continue
                if (w <= 0 || s.reps <= 0) continue
                if (w > (best[s.reps]?.first ?: -1.0)) best[s.reps] = w to r.date!!
                s.e1rm(formula)?.to(unit)?.value?.let { if (it > bestE1rm) bestE1rm = it }
            }
        }
        return (1..maxReps).map { reps ->
            val b = best[reps]
            RepRow(
                reps, b?.let { Weight(it.first, unit) }, b?.second,
                bestE1rm.takeIf { it > 0 }?.let { Weight(Rm1Formula.estimateWeightFor(it, reps, 10.0, formula), unit) },
            )
        }
    }

    private fun tonnage(s: LoggedSet, unit: WeightUnit): Double = (s.weight?.to(unit)?.value ?: 0.0) * s.totalReps
}
