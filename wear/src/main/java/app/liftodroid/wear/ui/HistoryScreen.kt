package app.liftodroid.wear.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.EmojiEvents
import androidx.compose.material.icons.rounded.History
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.TransformingLazyColumn
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberTransformingLazyColumnState
import androidx.wear.compose.material3.CircularProgressIndicator
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.SurfaceTransformation
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.lazy.rememberTransformationSpec
import androidx.wear.compose.material3.lazy.transformedHeight
import app.liftodroid.domain.ExerciseHistory
import app.liftodroid.domain.Weight
import app.liftodroid.domain.describe
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val dayFmt = DateTimeFormatter.ofPattern("EEE d MMM").withZone(ZoneId.systemDefault())

/** One lift at a glance: best estimated 1RM, rep records and the last sessions. */
@Composable
fun ExerciseHistoryScreen(name: String, history: ExerciseHistory?, loading: Boolean) {
    val list = rememberTransformingLazyColumnState()
    val spec = rememberTransformationSpec()
    ScreenScaffold(scrollState = list) { padding ->
        TransformingLazyColumn(state = list, contentPadding = padding, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            item {
                ListHeader(Modifier.transformedHeight(this, spec), transformation = SurfaceTransformation(spec)) {
                    Text(name, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            when {
                history == null && loading -> item { CircularProgressIndicator(Modifier.size(28.dp)) }
                history == null -> item {
                    CenterText("No history for this lift yet", MaterialTheme.typography.bodySmall, MaterialTheme.colorScheme.onSurfaceVariant)
                }
                else -> {
                    val p = history.progress
                    p.bestE1rm?.let { best ->
                        item {
                            Row(
                                Modifier.fillMaxWidth().transformedHeight(this, spec).clip(RoundedCornerShape(22.dp))
                                    .background(LiftoTones.Record.container).padding(horizontal = 14.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(Icons.Rounded.EmojiEvents, null, tint = LiftoTones.Record.accent, modifier = Modifier.size(18.dp))
                                Column(Modifier.padding(start = 8.dp)) {
                                    Text("${Weight.formatNumber1(best.value)} ${history.unit.suffix}", style = MaterialTheme.typography.titleMedium, color = LiftoTones.Record.content)
                                    Text("Best est. 1RM · ${dayFmt.format(best.at)}", style = MaterialTheme.typography.labelSmall, color = LiftoTones.Record.content)
                                }
                            }
                        }
                    }
                    val prs = p.repPrs.entries.sortedBy { it.key }.take(6)
                    if (prs.isNotEmpty()) item {
                        CenterText(
                            "Rep bests: " + prs.joinToString("  ") { (reps, w) -> "${reps}×${Weight.formatNumber(w.value)}" },
                            MaterialTheme.typography.labelSmall, MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2,
                            modifier = Modifier.transformedHeight(this, spec),
                        )
                    }
                    items(history.sessions.take(8)) { s ->
                        Column(
                            Modifier.fillMaxWidth().transformedHeight(this, spec).clip(RoundedCornerShape(22.dp))
                                .background(MaterialTheme.colorScheme.surfaceContainer).padding(horizontal = 14.dp, vertical = 8.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Rounded.History, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(14.dp))
                                Text(
                                    listOfNotNull(s.date?.let(dayFmt::format), s.dayName).joinToString(" · "),
                                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(start = 4.dp), maxLines = 1,
                                )
                            }
                            Text(s.sets.describe(), style = MaterialTheme.typography.bodyMedium, maxLines = 3)
                        }
                    }
                }
            }
            item { Box(Modifier.size(8.dp)) }
        }
    }
}

/** "Last time 100 kg × 5, 5, 5" for the rest screen. */
fun lastTimeLine(history: ExerciseHistory?): String? =
    history?.lastSession?.sets?.takeIf { it.isNotEmpty() }?.let { "Last time ${it.describe()}" }
