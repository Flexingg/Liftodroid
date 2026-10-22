package app.liftodroid.ui.adhoc

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.EmojiEvents
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.liftodroid.domain.AdhocWorkout
import app.liftodroid.domain.ExerciseCatalog
import app.liftodroid.domain.PlateCalculator
import app.liftodroid.domain.PrTargets
import app.liftodroid.domain.ProgressAnalytics
import app.liftodroid.domain.Weight
import app.liftodroid.domain.historyFor
import app.liftodroid.ui.components.FlowButton
import app.liftodroid.ui.components.FlowButtonStyle
import app.liftodroid.ui.components.FlowIconButton
import app.liftodroid.ui.components.FlowTonalIconButton
import app.liftodroid.ui.components.flowCard
import app.liftodroid.ui.components.flowPressable
import app.liftodroid.ui.theme.Flow
import app.liftodroid.ui.theme.FlowRadius
import app.liftodroid.ui.theme.FlowSpace
import app.liftodroid.ui.theme.FlowTargets
import app.liftodroid.ui.theme.LocalHazeState
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.rounded.SkipNext
import app.liftodroid.ui.workout.CollapseHandle
import app.liftodroid.ui.workout.ExerciseHistorySheet
import app.liftodroid.ui.workout.ExerciseRef
import app.liftodroid.ui.workout.HistorySheetState
import app.liftodroid.ui.workout.PlateStrip
import app.liftodroid.ui.workout.Stepper
import app.liftodroid.ui.workout.TypeIn
import app.liftodroid.ui.workout.formatClock
import dev.chrisbanes.haze.haze
import kotlinx.coroutines.delay

private val editDate = java.time.format.DateTimeFormatter.ofPattern("EEE d MMM").withZone(java.time.ZoneId.systemDefault())

class AdhocActions(
    val onAdd: (String) -> Unit = {},
    val onSelect: (Int) -> Unit = {},
    val onReps: (Int) -> Unit = {},
    val onSetReps: (Int) -> Unit = {},
    val onWeightStep: (Boolean) -> Unit = {},
    val onSetWeight: (Double) -> Unit = {},
    val onToggleWarmup: () -> Unit = {},
    val onLog: () -> Unit = {},
    val onRemoveSet: (Int, Int) -> Unit = { _, _ -> },
    val onRemoveExercise: (Int) -> Unit = {},
    val onSkipRest: () -> Unit = {},
    val onFinish: (String?) -> Unit = {},
    val onDiscard: () -> Unit = {},
    val onRestOver: () -> Unit = {},
    /** Tap on a logged set: reopen it to correct the numbers. */
    val onEditSet: (Int, Int) -> Unit = { _, _ -> },
    val onCancelEdit: () -> Unit = {},
)

@Composable
fun AdhocScreen(vm: AdhocViewModel, bottomInset: Dp, onRestOver: () -> Unit) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    AdhocContent(
        ui,
        AdhocActions(
            vm::addExercise, { vm.select(it) }, vm::reps, vm::setReps, vm::weightStep, vm::setWeight, vm::toggleWarmup, { vm.logSet() },
            { e, s -> vm.removeSet(e, s) }, { vm.removeExercise(it) }, { vm.skipRest() }, { vm.finish(it) }, { vm.discard() }, onRestOver,
            { e, s -> vm.editSet(e, s) }, { vm.cancelEdit() },
        ),
        bottomInset,
    )
}

/**
 * A freestyle workout: pick lifts as you go, log weight × reps, rest, repeat. The logger sits in the thumb zone like the
 * program workout's set card; the list above shows what's done (long-press a set to delete it).
 */
