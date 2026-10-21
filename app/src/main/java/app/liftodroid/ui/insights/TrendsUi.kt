package app.liftodroid.ui.insights

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.liftodroid.domain.LiftTonnage
import app.liftodroid.domain.ProgressPoint
import app.liftodroid.domain.RepRow
import app.liftodroid.domain.WeekStat
import app.liftodroid.domain.Weight
import app.liftodroid.domain.WeightUnit
import app.liftodroid.ui.components.TrendChart
import app.liftodroid.ui.components.TrendStyle
import app.liftodroid.ui.components.flowCard
import app.liftodroid.ui.components.flowPressable
import app.liftodroid.ui.theme.Flow
import app.liftodroid.ui.theme.FlowRadius
import app.liftodroid.ui.theme.FlowSpace
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.floor
import kotlin.math.roundToInt

private val repDate = DateTimeFormatter.ofPattern("d MMM yy").withZone(ZoneId.systemDefault())

/** Horizontally scrolling lift picker, most-trained first. */
@Composable
fun LiftChips(lifts: List<String>, selected: String?, onSelect: (String) -> Unit, max: Int = 12) {
    val c = Flow.colors
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(FlowSpace.s8)) {
        lifts.take(max).forEach { ex ->
            val on = ex == selected
            Box(
                Modifier
                    .flowPressable(small = true) { onSelect(ex) }
                    .clip(FlowRadius.pill)
                    .background(if (on) c.accent else c.accent.copy(alpha = 0.10f))
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            ) { Text(ex, style = Flow.type.label, color = if (on) c.onAccent else c.textPrimary) }
        }
    }
}

/**
 * Best weight for 1–12 reps. A "soft spot" is a rep count whose record trails what your best estimated 1RM
 * predicts, so it's the cheapest record to take; it's shown in gold with a weight to aim for.
 */
