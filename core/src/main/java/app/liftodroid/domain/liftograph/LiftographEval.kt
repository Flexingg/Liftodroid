package app.liftodroid.domain.liftograph

import app.liftodroid.domain.HistoryRecord
import app.liftodroid.domain.LoggedExercise
import app.liftodroid.domain.LoggedSet
import app.liftodroid.domain.Rm1Formula
import app.liftodroid.domain.Weight
import app.liftodroid.domain.WeightUnit
import app.liftodroid.domain.matches
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters

data class LgPoint(val t: Instant, val y: Double)

/** What a value widget shows: today's number, the change over `compare:`, and the `trend:` sparkline. */
data class LgValueResult(val value: Double?, val delta: Double?, val trend: List<LgPoint>)

/**
 * Everything the evaluator reads. [stats] are measurement series by Liftograph key (`weight`, `sleep`, …), already
 * in display units: sleep in hours, weights in [unit].
 */
class LgData(
    val history: List<HistoryRecord>,
    val stats: Map<String, List<LgPoint>>,
    val unit: WeightUnit,
    val formula: Rm1Formula,
    val zone: ZoneId = ZoneId.systemDefault(),
    val firstDayOfWeek: DayOfWeek = DayOfWeek.MONDAY,
    val now: Instant = Instant.now(),
)

/**
 * Evaluates Liftograph series on the device, the way the Liftosaur app does (in the phone's time zone), from the
 * history LiftoDroid already parses and the measurement series. Order per the reference: the value per row (a `y:`
 * preset or a script's `point()`s), then `group:`, then `smooth:`.
 */
object LiftographEval {

    private class Row(val t: Instant, val env: Map<String, Any?>, val preset: (String) -> Double?)

    /** The series over all history (grouped and smoothed). */
    fun series(s: LgSeries, d: LgData): List<LgPoint> = smooth(grouped(s, d), s.smooth, d)

    /** A value widget: the series evaluated now, the change since `compare:` ago, and the trend line. */
    fun value(w: LgWidget.Value, d: LgData): LgValueResult {
        val g = grouped(w.series, d)
        val now = d.now
        val v = valueAt(g, w.series.smooth, now, d)
        val before = w.compare?.takeIf { !it.all }?.let { valueAt(g, w.series.smooth, minus(now, it, d), d) }
        val delta = if (v != null && before != null) v - before else null
        val trend = w.trend?.takeIf { !it.all }?.let { tr ->
            val from = minus(now, tr, d)
            smooth(g, w.series.smooth, d).filter { it.t.isAfter(from) && !it.t.isAfter(now) }
        }.orEmpty()
        return LgValueResult(v, delta, trend)
    }

    /** "Evaluated at [at]": a duration smoothing window ending then, else the last (smoothed) point up to then. */
    private fun valueAt(grouped: List<LgPoint>, smooth: LgAgg?, at: Instant, d: LgData): Double? {
        val upTo = grouped.filter { !it.t.isAfter(at) }
        if (smooth?.window != null && !smooth.window.all) {
            val from = minus(at, smooth.window, d)
            return agg(smooth.fn, upTo.filter { it.t.isAfter(from) }.map { it.y })
        }
        return smooth(upTo, smooth, d).lastOrNull()?.y
    }

    // ---------------------------------------------------------------- rows

    private fun grouped(s: LgSeries, d: LgData): List<LgPoint> {
        val src = s.source ?: LgSource("exercise")
        val rows = rows(src, d)
        val raw = ArrayList<LgPoint>()
        if (s.script != null) {
            val script = MiniScript(s.script)
            val state = HashMap<String, Any?>()
            val c1 = calc1rm(d)
            rows.forEach { r -> script.run(r.env, state, c1).forEach { raw += LgPoint(r.t, it) } }
        } else {
            val y = s.y ?: when (src.kind) { "workout" -> "volume"; "stats" -> "value"; else -> "maxWeight" }
            rows.forEach { r -> r.preset(y)?.let { raw += LgPoint(r.t, it) } }
        }
        raw.sortBy { it.t }
        return group(raw, s.group, d)
    }

