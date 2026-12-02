package app.liftodroid.ui.report

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.liftodroid.report.ExerciseReport
import app.liftodroid.report.SessionReport
import app.liftodroid.report.SessionReports
import app.liftodroid.report.SetRow
import app.liftodroid.ui.components.FlowButton
import app.liftodroid.ui.components.FlowButtonStyle
import app.liftodroid.ui.components.FlowTonalIconButton
import app.liftodroid.ui.components.flowCard
import app.liftodroid.ui.theme.Flow
import app.liftodroid.ui.theme.FlowRadius
import app.liftodroid.ui.theme.FlowSpace

@Composable
private fun zoneColors(): List<Color> {
    val c = Flow.colors
    return listOf(c.textTertiary, c.rest, c.success, c.warning, c.danger)
}

/**
 * Companion mode, phase D: the session report. Heart rate over the workout with each set marked, time in zones, and per
 * lift each set's bar speed (a bar per rep), velocity loss and heart rate, how fast you recovered, and a load–speed
 * line with the max it points to.
 */
@Composable
fun SessionReportScreen(report: SessionReport, maxHr: Int, onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    val c = Flow.colors
    val clipboard = LocalClipboardManager.current
    Box(Modifier.fillMaxSize().background(c.bgBase).windowInsetsPadding(WindowInsets.safeDrawing).testTag("session_report")) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(FlowSpace.screenMargin),
            verticalArrangement = Arrangement.spacedBy(FlowSpace.s12),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                FlowTonalIconButton(Icons.Rounded.Close, "Close report", onClose, size = 44.dp)
                Spacer(Modifier.width(FlowSpace.s12))
                Text("Session report", style = Flow.type.titleLg, color = c.textPrimary, modifier = Modifier.weight(1f))
            }
            if (report.highlights.isNotEmpty()) {
                Column(Modifier.fillMaxWidth().flowCard(FlowRadius.card).padding(FlowSpace.s16), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Highlights", style = Flow.type.label, color = c.accent)
                    report.highlights.forEach { Text("• $it", style = Flow.type.body, color = c.textPrimary) }
                    Spacer(Modifier.height(4.dp))
                    FlowButton("Copy highlights", { clipboard.setText(AnnotatedString(report.highlights.joinToString("\n"))) },
                        style = FlowButtonStyle.Tonal, height = 44.dp)
                }
            }
            if (report.hasHeartRate) HeartCard(report, maxHr)
            report.exercises.filter { e -> e.sets.any { it.best != null || it.avgHr != null } }.forEach { ExerciseCard(it) }
            if (report.isEmpty) {
                Text("Nothing measured in this workout. Wear the LiftoDroid watch, or turn on the rep counter, to see speed and heart rate here.",
                    style = Flow.type.body, color = c.textSecondary)
            }
        }
    }
}

@Composable
private fun HeartCard(r: SessionReport, maxHr: Int) {
    val c = Flow.colors
    val zc = zoneColors()
    val setShade = c.accent.copy(alpha = 0.16f)
    val grid = c.divider
    Column(Modifier.fillMaxWidth().flowCard(FlowRadius.card).padding(FlowSpace.s16)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Heart rate", style = Flow.type.label, color = c.textPrimary, modifier = Modifier.weight(1f))
            Text("avg ${r.avgHr ?: "–"} · max ${r.maxHr ?: "–"}", style = Flow.type.caption, color = c.textSecondary)
        }
        Spacer(Modifier.height(FlowSpace.s8))
        val sets = r.exercises.flatMap { it.sets }
        Canvas(Modifier.fillMaxWidth().height(160.dp).semantics { contentDescription = "Heart rate over the workout, sets shaded" }) {
            val t0 = r.hr.first().t; val t1 = r.hr.last().t
            val span = (t1 - t0).coerceAtLeast(1).toFloat()
            val lo = maxHr * 0.4f; val hi = maxHr.toFloat()
            fun x(t: Long) = (t - t0) / span * size.width
            fun y(b: Int) = size.height * (1f - ((b - lo) / (hi - lo)).coerceIn(0f, 1f))
            sets.forEach { s -> val a = x(s.start).coerceAtLeast(0f); val b = x(s.end).coerceAtMost(size.width); if (b > a) drawRect(setShade, Offset(a, 0f), Size(b - a, size.height)) }
            listOf(0.6f, 0.7f, 0.8f, 0.9f).forEach { f -> val yy = y((maxHr * f).toInt()); drawLine(grid, Offset(0f, yy), Offset(size.width, yy), 1f) }
            r.hr.zipWithNext().forEach { (a, b) ->
                if (b.t - a.t > 60_000) return@forEach
                drawLine(zc[SessionReports.zoneOf(b.bpm, maxHr) - 1], Offset(x(a.t), y(a.bpm)), Offset(x(b.t), y(b.bpm)), 2.5.dp.toPx(), StrokeCap.Round)
            }
        }
        Spacer(Modifier.height(FlowSpace.s12))
        // Time in zones as one stacked bar.
        val total = r.zoneMinutes.sum().coerceAtLeast(0.001)
        Canvas(Modifier.fillMaxWidth().height(14.dp).semantics {
            contentDescription = "Time in zones: " + r.zoneMinutes.mapIndexed { i, m -> "zone ${i + 1} ${m.toInt()} minutes" }.joinToString(", ")
        }) {
            var x0 = 0f
            r.zoneMinutes.forEachIndexed { i, m ->
                val w = (m / total).toFloat() * size.width
                if (w > 0f) drawRect(zc[i], Offset(x0, 0f), Size(w, size.height))
                x0 += w
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            r.zoneMinutes.forEachIndexed { i, m -> Text("Z${i + 1} ${m.toInt()}m", style = Flow.type.caption, color = zc[i]) }
        }
    }
}

