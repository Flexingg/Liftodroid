package app.liftodroid.domain

import java.time.Instant

data class ProgressPoint(val at: Instant, val value: Double)

data class ExerciseProgress(
    val label: String,
    val unit: WeightUnit,
    val e1rm: List<ProgressPoint>,
    val volume: List<ProgressPoint>,
    /** Heaviest weight ever completed for each rep count: the classic rep-PR table. */
    val repPrs: Map<Int, Weight>,
) {
    val bestE1rm: ProgressPoint? get() = e1rm.maxByOrNull { it.value }
}

object ProgressAnalytics {

    /** The unit most of the logged weights are in; what "Auto" should display history and charts in. */
    fun dominantUnit(records: List<HistoryRecord>): WeightUnit? =
        records.asSequence().flatMap { r -> r.exercises.asSequence().flatMap { it.sets.asSequence() + it.warmups.asSequence() } }
            .mapNotNull { it.weight?.takeIf { w -> w.value > 0 }?.unit }
            .groupingBy { it }.eachCount().maxByOrNull { it.value }?.key

    /** All exercises seen in [records], most-trained first. */
    fun exerciseLabels(records: List<HistoryRecord>): List<String> =
        records.flatMap { r -> r.exercises.filter { it.sets.isNotEmpty() }.map { it.label } }
            .groupingBy { it }.eachCount()
            .entries.sortedByDescending { it.value }.map { it.key }

    fun forExercise(records: List<HistoryRecord>, label: String, unit: WeightUnit): ExerciseProgress {
        val e1rm = mutableListOf<ProgressPoint>()
        val volume = mutableListOf<ProgressPoint>()
        val prs = sortedMapOf<Int, Weight>()

        records.filter { it.date != null }.sortedBy { it.date }.forEach { record ->
            val sets = record.exercises.filter { it.label == label }.flatMap { it.sets }
            if (sets.isEmpty()) return@forEach
            sets.mapNotNull { it.e1rm?.to(unit)?.value }.maxOrNull()
                ?.let { e1rm += ProgressPoint(record.date!!, it) }
            volume += ProgressPoint(record.date!!, sets.sumOf { s -> (s.weight?.to(unit)?.value ?: 0.0) * s.totalReps })
            sets.forEach { s ->
                val w = s.weight?.to(unit) ?: return@forEach
                if (s.reps <= 0) return@forEach
                if ((prs[s.reps]?.value ?: -1.0) < w.value) prs[s.reps] = w
            }
        }
        return ExerciseProgress(label, unit, e1rm, volume, prs)
    }

    /**
     * True when [candidate] beats every earlier e1RM for the exercise. Used to fire the PR
     * celebration (haptic + glow) the moment a set is logged, before the server confirms anything.
     */
    fun isE1rmPr(history: ExerciseProgress?, candidate: LoggedSet): Boolean {
        val c = candidate.e1rm?.to(history?.unit ?: return false)?.value ?: return false
        val best = history.bestE1rm?.value ?: return false
        return c > best + 1e-6
    }
}

private fun norm(s: String) = s.lowercase().filter { it.isLetterOrDigit() }

/** Workout entries say "barbell", history says "Barbell"; compare ignoring case and punctuation. */
fun LoggedExercise.matches(name: String, equipment: String?): Boolean =
    norm(this.name) == norm(name) &&
        (equipment.isNullOrBlank() || this.equipment == null || norm(this.equipment) == norm(equipment))

data class ExerciseSession(
    val date: java.time.Instant?,
    val dayName: String?,
    val sets: List<LoggedSet>,
    val warmups: List<LoggedSet>,
    val note: String?,
)

data class ExerciseHistory(
    val name: String,
    val equipment: String?,
    val unit: WeightUnit,
    /** Newest first. */
    val sessions: List<ExerciseSession>,
    val progress: ExerciseProgress,
) {
    val isEmpty get() = sessions.isEmpty()
    val lastSession get() = sessions.firstOrNull()
}

fun ProgressAnalytics.historyFor(records: List<HistoryRecord>, name: String, equipment: String?, unit: WeightUnit): ExerciseHistory {
    val mine = records.mapNotNull { r ->
        val ex = r.exercises.filter { it.matches(name, equipment) && (it.sets.isNotEmpty() || it.warmups.isNotEmpty()) }
        if (ex.isEmpty()) null else r.copy(exercises = ex.map { it.copy(name = name, equipment = null) })
    }
    val sessions = mine.sortedByDescending { it.date }.map { r ->
        ExerciseSession(r.date, r.dayName, r.exercises.flatMap { it.sets }, r.exercises.flatMap { it.warmups }, r.exercises.firstNotNullOfOrNull { it.note })
    }
    return ExerciseHistory(name, equipment, unit, sessions, forExercise(mine, name, unit))
}