    private fun calc1rm(d: LgData): (Double, Double) -> Double? = { w, r -> Rm1Formula.estimate1Rm(w, r.toInt(), 10.0, d.formula) }

    private fun rows(src: LgSource, d: LgData): List<Row> = when (src.kind) {
        "stats" -> {
            val key = src.args.firstOrNull() ?: throw LgUnsupported("stats()")
            val series = d.stats[key] ?: emptyList()
            series.map { p -> Row(p.t, mapOf("value" to p.y, "bodyweight" to bodyweightAt(p.t, d))) { y -> if (y == "value") p.y else throw LgUnsupported("y: $y on stats") } }
        }
        "workout" -> {
            if (src.named.containsKey("day")) throw LgUnsupported("workout day filter")
            val program = src.named["program"]
            d.history.filter { it.date != null && (program == null || it.program.equals(program, ignoreCase = true)) }.map { r ->
                val sets = r.exercises.flatMap { it.sets }
                val env = setEnv(sets, r.exercises.flatMap { it.warmups }, r.date!!, d) + mapOf(
                    "duration" to r.durationSec?.let { it / 60.0 },
                    "exercises" to r.exercises.size.toDouble(),
                )
                Row(r.date, env) { y ->
                    when (y) {
                        "volume" -> volume(sets, d)
                        "duration" -> r.durationSec?.let { it / 60.0 }
                        else -> throw LgUnsupported("y: $y on workout")
                    }
                }
            }
        }
        else -> {
            if (src.named.containsKey("label") || src.named.containsKey("day")) throw LgUnsupported("exercise label/day filter")
            val name = src.args.firstOrNull()
            val equipment = src.args.getOrNull(1)
            val program = src.named["program"]
            d.history.filter { it.date != null && (program == null || it.program.equals(program, ignoreCase = true)) }.flatMap { r ->
                r.exercises.filter { e -> name == null || e.matches(name, equipment) }.map { e -> exerciseRow(r, e, d) }
            }
        }
    }

    private fun exerciseRow(r: HistoryRecord, e: LoggedExercise, d: LgData): Row {
        val env = setEnv(e.sets, e.warmups, r.date!!, d) + mapOf("exercise" to e.name)
        return Row(r.date, env) { y ->
            when (y) {
                "maxWeight" -> e.sets.mapNotNull { w(it, d) }.maxOrNull()
                "e1rm" -> e.sets.mapNotNull { it.e1rm(d.formula)?.to(d.unit)?.value }.maxOrNull()
                "volume" -> volume(e.sets, d)
                "maxReps" -> e.sets.maxOfOrNull { it.totalReps }?.toDouble()
                else -> throw LgUnsupported("y: $y")
            }
        }
    }

    private fun setEnv(sets: List<LoggedSet>, warmups: List<LoggedSet>, at: Instant, d: LgData): Map<String, Any?> {
        val weights = sets.map { w(it, d) }
        val reps = sets.map { it.totalReps.toDouble() }
        return mapOf(
            "completedWeights" to weights, "weights" to weights,
            "completedReps" to reps, "reps" to reps, "minReps" to reps,
            "completedRPE" to sets.map { it.rpe }, "RPE" to sets.map { it.rpe },
            "e1rm" to sets.map { it.e1rm(d.formula)?.to(d.unit)?.value },
            "numberOfSets" to sets.size.toDouble(), "completedNumberOfSets" to sets.size.toDouble(),
            "volume" to volume(sets, d),
            "bodyweight" to bodyweightAt(at, d),
            "completedWarmupWeights" to warmups.map { w(it, d) }, "warmupWeights" to warmups.map { w(it, d) },
            "completedWarmupReps" to warmups.map { it.totalReps.toDouble() }, "warmupReps" to warmups.map { it.totalReps.toDouble() },
            "completedNumberOfWarmupSets" to warmups.size.toDouble(),
        )
    }

    private fun w(s: LoggedSet, d: LgData): Double? = s.weight?.to(d.unit)?.value
    private fun volume(sets: List<LoggedSet>, d: LgData): Double = sets.sumOf { (w(it, d) ?: 0.0) * it.totalReps }

