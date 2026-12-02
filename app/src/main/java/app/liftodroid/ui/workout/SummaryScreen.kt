package app.liftodroid.ui.workout

import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.EmojiEvents
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.liftodroid.data.remote.FinishedWorkoutDto
import app.liftodroid.domain.Weight
import app.liftodroid.domain.describe
import app.liftodroid.ui.components.FlowButton
import app.liftodroid.ui.components.flowCard
import app.liftodroid.ui.components.toneCard
import app.liftodroid.ui.theme.Flow
import app.liftodroid.ui.theme.FlowRadius
import app.liftodroid.ui.theme.FlowSpace
import app.liftodroid.ui.theme.FlowTargets
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val dateFmt = DateTimeFormatter.ofPattern("EEEE d MMMM").withZone(ZoneId.systemDefault())

/**
 * Shown when a workout is finished. Everything except "next up" is computed on the phone at the moment of finishing,
 * so it appears instantly and offline. [saved] is Liftosaur's answer once the finish reaches it (null until then).
 */
@Composable
fun SummaryScreen(
    summary: WorkoutSummary,
    saved: FinishedWorkoutDto?,
    /** Companion mode, phase D: bar speed and heart rate for this workout, when anything was measured. */
    report: app.liftodroid.report.SessionReport? = null,
    maxHr: Int = 190,
    onDone: () -> Unit,
) {
    val c = Flow.colors
    var reportOpen by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }
    BackHandler(onBack = onDone)
    Box(Modifier.fillMaxSize().background(c.bgBase)) {
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .statusBarsPadding()
                .padding(horizontal = FlowSpace.screenMargin)
                .padding(bottom = FlowTargets.hero + 48.dp),
            verticalArrangement = Arrangement.spacedBy(FlowSpace.s12),
        ) {
            Spacer(Modifier.height(FlowSpace.s24))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.CheckCircle, null, tint = c.success, modifier = Modifier.size(36.dp))
                Spacer(Modifier.width(12.dp))
                Text(if (summary.edited) "Workout updated" else "Workout complete", style = Flow.type.titleLg, color = c.textPrimary)
            }
            if (report != null && !report.isEmpty) app.liftodroid.ui.report.SessionReportTeaser(report) { reportOpen = true }
            Text(
                listOfNotNull(summary.dayName, summary.programName, dateFmt.format(Instant.ofEpochMilli(summary.startTime))).joinToString(" · "),
                style = Flow.type.label, color = c.textSecondary,
            )

            // Every stat its own color, like the watch's summary tiles.
            val ms = androidx.compose.material3.MaterialTheme.colorScheme
            val t = Flow.tones
            Row(horizontalArrangement = Arrangement.spacedBy(FlowSpace.s8)) {
                Stat("Time", if (summary.edited) "—" else "${summary.durationMin} min", Modifier.weight(1f), ms.primaryContainer, ms.onPrimaryContainer)
                Stat("Sets", summary.totalSets.toString(), Modifier.weight(1f), ms.secondaryContainer, ms.onSecondaryContainer)
                Stat("Volume", volumeLabel(summary.volume, summary.unit.suffix), Modifier.weight(1f), ms.tertiaryContainer, ms.onTertiaryContainer)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(FlowSpace.s8)) {
                Stat("Reps", summary.totalReps.toString(), Modifier.weight(1f), t.rest.container, t.rest.content)
                Stat("Records", summary.prs.size.toString(), Modifier.weight(1f), t.record.container, t.record.content)
                Stat("Exercises", summary.exercises.size.toString(), Modifier.weight(1f), t.done.container, t.done.content)
            }

            if (summary.prs.isNotEmpty()) {
                Text("New records", style = Flow.type.headline, color = c.record, modifier = Modifier.padding(top = FlowSpace.s8))
                summary.prs.forEach { pr -> PrRow(pr) }
            }

            Text("What you did", style = Flow.type.headline, color = c.textPrimary, modifier = Modifier.padding(top = FlowSpace.s8))
            summary.exercises.forEach { e ->
                Column(Modifier.fillMaxWidth().flowCard(FlowRadius.card).padding(FlowSpace.s16)) {
                    Text(e.name, style = Flow.type.bodyLg, color = c.textPrimary)
                    if (e.sets.isNotEmpty()) Text(e.sets.describe(), style = Flow.type.label, color = c.textSecondary)
                    if (e.warmups.isNotEmpty()) Text("Warm-up: ${e.warmups.describe()}", style = Flow.type.caption, color = c.textTertiary)
                }
            }
            summary.notes?.let {
                Text("“$it”", style = Flow.type.body, color = c.textSecondary, modifier = Modifier.padding(top = FlowSpace.s4))
            }

            Column(Modifier.fillMaxWidth().flowCard(FlowRadius.card).padding(FlowSpace.s16)) {
                Text(when { summary.edited -> "SAVED"; summary.oneOff -> "ONE-OFF"; else -> "NEXT UP" }, style = Flow.type.caption, color = c.textSecondary)
                val next = saved?.nextDay
                Text(
                    when {
                        summary.edited -> "Your changes replace this workout in Liftosaur history (they wait for a connection if you have none). Progression that already ran isn't re-run."
                        summary.oneOff -> "Goes to your Liftosaur history as a one-off (it waits for a connection if you have none). Your program stays on its current day."
                        next != null -> listOfNotNull(next.dayName, next.week?.let { "Week $it" }, next.dayInWeek?.let { "Day $it" }).joinToString(" · ")
                        saved != null -> "Saved to Liftosaur"
                        else -> "Saving to Liftosaur… your next day appears once it's saved"
                    },
                    style = Flow.type.bodyLg, color = if (next != null) c.textPrimary else c.textSecondary,
                )
            }
        }
        val context = androidx.compose.ui.platform.LocalContext.current
        Row(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(FlowSpace.screenMargin),
            horizontalArrangement = Arrangement.spacedBy(FlowSpace.s12),
        ) {
            FlowButton(
                text = if (summary.prs.isNotEmpty()) "Share PR Card" else "Share Card",
                onClick = { app.liftodroid.sharing.BragCardGenerator.shareCard(context, summary) },
                modifier = Modifier.weight(1f),
                style = app.liftodroid.ui.components.FlowButtonStyle.Tonal,
                height = FlowTargets.hero,
                color = if (summary.prs.isNotEmpty()) c.record else c.accent,
            )
            FlowButton(
                text = "Done",
                onClick = onDone,
                modifier = Modifier.weight(1f),
                height = FlowTargets.hero,
                color = c.success,
            )
        }
    }
    if (reportOpen && report != null) app.liftodroid.ui.report.SessionReportScreen(report, maxHr) { reportOpen = false }
}

