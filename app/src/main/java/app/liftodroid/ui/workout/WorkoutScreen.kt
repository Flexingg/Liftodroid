package app.liftodroid.ui.workout

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.liftodroid.data.DrainResult
import app.liftodroid.domain.Weight
import app.liftodroid.ui.components.ExerciseImage
import app.liftodroid.ui.components.FlowTonalIconButton
import app.liftodroid.ui.components.exerciseImageUrl
import app.liftodroid.ui.components.flowCard
import app.liftodroid.ui.components.flowPressable
import app.liftodroid.ui.theme.Flow
import app.liftodroid.ui.theme.FlowRadius
import app.liftodroid.ui.theme.FlowSpace
import app.liftodroid.ui.theme.LocalHazeState
import app.liftodroid.ui.theme.LocalShowExerciseImages
import dev.chrisbanes.haze.haze

/** Everything the workout screen can ask for, so the screen itself stays a pure function of [WorkoutUi]. */
class WorkoutActions(
    val onEvent: (SetFlowEvent) -> Unit,
    val onFocus: (String) -> Unit,
    val onUndo: (SetTarget) -> Unit,
    val onDiscard: () -> Unit,
    val onOpenHistory: (ExerciseRef) -> Unit,
    val onKeepRemote: () -> Unit,
    val onReplaceRemote: () -> Unit,
)

@Composable
fun WorkoutScreen(vm: WorkoutViewModel) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val sheet by vm.historySheet.collectAsStateWithLifecycle()
    WorkoutContent(
        ui,
        WorkoutActions(vm::onEvent, vm::focus, { vm.undo(it.setId, it.entryId) }, vm::discard, vm::openHistory, vm::keepRemote, vm::replaceRemote),
    )
    sheet?.let { ExerciseHistorySheet(it, vm::closeHistory) }
}

/**
 * Live workout. Layers: the scrolling exercise list (a Haze source) with a slim header that scrolls away with it,
 * and the ActiveSetFlowCard pinned in the thumb zone. There is deliberately no fixed top bar: the top exercise
 * is the one you need to see. A short fade under the status bar keeps the clock legible over scrolled content.
 *
 * Nothing inside the list may be glass: Haze throws if a blurred element is a descendant of its source.
 */
