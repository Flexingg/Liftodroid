package app.liftodroid.ui.insights

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import app.liftodroid.data.remote.DashboardPreviewWidget
import app.liftodroid.domain.HistoryRecord
import app.liftodroid.domain.Weight
import app.liftodroid.domain.WeightUnit
import app.liftodroid.domain.liftograph.LgBlock
import app.liftodroid.domain.liftograph.LgData
import app.liftodroid.domain.liftograph.LgDur
import app.liftodroid.domain.liftograph.LgPoint
import app.liftodroid.domain.liftograph.LgSeries
import app.liftodroid.domain.liftograph.LgValueResult
import app.liftodroid.domain.liftograph.LgWidget
import app.liftodroid.domain.liftograph.LiftographEval
import app.liftodroid.ui.components.FlowSegmented
import app.liftodroid.ui.components.toneCard
import app.liftodroid.ui.theme.Flow
import app.liftodroid.ui.theme.FlowRadius
import app.liftodroid.ui.theme.FlowSpace
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Draws a parsed Liftograph dashboard the way the Liftosaur app does: Markdown text and captions, value tiles with
 * their change and trend line, real charts (bars, lines and dots, a right axis, legend, range buttons), the training
 * calendar and the muscle list. Numbers are evaluated on the phone ([LiftographEval]); anything it can't evaluate
 * falls back to what the server's preview said ([preview]).
 */
@Composable
fun LgBlockView(block: LgBlock, preview: (LgWidget) -> DashboardPreviewWidget?, data: LgData?, history: List<HistoryRecord>) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(FlowSpace.s8)) {
        block.caption?.let { Markdown(it) }
        val values = block.items.filterIsInstance<LgWidget.Value>()
        if (block.isRow && values.isNotEmpty()) ValueGrid(values, preview, data)
        block.items.filterNot { block.isRow && it is LgWidget.Value }.forEach { w -> LgWidgetView(w, preview(w), data, history) }
    }
}

@Composable
private fun LgWidgetView(w: LgWidget, p: DashboardPreviewWidget?, data: LgData?, history: List<HistoryRecord>) {
    when (w) {
        is LgWidget.Text -> Markdown(w.markdown)
        is LgWidget.Value -> ValueGrid(listOf(w), { p }, data)
        is LgWidget.Graph -> GraphCard(w, p, data)
        is LgWidget.Calendar -> CalendarCard(w, p, history, data?.zone ?: ZoneId.systemDefault())
        is LgWidget.Muscles -> MusclesCard(w, p)
        is LgWidget.Unknown -> Markdown("_${w.line}_")
    }
}

// ---------------------------------------------------------------- markdown

/** The Markdown a dashboard's text lines use: headings, **bold**, _italic_, `code`, [links](…), and lists. */
@Composable
fun Markdown(md: String, modifier: Modifier = Modifier, color: Color = Flow.colors.textPrimary) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        md.lines().filter { it.isNotBlank() }.forEach { line ->
            val t = line.trim()
            val heading = Regex("""^(#{1,6})\s+(.*)$""").matchEntire(t)
            when {
                heading != null -> {
                    val level = heading.groupValues[1].length
                    val style = when (level) { 1 -> Flow.type.titleLg; 2 -> Flow.type.titleMd; else -> Flow.type.headline }
                    Text(inline(heading.groupValues[2]), style = style, color = color, modifier = Modifier.padding(top = if (level <= 2) 8.dp else 4.dp))
                }
                t.startsWith("- ") || t.startsWith("* ") -> Text(inline("•  " + t.drop(2)), style = Flow.type.body, color = color)
                else -> Text(inline(t), style = Flow.type.bodyLg, color = color)
            }
        }
    }
}

fun inline(s: String): AnnotatedString = buildAnnotatedString {
    var i = 0
    val pattern = Regex("""\*\*(.+?)\*\*|__(.+?)__|\*(.+?)\*|_(.+?)_|`(.+?)`|\[(.+?)]\((.+?)\)""")
    pattern.findAll(s).forEach { m ->
        append(s.substring(i, m.range.first))
        val g = m.groupValues
        when {
            g[1].isNotEmpty() || g[2].isNotEmpty() -> withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(g[1].ifEmpty { g[2] }) }
            g[3].isNotEmpty() || g[4].isNotEmpty() -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { append(g[3].ifEmpty { g[4] }) }
            g[5].isNotEmpty() -> withStyle(SpanStyle(fontWeight = FontWeight.Medium)) { append(g[5]) }
            else -> append(g[6])
        }
        i = m.range.last + 1
    }
    append(s.substring(i))
}