@Composable
fun RepTableCard(rows: List<RepRow>, unit: WeightUnit, modifier: Modifier = Modifier) {
    val c = Flow.colors
    val step = if (unit == WeightUnit.KG) 2.5 else 5.0
    Column(modifier.fillMaxWidth().flowCard(FlowRadius.card).padding(FlowSpace.s16)) {
        Text("Rep records", style = Flow.type.headline, color = c.textPrimary)
        Text("Best weight for each rep count. Gold rows lag your estimated 1RM: the easiest records to take.", style = Flow.type.caption, color = c.textSecondary)
        Spacer(Modifier.height(FlowSpace.s8))
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
            Text("REPS", style = Flow.type.caption, color = c.textTertiary, modifier = Modifier.width(56.dp))
            Text("BEST", style = Flow.type.caption, color = c.textTertiary, modifier = Modifier.weight(1f))
            Text("AIM FOR", style = Flow.type.caption, color = c.textTertiary, textAlign = TextAlign.End, modifier = Modifier.weight(1f))
        }
        rows.forEach { r ->
            val aim = aimFor(r, step)
            val soft = r.isSoftSpot
            Row(
                Modifier.fillMaxWidth().padding(vertical = 6.dp).semantics(mergeDescendants = true) {
                    contentDescription = "${r.reps} reps: " + (r.best?.let { "best ${it.display()}" } ?: "never done") +
                        (aim?.let { ". Aim for ${Weight(it, unit).display()}" } ?: "") + if (soft) ". Soft spot" else ""
                },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("${r.reps}", style = Flow.type.bodyLg, color = if (soft) c.record else c.textSecondary, modifier = Modifier.width(56.dp))
                Column(Modifier.weight(1f)) {
                    Text(r.best?.display() ?: "—", style = Flow.type.bodyLg, color = if (r.best != null) c.textPrimary else c.textTertiary)
                    r.at?.let { Text(repDate.format(it), style = Flow.type.caption, color = c.textTertiary) }
                }
                Text(
                    aim?.let { Weight(it, unit).display() } ?: "",
                    style = Flow.type.label, color = if (soft) c.record else c.textSecondary,
                    textAlign = TextAlign.End, modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

/**
 * The next weight worth trying for this rep count: one step over the record, or (for a soft spot or a count never
 * done) what the e1RM predicts, rounded down to a loadable step. Null with no history at all.
 */
internal fun aimFor(r: RepRow, step: Double): Double? {
    val predicted = r.predicted?.value?.let { floor(it / step) * step }
    val oneUp = r.best?.value?.let { it + step }
    return when {
        oneUp == null -> predicted
        predicted == null -> oneUp
        else -> maxOf(oneUp, predicted)
    }
}

/** Weekly tonnage and workouts per week, last 12 weeks. */
@Composable
fun WeeklyCards(weeks: List<WeekStat>, unit: WeightUnit) {
    val c = Flow.colors
    val zone = ZoneId.systemDefault()
    val trained = weeks.filter { it.workouts > 0 }
    val avg = if (weeks.isEmpty()) 0.0 else weeks.sumOf { it.workouts }.toDouble() / weeks.size
    Column(Modifier.fillMaxWidth().flowCard(FlowRadius.card).padding(FlowSpace.s16)) {
        Text("Weekly tonnage", style = Flow.type.headline, color = c.textPrimary)
        Text(
            if (trained.isEmpty()) "No training in the last 12 weeks"
            else "Average ${tonnageLabel(trained.sumOf { it.tonnage } / trained.size, unit)} per training week",
            style = Flow.type.caption, color = c.textSecondary,
        )
        Spacer(Modifier.height(FlowSpace.s12))
        TrendChart(weeks.map { ProgressPoint(it.weekStart.atStartOfDay(zone).toInstant(), it.tonnage) }, unit.suffix, style = TrendStyle.Bars)
    }
    Spacer(Modifier.height(FlowSpace.s16))
    Column(Modifier.fillMaxWidth().flowCard(FlowRadius.card).padding(FlowSpace.s16)) {
        Text("Workouts per week", style = Flow.type.headline, color = c.textPrimary)
        Text("Average ${Weight.formatNumber1(avg)} a week over 12 weeks", style = Flow.type.caption, color = c.textSecondary)
        Spacer(Modifier.height(FlowSpace.s12))
        TrendChart(weeks.map { ProgressPoint(it.weekStart.atStartOfDay(zone).toInstant(), it.workouts.toDouble()) }, "workouts", style = TrendStyle.Bars)
    }
}

/** Where the work went in the last four weeks, against the four before. */
@Composable
fun LiftShareCard(lifts: List<LiftTonnage>, unit: WeightUnit) {
    val c = Flow.colors
    val top = lifts.maxOfOrNull { it.recent } ?: return
    Column(Modifier.fillMaxWidth().flowCard(FlowRadius.card).padding(FlowSpace.s16)) {
        Text("Tonnage by lift", style = Flow.type.headline, color = c.textPrimary)
        Text("Last 4 weeks, and the change from the 4 before", style = Flow.type.caption, color = c.textSecondary)
        Spacer(Modifier.height(FlowSpace.s8))
        lifts.forEach { l ->
            Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(l.label, style = Flow.type.body, color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    Text(tonnageLabel(l.recent, unit), style = Flow.type.label, color = c.textPrimary)
                    Spacer(Modifier.width(8.dp))
                    val ch = l.change
                    Text(
                        when {
                            ch == null -> "new"
                            else -> (if (ch >= 0) "+" else "−") + "${(kotlin.math.abs(ch) * 100).roundToInt()}%"
                        },
                        style = Flow.type.caption,
                        color = when { ch == null -> c.accent; ch >= 0 -> c.success; else -> c.warning },
                        textAlign = TextAlign.End, modifier = Modifier.width(52.dp),
                    )
                }
                Spacer(Modifier.height(4.dp))
                Box(Modifier.fillMaxWidth().height(6.dp).clip(FlowRadius.pill).background(c.accent.copy(alpha = 0.12f))) {
                    Box(Modifier.fillMaxWidth((l.recent / top).toFloat().coerceIn(0.02f, 1f)).height(6.dp).clip(FlowRadius.pill).background(c.accent))
                }
            }
        }
    }
}

internal fun tonnageLabel(v: Double, unit: WeightUnit): String =
    if (v >= 10_000) "${Weight.formatNumber1(v / 1000)}k ${unit.suffix}" else "${Weight.formatNumber(kotlin.math.round(v))} ${unit.suffix}"