@Composable
fun WorkoutContent(ui: WorkoutUi, actions: WorkoutActions) {
    val active = ui.active ?: return
    val c = Flow.colors
    var cardHeight by remember { mutableStateOf(0) }
    var confirmDiscard by remember { mutableStateOf(false) }
    val density = LocalDensity.current
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val currentSetId = (ui.flow as? SetFlowState.Ready)?.target?.setId ?: (ui.flow as? SetFlowState.Resting)?.next?.setId

    Box(Modifier.fillMaxSize().background(c.bgBase)) {
        LazyColumn(
            modifier = Modifier.fillMaxSize().haze(LocalHazeState.current),
            contentPadding = PaddingValues(
                start = FlowSpace.screenMargin, end = FlowSpace.screenMargin,
                top = statusTop + 4.dp, bottom = with(density) { cardHeight.toDp() } + 48.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(FlowSpace.s12),
        ) {
            item(key = "header") {
                WorkoutHeader(active.workout.dayName, active.workout.programName, active.workout.startTime, active.queuedWrites, active.startConfirmed, ui.sync) { confirmDiscard = true }
            }
            val groups = ui.targets.groupBy { it.entryId to it.exerciseName }.values.toList()
            // Keyed by the first set's id: entryId is not unique within a workout, and a duplicate key crashes.
            items(groups, key = { it.first().setId }) { sets ->
                ExerciseCard(sets, currentSetId, actions.onFocus, actions.onUndo, actions.onOpenHistory)
            }
        }

        Box(
            Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .height(statusTop + 10.dp)
                .background(Brush.verticalGradient(listOf(c.bgBase.copy(alpha = 0.92f), Color.Transparent))),
        )

        // Thumb zone.
        ui.flow?.let { flow ->
            ActiveSetFlowCard(
                state = flow,
                profile = (flow as? SetFlowState.Logging)?.target?.equipment?.let { ui.profiles[it] },
                onEvent = actions.onEvent,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(FlowSpace.s12)
                    .onSizeChanged { cardHeight = it.height },
            )
        }
    }

    if (confirmDiscard) {
        AlertDialog(
            onDismissRequest = { confirmDiscard = false },
            title = { Text("Discard this workout?") },
            text = { Text("Nothing from this session will be saved to Liftosaur. This can't be undone.") },
            confirmButton = { TextButton({ confirmDiscard = false; actions.onDiscard() }) { Text("Discard", color = c.danger) } },
            dismissButton = { TextButton({ confirmDiscard = false }) { Text("Keep lifting") } },
            containerColor = c.glassThick, shape = FlowRadius.dialog,
        )
    }
    (ui.sync as? DrainResult.Conflict)?.let { conflict ->
        AlertDialog(
            onDismissRequest = {},
            title = { Text("Another workout is live") },
            text = { Text("${conflict.remote?.dayName ?: "A workout"} was started on another device. Keep that one, or replace it with this session?") },
            confirmButton = { TextButton(actions.onKeepRemote) { Text("Keep other") } },
            dismissButton = { TextButton(actions.onReplaceRemote) { Text("Use this one", color = c.danger) } },
            containerColor = c.glassThick, shape = FlowRadius.dialog,
        )
    }
}

/** One line: "A1 · GZCLP · 23m", sync state, discard. Part of the list, so it scrolls out of the way. */
@Composable
private fun WorkoutHeader(dayName: String?, program: String?, startTime: Long, queued: Int, startConfirmed: Boolean, sync: DrainResult, onDiscard: () -> Unit) {
    val c = Flow.colors
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            buildAnnotatedString {
                withStyle(SpanStyle(color = c.textPrimary)) { append(dayName ?: "Workout") }
                withStyle(SpanStyle(color = c.textSecondary)) { append("  " + listOfNotNull(program, elapsed(startTime)).joinToString(" · ")) }
            },
            style = Flow.type.label, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
        )
        SyncPill(queued, startConfirmed, sync)
        Spacer(Modifier.width(FlowSpace.s8))
        FlowTonalIconButton(Icons.Rounded.Delete, "Discard workout", onDiscard, size = 40.dp)
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
private fun ExerciseCard(
    sets: List<SetTarget>,
    currentSetId: String?,
    onFocus: (String) -> Unit,
    onUndo: (SetTarget) -> Unit,
    onOpenHistory: (ExerciseRef) -> Unit,
) {
    val c = Flow.colors
    val first = sets.first()
    val isCurrent = sets.any { it.setId == currentSetId }
    Column(Modifier.fillMaxWidth().flowCard(FlowRadius.card, glow = if (isCurrent) c.accent.copy(alpha = 0.6f) else Color.Unspecified).padding(FlowSpace.s16)) {
        // The whole title row opens the exercise's history: past sessions, e1RM, records.
        Row(
            Modifier
                .fillMaxWidth()
                .flowPressable(small = true) { onOpenHistory(ExerciseRef(first.exerciseName, first.equipment, first.imageUrl)) }
                .semantics { contentDescription = "${first.exerciseName}. Open exercise history" },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ExerciseImage(first.imageUrl, size = 44.dp)
            if (exerciseImageUrl(first.imageUrl) != null && LocalShowExerciseImages.current) Spacer(Modifier.width(12.dp))
            Text(first.exerciseName, style = Flow.type.headline, color = c.textPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Icon(Icons.Rounded.ChevronRight, null, tint = c.textTertiary)
        }
        Spacer(Modifier.height(FlowSpace.s12))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(FlowSpace.s8), verticalArrangement = Arrangement.spacedBy(FlowSpace.s8)) {
            sets.forEach { s ->
                val done = s.completed != null
                val selected = s.setId == currentSetId
                val bg by animateColorAsState(
                    when {
                        done -> c.success.copy(alpha = 0.18f)
                        selected -> c.accent
                        else -> c.accent.copy(alpha = 0.08f)
                    }, Flow.motion.gentle(), label = "chip",
                )
                val fg = when { done -> c.success; selected -> c.onAccent; else -> c.textPrimary }
                val reps = s.completed?.reps?.toString() ?: s.repsLabel
                val w = (Weight.parse(s.completed?.weight) ?: s.weight)?.let { Weight.formatNumber(it.value) }
                Box(
                    Modifier
                        .clip(FlowRadius.pill)
                        .background(bg)
                        .combinedClickable(onClick = { if (!done) onFocus(s.setId) }, onLongClick = { if (done) onUndo(s) })
                        .padding(horizontal = 14.dp, vertical = 12.dp)
                        .semantics { contentDescription = "${if (s.isWarmup) "Warm-up" else "Set"} ${s.number}, $reps reps${w?.let { " at $it" } ?: ""}${if (done) ", done. Long-press to undo" else ""}" },
                ) {
                    Text(listOfNotNull(w, reps).joinToString(" × "), style = Flow.type.label, color = if (s.rewritePending) c.warning else fg)
                }
            }
        }
    }
}

/** Tonal, not glass: this sits inside the Haze source list. */
@Composable
private fun SyncPill(queued: Int, startConfirmed: Boolean, sync: DrainResult) {
    val c = Flow.colors
    val (icon, label, tint) = when {
        sync is DrainResult.Blocked -> Triple(Icons.Rounded.CloudOff, "Needs attention", c.danger)
        queued == 0 && startConfirmed -> Triple(Icons.Rounded.CloudDone, "Synced", c.success)
        sync is DrainResult.Retry -> Triple(Icons.Rounded.CloudOff, "Offline · $queued queued", c.warning)
        else -> Triple(Icons.Rounded.CloudUpload, "Syncing $queued", c.textSecondary)
    }
    Row(
        Modifier.clip(FlowRadius.pill).background(tint.copy(alpha = 0.12f)).padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(14.dp))
        Spacer(Modifier.size(5.dp))
        Text(label, style = Flow.type.caption, color = tint)
    }
}

private fun elapsed(start: Long): String {
    val min = ((System.currentTimeMillis() - start) / 60_000).coerceAtLeast(0)
    return if (min < 60) "${min}m" else "${min / 60}h ${min % 60}m"
}
