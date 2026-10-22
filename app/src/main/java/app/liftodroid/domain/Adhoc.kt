package app.liftodroid.domain

import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.temporal.ChronoUnit

/**
 * One logged set of a quick workout. [weight] is in API form ("100kg", "225lb"); null = bodyweight. The extra fields
 * only come from a past workout being edited, so they survive the round trip.
 */
@Serializable
data class AdhocSet(
    val reps: Int,
    val weight: String? = null,
    val warmup: Boolean = false,
    val repsLeft: Int? = null,
    val rpe: Double? = null,
    val amrap: Boolean = false,
    val holdSec: Int? = null,
)

/**
 * [name] is exactly as Liftosaur writes it: "Name" or "Name, Equipment". When editing a past workout, [source] is the
 * exercise's line in the original record and [dirty] says whether it changed (unchanged lines are kept verbatim).
 */
@Serializable
data class AdhocExercise(val name: String, val sets: List<AdhocSet> = emptyList(), val source: Int? = null, val dirty: Boolean = false)

/**
 * A workout outside the program, built on the phone and saved to Liftosaur as a finished history record. The API
 * can't start an empty live workout or add exercises to one, so nothing is sent until Finish.
 */
@Serializable
data class AdhocWorkout(
    val startTime: Long,
    val name: String = "Quick workout",
    val exercises: List<AdhocExercise> = emptyList(),
    /** Rest countdown after the last set; 0 = none. */
    val restEndsAt: Long = 0,
    val restTotalSec: Int = 0,
    /** Editing a past workout: its history record id, its text as loaded, and when it was done. */
    val editOf: Long? = null,
    val original: String? = null,
    val recordDate: Long? = null,
) {
    val isEdit: Boolean get() = editOf != null

    val setCount: Int get() = exercises.sumOf { e -> e.sets.count { !it.warmup } }
}

object AdhocText {

    /** The workout's start, to the second, exactly as written at the head of its Liftohistory record. */
    fun stamp(startTime: Long): String = Instant.ofEpochMilli(startTime).truncatedTo(ChronoUnit.SECONDS).toString()

    /**
     * Liftohistory for `POST /history`. No `program:` section, so Liftosaur records it as a one-off and the program
     * stays where it was. Consecutive identical sets are grouped ("3x5 100kg"); exercises with nothing logged are
     * left out. Bodyweight sets are written as 0 in [unit], as Liftosaur does.
     */
    fun build(w: AdhocWorkout, endTime: Long, notes: String?, unit: WeightUnit): String {
        val sb = StringBuilder()
        notes?.lines()?.map { it.trim() }?.filter { it.isNotEmpty() }?.forEach { sb.append("// ").append(it).append('\n') }
        val durationSec = ((endTime - w.startTime) / 1000).coerceAtLeast(0)
        sb.append(stamp(w.startTime))
            .append(" / dayName: \"").append(w.name.replace("\"", "'")).append('"')
            .append(" / duration: ").append(durationSec).append('s')
            .append(" / exercises: {\n")
        for (e in w.exercises) {
            val work = e.sets.filterNot { it.warmup }
            val warm = e.sets.filter { it.warmup }
            if (work.isEmpty() && warm.isEmpty()) continue
            sb.append("  ").append(e.name.replace("/", "-"))
            // A line needs a completed section first; warm-ups alone still need it, so log them as the work.
            sb.append(" / ").append(groups(work.ifEmpty { warm }, unit))
            if (work.isNotEmpty() && warm.isNotEmpty()) sb.append(" / warmup: ").append(groups(warm, unit))
            sb.append('\n')
        }
        sb.append("}")
        return sb.toString()
    }

    /**
     * The edited version of [w]'s original record. The header, notes, untouched exercises and every `target:` section
     * are kept exactly as they were; only exercises you changed are rewritten, removed ones dropped, and new ones added
     * at the end.
     */
    fun patch(w: AdhocWorkout, unit: WeightUnit): String {
        val original = w.original ?: return build(w, w.startTime, null, unit)
        val lines = original.lines().toMutableList()
        val exerciseLines = Liftohistory.exerciseLineIndexes(original)
        val bySource = w.exercises.filter { it.source != null }.associateBy { it.source!! }
        val out = mutableListOf<String>()
        var closing = -1
        lines.forEachIndexed { i, line ->
            if (i in exerciseLines) {
                val e = bySource[i] ?: return@forEachIndexed // removed
                when {
                    !e.dirty -> out += line
                    e.sets.isEmpty() -> Unit // every set deleted: the exercise goes too
                    else -> out += rewrite(line, e, unit)
                }
            } else {
                if (closing < 0 && i > (exerciseLines.maxOrNull() ?: -1) && line.trim().startsWith("}")) closing = out.size
                out += line
            }
        }
        val added = w.exercises.filter { it.source == null && it.sets.isNotEmpty() }.map { "  " + exerciseLine(it, unit) }
        if (added.isNotEmpty()) {
            if (closing >= 0) out.addAll(closing, added) else out.addAll(added)
        }
        return out.joinToString("\n")
    }

    private fun rewrite(line: String, e: AdhocExercise, unit: WeightUnit): String {
        val indent = line.takeWhile { it == ' ' || it == '\t' }
        val segments = line.trim().split(Regex("""\s+/\s+"""))
        val kept = segments.drop(1).filter { !it.startsWith("warmup:") && it.contains(':') } // target: and anything else labelled
        return indent + (listOf(exerciseLine(e.copy(name = segments[0]), unit)) + kept).joinToString(" / ")
    }

    private fun exerciseLine(e: AdhocExercise, unit: WeightUnit): String {
        val work = e.sets.filterNot { it.warmup }
        val warm = e.sets.filter { it.warmup }
        val sb = StringBuilder(e.name.replace("/", "-")).append(" / ").append(groups(work.ifEmpty { warm }, unit))
        if (work.isNotEmpty() && warm.isNotEmpty()) sb.append(" / warmup: ").append(groups(warm, unit))
        return sb.toString()
    }

    private fun groups(sets: List<AdhocSet>, unit: WeightUnit): String {
        val out = mutableListOf<String>()
        var i = 0
        while (i < sets.size) {
            var j = i
            while (j + 1 < sets.size && token(sets[j + 1], unit) == token(sets[i], unit)) j++
            out += "${j - i + 1}x${token(sets[i], unit)}"
            i = j + 1
        }
        return out.joinToString(", ")
    }

    /** Everything after "Nx": reps (+ AMRAP, |left), weight, @RPE, hold. */
    private fun token(s: AdhocSet, unit: WeightUnit): String = buildString {
        append(s.reps)
        if (s.amrap) append('+')
        s.repsLeft?.let { append('|').append(it) }
        append(' ').append(weightOf(s, unit))
        s.rpe?.let { append(" @").append(Weight.formatNumber(it)) }
        s.holdSec?.let { append(' ').append(it).append('s') }
    }

    private fun weightOf(s: AdhocSet, unit: WeightUnit): String =
        Weight.parse(s.weight)?.toApi() ?: Weight.zero(unit).toApi()
}
