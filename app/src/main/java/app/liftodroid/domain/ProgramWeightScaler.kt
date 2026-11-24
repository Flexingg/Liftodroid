package app.liftodroid.domain

import kotlin.math.abs
import kotlin.math.round

data class ProgramWeightSlot(
    val id: String,
    val lineIndex: Int,
    val week: Int,
    val weekName: String?,
    val dayInWeek: Int,
    val dayName: String,
    val exerciseName: String,
    val setSpec: String,
    val originalWeight: Weight,
    val scaledWeight: Weight,
    val tokenStart: Int,
    val tokenEnd: Int,
)

data class ProgramExerciseSummary(
    val exerciseName: String,
    val usesPercentage: Boolean,
    val absoluteSlots: List<ProgramWeightSlot>,
    val sampleSpec: String,
)

/**
 * Pure Kotlin Liftoscript parser & in-place weight rewriter.
 * Extracts absolute-weight tokens (`<number>lb` / `<number>kg`) on non-warmup segments
 * while ignoring `warmup:` segments, `progress:` / `update:` script blocks, and `//` comments.
 */
object ProgramWeightScaler {

    private val weightTokenRegex = Regex("""(?<![\w.])(\d+(?:\.\d+)?)\s*(kg|lb)\b""", RegexOption.IGNORE_CASE)
    private val pctTokenRegex = Regex("""(?<![\w.])\d+(?:\.\d+)?\s*%""")
    private val repeatSuffixRegex = Regex("""\[[\d,\s-]+\]\s*$""")

    fun extractExercises(programText: String): List<ProgramExerciseSummary> {
        val parsed = parseProgram(programText)
        if (parsed.isEmpty()) return emptyList()

        val grouped = linkedMapOf<String, MutableList<ParsedExerciseOccurrence>>()
        for (occ in parsed) {
            val key = canonicalKey(occ.exerciseName)
            grouped.getOrPut(key) { mutableListOf() }.add(occ)
        }

        return grouped.values.map { occs ->
            val displayName = occs.first().exerciseName
            val usesPct = occs.any { it.usesPercentage }
            val slots = occs.flatMap { it.slots }
            val sampleSpec = occs.firstOrNull { it.sampleSpec.isNotEmpty() }?.sampleSpec.orEmpty()
            ProgramExerciseSummary(
                exerciseName = displayName,
                usesPercentage = usesPct,
                absoluteSlots = slots,
                sampleSpec = sampleSpec,
            )
        }
    }

    fun planScale(
        programText: String,
        exerciseName: String,
        originalWeight: Weight,
        completedWeight: Weight,
        stepLb: Double = 5.0,
        stepKg: Double = 2.5,
    ): List<ProgramWeightSlot> {
        if (originalWeight.value <= 0.0) return emptyList()
        val targetKey = canonicalKey(exerciseName)
        val matching = parseProgram(programText).filter { canonicalKey(it.exerciseName) == targetKey }
        if (matching.isEmpty()) return emptyList()

        val completedInOriginalUnit = completedWeight.to(originalWeight.unit).value
        val ratio = completedInOriginalUnit / originalWeight.value

        return matching.flatMap { occ ->
            occ.slots.map { slot ->
                val isExactOriginal = slot.originalWeight.unit == originalWeight.unit &&
                    abs(slot.originalWeight.value - originalWeight.value) < 1e-6
                val scaled = if (isExactOriginal) {
                    val converted = completedWeight.to(slot.originalWeight.unit).value
                    Weight(round2(converted), slot.originalWeight.unit)
                } else {
                    val raw = slot.originalWeight.value * ratio
                    val step = if (slot.originalWeight.unit == WeightUnit.KG) stepKg else stepLb
                    val snapped = if (step > 0.0) round(raw / step) * step else raw
                    Weight(round2(snapped.coerceAtLeast(0.0)), slot.originalWeight.unit)
                }
                slot.copy(scaledWeight = scaled)
            }
        }
    }

    fun applyEdits(programText: String, edits: Map<String, Weight>): String {
        if (edits.isEmpty()) return programText
        val allSlots = parseProgram(programText).flatMap { it.slots }
        val slotsByLine = allSlots
            .filter { it.id in edits }
            .groupBy { it.lineIndex }
        if (slotsByLine.isEmpty()) return programText

        val lineSeparator = if (programText.contains("\r\n")) "\r\n" else "\n"
        val rawLines = programText.split(Regex("""\r?\n""")).toMutableList()

        for ((lineIndex, lineSlots) in slotsByLine) {
            if (lineIndex !in rawLines.indices) continue
            val sb = StringBuilder(rawLines[lineIndex])
            for (slot in lineSlots.sortedByDescending { it.tokenStart }) {
                val newWeight = edits[slot.id] ?: continue
                if (slot.tokenStart < 0 || slot.tokenEnd > sb.length || slot.tokenStart >= slot.tokenEnd) continue
                sb.replace(slot.tokenStart, slot.tokenEnd, newWeight.toApi())
            }
            rawLines[lineIndex] = sb.toString()
        }

        return rawLines.joinToString(lineSeparator)
    }

