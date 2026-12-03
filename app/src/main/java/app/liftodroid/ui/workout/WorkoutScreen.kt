package app.liftodroid.ui.workout

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.imePadding
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.combinedClickable
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.defaultMinSize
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
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.delay
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.EmojiEvents
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.Watch
import androidx.compose.material.icons.rounded.MonitorHeart
import kotlinx.coroutines.flow.map
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.liftodroid.data.DrainResult
import app.liftodroid.data.ExtraWarmup
import app.liftodroid.domain.PlateCalculator
import app.liftodroid.domain.PrTarget
import app.liftodroid.domain.PrTargets
import app.liftodroid.domain.Weight
import app.liftodroid.domain.WeightUnit
import app.liftodroid.ui.components.ExerciseImage
import app.liftodroid.ui.components.FlowButton
import app.liftodroid.ui.components.FlowButtonStyle
import app.liftodroid.ui.components.FlowTonalIconButton
import app.liftodroid.ui.components.exerciseImageUrl
import app.liftodroid.ui.components.flowCard
import app.liftodroid.ui.components.flowPressable
import app.liftodroid.ui.theme.Flow
import app.liftodroid.ui.theme.FlowRadius
import app.liftodroid.ui.theme.FlowSpace
import app.liftodroid.ui.theme.FlowTargets
import app.liftodroid.ui.theme.LocalShowExerciseImages

/** Everything the workout screen can ask for, so the screen itself stays a pure function of [WorkoutUi]. */
class WorkoutActions(
    val onEvent: (SetFlowEvent) -> Unit,
    val onFocus: (String) -> Unit,
    val onUndo: (SetTarget) -> Unit,
    val onDiscard: () -> Unit,
    val onOpenHistory: (ExerciseRef) -> Unit,
    val onKeepRemote: () -> Unit,
    val onReplaceRemote: () -> Unit,
    /** Finish now, with optional notes, whether or not every set was logged. */
    val onFinish: (String?) -> Unit,
    /** "+ Set" / "+ Warm-up" on the exercise at entryIndex. */
    val onAdd: (entryIndex: Int, kind: AddKind) -> Unit = { _, _ -> },
    /** Tap on a logged set: reopen it to correct the numbers. */
    val onEdit: (setId: String) -> Unit = {},
    /** The AirPods tracker's buttons (start, stop, redo, retry, allow Bluetooth). */
    val tracker: app.liftodroid.ui.sensor.TrackerActions = app.liftodroid.ui.sensor.TrackerActions(),
    /** Open the program-weight scaler sheet for a weight deviation on an exercise. */
    val onUpdateProgramWeight: (WeightDeviation) -> Unit = {},
    /** Companion mode: open the Live second screen (null hides the button: no watch linked). */
    val onOpenLive: (() -> Unit)? = null,
)

