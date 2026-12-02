package app.liftodroid.report

import app.liftodroid.domain.Weight
import app.liftodroid.domain.WeightUnit
import app.liftodroid.health.HrSample
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.math.abs
import kotlin.math.roundToInt

/** One logged set as the device that logged it saw it: when it happened and how fast each rep moved (m/s). */
@Serializable
data class SetTrace(
    val setId: String,
    val exercise: String,
    val weight: String? = null,
    val reps: Int? = null,
    val isWarmup: Boolean = false,
    val start: Long,
    val end: Long,
    val speeds: List<Float> = emptyList(),
    /** "phone" or "watch". */
    val source: String,
    val exerciseId: String? = null,
    val equipment: String? = null,
    val rpe: Double? = null,
    val isAmrap: Boolean = false,
    val holdSec: Int? = null,
    /** When each rep ended (unix ms), matching [speeds] when known. */
    val repEnds: List<Long> = emptyList(),
)

/** What the watch sends the phone when a workout ends: its heart rate, and the sets logged on it. */
@Serializable
data class SessionDigest(val workoutStart: Long, val hr: List<HrSample> = emptyList(), val sets: List<SetTrace> = emptyList()) {
    fun encode(): ByteArray = json.encodeToString(serializer(), this).toByteArray()

    companion object {
        const val PATH_PREFIX = "/liftodroid/digest/"
        private val json = Json { ignoreUnknownKeys = true }
        fun decode(b: ByteArray): SessionDigest? = runCatching { json.decodeFromString(serializer(), b.decodeToString()) }.getOrNull()

        /** Heart rate every [stepMs] at most: plenty for a report, and small enough for the Data Layer. */
        fun thin(hr: List<HrSample>, stepMs: Long = 5_000): List<HrSample> {
            val out = ArrayList<HrSample>()
            for (s in hr.sortedBy { it.t }) if (out.isEmpty() || s.t - out.last().t >= stepMs) out += s
            return out
        }
    }
}

data class SetRow(
    val setId: String,
    val weight: Weight?,
    val reps: Int?,
    val isWarmup: Boolean,
    val start: Long,
    val end: Long,
    /** The fastest rep (m/s). */
    val best: Float?,
    /** The first rep: the cleanest read of how heavy the load felt today. */
    val first: Float?,
    val mean: Float?,
    /** How much the last rep slowed against the fastest, %. */
    val lossPct: Int?,
    val speeds: List<Float>,
    val avgHr: Int?,
    val peakHr: Int?,
    /** Heart rate drop over the first minute of the rest that followed (bpm). */
    val recovery: Int?,
)

/** Load against bar speed for one lift: a line through the work sets, and where it meets the lift's minimum speed. */
data class LoadVelocity(val slope: Double, val intercept: Double, val mvt: Double, val e1rm: Weight?, val points: List<Pair<Double, Double>>)

data class ExerciseReport(val name: String, val sets: List<SetRow>, val profile: LoadVelocity?, val fatiguePct: Int?)

data class SessionReport(
    val start: Long,
    val end: Long,
    val hr: List<HrSample>,
    val avgHr: Int?,
    val maxHr: Int?,
    /** Minutes in each heart-rate zone 1..5 (index 0..4). */
    val zoneMinutes: List<Double>,
    val exercises: List<ExerciseReport>,
    val highlights: List<String>,
) {
    val hasVelocity: Boolean get() = exercises.any { e -> e.sets.any { it.best != null } }
    val hasHeartRate: Boolean get() = hr.size >= 2
    val isEmpty: Boolean get() = !hasVelocity && !hasHeartRate
}

object SessionReports {
    /** Minimum velocity threshold (m/s): roughly the speed of a true one-rep max, by lift. */
    fun mvtFor(exercise: String): Double {
        val n = exercise.lowercase()
        return when {
            "deadlift" in n -> 0.15
            "bench" in n -> 0.17
            "squat" in n -> 0.30
            "press" in n -> 0.19
            "row" in n -> 0.40
            "pull" in n || "chin" in n -> 0.25
            else -> 0.25
        }
    }

    fun zoneOf(bpm: Int, maxHr: Int): Int {
        val f = bpm.toDouble() / maxHr
        return when { f < 0.6 -> 1; f < 0.7 -> 2; f < 0.8 -> 3; f < 0.9 -> 4; else -> 5 }
    }

    /** Least-squares line through (load, speed); null without two distinct loads or when speed doesn't fall with load. */
    fun loadVelocity(points: List<Pair<Double, Double>>, mvt: Double, unit: WeightUnit): LoadVelocity? {
        if (points.map { it.first }.distinct().size < 2) return null
        val n = points.size
        val mx = points.sumOf { it.first } / n
        val my = points.sumOf { it.second } / n
        val sxx = points.sumOf { (it.first - mx) * (it.first - mx) }
        if (sxx <= 0) return null
        val slope = points.sumOf { (it.first - mx) * (it.second - my) } / sxx
        val intercept = my - slope * mx
        val e1rm = if (slope < 0) ((mvt - intercept) / slope).takeIf { it > points.maxOf { p -> p.first } && it < points.maxOf { p -> p.first } * 2.5 } else null
        // An estimate: round it to what you could load (2.5 kg, 5 lb) rather than pretend to a tenth.
        val step = if (unit == WeightUnit.KG) 2.5 else 5.0
        return LoadVelocity(slope, intercept, mvt, e1rm?.let { Weight((it / step).roundToInt() * step, unit) }, points)
    }

