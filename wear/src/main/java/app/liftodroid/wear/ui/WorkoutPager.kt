package app.liftodroid.wear.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.LocalFireDepartment
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.wear.compose.material3.onehandedgesture.OneHandedGestureAction
import androidx.wear.compose.material3.onehandedgesture.OneHandedGesturePriority
import androidx.wear.compose.material3.onehandedgesture.oneHandedGesture
import androidx.wear.compose.material3.onehandedgesture.rememberOneHandedGestureConfiguration
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.TransformingLazyColumn
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberTransformingLazyColumnState
import androidx.wear.compose.foundation.pager.HorizontalPager
import androidx.wear.compose.foundation.pager.rememberPagerState
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.CircularProgressIndicator
import androidx.wear.compose.material3.FilledTonalButton
import androidx.wear.compose.material3.HorizontalPagerScaffold
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ProgressIndicatorDefaults
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.SurfaceTransformation
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.lazy.rememberTransformationSpec
import androidx.wear.compose.material3.lazy.transformedHeight
import app.liftodroid.data.DrainResult
import app.liftodroid.ui.workout.SetFlowState
import app.liftodroid.ui.workout.SetTarget
import app.liftodroid.wear.session.LiveHealth

const val PAGE_CONTROLS = 0
const val PAGE_SET = 1
const val PAGE_EXERCISES = 2

/**
 * The workout, as three pages you swipe between (the Fitbit exercise-app layout): controls & live stats on the
 * left, the set card in the middle (where it opens), and the exercise list on the right.
 */
@Composable
fun WorkoutPager(
    ui: WorkoutUi,
    health: () -> LiveHealth,
    sync: DrainResult,
    ambient: Boolean,
    jumpToSet: Int,
    actions: SetPageActions,
    onOpenExercise: (Int) -> Unit,
    onFinish: () -> Unit,
    onDiscard: () -> Unit,
    onSettings: () -> Unit,
    onRetrySync: () -> Unit,
    onPrimary: () -> Unit,
    reps: () -> app.liftodroid.wear.session.RepUi = { app.liftodroid.wear.session.RepUi() },
) {
    val pager = rememberPagerState(initialPage = PAGE_SET) { 3 }
    val scope = rememberCoroutineScope()
    val primary by rememberUpdatedState(onPrimary)
    // Catch-all for the double pinch. The set card's button holds it (Clickable) whenever it's on screen; this
    // covers every other moment (mid-swipe, mid-morph, the side pages), which would otherwise fall through to the
    // system default of scrolling the pager. It does the set card's action and brings the card back.
    val catchAll = rememberOneHandedGestureConfiguration(
        action = OneHandedGestureAction.Primary,
        priority = OneHandedGesturePriority.Scrollable,
    )
    // Coming back from the exercise list (a set was picked) or any change of set: show the set card.
    LaunchedEffect(jumpToSet) { if (jumpToSet > 0) pager.animateScrollToPage(PAGE_SET) }
    LaunchedEffect(ambient) { if (ambient) pager.scrollToPage(PAGE_SET) }
    HorizontalPagerScaffold(
        pagerState = pager,
        modifier = if (ambient) Modifier else Modifier.oneHandedGesture(
            gestureConfiguration = catchAll,
            onGestureLabel = "Next set",
            onGesture = {
                primary()
                if (pager.currentPage != PAGE_SET) scope.launch { pager.animateScrollToPage(PAGE_SET) }
            },
        ),
    ) {
        HorizontalPager(state = pager, userScrollEnabled = !ambient) { page ->
            val current = pager.currentPage == page && !pager.isScrollInProgress
            when (page) {
                PAGE_CONTROLS -> ControlsPage(ui, health, sync, current, onFinish, onDiscard, onSettings, onRetrySync)
                PAGE_SET -> SetPage(ui, { health().heartRate }, current, ambient, actions, reps)
                else -> ExercisesPage(ui, onOpenExercise)
            }
        }
    }
}

