package app.liftodroid.domain.liftograph

/**
 * Liftograph, the text format of a Liftosaur dashboard (see the Liftograph reference), parsed into a layout the app
 * can draw. The API's `dashboard-preview` returns only summaries (no chart points), so LiftoDroid lays the dashboard
 * out from its text and evaluates the series itself ([LiftographEval]), as the Liftosaur app does.
 */
data class LgDoc(val blocks: List<LgBlock>)

/** One full-width widget, or a `row { }` of up to four items side by side. */
data class LgBlock(val items: List<LgWidget>, val isRow: Boolean, val caption: String? = null)

sealed interface LgWidget {
    val caption: String?

    data class Text(val markdown: String) : LgWidget { override val caption: String? get() = null }
    data class Graph(val range: LgDur?, val series: List<LgSeries>, override val caption: String?) : LgWidget
    data class Value(val series: LgSeries, val compare: LgDur?, val trend: LgDur?, override val caption: String?) : LgWidget
    data class Muscles(val range: LgDur?, val show: String?, override val caption: String?) : LgWidget
    data class Calendar(val range: LgDur?, override val caption: String?) : LgWidget
    data class Unknown(val line: String, override val caption: String?) : LgWidget
}

/** `7d`, `2w`, `3m`, `1y`; [all] = the whole history. */
data class LgDur(val n: Int, val unit: Char, val all: Boolean = false) {
    override fun toString() = if (all) "all" else "$n$unit"

    companion object {
        val ALL = LgDur(0, 'a', all = true)
        fun parse(s: String?): LgDur? {
            val t = s?.trim()?.lowercase() ?: return null
            if (t == "all") return ALL
            val m = Regex("""^(\d+)\s*([dwmy])$""").matchEntire(t) ?: return null
            return LgDur(m.groupValues[1].toInt(), m.groupValues[2][0])
        }
    }
}

/** `max(1w)`, `avg(5)`, `count(7d)`, or a bare `max`. */
data class LgAgg(val fn: String, val window: LgDur? = null, val points: Int? = null) {
    companion object {
        fun parse(s: String?): LgAgg? {
            val t = s?.trim() ?: return null
            val m = Regex("""^(\w+)\s*(?:\((.*)\))?$""").matchEntire(t) ?: return null
            val arg = m.groupValues[2].trim()
            return LgAgg(m.groupValues[1].lowercase(), LgDur.parse(arg), arg.toIntOrNull())
        }
    }
}

/** `exercise(Squat, Barbell, label: T1)`, `workout(program: GZCLP)`, `stats(weight)`. */
data class LgSource(val kind: String, val args: List<String> = emptyList(), val named: Map<String, String> = emptyMap()) {
    companion object {
        fun parse(s: String?): LgSource? {
            val t = s?.trim() ?: return null
            val m = Regex("""^(\w+)\s*(?:\((.*)\))?$""", RegexOption.DOT_MATCHES_ALL).matchEntire(t) ?: return null
            val parts = if (m.groupValues[2].isBlank()) emptyList() else Liftograph.split(m.groupValues[2], ',')
            val named = LinkedHashMap<String, String>()
            val args = ArrayList<String>()
            parts.forEach { p ->
                val i = Liftograph.topLevelIndex(p, ':')
                if (i > 0) named[p.substring(0, i).trim()] = Liftograph.unquote(p.substring(i + 1).trim()) else args += Liftograph.unquote(p.trim())
            }
            return LgSource(m.groupValues[1], args, named)
        }
    }
}

/** One series: the data behind one line of a graph or one value. [script] is a Liftoscript body, if any. */
data class LgSeries(
    val name: String? = null,
    val source: LgSource? = null,
    val y: String? = null,
    val group: LgAgg? = null,
    val smooth: LgAgg? = null,
    val mark: String? = null,
    val axis: String? = null,
    val color: String? = null,
    val script: String? = null,
)

object Liftograph {