// ---------------------------------------------------------------- value tiles

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ValueGrid(values: List<LgWidget.Value>, preview: (LgWidget) -> DashboardPreviewWidget?, data: LgData?) {
    val ms = MaterialTheme.colorScheme
    val tones = listOf(
        ms.primaryContainer to ms.onPrimaryContainer, ms.tertiaryContainer to ms.onTertiaryContainer,
        ms.secondaryContainer to ms.onSecondaryContainer, Flow.tones.rest.container to Flow.tones.rest.content,
    )
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        // Tiles at least ~160dp wide: two across on a phone, all four on a tablet or unfolded.
        val perRow = (maxWidth.value / 160f).toInt().coerceIn(1, values.size.coerceAtLeast(1))
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(FlowSpace.s8), verticalArrangement = Arrangement.spacedBy(FlowSpace.s8), maxItemsInEachRow = perRow) {
            values.forEachIndexed { i, v ->
                val (bg, fg) = tones[i % tones.size]
                ValueTile(v, preview(v), data, bg, fg, Modifier.weight(1f))
            }
            // Fill the last row so tiles keep the same width.
            repeat((perRow - values.size % perRow) % perRow) { Spacer(Modifier.weight(1f)) }
        }
    }
}

@Composable
private fun ValueTile(v: LgWidget.Value, p: DashboardPreviewWidget?, data: LgData?, bg: Color, fg: Color, modifier: Modifier) {
    val local: LgValueResult? = remember(v, data) { data?.let { runCatching { LiftographEval.value(v, it) }.getOrNull() } }
    val value = local?.value ?: p?.value
    val delta = if (local != null) local.delta else p?.delta
    val unit = p?.unit?.takeIf { it.isNotBlank() } ?: unitFor(v.series, data?.unit)
    Column(modifier.toneCard(FlowRadius.card, bg).padding(14.dp)) {
        Text(v.series.name ?: p?.name ?: "Value", style = Flow.type.label, color = fg.copy(alpha = 0.85f), maxLines = 2, overflow = TextOverflow.Ellipsis)
        Row(verticalAlignment = Alignment.Bottom) {
            Text(value?.let(::compact) ?: "—", style = Flow.type.display, color = fg, maxLines = 1)
            if (unit.isNotBlank() && value != null) Text(" $unit", style = Flow.type.label, color = fg.copy(alpha = 0.8f), modifier = Modifier.padding(bottom = 8.dp), maxLines = 1)
        }
        if (delta != null && v.compare != null) {
            val arrow = if (delta > 0) "▲" else if (delta < 0) "▼" else "="
            Text("$arrow ${compact(abs(delta))}${if (unit.isNotBlank()) " $unit" else ""} vs ${v.compare}", style = Flow.type.label, color = fg, maxLines = 1)
        }
        val trend = local?.trend.orEmpty()
        if (trend.size >= 2) {
            Spacer(Modifier.height(8.dp))
            Canvas(Modifier.fillMaxWidth().height(36.dp)) {
                val t0 = trend.first().t.toEpochMilli().toFloat()
                val t1 = max(trend.last().t.toEpochMilli().toFloat(), t0 + 1)
                val lo = trend.minOf { it.y }
                val hi = max(trend.maxOf { it.y }, lo + 1e-9)
                val path = Path()
                trend.forEachIndexed { i, pt ->
                    val x = (pt.t.toEpochMilli() - t0) / (t1 - t0) * size.width
                    val y = size.height - ((pt.y - lo) / (hi - lo)).toFloat() * size.height
                    if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                drawPath(path, fg, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round))
            }
        }
    }
}

private fun unitFor(s: LgSeries, unit: WeightUnit?): String {
    val src = s.source ?: return ""
    if (s.script != null) return ""
    return when (src.kind) {
        "stats" -> when (src.args.firstOrNull()) {
            "sleep" -> "h"; "calories" -> "kcal"; "protein" -> "g"; "bodyfat" -> "%"; "weight" -> unit?.suffix.orEmpty()
            else -> ""
        }
        "workout" -> when (s.y) { "duration" -> "min"; null, "volume" -> unit?.suffix.orEmpty(); else -> "" }
        else -> when (s.y) { "maxReps" -> "reps"; else -> unit?.suffix.orEmpty() }
    }
}