@Composable
private fun Stat(label: String, value: String, modifier: Modifier, container: Color, content: Color) {
    Column(modifier.toneCard(FlowRadius.card, container).padding(FlowSpace.s12)) {
        Text(label.uppercase(), style = Flow.type.caption, color = content.copy(alpha = 0.8f), maxLines = 1)
        Text(value, style = Flow.type.titleMd, color = content, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun PrRow(pr: PrEvent) {
    val c = Flow.colors
    val rt = Flow.tones.record
    Row(
        Modifier.fillMaxWidth().toneCard(FlowRadius.card, rt.container).padding(FlowSpace.s16),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.EmojiEvents, null, tint = rt.accent)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(pr.exercise, style = Flow.type.bodyLg, color = rt.content)
            Text(
                when (pr.kind) {
                    PrEvent.Kind.E1RM -> "Estimated 1RM ${Weight.formatNumber1(pr.value.value)} ${pr.value.unit.suffix}"
                    PrEvent.Kind.REPS -> "${pr.reps} reps at ${pr.value.display()}"
                },
                style = Flow.type.label, color = rt.content.copy(alpha = 0.85f),
            )
        }
        pr.previous?.let { prev ->
            Text("+${Weight.formatNumber1(pr.value.value - prev.to(pr.value.unit).value)} ${pr.value.unit.suffix}", style = Flow.type.label, color = rt.content)
        }
    }
}

internal fun volumeLabel(v: Double, unit: String): String =
    if (v >= 10_000) "${Weight.formatNumber1(v / 1000)}k $unit" else "${Weight.formatNumber(kotlin.math.round(v))} $unit"