    private class ParsedExerciseOccurrence(
        val exerciseName: String,
        var usesPercentage: Boolean = false,
        val slots: MutableList<ProgramWeightSlot> = mutableListOf(),
        val workSegmentStrings: MutableList<String> = mutableListOf(),
    ) {
        val sampleSpec: String get() = workSegmentStrings.joinToString(" / ")
    }

    private data class SegmentRange(
        val text: String,
        val startOffset: Int,
    )

    private fun parseProgram(programText: String): List<ParsedExerciseOccurrence> {
        if (programText.isEmpty()) return emptyList()

        val lines = programText.split(Regex("""\r?\n"""))
        val occurrences = mutableListOf<ParsedExerciseOccurrence>()

        var week = 0
        var weekName: String? = null
        var dayInWeek = 0
        var dayName = "Day 1"
        var inScriptBlock = false
        var continuedOcc: ParsedExerciseOccurrence? = null

        lines.forEachIndexed { lineIndex, rawLine ->
            val trimmed = rawLine.trim()

            if (inScriptBlock) {
                val closeIdx = rawLine.indexOf("~}")
                if (closeIdx >= 0) {
                    inScriptBlock = false
                    val afterClose = rawLine.substring(closeIdx + 2).trimEnd()
                    if (!afterClose.endsWith("\\")) {
                        continuedOcc = null
                    }
                }
                return@forEachIndexed
            }

            if (trimmed.isEmpty() || trimmed.startsWith("//")) {
                if (trimmed.isEmpty()) continuedOcc = null
                return@forEachIndexed
            }

            if (trimmed.startsWith("## ") && !trimmed.startsWith("### ")) {
                continuedOcc = null
                if (week == 0) week = 1
                dayInWeek++
                dayName = trimmed.removePrefix("## ").trim().ifEmpty { "Day $dayInWeek" }
                return@forEachIndexed
            }

            if (trimmed.startsWith("# ") && !trimmed.startsWith("## ")) {
                continuedOcc = null
                week++
                weekName = trimmed.removePrefix("# ").trim().ifEmpty { null }
                dayInWeek = 0
                dayName = "Day 1"
                return@forEachIndexed
            }

            if (trimmed.startsWith("#")) {
                continuedOcc = null
                return@forEachIndexed
            }

            val opensScript = hasUnclosedScriptBlock(rawLine)
            val effectiveEnd = findInlineCommentStart(rawLine) ?: rawLine.length
            val lineBeforeComment = rawLine.substring(0, effectiveEnd)
            val lineWithoutContinuation = lineBeforeComment.trimEnd().let {
                if (it.endsWith("\\")) it.dropLast(1) else it
            }
            val continuesNextLine = lineBeforeComment.trimEnd().endsWith("\\")

            val effectiveWeek = if (week == 0) 1 else week
            val effectiveDayInWeek = if (dayInWeek == 0) 1 else dayInWeek

            val activeContinued = continuedOcc
            if (activeContinued != null) {
                val segments = splitTopLevelSegments(lineWithoutContinuation)
                collectSegments(
                    segments = segments,
                    lineIndex = lineIndex,
                    week = effectiveWeek,
                    weekName = weekName,
                    dayInWeek = effectiveDayInWeek,
                    dayName = dayName,
                    occ = activeContinued,
                )
                if (opensScript) inScriptBlock = true
                if (!continuesNextLine && !opensScript) continuedOcc = null
                return@forEachIndexed
            }

            val segments = splitTopLevelSegments(lineWithoutContinuation)
            if (segments.size < 2) {
                if (opensScript) inScriptBlock = true
                continuedOcc = null
                return@forEachIndexed
            }

            val rawNamePart = segments[0].text.trim()
            if (rawNamePart.isEmpty()) {
                if (opensScript) inScriptBlock = true
                continuedOcc = null
                return@forEachIndexed
            }

            val exerciseName = cleanExerciseName(rawNamePart)
            if (exerciseName.isEmpty()) {
                if (opensScript) inScriptBlock = true
                continuedOcc = null
                return@forEachIndexed
            }

            val occ = ParsedExerciseOccurrence(exerciseName = exerciseName)
            collectSegments(
                segments = segments.drop(1),
                lineIndex = lineIndex,
                week = effectiveWeek,
                weekName = weekName,
                dayInWeek = effectiveDayInWeek,
                dayName = dayName,
                occ = occ,
            )
            occurrences += occ

            if (opensScript) {
                inScriptBlock = true
                continuedOcc = if (continuesNextLine) occ else null
            } else {
                continuedOcc = if (continuesNextLine) occ else null
            }
        }

        return occurrences
    }