/** 6.4, 135.6, 2.3k, 21k, like the Liftosaur app. */
fun compact(v: Double): String = when {
    abs(v) >= 100_000 -> "${Weight.formatNumber((v / 1000).let { kotlin.math.round(it) })}k"
    abs(v) >= 1_000 -> "${Weight.formatNumber1(v / 1000)}k"
    abs(v) >= 100 -> Weight.formatNumber(kotlin.math.round(v))
    abs(v) >= 1 || v == 0.0 -> Weight.formatNumber1(v)
    else -> Weight.formatNumber(v) // ratios like 0.61 g/lb need the second decimal
}

// ---------------------------------------------------------------- graph

private val RANGES = listOf("1M" to LgDur(1, 'm'), "3M" to LgDur(3, 'm'), "6M" to LgDur(6, 'm'), "1Y" to LgDur(1, 'y'), "All" to LgDur.ALL)

@Composable
fun seriesColor(name: String?, index: Int): Color {
    val dark = Flow.colors.isDark
    fun c(d: Long, l: Long) = Color(if (dark) d else l)
    return when (name ?: listOf("purple", "orange", "green", "blue", "red", "gray")[index % 6]) {
        "red" -> c(0xFFFF8A80, 0xFFC62828)
        "green" -> c(0xFF7DDC9A, 0xFF1B6D35)
        "orange" -> c(0xFFFFB870, 0xFFB05C00)
        "blue" -> c(0xFF8AB4F8, 0xFF1A5FB4)
        "gray" -> c(0xFFAAA6B0, 0xFF5F6368)
        else -> c(0xFFB69DF8, 0xFF6A4BD6)
    }
}

private class Drawn(val s: LgSeries, val color: Color, val points: List<LgPoint>, val unit: String)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GraphCard(g: LgWidget.Graph, p: DashboardPreviewWidget?, data: LgData?) {
    val ms = MaterialTheme.colorScheme
    val c = Flow.colors
    val initial = RANGES.indexOfFirst { it.second == g.range }.takeIf { it >= 0 }
        ?: g.range?.let { r -> if (r.all) 4 else RANGES.indexOfFirst { (_, d) -> !d.all && days(d) >= days(r) }.takeIf { it >= 0 } ?: 4 } ?: 4
    var range by rememberSaveable(g) { mutableStateOf(initial) }
    val all = remember(g, data) {
        g.series.mapIndexed { i, s -> s to data?.let { runCatching { LiftographEval.series(s, it) }.getOrNull() } }
    }
    val colors = g.series.mapIndexed { i, s -> seriesColor(s.color, i) }
    val now = data?.now ?: Instant.now()
    val from: Instant? = RANGES[range].second.takeIf { !it.all }?.let { d -> data?.let { LiftographEval.minus(now, d, it) } }
    val drawn = all.mapIndexedNotNull { i, (s, pts) ->
        pts?.let { Drawn(s, colors[i], it.filter { pt -> from == null || pt.t.isAfter(from) }, unitFor(s, data?.unit)) }
    }

    Column(Modifier.fillMaxWidth().toneCard(FlowRadius.card, ms.surfaceContainer).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        g.caption?.let { Markdown(it) }
        // Legend
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            g.series.forEachIndexed { i, s ->
                Row(
                    Modifier.toneCard(FlowRadius.pill, colors[i].copy(alpha = 0.16f)).padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(10.dp).toneCard(FlowRadius.pill, colors[i]))
                    Spacer(Modifier.width(6.dp))
                    Text(s.name ?: "Series ${i + 1}", style = Flow.type.label, color = c.textPrimary, maxLines = 1)
                    if (s.axis == "right") Text("  right axis", style = Flow.type.caption, color = c.textSecondary)
                }
            }
        }
        if (drawn.isEmpty() || drawn.all { it.points.isEmpty() }) {
            // Couldn't evaluate here (or nothing in range): the server's summary.
            val summary = p?.series.orEmpty()
            Text(
                if (summary.isEmpty()) "No data in this range" else summary.joinToString("\n") { s ->
                    "${s.name ?: "Series"}: ${s.last?.y?.let(::compact) ?: "—"}${s.unit?.let { " $it" }.orEmpty()} · ${s.pointCount} points"
                },
                style = Flow.type.body, color = c.textSecondary,
            )
        } else {
            Chart(drawn, from, now)
            // Latest values, in each series' color.
            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Latest", style = Flow.type.label, color = c.textSecondary)
                drawn.forEach { d ->
                    d.points.lastOrNull()?.let { last ->
                        Text(
                            buildAnnotatedString {
                                append((d.s.name ?: "") + " ")
                                withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(compact(last.y) + if (d.unit.isNotBlank()) " ${d.unit}" else "") }
                            },
                            style = Flow.type.label, color = d.color,
                        )
                    }
                }
            }
        }
        FlowSegmented(RANGES.indices.map { it to RANGES[it].first }, range, { range = it })
    }
}