@Composable
fun WorkoutScreen(vm: WorkoutViewModel, bottomInset: Dp = 0.dp) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val sheet by vm.historySheet.collectAsStateWithLifecycle()
    val programWeightSheet by vm.programWeightSheet.collectAsStateWithLifecycle()
    val tracker = vm.tracker.collectAsStateWithLifecycle()
    val barbell = vm.barbell.collectAsStateWithLifecycle()
    var sensorsOpen by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }
    var liveOpen by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }
    val watchLinked by vm.app.companion.connected.collectAsStateWithLifecycle()
    WorkoutContent(
        ui,
        WorkoutActions(vm::onEvent, vm::focus, { vm.undo(it.setId, it.entryId) }, vm::discard, vm::openHistory, vm::keepRemote, vm::replaceRemote, vm::finish, vm::startAdding, vm::editSet,
            app.liftodroid.ui.sensor.TrackerActions(
                onStart = vm::trackerStart,
                onStop = vm::trackerStop,
                onRestart = vm::trackerRestart,
                onRetry = vm::trackerRetry,
                onAllowBluetooth = vm::trackerAllowBluetooth,
                onCorrect = { vm.onEvent(SetFlowEvent.OpenLogging) },
                onToggleSensor = vm::trackerToggleSensor,
                onFixSensors = { sensorsOpen = true },
            ),
            onUpdateProgramWeight = vm::openUpdateProgramWeight,
            onOpenLive = if (watchLinked) ({ liveOpen = true }) else null,
        ),
        bottomInset,
        tracker = tracker,
        barbell = barbell,
        barbellActions = BarbellActions(vm::barbellUse, vm::barbellKeep, vm::barbellReadNow),
    )
    sheet?.let { s ->
        val exKey = vm.exerciseKeyFor(s.ref)
        val exData = vm.exerciseDataFor(s.ref)
        ExerciseHistorySheet(
            state = s,
            exerciseData = exData,
            rm1Formula = ui.rm1Formula,
            onSaveRm1 = { rm1 -> vm.saveExerciseRm1(exKey, rm1) },
            onSaveWarmups = { warmups -> vm.saveExerciseWarmups(exKey, warmups) },
            onDismiss = vm::closeHistory,
        )
    }
    programWeightSheet?.let { st ->
        app.liftodroid.ui.program.UpdateProgramWeightSheet(
            exerciseName = st.deviation.exerciseName,
            originalWeight = st.deviation.originalWeight,
            completedWeight = st.deviation.completedWeight,
            slots = st.slots,
            saving = st.saving,
            error = st.error ?: if (st.loading) "Loading program weights…" else null,
            onDismiss = vm::closeUpdateProgramWeight,
            onApply = vm::applyProgramWeightUpdates,
        )
    }
    if (sensorsOpen) app.liftodroid.ui.sensor.SensorsScreen(vm.app, onClose = { sensorsOpen = false; vm.trackerRetry() })
    if (liveOpen && ui.active != null) {
        val live by vm.app.telemetry.data.collectAsStateWithLifecycle()
        val ask by vm.app.telemetry.ask.collectAsStateWithLifecycle()
        val cast by vm.app.liveCast.running.collectAsStateWithLifecycle()
        val current = (ui.flow as? SetFlowState.Ready)?.target ?: (ui.flow as? SetFlowState.Logging)?.target ?: (ui.flow as? SetFlowState.Holding)?.target
        val maxHr by remember { vm.app.settings.prefs.map { it.maxHeartRate } }.collectAsStateWithLifecycle(190)
        app.liftodroid.ui.live.LiveScreen(
            flow = ui.flow, live = live, maxHr = maxHr, watchLinked = watchLinked,
            onEvent = vm::onEvent, onClose = { liveOpen = false },
            subscribe = vm.app.telemetry::keepSubscribed,
            ask = ask,
            next = current?.let { app.liftodroid.live.nextAfter(ui.targets, it.setId) },
            cast = cast,
            onCastStart = { vm.app.liveCast.start() != null },
            onCastStop = vm.app.liveCast::stop,
            bottomInset = bottomInset,
        )
    }
}

/**
 * Live workout. Layers: the scrolling exercise list (a Haze source) with a slim header that scrolls away with it,
 * and the ActiveSetFlowCard pinned in the thumb zone. There is deliberately no fixed top bar: the top exercise
 * is the one you need to see. A short fade under the status bar keeps the clock legible over scrolled content.
 *
 * Nothing inside the list may be glass: Haze throws if a blurred element is a descendant of its source.
 */