@Composable
fun AdhocContent(ui: AdhocUi, actions: AdhocActions, bottomInset: Dp = 0.dp, now: Long? = null) {
    val w = ui.workout ?: return
    val c = Flow.colors
    var picking by remember { mutableStateOf(w.exercises.isEmpty()) }
    var finishing by remember { mutableStateOf(false) }
    var historyFor by remember { mutableStateOf<String?>(null) }
    var cardHeight by remember { mutableStateOf(0) }
    var folded by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    val density = LocalDensity.current

    var clock by remember { mutableLongStateOf(now ?: System.currentTimeMillis()) }
    LaunchedEffect(now) { if (now == null) while (true) { clock = System.currentTimeMillis(); delay(1000) } }
    val restLeft = if (w.restEndsAt > 0) ((w.restEndsAt - clock + 999) / 1000).toInt() else 0
    var wasResting by remember { mutableStateOf(false) }
    LaunchedEffect(restLeft > 0) {
        if (restLeft > 0) wasResting = true
        else if (wasResting) { wasResting = false; actions.onRestOver() }
    }

    Box(Modifier.fillMaxSize().background(c.bgBase)) {
        LazyColumn(
            Modifier.fillMaxSize().haze(LocalHazeState.current),
            contentPadding = PaddingValues(
                start = FlowSpace.screenMargin, end = FlowSpace.screenMargin,
                top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 4.dp,
                bottom = with(density) { cardHeight.toDp() } + FlowSpace.s16,
            ),
            verticalArrangement = Arrangement.spacedBy(FlowSpace.s12),
        ) {
            item(key = "header") {
                Row(Modifier.fillMaxWidth().padding(vertical = FlowSpace.s8), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(w.name, style = Flow.type.headline, color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            if (w.isEdit) "Editing · ${w.recordDate?.let { editDate.format(java.time.Instant.ofEpochMilli(it)) } ?: "past workout"} · ${w.setCount} sets"
                            else "${((clock - w.startTime) / 60_000).coerceAtLeast(0)}m · ${w.setCount} sets · not in your program",
                            style = Flow.type.caption, color = if (w.isEdit) c.accent else c.textSecondary,
                        )
                    }
                    FlowButton(if (w.isEdit) "Save" else "Finish", { finishing = true }, style = FlowButtonStyle.Tonal, height = 44.dp, color = c.success)
                    Spacer(Modifier.width(8.dp))
                    FlowTonalIconButton(Icons.Rounded.Delete, if (w.isEdit) "Discard changes" else "Discard quick workout", { finishing = true }, size = 44.dp)
                }
            }
            itemsIndexed(w.exercises, key = { i, e -> "$i-${e.name}" }) { i, e ->
                AdhocExerciseCard(
                    e, selected = i == ui.selected,
                    editing = if (i == ui.selected) ui.editing else null,
                    onSelect = { actions.onSelect(i) },
                    onEditSet = { s -> folded = false; actions.onEditSet(i, s) },
                    onRemoveSet = { s -> actions.onRemoveSet(i, s) },
                    onRemove = { actions.onRemoveExercise(i) },
                    onHistory = { historyFor = e.name },
                )
            }
            item(key = "add") {
                FlowButton("Add exercise", { picking = true }, Modifier.fillMaxWidth(), style = FlowButtonStyle.Tonal, icon = Icons.Rounded.Add, height = FlowTargets.primary)
            }
        }

        val imePx = WindowInsets.ime.getBottom(density)
        val lift = when {
            imePx > 0 -> with(density) { imePx.toDp() }
            bottomInset > 0.dp -> bottomInset
            else -> WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        }
        val sel = ui.selected?.let { w.exercises.getOrNull(it) }
        val draft = ui.draft
        if (sel != null && draft != null && !picking) {
            Column(
                Modifier
                    .align(Alignment.BottomCenter)
                    .onSizeChanged { cardHeight = it.height }
                    .padding(start = FlowSpace.s12, end = FlowSpace.s12, top = FlowSpace.s12, bottom = lift + FlowSpace.s8)
                    .fillMaxWidth()
                    .flowCard(androidx.compose.foundation.shape.RoundedCornerShape(if (folded) 28.dp else 32.dp), glow = if (restLeft > 0) c.rest else c.accent)
                    .animateContentSize(Flow.motion.morph()),
            ) {
              val n = sel.sets.count { !it.warmup } + 1
              val isFolded = folded && ui.editing == null
              CollapseHandle(isFolded) { folded = it }
              if (isFolded) {
                Row(
                    Modifier.fillMaxWidth().clickable(onClickLabel = "Expand") { folded = false }
                        .padding(start = FlowSpace.s20, end = FlowSpace.s12, bottom = FlowSpace.s12),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(if (restLeft > 0) "Rest ${formatClock(restLeft)}" else sel.name, style = Flow.type.headline, color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            "${if (restLeft > 0) "${sel.name} · " else ""}${if (draft.warmup) "Warm-up" else "Set $n"} · ${if (draft.weight.value > 0) draft.weight.display() else "BW"} × ${draft.reps}",
                            style = Flow.type.label, color = if (draft.warmup) c.warning else c.accent, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (restLeft > 0) FlowIconButton(Icons.Rounded.SkipNext, "Skip rest", actions.onSkipRest, size = FlowTargets.primary, tint = c.rest)
                    FlowIconButton(Icons.Rounded.Check, "Log ${sel.name}", actions.onLog, size = FlowTargets.primary, tint = c.accent)
                }
              } else Column(Modifier.padding(start = FlowSpace.s20, end = FlowSpace.s20, bottom = FlowSpace.s20)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(sel.name, style = Flow.type.titleMd, color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            ui.editing?.let { "Editing set ${it + 1}: saving updates it" } ?: if (draft.warmup) "Warm-up" else "Set $n",
                            style = Flow.type.label, color = if (draft.warmup && ui.editing == null) c.warning else c.accent,
                        )
                        val record = !draft.warmup && ui.progressFor(sel.name)?.let { PrTargets.isPr(it, draft.weight, draft.reps) } == true
                        if (record) Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.EmojiEvents, null, tint = c.record, modifier = Modifier.size(14.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("Record if you hit this", style = Flow.type.caption, color = c.record)
                        }
                    }
                    if (restLeft > 0) {
                        Row(
                            Modifier.clip(FlowRadius.pill).background(c.rest.copy(alpha = 0.16f)).flowPressable(small = true, onClick = actions.onSkipRest)
                                .padding(horizontal = 12.dp, vertical = 8.dp)
                                .semantics(mergeDescendants = true) { contentDescription = "Resting, ${formatClock(restLeft)} left. Tap to skip" },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Rounded.Timer, null, tint = c.rest, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("${formatClock(restLeft)} · Skip", style = Flow.type.label, color = c.rest)
                        }
                    }
                }
                Spacer(Modifier.height(FlowSpace.s12))
                Stepper(
                    "Reps", draft.reps.toString(), { actions.onReps(-1) }, { actions.onReps(1) },
                    typeIn = TypeIn(draft.reps.toString(), decimal = false) { v -> v.toDoubleOrNull()?.let { actions.onSetReps(it.toInt()) } },
                )
                Spacer(Modifier.height(FlowSpace.s8))
                Stepper(
                    "Weight", if (draft.weight.value > 0) draft.weight.display() else "Bodyweight", { actions.onWeightStep(false) }, { actions.onWeightStep(true) },
                    repeatOnHold = true,
                    typeIn = TypeIn(Weight.formatNumber(draft.weight.value), decimal = true, suffix = draft.weight.unit.suffix) { v -> v.toDoubleOrNull()?.let(actions.onSetWeight) },
                )
                ui.profileFor(sel.name)?.takeIf { draft.weight.value > 0 }?.let { PlateCalculator.breakdown(draft.weight, it) }?.let { b ->
                    Spacer(Modifier.height(FlowSpace.s8))
                    PlateStrip(b.perSide)
                }
                Spacer(Modifier.height(FlowSpace.s16))
                Row(horizontalArrangement = Arrangement.spacedBy(FlowSpace.s12), verticalAlignment = Alignment.CenterVertically) {
                    FlowButton(
                        if (draft.warmup) "Warm-up ✓" else "Warm-up", actions.onToggleWarmup,
                        Modifier.semantics { contentDescription = if (draft.warmup) "Logging a warm-up. Tap for a work set" else "Log as a warm-up" },
                        style = FlowButtonStyle.Tonal, height = FlowTargets.primary, color = if (draft.warmup) c.warning else c.textSecondary,
                    )
                    if (ui.editing != null) FlowIconButton(Icons.Rounded.Close, "Cancel edit", actions.onCancelEdit, size = FlowTargets.primary)
                    FlowButton(
                        when { ui.editing != null -> "Update set"; draft.warmup -> "Log warm-up"; else -> "Log set" },
                        actions.onLog, Modifier.weight(1f).testTag("adhoc-log"), icon = Icons.Rounded.Check,
                    )
                }
              }
            }
        } else {
            LaunchedEffect(Unit) { cardHeight = 0 }
        }

        if (picking) {
            ExercisePicker(
                recent = ui.recent,
                canClose = w.exercises.isNotEmpty(),
                onPick = { actions.onAdd(it); picking = false },
                onClose = { picking = false },
                onDiscard = actions.onDiscard,
            )
        }
        if (finishing) {
            AdhocFinishPanel(w, onConfirm = { actions.onFinish(it); finishing = false }, onDiscard = { actions.onDiscard(); finishing = false }, onDismiss = { finishing = false })
        }
    }

    historyFor?.let { name ->
        val (n, eq) = split(name)
        val h = remember(name, ui.records, ui.unit) { ui.records?.let { ProgressAnalytics.historyFor(it, n, eq, ui.unit) } }
        ExerciseHistorySheet(HistorySheetState(ExerciseRef(n, eq, null), h)) { historyFor = null }
    }
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
private fun AdhocExerciseCard(
    e: app.liftodroid.domain.AdhocExercise,
    selected: Boolean,
    editing: Int?,
    onSelect: () -> Unit,
    onEditSet: (Int) -> Unit,
    onRemoveSet: (Int) -> Unit,
    onRemove: () -> Unit,
    onHistory: () -> Unit,
) {
    val c = Flow.colors
    Column(
        Modifier.fillMaxWidth()
            .flowCard(FlowRadius.card, glow = if (selected) c.accent.copy(alpha = 0.6f) else Color.Unspecified)
            .padding(FlowSpace.s16),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(
                Modifier.weight(1f).flowPressable(small = true, onClick = onSelect)
                    .semantics { contentDescription = "${e.name}, ${e.sets.size} sets.${if (selected) "" else " Log sets for this"}" },
            ) {
                Text(e.name, style = Flow.type.headline, color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (!selected) Text("Tap to log", style = Flow.type.caption, color = c.textSecondary)
            }
            FlowTonalIconButton(Icons.Rounded.History, "${e.name} history", onHistory, size = 40.dp)
            if (e.sets.isEmpty()) {
                Spacer(Modifier.width(8.dp))
                FlowTonalIconButton(Icons.Rounded.Close, "Remove ${e.name}", onRemove, size = 40.dp)
            }
        }
        if (e.sets.isNotEmpty()) {
            Spacer(Modifier.height(FlowSpace.s12))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(FlowSpace.s8), verticalArrangement = Arrangement.spacedBy(FlowSpace.s8)) {
                e.sets.forEachIndexed { j, s ->
                    val w = Weight.parse(s.weight)?.takeIf { it.value > 0 }?.let { Weight.formatNumber(it.value) }
                    val tint = if (s.warmup) c.warning else c.success
                    Box(
                        Modifier.clip(FlowRadius.pill).background(if (editing == j) c.accent else tint.copy(alpha = 0.16f))
                            .combinedClickable(onClick = { onEditSet(j) }, onLongClick = { onRemoveSet(j) })
                            .padding(horizontal = 14.dp, vertical = 12.dp)
                            .semantics { contentDescription = "${if (s.warmup) "Warm-up" else "Set"}, ${s.reps} reps${w?.let { " at $it" } ?: ""}. Tap to edit, long-press to delete" },
                    ) {
                        Text((if (s.warmup) "W " else "") + listOfNotNull(w, "${s.reps}").joinToString(" × "), style = Flow.type.label, color = if (editing == j) c.onAccent else tint)
                    }
                }
            }
        }
    }
}