    fun parse(text: String): LgDoc {
        val lines = joinContinuations(text.replace("\r\n", "\n")).split('\n')
        val blocks = ArrayList<LgBlock>()
        var pending = ArrayList<String>()
        var row: ArrayList<LgWidget>? = null
        var rowCaption: String? = null
        var i = 0

        fun flushText() {
            if (pending.isEmpty()) return
            val md = pending.joinToString("\n")
            pending = ArrayList()
            if (row != null) row!!.add(LgWidget.Text(md)) else blocks += LgBlock(listOf(LgWidget.Text(md)), isRow = false)
        }
        fun takeCaption(): String? = pending.takeIf { it.isNotEmpty() }?.joinToString("\n").also { pending = ArrayList() }
        fun add(w: LgWidget) { if (row != null) row!!.add(w) else blocks += LgBlock(listOf(w), isRow = false) }

        while (i < lines.size) {
            val raw = lines[i]
            val line = raw.trim()
            i++
            when {
                line.isEmpty() -> flushText()
                line.startsWith("///") -> Unit
                line.startsWith("//") -> pending += line.removePrefix("//").removePrefix(" ")
                line.matches(Regex("""^row\s*\{$""")) -> {
                    rowCaption = takeCaption()
                    row = ArrayList()
                }
                line == "}" && row != null -> {
                    flushText()
                    blocks += LgBlock(row!!.toList(), isRow = true, caption = rowCaption)
                    row = null
                    rowCaption = null
                }
                else -> {
                    val caption = takeCaption()
                    // A series or value line may carry a script that runs over several lines.
                    var widgetLine = line
                    var script: String? = null
                    val open = widgetLine.indexOf("{~")
                    if (open >= 0) {
                        val (body, consumed) = readScript(widgetLine.substring(open + 2), lines, i)
                        script = body
                        i += consumed
                        widgetLine = widgetLine.substring(0, open).trim()
                    }
                    val kind = widgetLine.takeWhile { it.isLetter() }.lowercase()
                    when (kind) {
                        "graph" -> {
                            val opensBlock = widgetLine.endsWith("{")
                            val kv = keyValues(widgetLine.removeSuffix("{").trim())
                            val series = ArrayList<LgSeries>()
                            if (opensBlock) {
                                while (i < lines.size) {
                                    var s = lines[i].trim()
                                    i++
                                    if (s == "}") break
                                    if (s.isEmpty() || s.startsWith("//")) continue
                                    var sScript: String? = null
                                    val o = s.indexOf("{~")
                                    if (o >= 0) {
                                        val (body, consumed) = readScript(s.substring(o + 2), lines, i)
                                        sScript = body
                                        i += consumed
                                        s = s.substring(0, o).trim()
                                    }
                                    series += series(keyValues(s), sScript)
                                }
                            }
                            add(LgWidget.Graph(LgDur.parse(kv["range"]), series, caption))
                        }
                        "value" -> {
                            val kv = keyValues(widgetLine)
                            add(LgWidget.Value(series(kv, script), LgDur.parse(kv["compare"]), LgDur.parse(kv["trend"]), caption))
                        }
                        "muscles" -> {
                            val kv = keyValues(widgetLine)
                            add(LgWidget.Muscles(LgDur.parse(kv["range"]), kv["show"], caption))
                        }
                        "calendar" -> add(LgWidget.Calendar(LgDur.parse(keyValues(widgetLine)["range"]), caption))
                        else -> add(LgWidget.Unknown(line, caption))
                    }
                }
            }
        }
        flushText()
        row?.let { blocks += LgBlock(it.toList(), isRow = true, caption = rowCaption) }
        return LgDoc(blocks)
    }

    private fun series(kv: Map<String, String>, script: String?) = LgSeries(
        name = kv["name"],
        source = LgSource.parse(kv["source"]),
        y = kv["y"],
        group = LgAgg.parse(kv["group"]),
        smooth = LgAgg.parse(kv["smooth"]),
        mark = kv["mark"]?.lowercase(),
        axis = kv["axis"]?.lowercase(),
        color = kv["color"]?.lowercase(),
        script = script,
    )

    /** Reads a `{~ … ~}` body that started on the current line; returns it and how many following lines it used. */
    private fun readScript(first: String, lines: List<String>, from: Int): Pair<String, Int> {
        val sb = StringBuilder()
        var rest = first
        var used = 0
        while (true) {
            val end = rest.indexOf("~}")
            if (end >= 0) { sb.append(rest.substring(0, end)); return sb.toString().trim() to used }
            sb.append(rest).append('\n')
            if (from + used >= lines.size) return sb.toString().trim() to used
            rest = lines[from + used]
            used++
        }
    }

    private fun joinContinuations(text: String): String = text.replace(Regex("""\\\s*\n\s*"""), " ")

    /** `value / name: X / source: exercise(Squat)` → {name: X, source: exercise(Squat)}; the kind is skipped. */
    fun keyValues(line: String): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        split(line, '/').forEach { part ->
            val i = topLevelIndex(part, ':')
            if (i > 0) out[part.substring(0, i).trim().lowercase()] = unquote(part.substring(i + 1).trim())
        }
        return out
    }

    /** Split on [sep] outside quotes and brackets. */
    fun split(s: String, sep: Char): List<String> {
        val out = ArrayList<String>()
        var depth = 0
        var quoted = false
        val cur = StringBuilder()
        for (ch in s) {
            when {
                ch == '"' -> { quoted = !quoted; cur.append(ch) }
                quoted -> cur.append(ch)
                ch == '(' || ch == '{' -> { depth++; cur.append(ch) }
                ch == ')' || ch == '}' -> { depth--; cur.append(ch) }
                ch == sep && depth == 0 -> { out += cur.toString(); cur.clear() }
                else -> cur.append(ch)
            }
        }
        if (cur.isNotBlank()) out += cur.toString()
        return out.map { it.trim() }.filter { it.isNotEmpty() }
    }

    fun topLevelIndex(s: String, c: Char): Int {
        var depth = 0
        var quoted = false
        s.forEachIndexed { i, ch ->
            when {
                ch == '"' -> quoted = !quoted
                quoted -> Unit
                ch == '(' -> depth++
                ch == ')' -> depth--
                ch == c && depth == 0 -> return i
            }
        }
        return -1
    }

    fun unquote(s: String): String = if (s.length >= 2 && s.startsWith('"') && s.endsWith('"')) s.substring(1, s.length - 1).replace("\\\"", "\"") else s
}
