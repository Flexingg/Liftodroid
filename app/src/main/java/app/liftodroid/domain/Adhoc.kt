package app.liftodroid.domain

import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.temporal.ChronoUnit

/** One logged set of a quick workout. [weight] is in API form ("100kg", "225lb"); null = bodyweight. */
@Serializable
data class AdhocSet(val reps: Int, val weight: String? = null, val warmup: Boolean = false)

/** [name] is exactly as Liftosaur writes it: "Name" or "Name, Equipment". */
@Serializable
data class AdhocExercise(val name: String, val sets: List<AdhocSet> = emptyList())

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
) {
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

    private fun groups(sets: List<AdhocSet>, unit: WeightUnit): String {
        val out = mutableListOf<String>()
        var i = 0
        while (i < sets.size) {
            var j = i
            while (j + 1 < sets.size && sets[j + 1].reps == sets[i].reps && weightOf(sets[j + 1], unit) == weightOf(sets[i], unit)) j++
            out += "${j - i + 1}x${sets[i].reps} ${weightOf(sets[i], unit)}"
            i = j + 1
        }
        return out.joinToString(", ")
    }

    private fun weightOf(s: AdhocSet, unit: WeightUnit): String =
        Weight.parse(s.weight)?.toApi() ?: Weight.zero(unit).toApi()
}