/** Search your lifts and Liftosaur's catalog. Recent lifts (from your history) come first. */
@Composable
private fun ExercisePicker(recent: List<String>, canClose: Boolean, onPick: (String) -> Unit, onClose: () -> Unit, onDiscard: () -> Unit) {
    val c = Flow.colors
    var query by remember { mutableStateOf("") }
    val results = remember(query, recent) { ExerciseCatalog.search(query, recent).take(60) }
    Column(Modifier.fillMaxSize().background(c.bgBase).statusBarsPadding().imePadding().padding(horizontal = FlowSpace.screenMargin)) {
        Row(Modifier.fillMaxWidth().padding(vertical = FlowSpace.s12), verticalAlignment = Alignment.CenterVertically) {
            Text("Add exercise", style = Flow.type.titleMd, color = c.textPrimary, modifier = Modifier.weight(1f))
            if (canClose) FlowTonalIconButton(Icons.Rounded.Close, "Close", onClose, size = 44.dp)
            else FlowButton("Cancel workout", onDiscard, style = FlowButtonStyle.Tonal, height = 44.dp, color = c.danger)
        }
        OutlinedTextField(
            value = query, onValueChange = { query = it }, singleLine = true,
            leadingIcon = { Icon(Icons.Rounded.Search, null) },
            placeholder = { Text("Search, e.g. bench dumbbell") },
            modifier = Modifier.fillMaxWidth().testTag("exercise-search"),
        )
        Spacer(Modifier.height(FlowSpace.s8))
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 120.dp)) {
            if (query.isBlank() && recent.isNotEmpty()) item { Text("YOUR LIFTS", style = Flow.type.caption, color = c.textSecondary, modifier = Modifier.padding(vertical = 8.dp)) }
            items(results, key = { it }) { name ->
                val mine = recent.any { it.equals(name, ignoreCase = true) }
                Row(
                    Modifier.fillMaxWidth().height(FlowTargets.min + 8.dp).flowPressable(small = true) { onPick(name) }.padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(name, style = Flow.type.bodyLg, color = c.textPrimary, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (mine) Text("done before", style = Flow.type.caption, color = c.textTertiary)
                }
            }
            if (results.isEmpty()) item {
                Text("No match. Quick workouts can only use Liftosaur's exercises, since it rejects names it doesn't know.", style = Flow.type.body, color = c.textSecondary)
            }
        }
    }
}