@Composable
private fun ExerciseCard(e: ExerciseReport) {
    val c = Flow.colors
    Column(Modifier.fillMaxWidth().flowCard(FlowRadius.card).padding(FlowSpace.s16), verticalArrangement = Arrangement.spacedBy(FlowSpace.s8)) {
        Text(e.name, style = Flow.type.headline, color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        e.sets.forEach { SetLine(it) }
        e.fatiguePct?.let {
            Text(
                if (it > 0) "First rep $it% slower by the last set at the same weight" else "No slowdown across sets at the same weight",
                style = Flow.type.caption, color = if (it >= 15) c.warning else c.textSecondary,
            )
        }
        e.profile?.let { lv ->
            Spacer(Modifier.height(4.dp))
            Text("Load and speed", style = Flow.type.label, color = c.textPrimary)
            val line = c.chartSeries; val dot = c.accent; val mvt = c.danger.copy(alpha = 0.6f)
            Canvas(Modifier.fillMaxWidth().height(120.dp).semantics { contentDescription = "Load against bar speed for ${e.name}" }) {
                val xs = lv.points.map { it.first } + listOfNotNull(lv.e1rm?.value)
                val xMin = xs.min() * 0.9; val xMax = xs.max() * 1.05
                val yMax = (lv.points.maxOf { it.second } * 1.15).coerceAtLeast(lv.mvt * 1.5)
                fun x(w: Double) = ((w - xMin) / (xMax - xMin) * size.width).toFloat()
                fun y(v: Double) = (size.height * (1 - (v / yMax).coerceIn(0.0, 1.0))).toFloat()
                drawLine(mvt, Offset(0f, y(lv.mvt)), Offset(size.width, y(lv.mvt)), 1.5f)
                drawLine(line, Offset(x(xMin), y(lv.intercept + lv.slope * xMin)), Offset(x(xMax), y(lv.intercept + lv.slope * xMax)), 2.dp.toPx(), StrokeCap.Round)
                lv.points.forEach { (w, v) -> drawCircle(dot, 5.dp.toPx(), Offset(x(w), y(v))) }
                lv.e1rm?.let { drawCircle(mvt, 6.dp.toPx(), Offset(x(it.value), y(lv.mvt)), style = Stroke(2.dp.toPx())) }
            }
            Text(
                lv.e1rm?.let { "Points to about ${it.display()} for one rep (where speed drops to ${"%.2f".format(lv.mvt)} m/s)" }
                    ?: "Speed didn't fall with load enough to point to a max yet",
                style = Flow.type.caption, color = c.textSecondary,
            )
        }
    }
}

@Composable
private fun SetLine(s: SetRow) {
    val c = Flow.colors
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.width(96.dp)) {
            Text(listOfNotNull(s.reps?.let { "$it" }, s.weight?.display()).joinToString(" × "), style = Flow.type.label,
                color = if (s.isWarmup) c.textSecondary else c.textPrimary, maxLines = 1)
            if (s.isWarmup) Text("warm-up", style = Flow.type.caption, color = c.textTertiary)
        }
        // One bar per rep, scaled to this set's fastest; amber once a rep is 20 % or more slower.
        val best = s.best
        if (best != null && s.speeds.isNotEmpty()) {
            val bar = c.accent; val slow = c.warning
            Canvas(Modifier.weight(1f).height(28.dp).padding(horizontal = 6.dp).semantics {
                contentDescription = "${s.speeds.size} reps, best ${"%.2f".format(best)} metres per second" + (s.lossPct?.let { ", loss $it percent" } ?: "")
            }) {
                val n = s.speeds.size; val gap = 3.dp.toPx()
                val w = ((size.width - gap * (n - 1)) / n).coerceIn(2f, 18.dp.toPx())
                s.speeds.forEachIndexed { i, v ->
                    val h = v / best * size.height
                    drawRoundRect(if (v / best <= 0.8f) slow else bar, Offset(i * (w + gap), size.height - h), Size(w, h), CornerRadius(w / 3))
                }
            }
        } else Spacer(Modifier.weight(1f))
        Column(horizontalAlignment = Alignment.End) {
            Text(best?.let { "%.2f m/s".format(it) } ?: "", style = Flow.type.label, color = c.textPrimary)
            val meta = listOfNotNull(s.lossPct?.let { "−$it%" }, s.peakHr?.let { "♥ $it" }, s.recovery?.let { "↓$it" }).joinToString("  ")
            if (meta.isNotEmpty()) Text(meta, style = Flow.type.caption, color = c.textSecondary)
        }
    }
}

/** The card on the workout summary that opens the report. */
@Composable
fun SessionReportTeaser(report: SessionReport, onOpen: () -> Unit) {
    val c = Flow.colors
    Column(Modifier.fillMaxWidth().flowCard(FlowRadius.card).padding(FlowSpace.s16), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Session report", style = Flow.type.label, color = c.accent)
        report.highlights.take(3).forEach { Text(it, style = Flow.type.body, color = c.textPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis) }
        FlowButton("Open report", onOpen, style = FlowButtonStyle.Tonal, height = 44.dp, modifier = Modifier.testTag("open_session_report"))
    }
}