@Composable
fun WorkoutContent(
    ui: WorkoutUi,
    actions: WorkoutActions,
    bottomInset: Dp = 0.dp,
    /** The AirPods tracker's live state. Passed as State so only the pill and panel redraw as samples arrive. */
    tracker: androidx.compose.runtime.State<app.liftodroid.sensor.hub.TrackerUi>? = null,
    barbell: androidx.compose.runtime.State<app.liftodroid.data.BarbellUi>? = null,
    barbellActions: BarbellActions = BarbellActions(),
) {
    val active = ui.active ?: return
    val c = Flow.colors
    var cardHeight by remember { mutableStateOf(0) }
    var confirmDiscard by remember { mutableStateOf(false) }
    var confirmFinish by remember { mutableStateOf(false) }
    var cardFolded by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    val userOpen = remember { mutableStateMapOf<String, Boolean>() }
    val listState = rememberLazyListState()
    val groups = remember(ui.targets) { ui.targets.groupBy { it.entryIndex }.values.toList() }
    val density = LocalDensity.current
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val currentTarget = (ui.flow as? SetFlowState.Ready)?.target ?: (ui.flow as? SetFlowState.Resting)?.next
    val currentSuperset = currentTarget?.supersetKey
    val currentSetId = (ui.flow as? SetFlowState.Ready)?.target?.setId ?: (ui.flow as? SetFlowState.Resting)?.next?.setId

    // When the lifter moves on to another exercise, bring it into view instead of leaving it off-screen.
    val currentEntry = (ui.flow as? SetFlowState.Ready)?.target?.entryIndex ?: (ui.flow as? SetFlowState.Resting)?.next?.entryIndex
    LaunchedEffect(currentEntry) {
        val index = groups.indexOfFirst { it.first().entryIndex == currentEntry }.takeIf { it >= 0 } ?: return@LaunchedEffect
        delay(350) // let the previous card collapse and this one expand before measuring
        val info = listState.layoutInfo
        val item = info.visibleItemsInfo.firstOrNull { it.index == index + 1 } // +1: the header is item 0
        val fullyVisible = item != null && item.offset >= 0 && item.offset + item.size <= info.viewportEndOffset - info.afterContentPadding
        if (!fullyVisible) listState.animateScrollToItem(index + 1)
    }

    Box(Modifier.fillMaxSize().background(c.bgBase)) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = FlowSpace.screenMargin, end = FlowSpace.screenMargin,
                top = statusTop + 4.dp, bottom = with(density) { cardHeight.toDp() } + FlowSpace.s16,
            ),
            verticalArrangement = Arrangement.spacedBy(FlowSpace.s12),
        ) {
            item(key = "header") {
                WorkoutHeader(
                    active.workout.dayName, active.workout.programName, active.workout.startTime, active.queuedWrites, active.startConfirmed, ui.sync,
                    onFinish = { confirmFinish = true }, onDiscard = { confirmDiscard = true },
                    tracker = tracker, trackerActions = actions.tracker,
                    mirrored = active.mirrored,
                    onOpenLive = actions.onOpenLive,
                )
            }
            // Keyed by the first set's id: entryId is not unique within a workout, and a duplicate key crashes.
            items(groups, key = { it.first().setId }) { sets ->
                val key = sets.first().setId
                val isCurrent = sets.any { it.setId == currentSetId }
                // In a superset you bounce between its exercises, so all of them open together.
                val inCurrentSuperset = currentSuperset != null && sets.first().supersetKey == currentSuperset
                // The exercise you're on is open by default; tapping any row overrides that either way.
                val open = userOpen[key] ?: (isCurrent || inCurrentSuperset)
                val extras = ui.extraWarmups.filter { it.entryIndex == sets.first().entryIndex }
                val prTarget = remember(sets, ui.prProgress, ui.profiles, ui.rm1Formula) { prTargetFor(sets, ui) }
                val deviation = ui.weightDeviations[sets.first().entryId]
                ExerciseCard(
                    sets = sets,
                    extraWarmups = extras,
                    currentSetId = currentSetId,
                    open = open,
                    onToggle = { userOpen[key] = !open },
                    onFocus = actions.onFocus,
                    onUndo = actions.onUndo,
                    onOpenHistory = actions.onOpenHistory,
                    prTarget = prTarget,
                    weightDeviation = deviation,
                    onUpdateProgramWeight = actions.onUpdateProgramWeight,
                    onEdit = actions.onEdit,
                ) { kind ->
                    actions.onAdd(sets.first().entryIndex, kind)
                }
            }
        }

        Box(
            Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .height(statusTop + 10.dp)
                .background(Brush.verticalGradient(listOf(c.bgBase.copy(alpha = 0.92f), Color.Transparent))),
        )

        // Thumb zone. Sits above the floating nav island, or above the keyboard while typing a weight.
        val imePx = WindowInsets.ime.getBottom(density)
        val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        val lift = when {
            imePx > 0 -> with(density) { imePx.toDp() }
            bottomInset > 0.dp -> bottomInset
            else -> navBottom
        }
        ui.flow?.let { flow ->
            ActiveSetFlowCard(
                state = flow,
                profile = (flow as? SetFlowState.Logging)?.target?.equipment?.let { ui.profiles[it] },
                onEvent = { e -> if (e == SetFlowEvent.RequestFinish) confirmFinish = true else actions.onEvent(e) },
                manualRest = !ui.rest.autoStart,
                isRecord = { t, w, reps -> w != null && ui.prProgress[t.entryIndex]?.let { PrTargets.isPr(it, w, reps, ui.rm1Formula) } == true },
                collapsed = cardFolded,
                onCollapsedChange = { cardFolded = it },
                tracker = tracker,
                trackerActions = actions.tracker,
                barbell = barbell,
                barbellActions = barbellActions,
                rm1Formula = ui.rm1Formula,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    // Measured BEFORE the padding below, so the height includes the room that lifts the card above the
                    // nav bar or keyboard. The list reserves exactly this much; measuring inside the padding left the
                    // last exercises stuck underneath the card.
                    .onSizeChanged { cardHeight = it.height }
                    .padding(start = FlowSpace.s12, end = FlowSpace.s12, top = FlowSpace.s12, bottom = lift + FlowSpace.s8),
            )
        }

        if (confirmFinish) {
            val work = ui.targets.filterNot { it.isWarmup }
            FinishPanel(
                logged = work.count { it.completed != null }, total = work.size,
                onConfirm = { notes -> confirmFinish = false; actions.onFinish(notes) },
                onDiscard = { confirmFinish = false; confirmDiscard = true },
                onDismiss = { confirmFinish = false },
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
private fun WorkoutHeader(
    dayName: String?, program: String?, startTime: Long, queued: Int, startConfirmed: Boolean, sync: DrainResult,
    onFinish: () -> Unit, onDiscard: () -> Unit,
    tracker: androidx.compose.runtime.State<app.liftodroid.sensor.hub.TrackerUi>? = null,
    trackerActions: app.liftodroid.ui.sensor.TrackerActions = app.liftodroid.ui.sensor.TrackerActions(),
    /** Companion mode: the watch owns this workout (and syncs it); this phone mirrors it. */
    mirrored: Boolean = false,
    onOpenLive: (() -> Unit)? = null,
) {
    val c = Flow.colors
    Column(Modifier.fillMaxWidth()) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            buildAnnotatedString {
                withStyle(SpanStyle(color = c.textPrimary)) { append(dayName ?: "Workout") }
                withStyle(SpanStyle(color = c.textSecondary)) { append("  " + listOfNotNull(program, elapsed(startTime)).joinToString(" · ")) }
            },
            style = Flow.type.label, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
        )
        SyncPill(queued, startConfirmed, sync, mirrored)
        if (onOpenLive != null) {
            Spacer(Modifier.width(FlowSpace.s8))
            FlowTonalIconButton(Icons.Rounded.MonitorHeart, "Live view: heart rate and bar speed from your watch", onOpenLive, size = 40.dp)
        }
        Spacer(Modifier.width(FlowSpace.s8))
        FlowButton("Finish", onFinish, style = FlowButtonStyle.Tonal, height = 40.dp, color = c.success)
        Spacer(Modifier.width(FlowSpace.s8))
        FlowTonalIconButton(Icons.Rounded.Delete, "Discard workout", onDiscard, size = 40.dp)
    }
    // What the AirPods are doing, on its own line so the title keeps its room.
    if (tracker != null) {
        Box(Modifier.padding(top = 6.dp)) { app.liftodroid.ui.sensor.TrackerPill(tracker, trackerActions) }
    }
    }
}

