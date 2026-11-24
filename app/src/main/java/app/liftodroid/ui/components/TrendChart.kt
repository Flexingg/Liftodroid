package app.liftodroid.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.liftodroid.domain.ProgressPoint
import app.liftodroid.domain.Weight
import app.liftodroid.ui.theme.Flow
import app.liftodroid.ui.theme.FlowRadius
import app.liftodroid.ui.theme.FlowSpace
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.abs

enum class TrendStyle { Line, Bars }

enum class ChartRange(val label: String, val days: Long?) {
    M1("1M", 30L),
    M3("3M", 90L),
    M6("6M", 180L),
    Y1("1Y", 365L),
    ALL("All", null),
}

data class TrendSeries(
    val label: String,
    val points: List<ProgressPoint>,
    val color: Color,
    val style: TrendStyle = TrendStyle.Line,
)

private fun filterRange(points: List<ProgressPoint>, range: ChartRange, anchor: Instant?): List<ProgressPoint> {
    val days = range.days ?: return points
    val end = anchor ?: return points
    val cutoff = end.minusSeconds(days * 86_400L)
    return points.filter { !it.at.isBefore(cutoff) }
}

/**
 * One series, one axis. Line for continuous trends (e1RM, bodyweight), bars for per-session totals
 * (volume). Recessive grid, 2dp line, 4dp rounded bar ends, direct label on the latest point only.
 * Scrub with a finger: a crosshair snaps to the nearest session with a readout above the plot and a
 * detent tick per point crossed, the touch analogue of a hover tooltip.
 */