private fun days(d: LgDur): Int = when (d.unit) { 'd' -> d.n; 'w' -> d.n * 7; 'm' -> d.n * 30; 'y' -> d.n * 365; else -> Int.MAX_VALUE }

@Composable
private fun Chart(series: List<Drawn>, from: Instant?, now: Instant) {
    val c = Flow.colors
    val labelColor = c.textSecondary
    val grid = c.divider
    val dateFmt = remember { DateTimeFormatter.ofPattern("MMM d").withZone(ZoneId.systemDefault()) }
    val pts = series.flatMap { it.points }
    val t0 = (from ?: pts.minOfOrNull { it.t } ?: now).toEpochMilli().toDouble()
    val t1 = max(now.toEpochMilli().toDouble(), t0 + 1)
    val left = series.filter { it.s.axis != "right" }
    val right = series.filter { it.s.axis == "right" }

    fun bounds(ss: List<Drawn>): Pair<Double, Double>? {
        val ys = ss.flatMap { it.points.map { p -> p.y } }
        if (ys.isEmpty()) return null
        val bars = ss.any { it.s.mark == "bars" }
        var lo = if (bars) min(0.0, ys.min()) else ys.min()
        var hi = ys.max()
        if (hi - lo < 1e-9) { hi += 1; if (!bars) lo -= 1 }
        val pad = (hi - lo) * 0.08
        return (if (bars || lo >= 0 && lo - pad < 0) max(0.0, lo - if (bars) 0.0 else pad) else lo - pad) to hi + pad
    }
    val lb = bounds(left)
    val rb = bounds(right)
    val axisLabels = Flow.type.caption

    Column {
        Row {
            // Left axis labels
            lb?.let { (lo, hi) -> AxisLabels(lo, hi, axisLabels, labelColor) }
            Canvas(Modifier.weight(1f).height(200.dp).padding(horizontal = 4.dp)) {
                val w = size.width
                val h = size.height
                for (k in 0..4) {
                    val y = h * k / 4f
                    drawLine(grid, Offset(0f, y), Offset(w, y), strokeWidth = 1f)
                }
                fun x(t: Instant) = ((t.toEpochMilli() - t0) / (t1 - t0) * w).toFloat()
                series.forEach { d ->
                    val (lo, hi) = (if (d.s.axis == "right") rb else lb) ?: return@forEach
                    fun y(v: Double) = (h - (v - lo) / (hi - lo) * h).toFloat()
                    when (d.s.mark) {
                        "bars" -> {
                            val xs = d.points.map { x(it.t) }
                            val gap = xs.zipWithNext { a, b -> b - a }.filter { it > 0 }.minOrNull() ?: (w / 8)
                            val bw = (gap * 0.72f).coerceIn(3.dp.toPx(), 28.dp.toPx())
                            d.points.forEach { p ->
                                val top = y(max(p.y, lo))
                                drawRoundRect(d.color, Offset(x(p.t) - bw / 2, top), Size(bw, y(max(lo, 0.0)) - top), CornerRadius(bw / 4))
                            }
                        }
                        "dots" -> d.points.forEach { p -> drawCircle(d.color, 3.5.dp.toPx(), Offset(x(p.t), y(p.y))) }
                        else -> {
                            val path = Path()
                            d.points.forEachIndexed { i, p -> if (i == 0) path.moveTo(x(p.t), y(p.y)) else path.lineTo(x(p.t), y(p.y)) }
                            drawPath(path, d.color, style = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round))
                            if (d.points.size == 1) drawCircle(d.color, 3.dp.toPx(), Offset(x(d.points[0].t), y(d.points[0].y)))
                        }
                    }
                }
            }
            rb?.let { (lo, hi) -> AxisLabels(lo, hi, axisLabels, labelColor) }
        }
        // Dates under the chart: start, middle, end.
        Row(Modifier.fillMaxWidth().padding(horizontal = 36.dp)) {
            listOf(0.0, 0.5, 1.0).forEachIndexed { i, f ->
                Text(
                    dateFmt.format(Instant.ofEpochMilli((t0 + (t1 - t0) * f).toLong())), style = axisLabels, color = labelColor,
                    modifier = Modifier.weight(1f), textAlign = when (i) { 0 -> androidx.compose.ui.text.style.TextAlign.Start; 1 -> androidx.compose.ui.text.style.TextAlign.Center; else -> androidx.compose.ui.text.style.TextAlign.End },
                )
            }
        }
    }
}