/**
 * Collapsed: one 56 dp row (picture, name, "2/4" progress, top set). Expanded (the exercise you're on, or any you
 * tapped open): the full set chips. Opening one never closes another, so you can keep an eye on two lifts.
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
private fun ExerciseCard(
    sets: List<SetTarget>,
    extraWarmups: List<ExtraWarmup>,
    currentSetId: String?,
    open: Boolean,
    onToggle: () -> Unit,
    onFocus: (String) -> Unit,
    onUndo: (SetTarget) -> Unit,
    onOpenHistory: (ExerciseRef) -> Unit,
    prTarget: PrTarget?,
    weightDeviation: WeightDeviation?,
    onUpdateProgramWeight: (WeightDeviation) -> Unit,
    onEdit: (String) -> Unit,
    onAdd: (AddKind) -> Unit,
) {
    val c = Flow.colors
    val first = sets.first()
    val isCurrent = sets.any { it.setId == currentSetId }
    val doneCount = sets.count { it.completed != null }
    val allDone = doneCount == sets.size
    val workSets = sets.filterNot { it.isWarmup }
    val top = workSets.mapNotNull { (Weight.parse(it.completed?.weight) ?: it.weight) }.maxOrNull()
    Column(
        Modifier
            .fillMaxWidth()
            .flowCard(FlowRadius.card, glow = if (isCurrent) c.accent.copy(alpha = 0.6f) else Color.Unspecified)
            .animateContentSize(Flow.motion.morph())
            .padding(horizontal = FlowSpace.s16, vertical = if (open) FlowSpace.s16 else FlowSpace.s8),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp)) {
            // Tapping the picture opens it full screen (handled inside ExerciseImage); the rest of the row toggles.
            ExerciseImage(first.imageUrl, size = if (open) 44.dp else 36.dp, contentDescription = first.exerciseName)
            if (exerciseImageUrl(first.imageUrl) != null && LocalShowExerciseImages.current) Spacer(Modifier.width(12.dp))
            if (first.supersetLabel != null) {
                // A colored edge ties the members of a superset together down the list.
                Box(Modifier.width(4.dp).height(40.dp).clip(FlowRadius.pill).background(c.rest))
                Spacer(Modifier.width(10.dp))
            }
            Row(
                Modifier
                    .weight(1f)
                    .flowPressable(small = true, onClick = onToggle)
                    .semantics { contentDescription = "${first.exerciseName}, $doneCount of ${sets.size} sets done. ${if (open) "Collapse" else "Expand"}" },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    first.supersetLabel?.let { Text("SUPERSET $it", style = Flow.type.caption, color = c.rest) }
                    Text(first.exerciseName, style = if (open) Flow.type.headline else Flow.type.bodyLg, color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (!open) {
                        Text(
                            listOfNotNull(top?.takeIf { it.value > 0 }?.display(), workSets.firstOrNull()?.repsLabel?.let { "× $it" }).joinToString(" "),
                            style = Flow.type.caption, color = c.textSecondary, maxLines = 1,
                        )
                    }
                }
                if (!open && !allDone && prTarget?.let(PrTargets::describe) != null) {
                    Icon(Icons.Rounded.EmojiEvents, "Record within reach", tint = c.record, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                }
                Text(
                    if (allDone) "✓ $doneCount/${sets.size}" else "$doneCount/${sets.size}",
                    style = Flow.type.label, color = if (allDone) c.success else c.textSecondary,
                )
                Icon(if (open) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, null, tint = c.textTertiary)
            }
            Spacer(Modifier.width(4.dp))
            FlowTonalIconButton(Icons.Rounded.History, "${first.exerciseName} history", { onOpenHistory(ExerciseRef(first.exerciseName, first.equipment, first.imageUrl)) }, size = 40.dp)
        }
        if (open) {
            Spacer(Modifier.height(FlowSpace.s12))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(FlowSpace.s8), verticalArrangement = Arrangement.spacedBy(FlowSpace.s8)) {
                // Warm-ups you added on this phone: done, and marked W.
                extraWarmups.forEach { w ->
                    Box(
                        Modifier.clip(FlowRadius.pill).background(c.warning.copy(alpha = 0.16f)).padding(horizontal = 14.dp, vertical = 12.dp)
                            .semantics { contentDescription = "Extra warm-up, ${w.reps} reps${w.weight?.let { " at $it" } ?: ""}, done" },
                    ) { Text("W " + listOfNotNull(w.weight?.let { Weight.parse(it)?.let { x -> Weight.formatNumber(x.value) } ?: it }, "${w.reps}").joinToString(" × "), style = Flow.type.label, color = c.warning) }
                }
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
                            .combinedClickable(onClick = { if (done) onEdit(s.setId) else onFocus(s.setId) }, onLongClick = { if (done) onUndo(s) })
                            .padding(horizontal = 14.dp, vertical = 12.dp)
                            .semantics { contentDescription = "${if (s.isWarmup) "Warm-up" else "Set"} ${s.number}, $reps reps${w?.let { " at $it" } ?: ""}${if (done) ", done. Tap to edit, long-press to undo" else ""}" },
                    ) {
                        Text(listOfNotNull(w, reps).joinToString(" × "), style = Flow.type.label, color = if (s.rewritePending) c.warning else fg)
                    }
                }
            }
            PlateTable(sets, currentSetId)
            if (!allDone) prTarget?.let { PrTargetLine(it, Modifier.padding(top = FlowSpace.s12)) }
            if (weightDeviation != null) {
                Spacer(Modifier.height(FlowSpace.s12))
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(FlowRadius.pill)
                        .background(c.accent.copy(alpha = 0.12f))
                        .flowPressable(small = true) { onUpdateProgramWeight(weightDeviation) }
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        "Lifted ${weightDeviation.completedWeight.display()} instead of ${weightDeviation.originalWeight.display()} · Update program…",
                        style = Flow.type.label,
                        color = c.accent,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(Modifier.height(FlowSpace.s12))
            Row(horizontalArrangement = Arrangement.spacedBy(FlowSpace.s8)) {
                FlowButton("+ Set", { onAdd(AddKind.SET) }, Modifier.semantics { contentDescription = "Add a set to ${first.exerciseName}" }, style = FlowButtonStyle.Tonal, height = 44.dp)
                FlowButton("+ Warm-up", { onAdd(AddKind.WARMUP) }, Modifier.semantics { contentDescription = "Add a warm-up set to ${first.exerciseName}" }, style = FlowButtonStyle.Tonal, height = 44.dp, color = c.warning)
            }
        }
    }
}

/**
 * What goes on each side of the bar for every weight in this exercise, in the order you'll lift them, so you can
 * load while resting. The weight you're on now is highlighted. Hidden when the gym's equipment isn't known.
 */