    private fun collectSegments(
        segments: List<SegmentRange>,
        lineIndex: Int,
        week: Int,
        weekName: String?,
        dayInWeek: Int,
        dayName: String,
        occ: ParsedExerciseOccurrence,
    ) {
        for (seg in segments) {
            val segTrimmed = seg.text.trim()
            if (segTrimmed.isEmpty()) continue
            if (isIgnoredPropertySegment(segTrimmed)) continue
            if (segTrimmed.startsWith("...")) continue

            occ.workSegmentStrings += segTrimmed

            if (pctTokenRegex.containsMatchIn(segTrimmed)) {
                occ.usesPercentage = true
            }

            val scriptRanges = inlineScriptRanges(seg.text)
            for (match in weightTokenRegex.findAll(seg.text)) {
                val localStart = match.range.first
                val localEnd = match.range.last + 1
                if (scriptRanges.any { localStart >= it.first && localEnd <= it.last }) continue

                val numVal = match.groupValues[1].toDoubleOrNull() ?: continue
                val unit = WeightUnit.fromSuffix(match.groupValues[2]) ?: continue
                val weight = Weight(numVal, unit)
                val absStart = seg.startOffset + localStart
                val absEnd = seg.startOffset + localEnd
                val id = "$lineIndex:$absStart-$absEnd"
                occ.slots += ProgramWeightSlot(
                    id = id,
                    lineIndex = lineIndex,
                    week = week,
                    weekName = weekName,
                    dayInWeek = dayInWeek,
                    dayName = dayName,
                    exerciseName = occ.exerciseName,
                    setSpec = segTrimmed,
                    originalWeight = weight,
                    scaledWeight = weight,
                    tokenStart = absStart,
                    tokenEnd = absEnd,
                )
            }
        }
    }

    private fun splitTopLevelSegments(line: String): List<SegmentRange> {
        val result = mutableListOf<SegmentRange>()
        var segStart = 0
        var i = 0
        var parenDepth = 0
        var inScript = false

        while (i < line.length) {
            if (inScript) {
                if (i + 1 < line.length && line[i] == '~' && line[i + 1] == '}') {
                    inScript = false
                    i += 2
                    continue
                }
                i++
                continue
            }
            if (i + 1 < line.length && line[i] == '{' && line[i + 1] == '~') {
                inScript = true
                i += 2
                continue
            }
            when (line[i]) {
                '(' -> parenDepth++
                ')' -> if (parenDepth > 0) parenDepth--
                '/' -> if (parenDepth == 0) {
                    result += SegmentRange(line.substring(segStart, i), segStart)
                    segStart = i + 1
                }
            }
            i++
        }
        result += SegmentRange(line.substring(segStart), segStart)
        return result
    }

    private fun isIgnoredPropertySegment(segTrimmed: String): Boolean {
        val colonIdx = segTrimmed.indexOf(':')
        if (colonIdx <= 0) return false
        val propName = segTrimmed.substring(0, colonIdx).trim().lowercase()
        return propName in setOf("warmup", "progress", "update", "id", "used", "superset")
    }

    private fun hasUnclosedScriptBlock(line: String): Boolean {
        var inScript = false
        var i = 0
        while (i < line.length) {
            if (!inScript && i + 1 < line.length && line[i] == '{' && line[i + 1] == '~') {
                inScript = true
                i += 2
            } else if (inScript && i + 1 < line.length && line[i] == '~' && line[i + 1] == '}') {
                inScript = false
                i += 2
            } else {
                i++
            }
        }
        return inScript
    }

    private fun inlineScriptRanges(text: String): List<IntRange> {
        val ranges = mutableListOf<IntRange>()
        var start = -1
        var i = 0
        while (i < text.length) {
            if (start < 0 && i + 1 < text.length && text[i] == '{' && text[i + 1] == '~') {
                start = i
                i += 2
            } else if (start >= 0 && i + 1 < text.length && text[i] == '~' && text[i + 1] == '}') {
                ranges += start until (i + 2)
                start = -1
                i += 2
            } else {
                i++
            }
        }
        if (start >= 0) {
            ranges += start until text.length
        }
        return ranges
    }

    private fun findInlineCommentStart(line: String): Int? {
        var inScript = false
        var i = 0
        while (i < line.length - 1) {
            if (!inScript && line[i] == '{' && line[i + 1] == '~') {
                inScript = true
                i += 2
                continue
            }
            if (inScript && line[i] == '~' && line[i + 1] == '}') {
                inScript = false
                i += 2
                continue
            }
            if (!inScript && line[i] == '/' && line[i + 1] == '/') {
                return i
            }
            i++
        }
        return null
    }

    private fun cleanExerciseName(raw: String): String {
        var s = raw.trim()
        if ('|' in s) {
            val parts = s.split('|').map { it.trim() }.filter { it.isNotEmpty() }
            s = parts.firstOrNull { it.startsWith("!") } ?: parts.firstOrNull().orEmpty()
        }
        s = s.removePrefix("!").trim()
        s = repeatSuffixRegex.replace(s, "").trim()
        val colonIdx = s.indexOf(':')
        if (colonIdx >= 0) {
            s = s.substring(colonIdx + 1).trim()
        }
        return s
    }

    private fun canonicalKey(name: String): String =
        name.substringBefore(',').trim().lowercase()

    private fun round2(v: Double): Double = round(v * 100.0) / 100.0
}