    fun build(
        start: Long,
        end: Long,
        sets: List<SetTrace>,
        hr: List<HrSample>,
        maxHr: Int,
        unit: WeightUnit,
    ): SessionReport {
        val hrs = hr.filter { it.t in (start - 60_000)..(end + 300_000) }.sortedBy { it.t }
        val ordered = sets.sortedBy { it.end }
        fun hrIn(a: Long, b: Long) = hrs.filter { it.t in a..b }
        fun hrNear(t: Long) = hrs.minByOrNull { abs(it.t - t) }?.takeIf { abs(it.t - t) <= 15_000 }

        val rows = ordered.mapIndexed { i, s ->
            val during = hrIn(s.start, s.end + 10_000) // heart rate peaks just after the set
            val nextStart = ordered.getOrNull(i + 1)?.start ?: end
            val recovery = if (nextStart - s.end >= 60_000) {
                val peak = (hrIn(s.end - 5_000, s.end + 15_000).maxByOrNull { it.bpm })
                val later = hrNear((peak?.t ?: s.end) + 60_000)
                if (peak != null && later != null) peak.bpm - later.bpm else null
            } else null
            val sp = s.speeds.filter { it > 0f }
            val best = sp.maxOrNull()
            s to SetRow(
                setId = s.setId, weight = Weight.parse(s.weight)?.to(unit), reps = s.reps, isWarmup = s.isWarmup,
                start = s.start, end = s.end,
                best = best, first = sp.firstOrNull(), mean = sp.takeIf { it.isNotEmpty() }?.average()?.toFloat(),
                lossPct = if (best != null && sp.size >= 2) ((best - sp.last()) / best * 100).roundToInt().coerceAtLeast(0) else null,
                speeds = sp,
                avgHr = during.takeIf { it.isNotEmpty() }?.let { d -> d.sumOf { it.bpm } / d.size },
                peakHr = during.maxOfOrNull { it.bpm },
                recovery = recovery,
            )
        }

        val exercises = rows.groupBy { it.first.exercise }.map { (name, list) ->
            val sr = list.map { it.second }
            val work = sr.filterNot { it.isWarmup }
            val points = sr.mapNotNull { r -> val w = r.weight?.value ?: return@mapNotNull null; val v = r.first ?: r.best ?: return@mapNotNull null; w to v.toDouble() }
            val firstWork = work.firstOrNull { it.first != null }
            val sameLoadLast = firstWork?.let { f -> work.lastOrNull { it.first != null && it.weight == f.weight && it.setId != f.setId } }
            val fatigue = if (firstWork?.first != null && sameLoadLast?.first != null) ((firstWork.first - sameLoadLast.first) / firstWork.first * 100).roundToInt() else null
            ExerciseReport(name, sr, loadVelocity(points, mvtFor(name), unit), fatigue)
        }

        // Time in zones: each sample stands for the time until the next (capped at 30 s across gaps).
        val zones = MutableList(5) { 0.0 }
        hrs.zipWithNext().forEach { (a, b) -> zones[zoneOf(a.bpm, maxHr) - 1] += minOf(b.t - a.t, 30_000L) / 60_000.0 }

        val highlights = buildList {
            exercises.forEach { e ->
                val best = e.sets.filter { it.best != null && !it.isWarmup }.maxByOrNull { it.best!! }
                if (best != null) add("${e.name}: fastest rep ${"%.2f".format(best.best)} m/s" + (best.weight?.let { " at ${it.display()}" } ?: ""))
                e.profile?.e1rm?.let { add("${e.name}: about ${it.display()} max from bar speed") }
                e.fatiguePct?.let { if (it >= 10) add("${e.name}: first rep ${it}% slower by the last set at the same weight") }
            }
            if (hrs.size >= 2) add("Heart rate avg ${hrs.sumOf { it.bpm } / hrs.size}, max ${hrs.maxOf { it.bpm }}")
            rows.mapNotNull { it.second.recovery }.takeIf { it.isNotEmpty() }?.let { add("Recovered ${it.average().roundToInt()} bpm in the first minute of rest, on average") }
        }

        return SessionReport(
            start = start, end = end, hr = hrs,
            avgHr = hrs.takeIf { it.isNotEmpty() }?.let { h -> h.sumOf { it.bpm } / h.size }, maxHr = hrs.maxOfOrNull { it.bpm },
            zoneMinutes = zones, exercises = exercises, highlights = highlights,
        )
    }

    /** Phone and watch sets together: the same set logged on both (it can't be, but just in case) counts once. */
    fun mergeSets(phone: List<SetTrace>, watch: List<SetTrace>): List<SetTrace> {
        val byId = LinkedHashMap<String, SetTrace>()
        (watch + phone).forEach { s -> val have = byId[s.setId]; if (have == null || (have.speeds.isEmpty() && s.speeds.isNotEmpty())) byId[s.setId] = s }
        return byId.values.toList()
    }
}