@Composable
private fun PlateTable(sets: List<SetTarget>, currentSetId: String?) {
    val c = Flow.colors
    val current = sets.firstOrNull { it.setId == currentSetId }
    val rows = sets.filter { it.plates.isNotEmpty() && it.completed == null && (it.weight?.value ?: 0.0) > 0 }
        .distinctBy { it.weight!!.value }
    if (rows.isEmpty()) return
    Column(Modifier.fillMaxWidth().padding(top = FlowSpace.s12)) {
        Text("PLATES PER SIDE", style = Flow.type.caption, color = c.textSecondary)
        rows.forEach { s ->
            val on = current != null && current.weight?.value == s.weight?.value
            Row(
                Modifier.fillMaxWidth().padding(top = 4.dp).semantics(mergeDescendants = true) {
                    contentDescription = "${s.weight!!.display()}: per side " + s.plates.joinToString { "${it.num} of ${it.weight.display()}" }
                },
            ) {
                Text(s.weight!!.display(), style = Flow.type.label, color = if (on) c.accent else c.textSecondary, modifier = Modifier.width(88.dp))
                Text(plateText(s.plates, s.weight?.unit), style = Flow.type.label, color = if (on) c.textPrimary else c.textSecondary)
            }
        }
    }
}

/**
 * "2×20 + 10 + 2.5": heaviest first, as you'd load them. Plates keep the unit they're stamped in; when that isn't
 * [shown] (a kg workout in an lb gym) the unit is spelled out: "2×45 + 10 lb".
 */
