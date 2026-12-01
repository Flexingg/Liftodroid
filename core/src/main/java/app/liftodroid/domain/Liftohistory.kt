package app.liftodroid.domain

import java.time.Instant

/**
 * The API has no per-exercise history endpoint, so progress curves are computed on-device from
 * `GET /history`, whose records arrive as Liftohistory text. Only the parts the analytics need
 * are parsed (header metadata and *completed* sets); unknown fragments are skipped, never fatal.
 */
data class HistoryRecord(
    val id: Long,
    val date: Instant?,
    val program: String?,
    val dayName: String?,
    val durationSec: Long?,
    val note: String?,
    val exercises: List<LoggedExercise>,
    /** The record exactly as the API sent it. The UI falls back to this if nothing could be parsed. */
    val raw: String = "",
) {
    /** What the card should say when the header couldn't be understood. */
    val rawTitle: String? get() = raw.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() && !it.startsWith("//") }?.take(80)

    val totalVolume: Map<WeightUnit, Double>
        get() = exercises.flatMap { it.sets }
            .mapNotNull { s -> s.weight?.let { it.unit to it.value * s.totalReps } }
            .groupBy({ it.first }, { it.second })
            .mapValues { (_, v) -> v.sum() }
}

data class LoggedExercise(
    val name: String,
    val equipment: String?,
    val sets: List<LoggedSet>,
    val warmups: List<LoggedSet>,
    val note: String? = null,
) {
    val label: String get() = if (equipment == null) name else "$name, $equipment"
}

data class LoggedSet(
    val reps: Int,
    val repsLeft: Int? = null,
    val weight: Weight?,
    val rpe: Double? = null,
    val isAmrap: Boolean = false,
    val holdSec: Int? = null,
) {
    val totalReps: Int get() = reps + (repsLeft ?: 0)

    /** Estimated 1RM using the given Liftosaur formula (RPE defaults to 10 when unlogged). Sets above 12 reps are excluded as noise. */
    fun e1rm(formula: Rm1Formula): Weight? {
        val w = weight ?: return null
        if (reps <= 0 || reps > 12 || w.value <= 0) return null
        val est = Rm1Formula.estimate1Rm(w.value, reps, rpe ?: 10.0, formula) ?: return null
        return Weight(est, w.unit)
    }

    /** Epley estimate; kept for backwards compatibility with existing callers/tests. */
    val e1rm: Weight? get() = e1rm(Rm1Formula.EPLEY)
}

object Liftohistory {

    private val keyValue = Regex("""^(\w+):\s*(.*)$""")
    private val setGroup = Regex("""^(\d+)x(\d+)(\+)?(?:\|(\d+))?$""")
    private val segmentSplit = Regex("""\s+/\s+""")

    /**
     * Lenient by design: real records vary (optional header keys, key order, date formats, CRLF, a missing
     * `exercises: {` wrapper, per-exercise notes). Anything not understood is skipped, never fatal, and the raw
     * text is always kept so the UI can still show the lifter something real.
     */
    fun parse(id: Long, text: String): HistoryRecord {
        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        var i = 0
        val noteLines = mutableListOf<String>()
        while (i < lines.size && lines[i].startsWith("//")) { noteLines += lines[i].removePrefix("//").trim(); i++ }

        var date: Instant? = null
        var program: String? = null
        var dayName: String? = null
        var duration: Long? = null

        if (i < lines.size && looksLikeHeader(lines[i])) {
            val segments = lines[i].split(segmentSplit)
            segments.forEachIndexed { idx, seg ->
                if (idx == 0 && parseDate(seg) != null) { date = parseDate(seg); return@forEachIndexed }
                val m = keyValue.matchEntire(seg.trim()) ?: return@forEachIndexed
                val value = m.groupValues[2].trim().trim('"')
                when (m.groupValues[1]) {
                    "program" -> program = value
                    "dayName" -> dayName = value
                    "duration" -> duration = value.removeSuffix("s").trim().toLongOrNull()
                    "date" -> date = date ?: parseDate(value)
                }
            }
            i++
        }

        val exercises = mutableListOf<LoggedExercise>()
        var pendingNote: String? = null
        while (i < lines.size) {
            val line = lines[i++]
            if (line.startsWith("}")) break
            if (line.startsWith("//")) { pendingNote = line.removePrefix("//").trim(); continue }
            parseExercise(line)?.let { exercises += it.copy(note = pendingNote) }
            pendingNote = null
        }
        // A record's id IS its start time (ms). Real records often carry no date we can read, so use it.
        date = date ?: dateFromId(id)
        return HistoryRecord(id, date, program, dayName, duration, noteLines.joinToString("\n").ifEmpty { null }, exercises, raw = text)
    }

    internal fun dateFromId(id: Long): Instant? = when {
        id > 100_000_000_000L -> Instant.ofEpochMilli(id)
        id > 1_000_000_000L -> Instant.ofEpochSecond(id)
        else -> null
    }

