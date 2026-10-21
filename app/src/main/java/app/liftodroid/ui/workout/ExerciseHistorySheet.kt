@file:OptIn(ExperimentalMaterial3Api::class)

package app.liftodroid.ui.workout

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.liftodroid.domain.ExerciseHistory
import app.liftodroid.domain.ExerciseSession
import app.liftodroid.domain.Weight
import app.liftodroid.domain.describe
import app.liftodroid.ui.components.ExerciseImage
import app.liftodroid.ui.components.TrendChart
import app.liftodroid.ui.components.TrendStyle
import app.liftodroid.ui.components.flowCard
import app.liftodroid.ui.theme.Flow
import app.liftodroid.ui.theme.FlowRadius
import app.liftodroid.ui.theme.FlowSpace
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val dateFmt = DateTimeFormatter.ofPattern("EEE d MMM yyyy").withZone(ZoneId.systemDefault())

/**
 * Everything you've done on one lift, opened from the workout screen without leaving it: best estimated 1RM,
 * last session, 1RM and volume trends, rep records, and a log of every past session with its sets.
 */
@Composable
fun ExerciseHistorySheet(state: HistorySheetState, onDismiss: () -> Unit) {
    val c = Flow.colors
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        // Opaque: this is reading material, not chrome.
        containerColor = c.surfaceSolid,
        shape = FlowRadius.sheet,
    ) {
        ExerciseHistoryContent(state)
    }
}

/** The sheet's body, separate from the sheet window so it can be rendered on its own. */
@Composable
fun ExerciseHistoryContent(state: HistorySheetState) {
    val c = Flow.colors
    val h = state.history
    LazyColumn(
        contentPadding = PaddingValues(start = FlowSpace.screenMargin, end = FlowSpace.screenMargin, bottom = FlowSpace.s24),
        verticalArrangement = Arrangement.spacedBy(FlowSpace.s12),
        modifier = Modifier.navigationBarsPadding(),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ExerciseImage(state.ref.imageUrl, size = 56.dp, contentDescription = state.ref.name)
                if (state.ref.imageUrl != null) Spacer(Modifier.width(12.dp))
                Column {
                    Text(state.ref.name, style = Flow.type.titleLg, color = c.textPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    state.ref.equipment?.let { Text(it.replaceFirstChar(Char::uppercase), style = Flow.type.label, color = c.textSecondary) }
                }
            }
        }
        when {
            h == null -> item { Text("Loading your history…", style = Flow.type.bodyLg, color = c.textSecondary) }
            h.isEmpty -> item {
                Text(
                    "No past sessions of this lift yet. Once you finish a workout with it, its history shows up here.",
                    style = Flow.type.bodyLg, color = c.textSecondary,
                )
            }
            else -> {
                item { StatRow(h) }
                if (h.progress.e1rm.size >= 2) item {
                    ChartCard("Estimated 1RM") { TrendChart(h.progress.e1rm, h.unit.suffix) }
                }
                if (h.progress.volume.size >= 2) item {
                    ChartCard("Volume per session") { TrendChart(h.progress.volume, h.unit.suffix, style = TrendStyle.Bars) }
                }
                if (h.progress.repPrs.isNotEmpty()) item { RepRecords(h) }
                item { Text("Sessions", style = Flow.type.headline, color = c.textPrimary, modifier = Modifier.padding(top = 4.dp)) }
                items(h.sessions.take(30)) { SessionRow(it) }
                if (h.sessions.size > 30) item { Text("Showing the latest 30 of ${h.sessions.size}", style = Flow.type.caption, color = c.textSecondary) }
            }
        }
    }
}

@Composable
private fun StatRow(h: ExerciseHistory) {
    val last = h.lastSession
    val top = last?.sets?.maxByOrNull { it.weight?.to(h.unit)?.value ?: 0.0 }
    Row(horizontalArrangement = Arrangement.spacedBy(FlowSpace.s8)) {
        Stat("Best e1RM", h.progress.bestE1rm?.let { "${Weight.formatNumber1(it.value)} ${h.unit.suffix}" } ?: "—", Modifier.weight(1f))
        Stat("Last top set", top?.let { "${it.reps} × ${it.weight?.takeIf { w -> w.value > 0 }?.display() ?: "BW"}" } ?: "—", Modifier.weight(1f))
        Stat("Sessions", h.sessions.size.toString(), Modifier.weight(1f))
    }
}

@Composable
private fun Stat(label: String, value: String, modifier: Modifier) {
    val c = Flow.colors
    Column(modifier.flowCard(FlowRadius.card).padding(horizontal = FlowSpace.s12, vertical = FlowSpace.s12)) {
        Text(label.uppercase(), style = Flow.type.caption, color = c.textSecondary, maxLines = 1)
        Text(value, style = Flow.type.headline, color = c.textPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun ChartCard(title: String, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().flowCard(FlowRadius.card).padding(FlowSpace.s16)) {
        Text(title, style = Flow.type.headline, color = Flow.colors.textPrimary)
        Spacer(Modifier.height(FlowSpace.s8))
        content()
    }
}

@Composable
private fun RepRecords(h: ExerciseHistory) {
    val c = Flow.colors
    Column(Modifier.fillMaxWidth().flowCard(FlowRadius.card).padding(FlowSpace.s16)) {
        Text("Rep records", style = Flow.type.headline, color = c.textPrimary)
        Spacer(Modifier.height(FlowSpace.s8))
        h.progress.repPrs.entries.take(10).forEach { (reps, w) ->
            Row(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
                Text("$reps ${if (reps == 1) "rep" else "reps"}", style = Flow.type.bodyLg, color = c.textSecondary, modifier = Modifier.weight(1f))
                Text(w.display(), style = Flow.type.bodyLg, color = c.textPrimary)
            }
        }
    }
}

@Composable
private fun SessionRow(s: ExerciseSession) {
    val c = Flow.colors
    Column(Modifier.fillMaxWidth().flowCard(FlowRadius.card).padding(FlowSpace.s16)) {
        Row {
            Text(s.date?.let(dateFmt::format) ?: "Unknown date", style = Flow.type.label, color = c.textPrimary, modifier = Modifier.weight(1f))
            s.dayName?.let { Text(it, style = Flow.type.caption, color = c.textSecondary) }
        }
        Spacer(Modifier.height(4.dp))
        Text(s.sets.describe(), style = Flow.type.bodyLg, color = c.textPrimary)
        if (s.warmups.isNotEmpty()) Text("Warm-up: ${s.warmups.describe()}", style = Flow.type.caption, color = c.textTertiary)
        s.note?.let { Text("“$it”", style = Flow.type.caption, color = c.textSecondary) }
    }
}
