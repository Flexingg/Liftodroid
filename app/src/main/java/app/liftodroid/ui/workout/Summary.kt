package app.liftodroid.ui.workout

import app.liftodroid.data.ExtraWarmup
import app.liftodroid.domain.HistoryRecord
import app.liftodroid.domain.LoggedExercise
import app.liftodroid.domain.LoggedSet
import app.liftodroid.domain.ProgressAnalytics
import app.liftodroid.domain.Weight
import app.liftodroid.domain.WeightUnit
import app.liftodroid.domain.historyFor

/** A record beaten in this workout, compared with everything in history before it. */
data class PrEvent(val exercise: String, val kind: Kind, val value: Weight, val reps: Int, val previous: Weight?) {
    enum class Kind { E1RM, REPS }
}

data class SummaryExercise(val name: String, val sets: List<LoggedSet>, val warmups: List<LoggedSet>)

/** What the summary screen shows. Built on the device at the moment Finish is tapped, so it works offline too. */
data class WorkoutSummary(
    val dayName: String?,
    val programName: String?,
    val startTime: Long,
    val endTime: Long,
    val unit: WeightUnit,
    val exercises: List<SummaryExercise>,
    val prs: List<PrEvent>,
    val notes: String?,
    /** A quick workout: saved as a one-off history record, so there's no "next day". */
    val oneOff: Boolean = false,
    /** A past workout that was edited: the record is replaced, nothing is "next". */
    val edited: Boolean = false,
) {
    val durationMin: Long get() = ((endTime - startTime) / 60_000).coerceAtLeast(0)
    val totalSets: Int get() = exercises.sumOf { it.sets.size }
    val totalReps: Int get() = exercises.sumOf { e -> e.sets.sumOf { it.totalReps } }
    val volume: Double get() = exercises.sumOf { e -> e.sets.sumOf { s -> (s.weight?.to(unit)?.value ?: 0.0) * s.totalReps } }
}

object Summaries {

    /**
     * [targets]: the workout as shown (completed values filled in). [records]: history *before* this workout, so a
     * PR means beating everything already saved. Only exercises with at least one logged set (or extra warm-up) appear.
     */
    fun build(
        targets: List<SetTarget>,
        extraWarmups: List<ExtraWarmup>,
        records: List<HistoryRecord>,
        unit: WeightUnit,
        dayName: String?,
        programName: String?,
        startTime: Long,
        endTime: Long,
        notes: String?,
    ): WorkoutSummary {
        val exercises = mutableListOf<SummaryExercise>()
        val prs = mutableListOf<PrEvent>()
        for (sets in targets.groupBy { it.entryIndex }.values) {
            val first = sets.first()
            val done = sets.filter { it.completed != null }
            val work = done.filterNot { it.isWarmup }.map { it.toLogged() }
            val warm = done.filter { it.isWarmup }.map { it.toLogged() } +
                extraWarmups.filter { it.entryIndex == first.entryIndex }.map { LoggedSet(reps = it.reps, weight = Weight.parse(it.weight)) }
            if (work.isEmpty() && warm.isEmpty()) continue
            exercises += SummaryExercise(first.exerciseName, work, warm)
            prs += prsFor(first.exerciseName, first.exerciseName, first.equipment, work, records, unit)
        }
        return WorkoutSummary(dayName, programName, startTime, endTime, unit, exercises, prs, notes)
    }

    /** For a quick workout: [exercises] are already in logged form (name may carry ", Equipment"). */
    fun fromLogged(
        exercises: List<LoggedExercise>,
        records: List<HistoryRecord>,
        unit: WeightUnit,
        dayName: String,
        startTime: Long,
        endTime: Long,
        notes: String?,
        edited: Boolean = false,
    ): WorkoutSummary {
        val shown = exercises.filter { it.sets.isNotEmpty() || it.warmups.isNotEmpty() }
        return WorkoutSummary(
            dayName, null, startTime, endTime, unit,
            shown.map { SummaryExercise(it.label, it.sets, it.warmups) },
            shown.flatMap { prsFor(it.label, it.name, it.equipment, it.sets, records, unit) },
            notes, oneOff = !edited, edited = edited,
        )
    }

    private fun prsFor(shownAs: String, name: String, equipment: String?, sets: List<LoggedSet>, records: List<HistoryRecord>, unit: WeightUnit): List<PrEvent> {
        if (sets.isEmpty()) return emptyList()
        val before = ProgressAnalytics.historyFor(records, name, equipment, unit).progress
        // No history for this lift: the first time isn't a "record", it's a baseline.
        if (before.e1rm.isEmpty() && before.repPrs.isEmpty()) return emptyList()
        val out = mutableListOf<PrEvent>()
        val best = sets.mapNotNull { s -> s.e1rm?.to(unit)?.let { it to s } }.maxByOrNull { it.first.value }
        val prevBest = before.bestE1rm?.value
        if (best != null && prevBest != null && best.first.value > prevBest + 1e-6) {
            out += PrEvent(shownAs, PrEvent.Kind.E1RM, best.first, best.second.reps, Weight(prevBest, unit))
        }
        // Heaviest weight for a rep count you've done before.
        sets.mapNotNull { s -> s.weight?.to(unit)?.takeIf { it.value > 0 }?.let { s.reps to it } }
            .groupBy({ it.first }, { it.second }).mapValues { (_, ws) -> ws.maxBy { it.value } }
            .forEach { (reps, w) ->
                val prev = before.repPrs[reps] ?: return@forEach
                if (w.value > prev.value + 1e-6) out += PrEvent(shownAs, PrEvent.Kind.REPS, w, reps, prev)
            }
        return out
    }

    private fun SetTarget.toLogged() = LoggedSet(
        reps = completed?.reps ?: reps ?: 0,
        repsLeft = completed?.repsLeft,
        weight = Weight.parse(completed?.weight) ?: weight,
        rpe = completed?.rpe,
        isAmrap = isAmrap,
        holdSec = completed?.setTimer,
    )
}