@Composable
private fun AdhocFinishPanel(w: AdhocWorkout, onConfirm: (String?) -> Unit, onDiscard: () -> Unit, onDismiss: () -> Unit) {
    val c = Flow.colors
    var notes by remember { mutableStateOf("") }
    val logged = w.exercises.sumOf { it.sets.size }
    Box(
        Modifier.fillMaxSize().background(c.scrim).pointerInput(Unit) { detectTapGestures(onTap = { onDismiss() }) },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier.imePadding().padding(FlowSpace.s24).fillMaxWidth()
                .pointerInput(Unit) { detectTapGestures { } }
                .clip(FlowRadius.dialog).background(c.surfaceSolid).padding(FlowSpace.s24),
            verticalArrangement = Arrangement.spacedBy(FlowSpace.s12),
        ) {
            Text(if (w.isEdit) "Save changes?" else "Finish quick workout?", style = Flow.type.titleMd, color = c.textPrimary)
            Text(
                when {
                    w.isEdit && w.exercises.none { it.dirty } && w.exercises.all { it.source != null } && w.exercises.size == (w.original?.let { app.liftodroid.domain.Liftohistory.exerciseLineIndexes(it).size } ?: 0) ->
                        "Nothing changed yet. Discarding leaves the workout as it was."
                    w.isEdit -> "Your changes replace this workout in Liftosaur history. Exercises you didn't touch, and the program's targets, are kept as they were. Progression that already ran isn't re-run."
                    logged == 0 -> "Nothing logged yet, so there's nothing to save."
                    else -> "$logged sets go to your Liftosaur history as a one-off. Your program doesn't move."
                },
                style = Flow.type.body, color = c.textSecondary,
            )
            if (w.isEdit) {
                FlowButton("Save changes", { onConfirm(null) }, Modifier.fillMaxWidth().testTag("adhoc-finish"), color = c.success)
            } else if (logged > 0) {
                OutlinedTextField(value = notes, onValueChange = { notes = it }, label = { Text("Notes (optional)") }, modifier = Modifier.fillMaxWidth(), maxLines = 4)
                FlowButton("Save workout", { onConfirm(notes.trim().ifEmpty { null }) }, Modifier.fillMaxWidth().testTag("adhoc-finish"), color = c.success)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(FlowSpace.s8)) {
                FlowButton("Keep lifting", onDismiss, Modifier.weight(1f), style = FlowButtonStyle.Tonal, height = FlowTargets.min + 8.dp)
                FlowButton(if (w.isEdit) "Discard changes" else "Discard", onDiscard, Modifier.weight(1f), style = FlowButtonStyle.Tonal, height = FlowTargets.min + 8.dp, color = c.danger)
            }
        }
    }
}