    private fun looksLikeHeader(line: String): Boolean {
        val first = line.split(segmentSplit).first()
        return parseDate(first) != null || line.contains("exercises:") || line.contains("program:") || line.contains("dayName:")
    }

    /**
     * Positions (in `text.lines()`) of the exercise lines, in the same order as [parse] returns the exercises, so an
     * edit can replace exactly the lines it changed and keep everything else verbatim.
     */
    fun exerciseLineIndexes(text: String): List<Int> {
        val lines = text.lines()
        var i = 0
        while (i < lines.size && (lines[i].isBlank() || lines[i].trim().startsWith("//"))) i++
        if (i < lines.size && looksLikeHeader(lines[i].trim())) i++
        val out = mutableListOf<Int>()
        while (i < lines.size) {
            val line = lines[i].trim()
            if (line.startsWith("}")) break
            if (line.isNotEmpty() && !line.startsWith("//") && parseExercise(line) != null) out += i
            i++
        }
        return out
    }

    internal fun parseDate(token: String): Instant? {
        val t = token.trim()
        return runCatching { Instant.parse(t) }.getOrNull()
            ?: runCatching { java.time.OffsetDateTime.parse(t).toInstant() }.getOrNull()
            ?: runCatching { java.time.LocalDateTime.parse(t).toInstant(java.time.ZoneOffset.UTC) }.getOrNull()
            ?: runCatching { java.time.LocalDate.parse(t).atStartOfDay().toInstant(java.time.ZoneOffset.UTC) }.getOrNull()
            ?: t.toLongOrNull()?.takeIf { it > 1_000_000_000L }?.let { if (it > 100_000_000_000L) Instant.ofEpochMilli(it) else Instant.ofEpochSecond(it) }
    }

    internal fun parseExercise(line: String): LoggedExercise? {
        val segments = line.split(segmentSplit).map { it.trim() }
        // A real exercise line is "Name[, Equipment] / sets / ..."; without a separator it's just text.
        if (segments.size < 2 || segments[0].isEmpty() || segments[0].startsWith("exercises:")) return null
        val nameParts = segments[0].split(", ", limit = 2)
        var completed = emptyList<LoggedSet>()
        var warmups = emptyList<LoggedSet>()
        for (seg in segments.drop(1)) {
            when {
                seg.startsWith("target:") -> Unit
                seg.startsWith("warmup:") -> warmups = parseSets(seg.removePrefix("warmup:"))
                else -> completed = parseSets(seg)
            }
        }
        return LoggedExercise(nameParts[0].trim(), nameParts.getOrNull(1)?.trim(), completed, warmups)
    }

    internal fun parseSets(segment: String): List<LoggedSet> =
        segment.split(",").flatMap { group -> parseGroup(group.trim()) }

    private fun parseGroup(group: String): List<LoggedSet> {
        val tokens = group.split(" ").filter { it.isNotBlank() }
        val head = tokens.firstOrNull()?.let(setGroup::matchEntire) ?: return emptyList()
        val count = head.groupValues[1].toInt().coerceAtMost(200)
        val reps = head.groupValues[2].toInt()
        val isAmrap = head.groupValues[3].isNotEmpty()
        val repsLeft = head.groupValues[4].toIntOrNull()
        var weight: Weight? = null
        var rpe: Double? = null
        var hold: Int? = null
        for (t in tokens.drop(1)) {
            when {
                t.startsWith("@") -> rpe = t.drop(1).removeSuffix("+").toDoubleOrNull()
                Weight.parse(t) != null -> weight = Weight.parse(t)
                t.endsWith("s") -> hold = t.substringBefore('|').removeSuffix("s").toIntOrNull()
            }
        }
        return List(count) { LoggedSet(reps, repsLeft, weight, rpe, isAmrap, hold) }
    }
}

/** "3×5 @ 100 kg, 1×8+ @ 90 kg RPE 9": consecutive identical sets collapse into one group. */
fun List<LoggedSet>.describe(): String {
    if (isEmpty()) return "—"
    val groups = mutableListOf<Pair<LoggedSet, Int>>()
    for (s in this) {
        val last = groups.lastOrNull()
        if (last != null && last.first == s) groups[groups.lastIndex] = last.first to (last.second + 1) else groups += s to 1
    }
    return groups.joinToString(", ") { (s, n) ->
        val reps = if (s.holdSec != null && s.reps <= 1) "${s.holdSec}s" else "${s.reps}${if (s.isAmrap) "+" else ""}${s.repsLeft?.let { "|$it" }.orEmpty()}"
        val load = s.weight?.takeIf { it.value > 0 }?.display()?.let { " @ $it" }.orEmpty()
        val rpe = s.rpe?.let { " RPE ${Weight.formatNumber(it)}" }.orEmpty()
        "${if (n > 1) "${n}×" else ""}$reps$load$rpe"
    }
}