    /** The latest weigh-in at or before [t]; a gap before the first one. */
    private fun bodyweightAt(t: Instant, d: LgData): Double? = d.stats["weight"]?.lastOrNull { !it.t.isAfter(t) }?.y

    // ---------------------------------------------------------------- shaping

    private fun group(points: List<LgPoint>, g: LgAgg?, d: LgData): List<LgPoint> {
        if (g == null) return points
        val win = g.window ?: throw LgUnsupported("group without a duration")
        if (win.all) return points
        return points.groupBy { bucket(it.t, win, d) }.mapNotNull { (start, ps) -> agg(g.fn, ps.map { it.y })?.let { LgPoint(start, it) } }.sortedBy { it.t }
    }

    private fun bucket(t: Instant, win: LgDur, d: LgData): Instant {
        val z = t.atZone(d.zone).truncatedTo(ChronoUnit.DAYS)
        val start: ZonedDateTime = when (win.unit) {
            'd' -> z
            'w' -> z.with(TemporalAdjusters.previousOrSame(d.firstDayOfWeek))
            'm' -> z.withDayOfMonth(1)
            else -> z.withDayOfYear(1)
        }
        if (win.n <= 1) return start.toInstant()
        // Multi-unit buckets: count units from a fixed origin and round down to a multiple of n.
        val origin = ZonedDateTime.of(1970, 1, 5, 0, 0, 0, 0, d.zone)
        val unit = when (win.unit) { 'd' -> ChronoUnit.DAYS; 'w' -> ChronoUnit.WEEKS; 'm' -> ChronoUnit.MONTHS; else -> ChronoUnit.YEARS }
        val k = unit.between(origin, start)
        return start.minus(Math.floorMod(k, win.n.toLong()), unit).toInstant()
    }

    private fun smooth(points: List<LgPoint>, s: LgAgg?, d: LgData): List<LgPoint> {
        if (s == null) return points
        return points.mapIndexedNotNull { i, p ->
            val window = when {
                s.points != null -> points.subList(maxOf(0, i - s.points + 1), i + 1)
                s.window != null && !s.window.all -> { val from = minus(p.t, s.window, d); points.subList(0, i + 1).filter { it.t.isAfter(from) } }
                else -> points.subList(0, i + 1)
            }
            agg(s.fn, window.map { it.y })?.let { LgPoint(p.t, it) }
        }
    }

    private fun agg(fn: String, ys: List<Double>): Double? = when (fn) {
        "count" -> ys.size.toDouble()
        "sum" -> ys.sum()
        "avg" -> ys.takeIf { it.isNotEmpty() }?.average()
        "max" -> ys.maxOrNull()
        "min" -> ys.minOrNull()
        "last" -> ys.lastOrNull()
        else -> throw LgUnsupported("aggregate $fn")
    }

    fun minus(t: Instant, dur: LgDur, d: LgData): Instant {
        val z = t.atZone(d.zone)
        return when (dur.unit) {
            'd' -> z.minusDays(dur.n.toLong())
            'w' -> z.minusWeeks(dur.n.toLong())
            'm' -> z.minusMonths(dur.n.toLong())
            else -> z.minusYears(dur.n.toLong())
        }.toInstant()
    }

    /** Parses a measurement value like "372min", "180lb", "21.5%", "88kcal" into the Liftograph unit for [key]. */
    fun measurementValue(key: String, raw: String, unit: WeightUnit): Double? {
        val m = Regex("""^\s*(-?\d+(?:\.\d+)?)\s*([a-zA-Z%]*)\s*$""").matchEntire(raw) ?: return null
        val v = m.groupValues[1].toDouble()
        val u = m.groupValues[2].lowercase()
        return when {
            key == "sleep" -> if (u == "h" || u == "hr" || u == "hrs") v else v / 60.0
            u == "kg" || u == "lb" -> Weight(v, if (u == "kg") WeightUnit.KG else WeightUnit.LB).to(unit).value
            else -> v
        }
    }
}