@Composable
private fun ControlsPage(
    ui: WorkoutUi,
    health: () -> LiveHealth,
    sync: DrainResult,
    current: Boolean,
    onFinish: () -> Unit,
    onDiscard: () -> Unit,
    onSettings: () -> Unit,
    onRetrySync: () -> Unit,
) {
    val state = rememberTransformingLazyColumnState()
    val spec = rememberTransformationSpec()
    ScreenScaffold(scrollState = state) { padding ->
        TransformingLazyColumn(state = state, contentPadding = padding, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            item {
                ListHeader(modifier = Modifier.transformedHeight(this, spec), transformation = SurfaceTransformation(spec)) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        ElapsedText(ui.active.workout.startTime, MaterialTheme.typography.numeralSmall)
                        Text("${ui.loggedSets} of ${ui.targets.size} sets", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            item {
                Row(Modifier.fillMaxWidth().transformedHeight(this, spec), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    StatTile(Icons.Rounded.Favorite, { health().heartRate?.toString() ?: "--" }, { health().note ?: "bpm" }, LiftoTones.Heart, Modifier.weight(1f))
                    StatTile(Icons.Rounded.LocalFireDepartment, { health().kcal?.toInt()?.toString() ?: "--" }, { "kcal" }, LiftoTones.Warmup, Modifier.weight(1f))
                }
            }
            item {
                Button(
                    onClick = onFinish,
                    modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
                    transformation = SurfaceTransformation(spec),
                    icon = { Icon(Icons.Rounded.Flag, contentDescription = null) },
                    label = { Text("Finish workout") },
                    secondaryLabel = { Text(ui.active.workout.dayName ?: "Save to Liftosaur", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                )
            }
            item { SyncButton(ui, sync, onRetrySync, Modifier.transformedHeight(this, spec), SurfaceTransformation(spec)) }
            item {
                FilledTonalButton(
                    onClick = onSettings,
                    modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
                    transformation = SurfaceTransformation(spec),
                    icon = { Icon(Icons.Rounded.Settings, contentDescription = null) },
                    label = { Text("Settings") },
                )
            }
            item {
                Button(
                    onClick = onDiscard,
                    modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
                    transformation = SurfaceTransformation(spec),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
                        iconColor = MaterialTheme.colorScheme.onErrorContainer,
                    ),
                    icon = { Icon(Icons.Rounded.Delete, contentDescription = null) },
                    label = { Text("Discard") },
                )
            }
        }
    }
}

@Composable
private fun StatTile(icon: androidx.compose.ui.graphics.vector.ImageVector, value: () -> String, label: () -> String, tone: Tone, modifier: Modifier) {
    Column(
        modifier.clip(RoundedCornerShape(22.dp)).background(tone.container).padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, contentDescription = null, tint = tone.accent, modifier = Modifier.size(16.dp))
        Text(value(), style = MaterialTheme.typography.titleLarge, color = tone.content)
        Text(label(), style = MaterialTheme.typography.labelSmall, color = tone.content, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun SyncButton(
    ui: WorkoutUi?,
    sync: DrainResult,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    transformation: SurfaceTransformation? = null,
) {
    val queued = ui?.active?.queuedWrites ?: 0
    val (icon, label, secondary) = when {
        ui?.active?.mirrored == true -> Triple(Icons.Rounded.PhoneAndroid, "Synced by your phone", "Taps here go to your phone")
        sync == DrainResult.AuthRequired -> Triple(Icons.Rounded.CloudOff, "Key rejected", "Check your API key")
        sync is DrainResult.Blocked -> Triple(Icons.Rounded.CloudOff, "Can't start on server", sync.code)
        sync is DrainResult.Conflict -> Triple(Icons.Rounded.CloudOff, "Live on another device", "Finish it there first")
        queued > 0 -> Triple(Icons.Rounded.CloudUpload, "$queued waiting to sync", if (sync == DrainResult.Retry) "Offline · tap to retry" else "Sending…")
        else -> Triple(Icons.Rounded.CloudDone, "Synced", "Liftosaur is up to date")
    }
    FilledTonalButton(
        onClick = onRetry,
        modifier = modifier.fillMaxWidth(),
        transformation = transformation,
        icon = { Icon(icon, contentDescription = null) },
        label = { Text(label, maxLines = 1) },
        secondaryLabel = { Text(secondary, maxLines = 1, overflow = TextOverflow.Ellipsis) },
    )
}

/** Exercises in the order they're done, each with its progress; tap one for its sets. */
@Composable
private fun ExercisesPage(ui: WorkoutUi, onOpenExercise: (Int) -> Unit) {
    val state = rememberTransformingLazyColumnState()
    val spec = rememberTransformationSpec()
    val groups = ui.order.map { it.entryIndex }.distinct().map { idx -> idx to ui.targets.filter { it.entryIndex == idx } }
    val currentEntry = (ui.flow as? SetFlowState.Resting)?.next?.entryIndex ?: ui.target?.entryIndex
    ScreenScaffold(scrollState = state) { padding ->
        TransformingLazyColumn(state = state, contentPadding = padding, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            item {
                ListHeader(modifier = Modifier.transformedHeight(this, spec), transformation = SurfaceTransformation(spec)) { Text("Exercises") }
            }
            items(groups, key = { it.first }) { (idx, sets) ->
                val done = sets.count { it.completed != null }
                val work = sets.filterNot { it.isWarmup }
                val allDone = done == sets.size
                val colors = when {
                    idx == currentEntry -> ButtonDefaults.buttonColors()
                    allDone -> ButtonDefaults.buttonColors(containerColor = LiftoTones.Done.container, contentColor = LiftoTones.Done.content, secondaryContentColor = LiftoTones.Done.content, iconColor = LiftoTones.Done.accent)
                    else -> ButtonDefaults.filledTonalButtonColors()
                }
                Button(
                    onClick = { onOpenExercise(idx) },
                    modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
                    transformation = SurfaceTransformation(spec),
                    colors = colors,
                    icon = { ProgressDot(done, sets.size) },
                    label = { Text(sets.first().exerciseName, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                    secondaryLabel = {
                        val summary = work.firstOrNull()?.let { "${work.size} × ${targetLine(it).substringAfter("× ", targetLine(it))}" }
                        Text(listOfNotNull("$done/${sets.size}", summary, sets.first().supersetLabel?.let { "SS $it" }).joinToString(" · "), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    },
                )
            }
        }
    }
}

@Composable
private fun ProgressDot(done: Int, total: Int) {
    Box(Modifier.size(28.dp), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(
            progress = { if (total == 0) 0f else done.toFloat() / total },
            modifier = Modifier.fillMaxSize(),
            strokeWidth = 3.dp,
            colors = ProgressIndicatorDefaults.colors(),
        )
        Text("$done", style = MaterialTheme.typography.labelSmall)
    }
}

/** One exercise's sets: tap a set to do it next (or fix it if logged), long-press a logged set to undo it. */
@Composable
fun ExerciseScreen(
    ui: WorkoutUi,
    entryIndex: Int,
    onPick: (SetTarget) -> Unit,
    onUndo: (SetTarget) -> Unit,
    onAdd: (Boolean) -> Unit,
    onHistory: () -> Unit = {},
) {
    val sets = ui.targets.filter { it.entryIndex == entryIndex }
    if (sets.isEmpty()) return
    val state = rememberTransformingLazyColumnState()
    val spec = rememberTransformationSpec()
    val next = ui.target?.setId
    ScreenScaffold(scrollState = state) { padding ->
        TransformingLazyColumn(state = state, contentPadding = padding, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            item {
                ListHeader(modifier = Modifier.transformedHeight(this, spec), transformation = SurfaceTransformation(spec)) {
                    Text(sets.first().exerciseName, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            item {
                FilledTonalButton(
                    onClick = onHistory, modifier = Modifier.fillMaxWidth().transformedHeight(this, spec), transformation = SurfaceTransformation(spec),
                    icon = { Icon(Icons.Rounded.History, null) }, label = { Text("History & bests") },
                )
            }
            items(sets, key = { it.setId }) { t ->
                val logged = t.completed != null
                Button(
                    onClick = { onPick(t) },
                    onLongClick = if (logged) ({ onUndo(t) }) else null,
                    onLongClickLabel = if (logged) "Undo this set" else null,
                    modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
                    transformation = SurfaceTransformation(spec),
                    colors = when {
                        t.setId == next -> ButtonDefaults.buttonColors()
                        t.isWarmup && !logged -> ButtonDefaults.buttonColors(containerColor = LiftoTones.Warmup.container, contentColor = LiftoTones.Warmup.content, secondaryContentColor = LiftoTones.Warmup.content, iconColor = LiftoTones.Warmup.accent)
                        else -> ButtonDefaults.filledTonalButtonColors()
                    },
                    icon = {
                        Icon(
                            if (logged) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                            contentDescription = if (logged) "Logged" else "Not logged",
                            tint = if (logged) LiftoTones.Done.accent else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    },
                    label = { Text(targetLine(t), maxLines = 1) },
                    secondaryLabel = {
                        Text(
                            (if (t.isWarmup) "Warm-up ${t.number}" else "Set ${t.number}") +
                                when { logged -> " · tap to edit"; t.setId == next -> " · up next"; else -> "" },
                            maxLines = 1,
                        )
                    },
                )
            }
            item {
                Row(Modifier.fillMaxWidth().transformedHeight(this, spec).padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilledTonalButton(onClick = { onAdd(false) }, modifier = Modifier.weight(1f), icon = { Icon(Icons.Rounded.Add, null) }, label = { Text("Set") })
                    FilledTonalButton(onClick = { onAdd(true) }, modifier = Modifier.weight(1f), icon = { Icon(Icons.Rounded.Add, null) }, label = { Text("Warm") })
                }
            }
            item { Box(Modifier.height(8.dp)) }
        }
    }
}