internal fun plateText(perSide: List<app.liftodroid.domain.PlateCount>, shown: WeightUnit? = null): String {
    val text = perSide.sortedByDescending { it.weight.to(WeightUnit.KG).value }.joinToString(" + ") { p ->
        (if (p.num > 1) "${p.num}×" else "") + Weight.formatNumber(p.weight.value)
    }
    val unit = perSide.firstOrNull()?.weight?.unit
    return if (unit != null && shown != null && unit != shown) "$text ${unit.suffix}" else text
}

/** The record within reach on this exercise's top set, using the gym's loadable weights. */
private fun prTargetFor(sets: List<SetTarget>, ui: WorkoutUi): PrTarget? {
    val progress = ui.prProgress[sets.first().entryIndex] ?: return null
    val (weight, reps) = PrTargets.topSet(sets.filterNot { it.isWarmup }, { it.weight }, { it.reps }) ?: return null
    val profile = sets.first().equipment?.let { ui.profiles[it] }
    val rounding = if (weight.unit == WeightUnit.KG) 2.5 else 5.0
    return PrTargets.target(
        progress = progress,
        weight = weight,
        reps = reps,
        nextUp = { PlateCalculator.step(it, profile, rounding, up = true) },
        formula = ui.rm1Formula,
    )
}