@Composable
fun TrendChart(
    points: List<ProgressPoint>,
    unitLabel: String,
    modifier: Modifier = Modifier,
    style: TrendStyle = TrendStyle.Line,
    showRangePills: Boolean = false,
    onOpenWorkout: ((Long) -> Unit)? = null,
) {
    val c = Flow.colors
    val haptic = LocalHapticFeedback.current
    var range by remember(points) { mutableStateOf(ChartRange.ALL) }
    val filtered = remember(points, range) {
        if (!showRangePills || range == ChartRange.ALL) points
        else filterRange(points, range, points.maxOfOrNull { it.at })
    }
    var scrub by remember(filtered) { mutableStateOf<Int?>(null) }
    var pinnedWorkoutId by remember(filtered) { mutableStateOf<Long?>(null) }
    val fmt = remember { DateTimeFormatter.ofPattern("d MMM yyyy").withZone(ZoneId.systemDefault()) }

    if (points.size < 2) {
        Text("Log a few more sessions to see a trend.", style = Flow.type.body, color = c.textSecondary, modifier = modifier.padding(vertical = 24.dp))
        return
    }

    Column(modifier) {
        if (filtered.size < 2) {
            Text(
                "Not enough sessions in ${range.label} to plot a trend.",
                style = Flow.type.body,
                color = c.textSecondary,
                modifier = Modifier.padding(vertical = 24.dp),
            )
        } else {
            val shown = scrub?.let { filtered.getOrNull(it) } ?: filtered.last()
            val minV = filtered.minOf { it.value }.let { if (style == TrendStyle.Bars) 0.0 else it }
            val maxV = filtered.maxOf { it.value }
            val span = (maxV - minV).takeIf { it > 0 } ?: 1.0
            val activeWorkoutId = shown.workoutId ?: pinnedWorkoutId

            // Readout: text tokens only, never the series colour.
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("${Weight.formatNumber1(shown.value)} $unitLabel", style = Flow.type.titleMd, color = c.textPrimary)
                Spacer(Modifier.padding(start = 8.dp))
                Text(fmt.format(shown.at), style = Flow.type.label, color = c.textSecondary, modifier = Modifier.weight(1f))
                if (activeWorkoutId != null && onOpenWorkout != null) {
                    WorkoutJumpChip { onOpenWorkout(activeWorkoutId) }
                }
            }
            Spacer(Modifier.height(8.dp))
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(180.dp)
                    .semantics {
                        contentDescription = "Trend from ${Weight.formatNumber(filtered.first().value)} to ${Weight.formatNumber(filtered.last().value)} $unitLabel over ${filtered.size} sessions"
                    }
                    .pointerInput(filtered) {
                        fun indexAt(x: Float) = ((x / size.width) * (filtered.size - 1)).toInt().coerceIn(0, filtered.lastIndex)
                        detectTapGestures(onPress = {
                            val idx = indexAt(it.x)
                            scrub = idx
                            pinnedWorkoutId = filtered[idx].workoutId
                            tryAwaitRelease()
                            scrub = null
                        })
                    }
                    .pointerInput(filtered) {
                        fun indexAt(x: Float) = (((x / size.width) * (filtered.size - 1)) + 0.5f).toInt().coerceIn(0, filtered.lastIndex)
                        detectDragGestures(onDragEnd = { scrub = null }, onDragCancel = { scrub = null }) { change, _ ->
                            val i = indexAt(change.position.x)
                            if (i != scrub) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            scrub = i
                            pinnedWorkoutId = filtered[i].workoutId
                        }
                    },
            ) {
                Canvas(Modifier.fillMaxWidth().height(180.dp)) {
                    val pad = 8.dp.toPx()
                    val w = size.width
                    val h = size.height - pad * 2
                    fun x(i: Int) = if (filtered.size == 1) w / 2 else i * w / (filtered.size - 1)
                    fun y(v: Double) = pad + (h - ((v - minV) / span * h)).toFloat()

                    // Recessive grid: three hairlines.
                    repeat(3) { g ->
                        val gy = pad + h * g / 2f
                        drawLine(c.divider, Offset(0f, gy), Offset(w, gy), 1.dp.toPx())
                    }

                    when (style) {
                        TrendStyle.Line -> {
                            val line = Path().apply {
                                filtered.forEachIndexed { i, p -> if (i == 0) moveTo(x(i), y(p.value)) else lineTo(x(i), y(p.value)) }
                            }
                            val area = Path().apply {
                                addPath(line)
                                lineTo(x(filtered.lastIndex), size.height)
                                lineTo(0f, size.height)
                                close()
                            }
                            drawPath(area, Brush.verticalGradient(listOf(c.chartSeries.copy(alpha = 0.22f), Color.Transparent)))
                            drawPath(line, c.chartSeries, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                            // Luminous latest point: light marks "now".
                            val last = Offset(x(filtered.lastIndex), y(filtered.last().value))
                            drawCircle(Brush.radialGradient(listOf(c.chartSeries.copy(alpha = 0.45f), Color.Transparent), last, 16.dp.toPx()), 16.dp.toPx(), last)
                            drawCircle(c.surfaceSolid, 6.dp.toPx(), last)
                            drawCircle(c.chartSeries, 4.dp.toPx(), last)
                        }
                        TrendStyle.Bars -> {
                            val slot = w / filtered.size
                            val bw = (slot - 2.dp.toPx()).coerceAtLeast(2.dp.toPx())
                            filtered.forEachIndexed { i, p ->
                                val top = y(p.value)
                                drawRoundRect(
                                    if (scrub == null || scrub == i) c.chartSeries else c.chartSeries.copy(alpha = 0.35f),
                                    Offset(i * slot + 1.dp.toPx(), top), Size(bw, size.height - pad - top),
                                    CornerRadius(minOf(4.dp.toPx(), bw / 2)),
                                )
                            }
                        }
                    }

                    scrub?.let { i ->
                        if (i in filtered.indices) {
                            val sx = if (style == TrendStyle.Bars) (i + 0.5f) * w / filtered.size else x(i)
                            drawLine(c.textTertiary, Offset(sx, 0f), Offset(sx, size.height), 1.dp.toPx())
                            if (style == TrendStyle.Line) {
                                val sp = Offset(sx, y(filtered[i].value))
                                drawCircle(c.surfaceSolid, 7.dp.toPx(), sp)
                                drawCircle(c.chartSeries, 5.dp.toPx(), sp)
                            }
                        }
                    }
                }
            }
        }
        if (showRangePills) {
            Spacer(Modifier.height(FlowSpace.s12))
            ChartRangePills(selected = range, onSelect = { range = it })
        }
    }
}

/**
 * Multi-series trend chart with interactive legend toggles, shared time/value axes over a selectable
 * [ChartRange], and finger-scrubbing readout with optional workout jump.
 */