@Composable
private fun AxisLabels(lo: Double, hi: Double, style: androidx.compose.ui.text.TextStyle, color: Color) {
    Column(Modifier.height(200.dp).width(36.dp), verticalArrangement = Arrangement.SpaceBetween) {
        for (k in 4 downTo 0) Text(compact(lo + (hi - lo) * k / 4), style = style, color = color, maxLines = 1)
    }
}

// ---------------------------------------------------------------- calendar & muscles

@Composable
private fun CalendarCard(w: LgWidget.Calendar, p: DashboardPreviewWidget?, history: List<HistoryRecord>, zone: ZoneId) {
    val ms = MaterialTheme.colorScheme
    val c = Flow.colors
    val today = LocalDate.now(zone)
    val span = when (val r = w.range ?: LgDur(3, 'm')) { else -> if (r.all) 365L else days(r).toLong() }
    val start = today.minusDays(span - 1).let { it.minusDays(((it.dayOfWeek.value + 6) % 7).toLong()) }
    val trained = remember(history) { history.mapNotNull { it.date?.atZone(zone)?.toLocalDate() }.toSet() }
    val weeks = (ChronoUnit.DAYS.between(start, today) / 7 + 1).toInt()
    Column(Modifier.fillMaxWidth().toneCard(FlowRadius.card, ms.surfaceContainer).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        w.caption?.let { Markdown(it) }
        val total = trained.count { !it.isBefore(start) && !it.isAfter(today) }
        Text(
            listOfNotNull("$total workouts", p?.streakWeeks?.takeIf { it > 0 }?.let { "$it-week streak" }).joinToString(" · "),
            style = Flow.type.headline, color = c.textPrimary,
        )
        Canvas(Modifier.fillMaxWidth().aspectRatio(weeks / 7f)) {
            val cell = min(size.width / weeks, size.height / 7)
            val pad = cell * 0.18f
            for (wk in 0 until weeks) for (d in 0 until 7) {
                val day = start.plusDays((wk * 7 + d).toLong())
                if (day.isAfter(today)) continue
                val on = day in trained
                drawRoundRect(
                    if (on) ms.primary else ms.surfaceContainerHighest,
                    Offset(wk * cell + pad / 2, d * cell + pad / 2), Size(cell - pad, cell - pad), CornerRadius((cell - pad) / 4),
                )
            }
        }
    }
}

@Composable
private fun MusclesCard(w: LgWidget.Muscles, p: DashboardPreviewWidget?) {
    val ms = MaterialTheme.colorScheme
    val c = Flow.colors
    val groups = p?.groups.orEmpty()
    val maxSets = groups.maxOfOrNull { it.sets }?.takeIf { it > 0 } ?: 1.0
    Column(Modifier.fillMaxWidth().toneCard(FlowRadius.card, ms.surfaceContainer).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        w.caption?.let { Markdown(it) }
        Text("Sets per week", style = Flow.type.headline, color = c.textPrimary)
        if (groups.isEmpty()) Text("No muscle sets in this window.", style = Flow.type.body, color = c.textSecondary)
        groups.forEachIndexed { i, g ->
            Column {
                Row(Modifier.fillMaxWidth()) {
                    Text(g.name.ifBlank { g.key }, style = Flow.type.body, color = c.textPrimary, modifier = Modifier.weight(1f))
                    Text(Weight.formatNumber1(g.sets), style = Flow.type.label, color = c.textSecondary)
                }
                Box(Modifier.fillMaxWidth().height(8.dp).toneCard(FlowRadius.pill, ms.surfaceContainerHighest)) {
                    Box(Modifier.fillMaxWidth((g.sets / maxSets).toFloat().coerceIn(0.03f, 1f)).height(8.dp).toneCard(FlowRadius.pill, seriesColor(null, i)))
                }
            }
        }
    }
}