@Composable
internal fun PrTargetLine(t: PrTarget, modifier: Modifier = Modifier) {
    val c = Flow.colors
    val text = PrTargets.describe(t) ?: return
    Row(modifier.semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.Top) {
        Icon(Icons.Rounded.EmojiEvents, null, tint = c.record, modifier = Modifier.size(16.dp).padding(top = 1.dp))
        Spacer(Modifier.width(6.dp))
        Text(if (t.planIsPr) text else "Record: $text", style = Flow.type.caption, color = c.record)
    }
}

/** Tonal, not glass: this sits inside the Haze source list. */
@Composable
private fun SyncPill(queued: Int, startConfirmed: Boolean, sync: DrainResult, mirrored: Boolean = false) {
    val c = Flow.colors
    val (icon, label, tint) = when {
        mirrored -> Triple(Icons.Rounded.Watch, "Live on your watch", c.accent)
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

/**
 * Finishing is always allowed: sets you didn't log are simply skipped, and Liftosaur runs progression on what you did.
 * With nothing logged, the honest options are an empty save or discarding, so say so.
 *
 * An in-screen panel rather than a dialog window: the keyboard for the notes field lifts it correctly, and it stays
 * part of the same composition. Solid (not glass): this is a decision, and it must be readable.
 */
@Composable
private fun FinishPanel(logged: Int, total: Int, onConfirm: (String?) -> Unit, onDiscard: () -> Unit, onDismiss: () -> Unit) {
    val c = Flow.colors
    var notes by remember { mutableStateOf("") }
    Box(
        Modifier
            .fillMaxSize()
            .background(c.scrim)
            // pointerInput, not clickable: clickable merges every child into one semantics node, which would hide
            // the panel's buttons from screen readers.
            .pointerInput(Unit) { detectTapGestures(onTap = { onDismiss() }) },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier
                .imePadding()
                .padding(FlowSpace.s24)
                .fillMaxWidth()
                // Swallow taps so touching the panel doesn't dismiss it.
                .pointerInput(Unit) { detectTapGestures { } }
                .clip(FlowRadius.dialog)
                .background(c.surfaceSolid)
                .padding(FlowSpace.s24),
            verticalArrangement = Arrangement.spacedBy(FlowSpace.s12),
        ) {
            Text("Finish workout?", style = Flow.type.titleMd, color = c.textPrimary)
            Text(
                when {
                    logged == 0 -> "You haven't logged any sets. Discarding throws this session away; finishing saves an empty workout."
                    logged < total -> "$logged of $total sets logged. The rest are skipped, and Liftosaur updates your program from what you did."
                    else -> "All $total sets logged. Liftosaur will update your program from this session."
                },
                style = Flow.type.body, color = c.textSecondary,
            )
            OutlinedTextField(
                value = notes, onValueChange = { notes = it }, label = { Text("Notes (optional)") },
                modifier = Modifier.fillMaxWidth(), minLines = 1, maxLines = 4,
            )
            Spacer(Modifier.height(FlowSpace.s4))
            FlowButton(
                if (logged == 0) "Finish anyway" else "Finish", { onConfirm(notes.trim().ifEmpty { null }) },
                Modifier.fillMaxWidth().testTag("finish-confirm"), color = c.success, height = FlowTargets.primary,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(FlowSpace.s8)) {
                FlowButton("Keep lifting", onDismiss, Modifier.weight(1f), style = FlowButtonStyle.Tonal, height = FlowTargets.min + 8.dp)
                if (logged == 0) FlowButton("Discard", onDiscard, Modifier.weight(1f), style = FlowButtonStyle.Tonal, height = FlowTargets.min + 8.dp, color = c.danger)
            }
        }
    }
}