@Composable
fun MultiTrendChart(
    series: List<TrendSeries>,
    unit: String,
    modifier: Modifier = Modifier,
    showRangePills: Boolean = true,
    onOpenWorkout: ((Long) -> Unit)? = null,
) {
    val c = Flow.colors
    val haptic = LocalHapticFeedback.current
    val fmt = remember { DateTimeFormatter.ofPattern("d MMM yyyy").withZone(ZoneId.systemDefault()) }

    val nonEmpty = remember(series) { series.filter { it.points.isNotEmpty() } }
    if (nonEmpty.isEmpty() || nonEmpty.all { it.points.size < 2 }) {
        Text(
            "Log a few more sessions to see a trend.",
            style = Flow.type.body,
            color = c.textSecondary,
            modifier = modifier.padding(vertical = 24.dp),
        )
        return
    }

    val visibleFlags = remember(series.map { it.label }) {
        mutableStateListOf<Boolean>().apply { repeat(series.size) { add(true) } }
    }
    var range by remember(series) { mutableStateOf(ChartRange.ALL) }

    val anchor = remember(series) { series.flatMap { it.points }.maxOfOrNull { it.at } }
    val visibleSeries = remember(series, visibleFlags.toList(), range, anchor) {
        series.mapIndexedNotNull { idx, s ->
            if (!visibleFlags.getOrElse(idx) { true }) null
            else {
                val pts = filterRange(s.points, range, anchor).sortedBy { it.at }
                if (pts.isEmpty()) null else s.copy(points = pts)
            }
        }
    }

    val allDates = remember(visibleSeries) {
        visibleSeries.flatMap { s -> s.points.map { it.at } }.distinct().sorted()
    }
    var scrubDate by remember(allDates, range) { mutableStateOf<Instant?>(null) }
    var pinnedWorkoutId by remember(allDates, range) { mutableStateOf<Long?>(null) }

    Column(modifier) {
        // Interactive legend chips (at least 1 must remain visible)
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(FlowSpace.s8),
        ) {
            series.forEachIndexed { idx, s ->
                val isOn = visibleFlags.getOrElse(idx) { true }
                val visibleCount = visibleFlags.count { it }
                Box(
                    Modifier
                        .clip(FlowRadius.pill)
                        .background(if (isOn) s.color.copy(alpha = 0.16f) else c.divider.copy(alpha = 0.4f))
                        .border(1.dp, if (isOn) s.color.copy(alpha = 0.55f) else c.divider, FlowRadius.pill)
                        .clickable {
                            if (isOn && visibleCount <= 1) return@clickable
                            if (idx < visibleFlags.size) visibleFlags[idx] = !isOn
                        }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(if (isOn) s.color else c.textTertiary),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            s.label,
                            style = Flow.type.caption,
                            color = if (isOn) c.textPrimary else c.textTertiary,
                            maxLines = 1,
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(FlowSpace.s12))

        if (allDates.size < 2 || visibleSeries.all { it.points.size < 2 }) {
            Text(
                "Not enough sessions in ${range.label} to plot a trend.",
                style = Flow.type.body,
                color = c.textSecondary,
                modifier = Modifier.padding(vertical = 24.dp),
            )
        } else {
            val activeDate = scrubDate ?: allDates.last()
            val readoutPoints = visibleSeries.mapNotNull { s ->
                val pt = s.points.minByOrNull { abs(it.at.toEpochMilli() - activeDate.toEpochMilli()) }
                pt?.let { s to it }
            }
            val activeWorkoutId = readoutPoints.firstNotNullOfOrNull { it.second.workoutId } ?: pinnedWorkoutId

            // Readout row
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(fmt.format(activeDate), style = Flow.type.caption, color = c.textSecondary)
                    Row(
                        Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(FlowSpace.s12),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        readoutPoints.forEach { (s, pt) ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(7.dp).clip(CircleShape).background(s.color))
                                Spacer(Modifier.width(5.dp))
                                Text(
                                    "${Weight.formatNumber1(pt.value)} $unit",
                                    style = Flow.type.headline,
                                    color = c.textPrimary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
                if (activeWorkoutId != null && onOpenWorkout != null) {
                    Spacer(Modifier.width(FlowSpace.s8))
                    WorkoutJumpChip { onOpenWorkout(activeWorkoutId) }
                }
            }

            Spacer(Modifier.height(8.dp))

            val allValues = visibleSeries.flatMap { s -> s.points.map { it.value } }
            val hasBars = visibleSeries.any { it.style == TrendStyle.Bars }
            val minV = allValues.minOrNull()?.let { if (hasBars) minOf(0.0, it) else it } ?: 0.0
            val maxV = allValues.maxOrNull() ?: 1.0
            val span = (maxV - minV).takeIf { it > 0.0 } ?: 1.0

            val minT = allDates.first().toEpochMilli()
            val maxT = allDates.last().toEpochMilli()
            val tSpan = (maxT - minT).takeIf { it > 0L } ?: 1L

            Box(
                Modifier
                    .fillMaxWidth()
                    .height(190.dp)
                    .semantics {
                        contentDescription = "Multi-series chart with ${visibleSeries.size} visible series over ${allDates.size} sessions"
                    }
                    .pointerInput(allDates, visibleSeries) {
                        fun nearestDate(x: Float): Instant {
                            val frac = (x / size.width).coerceIn(0f, 1f)
                            val targetMs = minT + (frac * tSpan).toLong()
                            return allDates.minBy { abs(it.toEpochMilli() - targetMs) }
                        }
                        detectTapGestures(onPress = {
                            val d = nearestDate(it.x)
                            scrubDate = d
                            pinnedWorkoutId = visibleSeries.firstNotNullOfOrNull { s ->
                                s.points.firstOrNull { p -> p.at == d }?.workoutId
                            }
                            tryAwaitRelease()
                            scrubDate = null
                        })
                    }
                    .pointerInput(allDates, visibleSeries) {
                        fun nearestDate(x: Float): Instant {
                            val frac = (x / size.width).coerceIn(0f, 1f)
                            val targetMs = minT + (frac * tSpan).toLong()
                            return allDates.minBy { abs(it.toEpochMilli() - targetMs) }
                        }
                        detectDragGestures(onDragEnd = { scrubDate = null }, onDragCancel = { scrubDate = null }) { change, _ ->
                            val d = nearestDate(change.position.x)
                            if (d != scrubDate) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            scrubDate = d
                            pinnedWorkoutId = visibleSeries.firstNotNullOfOrNull { s ->
                                s.points.firstOrNull { p -> p.at == d }?.workoutId
                            }
                        }
                    },
            ) {
                Canvas(Modifier.fillMaxWidth().height(190.dp)) {
                    val pad = 8.dp.toPx()
                    val w = size.width
                    val h = size.height - pad * 2
                    fun x(t: Instant): Float = ((t.toEpochMilli() - minT).toFloat() / tSpan.toFloat()) * w
                    fun y(v: Double): Float = pad + (h - ((v - minV) / span * h)).toFloat()

                    repeat(3) { g ->
                        val gy = pad + h * g / 2f
                        drawLine(c.divider, Offset(0f, gy), Offset(w, gy), 1.dp.toPx())
                    }

                    visibleSeries.forEach { s ->
                        val pts = s.points
                        when (s.style) {
                            TrendStyle.Bars -> {
                                val slot = w / pts.size.coerceAtLeast(1)
                                val bw = (slot * 0.65f).coerceIn(3.dp.toPx(), 18.dp.toPx())
                                pts.forEach { p ->
                                    val px = x(p.at) - bw / 2f
                                    val top = y(p.value)
                                    val alpha = if (scrubDate == null || p.at == scrubDate) 0.75f else 0.30f
                                    drawRoundRect(
                                        s.color.copy(alpha = alpha),
                                        Offset(px.coerceIn(0f, (w - bw).coerceAtLeast(0f)), top),
                                        Size(bw, (size.height - pad - top).coerceAtLeast(1f)),
                                        CornerRadius(minOf(4.dp.toPx(), bw / 2f)),
                                    )
                                }
                            }
                            TrendStyle.Line -> {
                                val line = Path().apply {
                                    pts.forEachIndexed { i, p ->
                                        val px = x(p.at)
                                        val py = y(p.value)
                                        if (i == 0) moveTo(px, py) else lineTo(px, py)
                                    }
                                }
                                if (visibleSeries.size == 1) {
                                    val area = Path().apply {
                                        addPath(line)
                                        lineTo(x(pts.last().at), size.height)
                                        lineTo(x(pts.first().at), size.height)
                                        close()
                                    }
                                    drawPath(area, Brush.verticalGradient(listOf(s.color.copy(alpha = 0.22f), Color.Transparent)))
                                }
                                drawPath(line, s.color, style = Stroke(2.2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                                val last = Offset(x(pts.last().at), y(pts.last().value))
                                drawCircle(c.surfaceSolid, 5.dp.toPx(), last)
                                drawCircle(s.color, 3.5.dp.toPx(), last)
                            }
                        }
                    }

                    scrubDate?.let { sd ->
                        val sx = x(sd)
                        drawLine(c.textTertiary, Offset(sx, 0f), Offset(sx, size.height), 1.dp.toPx())
                        visibleSeries.forEach { s ->
                            val pt = s.points.minByOrNull { abs(it.at.toEpochMilli() - sd.toEpochMilli()) } ?: return@forEach
                            val sp = Offset(x(pt.at), y(pt.value))
                            drawCircle(c.surfaceSolid, 6.5.dp.toPx(), sp)
                            drawCircle(s.color, 4.5.dp.toPx(), sp)
                        }
                    }
                }
            }
        }

        if (showRangePills) {
            Spacer(Modifier.height(FlowSpace.s12))
            ChartRangePills(selected = range, onSelect = { range = it })
        }
    }
}

@Composable
private fun ChartRangePills(selected: ChartRange, onSelect: (ChartRange) -> Unit) {
    val c = Flow.colors
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(FlowSpace.s8),
    ) {
        ChartRange.entries.forEach { r ->
            val on = r == selected
            Box(
                Modifier
                    .weight(1f)
                    .clip(FlowRadius.pill)
                    .background(if (on) c.accent else c.accent.copy(alpha = 0.10f))
                    .clickable { onSelect(r) }
                    .padding(vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    r.label,
                    style = Flow.type.caption,
                    color = if (on) c.onAccent else c.textSecondary,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun WorkoutJumpChip(onClick: () -> Unit) {
    val c = Flow.colors
    Box(
        Modifier
            .clip(FlowRadius.pill)
            .background(c.accent.copy(alpha = 0.14f))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp),
    ) {
        Text("Workout →", style = Flow.type.caption, color = c.accent, maxLines = 1)
    }
}

