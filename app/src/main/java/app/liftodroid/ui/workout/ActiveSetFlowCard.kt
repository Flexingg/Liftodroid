@file:OptIn(ExperimentalSharedTransitionApi::class)

package app.liftodroid.ui.workout

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.runtime.mutableStateOf
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.background
import androidx.compose.ui.graphics.compositeOver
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.EmojiEvents
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.liftodroid.domain.LoadingProfile
import app.liftodroid.domain.PlateCalculator
import app.liftodroid.domain.PlateCount
import app.liftodroid.domain.Rm1Formula
import app.liftodroid.domain.Weight
import app.liftodroid.ui.components.FlowButton
import app.liftodroid.ui.components.FlowButtonStyle
import app.liftodroid.ui.components.ExerciseImage
import app.liftodroid.ui.components.FlowIconButton
import app.liftodroid.ui.components.FlowTonalIconButton
import app.liftodroid.ui.components.exerciseImageUrl
import app.liftodroid.ui.components.flowCard
import app.liftodroid.ui.components.flowPressable
import app.liftodroid.ui.theme.Flow
import app.liftodroid.ui.theme.FlowRadius
import app.liftodroid.ui.theme.FlowSpace
import app.liftodroid.ui.theme.FlowTargets
import app.liftodroid.ui.theme.LocalShowExerciseImages
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

sealed interface SetFlowEvent {
    /** Ready → Rest in one tap: log exactly what was prescribed. */
    data object LogAsPrescribed : SetFlowEvent
    data object OpenLogging : SetFlowEvent
    data class Reps(val delta: Int, val left: Boolean = false) : SetFlowEvent
    data class WeightStep(val up: Boolean) : SetFlowEvent
    /** Typed in instead of stepped: exactly what the lifter entered, not snapped to a loadable weight. */
    data class SetReps(val value: Int, val left: Boolean = false) : SetFlowEvent
    data class SetWeight(val value: Double) : SetFlowEvent
    data class SetUserVar(val name: String, val value: Double) : SetFlowEvent
    data class Rpe(val value: Double?) : SetFlowEvent
    data class UserVar(val name: String, val delta: Double) : SetFlowEvent
    data object Save : SetFlowEvent
    data object CancelLogging : SetFlowEvent
    data object StartHold : SetFlowEvent
    data object StopHold : SetFlowEvent
    data class NudgeRest(val deltaSec: Int) : SetFlowEvent
    data object SkipRest : SetFlowEvent
    /** Start the rest countdown by hand (auto-start is off in Settings). */
    data object StartRest : SetFlowEvent
    data object Finish : SetFlowEvent
    /** Show past sessions, e1RM and records for the exercise on the card. */
    data object OpenHistory : SetFlowEvent
    /** Ask to finish the whole workout now, even with sets left. The screen shows the confirmation. */
    data object RequestFinish : SetFlowEvent
}

/**
 * The one card that runs a workout. It never navigates: it morphs.
 *
 *   READY ──tap ✓──────────────▶ REST ──timer 0 / skip──▶ READY (next set)
 *     │                            ▲
 *     └─adjust / needs input─▶ LOGGING ─save─┘
 *     └─timed set─▶ HOLDING ─stop─▶ REST
 *
 * Fluid Motion: the container resizes with spring.morph (SizeTransform), content cross-fades with a
 * slight scale, and the load numeral is a shared element, so "100 kg" physically travels from the
 * hero position (Ready) into the stepper (Logging) and into the "Up next" line (Rest).
 * Light as signal: the contour glow is accent while lifting, rest-blue while resting, gold on a PR.
 */
@Composable
fun ActiveSetFlowCard(
    state: SetFlowState,
    profile: LoadingProfile?,
    onEvent: (SetFlowEvent) -> Unit,
    modifier: Modifier = Modifier,
    /** Show a "Start rest" button on the Ready card (Settings → rest doesn't start automatically). */
    manualRest: Boolean = false,
    /** Would this weight × reps on this set be a record? Drives the live "Record" tag. */
    isRecord: (SetTarget, Weight?, Int) -> Boolean = { _, _, _ -> false },
    /**
     * Folded down to a one-line bar so more of the list shows. Never while typing a set in (that always opens it).
     * Null [onCollapsedChange] = not collapsible (no handle).
     */
    collapsed: Boolean = false,
    onCollapsedChange: ((Boolean) -> Unit)? = null,
    /** The AirPods set tracker. Read only inside its own panel, so the card isn't redrawn for every sample. */
    tracker: androidx.compose.runtime.State<app.liftodroid.sensor.hub.TrackerUi>? = null,
    trackerActions: app.liftodroid.ui.sensor.TrackerActions = app.liftodroid.ui.sensor.TrackerActions(),
    /** The barbell camera's view of this set's bar (Home Assistant), if it's set up. */
    barbell: androidx.compose.runtime.State<app.liftodroid.data.BarbellUi>? = null,
    barbellActions: BarbellActions = BarbellActions(),
    rm1Formula: Rm1Formula = Rm1Formula.RTS,
) {
    val outer = Flow.colors
    val motion = Flow.motion
    val ms = androidx.compose.material3.MaterialTheme.colorScheme
    val tones = Flow.tones
    // State as color (Material 3 Expressive, like the watch): the whole card is the state's container color.
    val (stateContainer, stateContent, stateAccent) = when (state) {
        is SetFlowState.Resting -> (if (state.isPr) tones.record else tones.rest).let { Triple(it.container, it.content, it.accent) }
        is SetFlowState.Complete -> Triple(tones.done.container, tones.done.content, tones.done.accent)
        else -> Triple(ms.primaryContainer, ms.onPrimaryContainer, ms.primary)
    }
    val container by animateColorAsState(stateContainer, motion.gentle(), label = "cardColor")
    val content by animateColorAsState(stateContent, motion.gentle(), label = "cardContent")
    val accent by animateColorAsState(stateAccent, motion.gentle(), label = "cardAccent")
    // Inside the card, "text" means the card's on-color and inner surfaces are veils of it, so every element of
    // the card follows the state color without being recolored one by one.
    val c = outer.copy(
        textPrimary = content,
        textSecondary = content.copy(alpha = 0.78f),
        textTertiary = content.copy(alpha = 0.6f),
        divider = content.copy(alpha = 0.16f),
        accent = accent,
        surfaceSolid = content.copy(alpha = 0.10f).compositeOver(container),
        surfaceRaised = content.copy(alpha = 0.14f).compositeOver(container),
        glassThin = content.copy(alpha = 0.12f).compositeOver(container),
        glassRegular = content.copy(alpha = 0.12f).compositeOver(container),
        glassThick = content.copy(alpha = 0.18f).compositeOver(container),
    )
    // The card's corner radius breathes slightly between states: rounder (calmer) while resting.
    val radius by animateDpAsState(if (state is SetFlowState.Resting) 40.dp else 32.dp, motion.morph(), label = "radius")

    val folded = collapsed && onCollapsedChange != null && state !is SetFlowState.Logging

    androidx.compose.runtime.CompositionLocalProvider(app.liftodroid.ui.theme.LocalFlowColors provides c) {
    SharedTransitionLayout(modifier) {
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(if (folded) 28.dp else radius)).background(container)) {
            onCollapsedChange?.let { CollapseHandle(folded) { onCollapsedChange(it) } }
            AnimatedContent(
                targetState = state to folded,
                contentKey = { (st, f) -> if (f) "folded:${st::class.simpleName}" else st.phaseKey },
                transitionSpec = {
                    (fadeIn(motion.gentle()) + scaleIn(motion.morph(), initialScale = 0.94f)) togetherWith
                        (fadeOut(motion.gentle()) + scaleOut(motion.morph(), targetScale = 1.03f)) using
                        SizeTransform(clip = false) { _, _ -> motion.morph() }
                },
                label = "setFlow",
                modifier = Modifier.fillMaxWidth(),
            ) { (s, f) ->
                val shared = SharedScope(this@SharedTransitionLayout, this)
                if (f) {
                    FoldedContent(s, onEvent, onExpand = { onCollapsedChange?.invoke(false) }, tracker = tracker, trackerActions = trackerActions)
                    return@AnimatedContent
                }
                Column(Modifier.fillMaxWidth().padding(start = FlowSpace.s20, end = FlowSpace.s20, bottom = FlowSpace.s20, top = if (onCollapsedChange != null) 0.dp else FlowSpace.s20)) {
                    when (s) {
                        is SetFlowState.Ready -> ReadyContent(
                            s.target, shared, onEvent, manualRest, record = !s.target.isWarmup && isRecord(s.target, s.target.weight, s.target.reps ?: 0),
                            tracker = tracker, trackerActions = trackerActions, barbell = barbell, barbellActions = barbellActions,
                            rm1Formula = rm1Formula,
                        )
                        is SetFlowState.Logging -> LoggingContent(
                            s.target, s.draft, profile, shared, onEvent, s.adding, editing = s.editing,
                            record = s.adding != AddKind.WARMUP && !s.target.isWarmup && isRecord(s.target, s.draft.weight, s.draft.reps),
                            tracker = tracker,
                            rm1Formula = rm1Formula,
                        )
                        is SetFlowState.Holding -> HoldingContent(s, onEvent)
                        is SetFlowState.Resting -> RestingContent(s, shared, onEvent)
                        SetFlowState.Complete -> CompleteContent(onEvent)
                    }
                }
            }
        }
    }
    }
}

/**
 * The grab handle along the card's top edge: tap it, or drag down to fold the card / up to open it again.
 * Visible as a short pill, but the touch target is the full width and 28 dp tall.
 */
@Composable
fun CollapseHandle(folded: Boolean, onChange: (Boolean) -> Unit) {
    val c = Flow.colors
    val threshold = with(androidx.compose.ui.platform.LocalDensity.current) { 24.dp.toPx() }
    var drag by remember { mutableStateOf(0f) }
    Box(
        Modifier
            .fillMaxWidth()
            .height(28.dp)
            .clickable(onClickLabel = if (folded) "Expand" else "Collapse") { onChange(!folded) }
            .draggable(
                rememberDraggableState { drag += it },
                Orientation.Vertical,
                onDragStarted = { drag = 0f },
                onDragStopped = { v ->
                    if (drag > threshold || v > 800f) onChange(true) else if (drag < -threshold || v < -800f) onChange(false)
                },
            )
            .semantics { contentDescription = if (folded) "Expand the set card" else "Collapse the set card" },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(width = 40.dp, height = 5.dp).clip(RoundedCornerShape(50)).background(c.textTertiary.copy(alpha = 0.6f)))
    }
}

/** The card folded to one row: what's happening, and the one action you most likely want. Tap the row to open. */
@Composable
private fun FoldedContent(
    s: SetFlowState, onEvent: (SetFlowEvent) -> Unit, onExpand: () -> Unit,
    tracker: androidx.compose.runtime.State<app.liftodroid.sensor.hub.TrackerUi>? = null,
    trackerActions: app.liftodroid.ui.sensor.TrackerActions = app.liftodroid.ui.sensor.TrackerActions(),
) {
    val c = Flow.colors
    Row(
        Modifier.fillMaxWidth().clickable(onClickLabel = "Expand", onClick = onExpand).padding(start = FlowSpace.s20, end = FlowSpace.s12, bottom = FlowSpace.s12),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        when (s) {
            is SetFlowState.Ready -> {
                val t = s.target
                Column(Modifier.weight(1f)) {
                    Text(t.exerciseName, style = Flow.type.headline, color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        listOfNotNull(if (t.isWarmup) "Warm-up ${t.number}/${t.count}" else "Set ${t.number}/${t.count}", t.weight?.takeIf { it.value > 0 }?.display()?.let { "$it × ${t.repsLabel}" } ?: "× ${t.repsLabel}").joinToString(" · "),
                        style = Flow.type.label, color = if (t.isWarmup) c.warning else c.accent, maxLines = 1,
                    )
                    if (tracker != null && !t.isTimed) Box(Modifier.padding(top = 4.dp)) { app.liftodroid.ui.sensor.TrackerPill(tracker, trackerActions) }
                }
                if (t.isTimed) FlowIconButton(Icons.Rounded.PlayArrow, "Start ${t.exerciseName}", { onEvent(SetFlowEvent.StartHold) }, size = FlowTargets.primary, tint = c.accent)
                else FlowIconButton(
                    Icons.Rounded.Check, if (t.needsInput) "Log ${t.exerciseName}" else "Done: ${t.exerciseName} as prescribed",
                    { onEvent(if (t.needsInput) SetFlowEvent.OpenLogging else SetFlowEvent.LogAsPrescribed) }, size = FlowTargets.primary, tint = c.accent,
                )
            }
            is SetFlowState.Resting -> {
                val now = rememberFrameClock()
                val leftMs = (s.endsAtMs - now).coerceAtLeast(0)
                val ring = if (s.isPr) c.record else c.rest
                val progress = 1f - leftMs / (s.totalSec * 1000f).coerceAtLeast(1f)
                androidx.compose.foundation.Canvas(Modifier.size(40.dp)) {
                    val w = 4.dp.toPx()
                    val inset = androidx.compose.ui.geometry.Offset(w / 2, w / 2)
                    val arcSize = androidx.compose.ui.geometry.Size(size.width - w, size.height - w)
                    drawArc(ring.copy(alpha = 0.2f), 0f, 360f, false, inset, arcSize, style = androidx.compose.ui.graphics.drawscope.Stroke(w))
                    drawArc(ring, -90f, 360f * progress, false, inset, arcSize, style = androidx.compose.ui.graphics.drawscope.Stroke(w, cap = androidx.compose.ui.graphics.StrokeCap.Round))
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        "Rest ${formatClock(((leftMs + 999) / 1000).toInt())}", style = Flow.type.headline, color = c.textPrimary,
                        modifier = Modifier.semantics { contentDescription = "Rest, ${leftMs / 1000} seconds left" },
                    )
                    s.next?.let { n -> Text("Next: ${n.exerciseName} ${n.weight?.takeIf { it.value > 0 }?.display() ?: ""} × ${n.repsLabel}", style = Flow.type.label, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                }
                FlowIconButton(Icons.Rounded.SkipNext, "Skip rest", { onEvent(SetFlowEvent.SkipRest) }, size = FlowTargets.primary, tint = ring)
            }
            is SetFlowState.Holding -> {
                val now = rememberFrameClock()
                Text("Holding ${formatClock(((now - s.startedAtMs) / 1000).toInt())}", style = Flow.type.headline, color = c.textPrimary, modifier = Modifier.weight(1f))
                FlowIconButton(Icons.Rounded.Stop, "Stop", { onEvent(SetFlowEvent.StopHold) }, size = FlowTargets.primary, tint = c.accent)
            }
            SetFlowState.Complete -> {
                Text("Every set logged", style = Flow.type.headline, color = c.textPrimary, modifier = Modifier.weight(1f))
                FlowIconButton(Icons.Rounded.Check, "Finish workout", { onEvent(SetFlowEvent.Finish) }, size = FlowTargets.primary, tint = c.success)
            }
            is SetFlowState.Logging -> Unit // never folded
        }
    }
}

/** Bundles the two scopes a shared element needs, so content functions stay readable. */
class SharedScope(val transition: SharedTransitionScope, val visibility: AnimatedVisibilityScope)

@Composable
private fun Modifier.shared(key: String, scope: SharedScope): Modifier = with(scope.transition) {
    this@shared.sharedBounds(rememberSharedContentState(key), scope.visibility)
}

// ---------------------------------------------------------------- READY

@Composable
private fun ReadyContent(
    t: SetTarget, shared: SharedScope, onEvent: (SetFlowEvent) -> Unit, manualRest: Boolean = false, record: Boolean = false,
    tracker: androidx.compose.runtime.State<app.liftodroid.sensor.hub.TrackerUi>? = null,
    trackerActions: app.liftodroid.ui.sensor.TrackerActions = app.liftodroid.ui.sensor.TrackerActions(),
    barbell: androidx.compose.runtime.State<app.liftodroid.data.BarbellUi>? = null,
    barbellActions: BarbellActions = BarbellActions(),
    rm1Formula: Rm1Formula = Rm1Formula.RTS,
) {
    val c = Flow.colors
    SetHeader(t, shared, onEvent, record)
    Spacer(Modifier.height(FlowSpace.s8))
    Row(verticalAlignment = Alignment.Bottom) {
        Text(
            t.weight?.let { Weight.formatNumber(it.value) } ?: "BW",
            style = Flow.type.numeralHero, color = c.textPrimary,
            modifier = Modifier.shared("load:${t.setId}", shared),
        )
        Text(t.weight?.unit?.suffix.orEmpty(), style = Flow.type.titleMd, color = c.textSecondary, modifier = Modifier.padding(start = 6.dp, bottom = 14.dp))
        Spacer(Modifier.weight(1f))
        Column(horizontalAlignment = Alignment.End, modifier = Modifier.padding(bottom = 8.dp)) {
            Text(
                if (t.isTimed) "${t.holdSec}s" else "× ${t.repsLabel}",
                style = Flow.type.numeralLarge, color = c.textPrimary,
                modifier = Modifier.shared("reps:${t.setId}", shared),
            )
            t.targetRpe?.let { Text("@ RPE ${Weight.formatNumber(it)}", style = Flow.type.label, color = c.textSecondary) }
            if (!t.isWarmup && !t.isTimed) {
                LiveE1rmPill(weight = t.weight, reps = t.reps, rpe = t.targetRpe, rm1Formula = rm1Formula)
            }
        }
    }
    if (t.rewritePending) PendingRewriteNote()
    if (t.plates.isNotEmpty()) {
        Spacer(Modifier.height(FlowSpace.s12))
        PlateStrip(t.plates, modifier = Modifier.shared("plates:${t.setId}", shared))
    }
    // Barbell camera: what it sees on the bar, and whether that's what gets logged.
    if (barbell != null) {
        val on by remember(barbell) { androidx.compose.runtime.derivedStateOf { barbell.value.decision !is app.liftodroid.domain.barbell.BarbellDecision.Off && barbell.value.setId == t.setId } }
        if (on) {
            Spacer(Modifier.height(FlowSpace.s12))
            BarbellChip(barbell, barbellActions)
        }
    }
    val cameraWeight by remember(barbell, t.setId) { androidx.compose.runtime.derivedStateOf { barbell?.value?.loggedWeight(t.setId) } }
    // AirPods: are they on, do I need to start the set, is it counting, how fast.
    if (tracker != null && !t.isTimed) {
        val shown by remember(tracker) { androidx.compose.runtime.derivedStateOf { tracker.value.status != app.liftodroid.sensor.hub.TrackerStatus.OFF } }
        if (shown) {
            Spacer(Modifier.height(FlowSpace.s12))
            app.liftodroid.ui.sensor.TrackerPanel(tracker, trackerActions)
        }
    }
    // Reps the AirPods have counted, to put on the Done button.
    val counted by remember(tracker) {
        androidx.compose.runtime.derivedStateOf {
            tracker?.value?.takeIf {
                (it.status == app.liftodroid.sensor.hub.TrackerStatus.COUNTING || it.status == app.liftodroid.sensor.hub.TrackerStatus.STOPPED) && it.config.autoReps
            }?.reps?.takeIf { it > 0 }
        }
    }
    Spacer(Modifier.height(FlowSpace.s20))
    // Thumb zone: the primary action spans the card's full width at the very bottom of the screen.
    Row(horizontalArrangement = Arrangement.spacedBy(FlowSpace.s12), verticalAlignment = Alignment.CenterVertically) {
        FlowIconButton(Icons.Rounded.Tune, "Adjust set", onClick = { onEvent(SetFlowEvent.OpenLogging) }, size = FlowTargets.primary)
        if (manualRest) FlowIconButton(Icons.Rounded.Timer, "Start rest", onClick = { onEvent(SetFlowEvent.StartRest) }, size = FlowTargets.primary)
        when {
            t.isTimed -> FlowButton("Start hold", { onEvent(SetFlowEvent.StartHold) }, Modifier.weight(1f), icon = Icons.Rounded.Timer, height = FlowTargets.primary)
            t.needsInput -> FlowButton(if (t.isAmrap) "Log reps" else "Log set", { onEvent(SetFlowEvent.OpenLogging) }, Modifier.weight(1f), icon = Icons.Rounded.Check, height = FlowTargets.primary)
            else -> FlowButton(
                listOfNotNull(
                    counted?.let { n -> if (n == 1) "1 rep" else "$n reps" },
                    cameraWeight?.let { w -> "${Weight.formatNumber(w.value)} ${w.unit.suffix}" },
                ).takeIf { it.isNotEmpty() }?.joinToString(" × ", prefix = "Log ") ?: "Done",
                { onEvent(SetFlowEvent.LogAsPrescribed) }, Modifier.weight(1f), icon = Icons.Rounded.Check, height = FlowTargets.primary,
            )
        }
    }
}

// ---------------------------------------------------------------- LOGGING

@Composable
private fun LoggingContent(
    t: SetTarget, d: SetDraft, profile: LoadingProfile?, shared: SharedScope, onEvent: (SetFlowEvent) -> Unit,
    adding: AddKind? = null, record: Boolean = false, editing: Boolean = false,
    tracker: androidx.compose.runtime.State<app.liftodroid.sensor.hub.TrackerUi>? = null,
    rm1Formula: Rm1Formula = Rm1Formula.RTS,
) {
    val c = Flow.colors
    SetHeader(t, shared, onEvent, record)

    when (adding) {
        AddKind.SET -> Text("Extra set: saved to Liftosaur like any other", style = Flow.type.caption, color = c.textSecondary)
        AddKind.WARMUP -> Text("Extra warm-up: kept in this workout's notes, not counted as a work set", style = Flow.type.caption, color = c.warning)
        null -> if (editing) Text("Editing a logged set: saving updates it", style = Flow.type.caption, color = c.accent)
    }

    val trackerUi = tracker?.value
    val detectedReps = trackerUi?.takeIf { it.reps > 0 }?.reps ?: t.completed?.reps
    val isTrackingCorrection = trackerUi != null && trackerUi.reps > 0 && trackerUi.status == app.liftodroid.sensor.hub.TrackerStatus.STOPPED
    val isCorrectingModel = editing || isTrackingCorrection

    if (isCorrectingModel) {
        androidx.compose.material3.Surface(
            shape = RoundedCornerShape(FlowRadius.sm),
            color = c.accent.copy(alpha = 0.12f),
            modifier = Modifier.fillMaxWidth().padding(top = FlowSpace.s8)
        ) {
            Row(
                modifier = Modifier.padding(horizontal = FlowSpace.s12, vertical = FlowSpace.s8),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Rounded.AutoFixHigh, contentDescription = null, tint = c.accent, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(FlowSpace.s8))
                Column {
                    Text(
                        "Correcting AI Motion Model",
                        style = Flow.type.label,
                        color = c.accent
                    )
                    Text(
                        if (detectedReps != null && detectedReps != d.reps)
                            "Detected $detectedReps reps · Saving ${d.reps} reps trains detection sensitivity for ${t.exerciseName}"
                        else
                            "Actual reps entered here will calibrate the movement template for ${t.exerciseName}",
                        style = Flow.type.caption,
                        color = c.textSecondary
                    )
                }
            }
        }
    }
    Spacer(Modifier.height(FlowSpace.s16))

    Stepper(
        label = if (t.isUnilateral) "Reps · right" else "Reps",
        value = d.reps.toString(),
        onMinus = { onEvent(SetFlowEvent.Reps(-1)) },
        onPlus = { onEvent(SetFlowEvent.Reps(+1)) },
        valueModifier = Modifier.shared("reps:${t.setId}", shared),
        typeIn = TypeIn(d.reps.toString(), decimal = false) { v -> v.toDoubleOrNull()?.let { onEvent(SetFlowEvent.SetReps(it.toInt())) } },
    )
    if (t.isUnilateral && d.repsLeft != null) {
        Spacer(Modifier.height(FlowSpace.s12))
        Stepper(
            "Reps · left", d.repsLeft.toString(), { onEvent(SetFlowEvent.Reps(-1, left = true)) }, { onEvent(SetFlowEvent.Reps(+1, left = true)) },
            typeIn = TypeIn(d.repsLeft.toString(), decimal = false) { v -> v.toDoubleOrNull()?.let { onEvent(SetFlowEvent.SetReps(it.toInt(), left = true)) } },
        )
    }
    val dWeight = d.weight
    if (dWeight != null) {
        Spacer(Modifier.height(FlowSpace.s12))
        Stepper(
            label = "Weight",
            value = dWeight.display(),
            onMinus = { onEvent(SetFlowEvent.WeightStep(up = false)) },
            onPlus = { onEvent(SetFlowEvent.WeightStep(up = true)) },
            valueModifier = Modifier.shared("load:${t.setId}", shared),
            repeatOnHold = true,
            typeIn = TypeIn(Weight.formatNumber(dWeight.value), decimal = true, suffix = dWeight.unit.suffix) { v ->
                v.toDoubleOrNull()?.let { onEvent(SetFlowEvent.SetWeight(it)) }
            },
        )
        profile?.let { PlateCalculator.breakdown(dWeight, it) }?.let { b ->
            Spacer(Modifier.height(FlowSpace.s8))
            PlateStrip(b.perSide, modifier = Modifier.shared("plates:${t.setId}", shared))
            if (!b.isExact) Text("Closest loadable: ${b.achieved.display()}", style = Flow.type.caption, color = c.warning)
        }
    }
    t.promptedVars.forEach { name ->
        Spacer(Modifier.height(FlowSpace.s12))
        Stepper(
            name, Weight.formatNumber(d.userVars[name] ?: 0.0), { onEvent(SetFlowEvent.UserVar(name, -1.0)) }, { onEvent(SetFlowEvent.UserVar(name, 1.0)) },
            typeIn = TypeIn(Weight.formatNumber(d.userVars[name] ?: 0.0), decimal = true) { v -> v.toDoubleOrNull()?.let { onEvent(SetFlowEvent.SetUserVar(name, it)) } },
        )
    }
    if (t.logRpe || d.rpe != null) {
        Spacer(Modifier.height(FlowSpace.s16))
        RpePicker(d.rpe) { onEvent(SetFlowEvent.Rpe(it)) }
    }
    if (adding != AddKind.WARMUP && !t.isWarmup && !t.isTimed) {
        LiveE1rmPill(
            weight = d.weight,
            reps = d.reps,
            rpe = d.rpe,
            rm1Formula = rm1Formula,
            modifier = Modifier.padding(top = FlowSpace.s12),
        )
    }
    Spacer(Modifier.height(FlowSpace.s20))
    Row(horizontalArrangement = Arrangement.spacedBy(FlowSpace.s12)) {
        FlowIconButton(Icons.Rounded.Close, "Cancel", onClick = { onEvent(SetFlowEvent.CancelLogging) }, size = FlowTargets.primary)
        FlowButton(
            when {
                editing -> "Update set"
                isTrackingCorrection -> "Save & Train Model"
                adding == AddKind.WARMUP -> "Save warm-up"
                else -> "Save set"
            },
            { onEvent(SetFlowEvent.Save) },
            Modifier.weight(1f),
            icon = if (isTrackingCorrection) Icons.Rounded.AutoFixHigh else Icons.Rounded.Check,
            enabled = !(t.logRpe && d.rpe == null),
        )
    }
}

@Composable
private fun LiveE1rmPill(
    weight: Weight?,
    reps: Int?,
    rpe: Double?,
    rm1Formula: Rm1Formula,
    modifier: Modifier = Modifier,
) {
    if (weight == null || weight.value <= 0.0 || reps == null || reps !in 1..12) return
    val est = Rm1Formula.estimate1Rm(weight.value, reps, rpe ?: 10.0, rm1Formula) ?: return
    val c = Flow.colors
    Box(
        modifier
            .padding(top = 4.dp)
            .clip(FlowRadius.pill)
            .background(c.surfaceRaised.copy(alpha = 0.85f))
            .padding(horizontal = 10.dp, vertical = 4.dp),
    ) {
        Text(
            "e1RM ~${Weight.formatNumber1(est)} ${weight.unit.suffix}",
            style = Flow.type.caption,
            color = c.textSecondary,
        )
    }
}

/** What a stepper needs to let the lifter type the value: the plain number to edit, and what to do with the text. */
internal class TypeIn(val text: String, val decimal: Boolean, val suffix: String? = null, val onCommit: (String) -> Unit)

@Composable
internal fun Stepper(
    label: String,
    value: String,
    onMinus: () -> Unit,
    onPlus: () -> Unit,
    valueModifier: Modifier = Modifier,
    repeatOnHold: Boolean = false,
    typeIn: TypeIn? = null,
) {
    val c = Flow.colors
    var editing by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        FlowIconButton(Icons.Rounded.Remove, "Decrease $label", onMinus, onLongPress = if (repeatOnHold) onMinus else null)
        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(label.uppercase(), style = Flow.type.caption, color = c.textSecondary)
                if (typeIn != null) {
                    Spacer(Modifier.width(4.dp))
                    Icon(Icons.Rounded.Edit, contentDescription = null, tint = c.textTertiary, modifier = Modifier.size(12.dp))
                }
            }
            if (editing && typeIn != null) {
                TypeInField(typeIn, label) { editing = false }
            } else {
                Text(
                    value, style = Flow.type.display, color = c.textPrimary, textAlign = TextAlign.Center,
                    modifier = valueModifier
                        .then(if (typeIn != null) Modifier.clickable(onClickLabel = "Type $label") { editing = true } else Modifier)
                        .semantics { liveRegion = LiveRegionMode.Polite; contentDescription = "$label $value" },
                )
            }
        }
        FlowIconButton(Icons.Rounded.Add, "Increase $label", onPlus, onLongPress = if (repeatOnHold) onPlus else null)
    }
}

/** Inline numeric entry: all text selected so typing replaces it, committed on Done or when focus leaves. */
@Composable
private fun TypeInField(typeIn: TypeIn, label: String, onClose: () -> Unit) {
    val c = Flow.colors
    var field by remember { mutableStateOf(TextFieldValue(typeIn.text, TextRange(0, typeIn.text.length))) }
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    var committed by remember { mutableStateOf(false) }
    var hadFocus by remember { mutableStateOf(false) }
    fun commit() {
        if (committed) return
        committed = true
        typeIn.onCommit(field.text.replace(',', '.').trim())
        onClose()
    }
    LaunchedEffect(Unit) { focus.requestFocus(); keyboard?.show() }
    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.Center) {
        BasicTextField(
            value = field,
            onValueChange = { field = it },
            singleLine = true,
            textStyle = Flow.type.display.copy(color = c.textPrimary, textAlign = TextAlign.Center),
            cursorBrush = SolidColor(c.accent),
            keyboardOptions = KeyboardOptions(keyboardType = if (typeIn.decimal) KeyboardType.Decimal else KeyboardType.Number, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { commit() }),
            modifier = Modifier
                .width(IntrinsicSize.Min)
                .defaultMinSize(minWidth = 96.dp)
                .focusRequester(focus)
                .onFocusChanged { if (it.isFocused) hadFocus = true else if (hadFocus) commit() }
                .semantics { contentDescription = "Type $label" },
            decorationBox = { inner ->
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    inner()
                    Box(Modifier.fillMaxWidth().height(2.dp).background(c.accent))
                }
            },
        )
        typeIn.suffix?.let { Text(" $it", style = Flow.type.titleMd, color = c.textSecondary, modifier = Modifier.padding(bottom = 6.dp)) }
    }
}

@Composable
private fun RpePicker(selected: Double?, onPick: (Double?) -> Unit) {
    val c = Flow.colors
    val options = listOf(6.0, 7.0, 7.5, 8.0, 8.5, 9.0, 9.5, 10.0)
    Text("RPE", style = Flow.type.caption, color = c.textSecondary)
    Spacer(Modifier.height(FlowSpace.s8))
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(FlowSpace.s8)) {
        options.forEach { v ->
            val on = selected == v
            val bg by animateColorAsState(if (on) c.accent else c.accent.copy(alpha = 0.10f), Flow.motion.gentle(), label = "rpe")
            Box(
                Modifier
                    .size(width = 64.dp, height = 56.dp)
                    .flowPressable(small = true) { onPick(if (on) null else v) }
                    .clip(FlowRadius.pill)
                    .background(bg),
                contentAlignment = Alignment.Center,
            ) {
                Text(Weight.formatNumber(v), style = Flow.type.headline, color = if (on) c.onAccent else c.accent)
            }
        }
    }
}

// ---------------------------------------------------------------- HOLDING (timed sets)

@Composable
private fun HoldingContent(s: SetFlowState.Holding, onEvent: (SetFlowEvent) -> Unit) {
    val c = Flow.colors
    val now = rememberFrameClock()
    val elapsed = ((now - s.startedAtMs) / 1000).toInt().coerceAtLeast(0)
    val target = s.target.holdSec ?: 0
    Text(
        listOfNotNull(s.target.exerciseName, if (s.target.isUnilateral) (if (s.leftSideDoneSec == null) "right side" else "left side") else null).joinToString(" · "),
        style = Flow.type.headline, color = c.textSecondary,
    )
    Box(Modifier.fillMaxWidth().height(220.dp), contentAlignment = Alignment.Center) {
        LuminousRing(progress = if (target > 0) elapsed / target.toFloat() else 0f, color = if (elapsed >= target) c.success else c.accent, modifier = Modifier.size(200.dp))
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(formatClock(elapsed), style = Flow.type.numeralLarge, color = c.textPrimary)
            Text("of ${formatClock(target)}", style = Flow.type.label, color = c.textSecondary)
        }
    }
    FlowButton(
        if (s.target.isUnilateral && s.leftSideDoneSec == null) "Switch side" else "Stop",
        { onEvent(SetFlowEvent.StopHold) }, Modifier.fillMaxWidth(), icon = Icons.Rounded.Stop, height = FlowTargets.hero,
    )
}

// ---------------------------------------------------------------- RESTING

@Composable
private fun RestingContent(s: SetFlowState.Resting, shared: SharedScope, onEvent: (SetFlowEvent) -> Unit) {
    val c = Flow.colors
    val now = rememberFrameClock()
    val leftMs = (s.endsAtMs - now).coerceAtLeast(0)
    val progress = 1f - leftMs / (s.totalSec * 1000f).coerceAtLeast(1f)
    val ringColor = if (s.isPr) c.record else c.rest

    if (s.isPr) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.EmojiEvents, null, tint = c.record)
            Spacer(Modifier.width(8.dp))
            Text("New estimated 1RM", style = Flow.type.headline, color = c.record)
        }
        Spacer(Modifier.height(FlowSpace.s8))
    }
    Box(Modifier.fillMaxWidth().height(256.dp), contentAlignment = Alignment.Center) {
        LuminousRing(progress, ringColor, Modifier.size(244.dp))
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("REST", style = Flow.type.caption, color = c.textSecondary)
            Text(
                formatClock(((leftMs + 999) / 1000).toInt()),
                // Sized to sit inside the ring with margin; still ~2x the type of any other label.
                style = Flow.type.numeralHero.copy(fontSize = 68.sp, lineHeight = 72.sp), color = c.textPrimary,
                modifier = Modifier.semantics { contentDescription = "Rest, ${leftMs / 1000} seconds left" },
            )
        }
    }
    s.next?.let { n ->
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.weight(1f)) {
                Text("UP NEXT", style = Flow.type.caption, color = c.textSecondary)
                Text(n.exerciseName, style = Flow.type.headline, color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text(n.weight?.display() ?: "BW", style = Flow.type.titleMd, color = c.textPrimary, modifier = Modifier.shared("load:${n.setId}", shared))
            Text("  × ${n.repsLabel}", style = Flow.type.titleMd, color = c.textSecondary, modifier = Modifier.shared("reps:${n.setId}", shared))
        }
        if (n.plates.isNotEmpty()) {
            Spacer(Modifier.height(FlowSpace.s8))
            PlateStrip(n.plates, compact = true, modifier = Modifier.shared("plates:${n.setId}", shared))
        }
        Spacer(Modifier.height(FlowSpace.s16))
    }
    Row(horizontalArrangement = Arrangement.spacedBy(FlowSpace.s12), verticalAlignment = Alignment.CenterVertically) {
        FlowIconButton(Icons.Rounded.Remove, "Rest 15 seconds less", { onEvent(SetFlowEvent.NudgeRest(-15)) }, size = FlowTargets.primary) {
            Text("−15", style = Flow.type.headline, color = c.textPrimary)
        }
        FlowButton("Lift", { onEvent(SetFlowEvent.SkipRest) }, Modifier.weight(1f), icon = Icons.Rounded.SkipNext, color = ringColor)
        FlowIconButton(Icons.Rounded.Add, "Rest 30 seconds more", { onEvent(SetFlowEvent.NudgeRest(30)) }, size = FlowTargets.primary) {
            Text("+30", style = Flow.type.headline, color = c.textPrimary)
        }
    }
}

// ---------------------------------------------------------------- COMPLETE

@Composable
private fun CompleteContent(onEvent: (SetFlowEvent) -> Unit) {
    val c = Flow.colors
    Text("Every set logged", style = Flow.type.titleLg, color = c.textPrimary)
    Text("Finishing hands your sets to Liftosaur, which runs your progression.", style = Flow.type.body, color = c.textSecondary)
    Spacer(Modifier.height(FlowSpace.s20))
    FlowButton("Finish workout", { onEvent(SetFlowEvent.Finish) }, Modifier.fillMaxWidth(), color = c.success, icon = Icons.Rounded.Check, height = FlowTargets.hero)
}

// ---------------------------------------------------------------- pieces

@Composable
private fun SetHeader(t: SetTarget, shared: SharedScope, onEvent: (SetFlowEvent) -> Unit, record: Boolean = false) {
    val c = Flow.colors
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().shared("header:${t.setId}", shared)) {
        ExerciseImage(t.imageUrl, size = 48.dp, contentDescription = t.exerciseName)
        if (exerciseImageUrl(t.imageUrl) != null && LocalShowExerciseImages.current) Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(t.exerciseName, style = Flow.type.titleMd, color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                listOfNotNull(
                    if (t.isWarmup) "Warm-up ${t.number}/${t.count}" else "Set ${t.number}/${t.count}",
                    t.supersetLabel?.let { "Superset $it" },
                ).joinToString(" · "),
                style = Flow.type.label, color = if (t.isWarmup) c.warning else c.accent,
            )
            if (record) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.semantics(mergeDescendants = true) {}) {
                    Icon(Icons.Rounded.EmojiEvents, null, tint = c.record, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("Record if you hit this", style = Flow.type.caption, color = c.record)
                }
            }
        }
        FlowTonalIconButton(Icons.Rounded.History, "Exercise history", { onEvent(SetFlowEvent.OpenHistory) })
        Spacer(Modifier.width(8.dp))
        FlowTonalIconButton(Icons.Rounded.Flag, "Finish workout early", { onEvent(SetFlowEvent.RequestFinish) }, tint = c.success)
    }
}

@Composable
private fun PendingRewriteNote() {
    Text(
        "Target may update once your last set syncs",
        style = Flow.type.caption, color = Flow.colors.warning,
        modifier = Modifier.padding(top = 4.dp),
    )
}

/** One side of the bar, heaviest plate innermost. Plate height scales with weight; colours follow kg convention. */
@Composable
fun PlateStrip(perSide: List<PlateCount>, modifier: Modifier = Modifier, compact: Boolean = false) {
    val c = Flow.colors
    val h = if (compact) 36.dp else 56.dp
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Canvas(Modifier.width(if (compact) 120.dp else 168.dp).height(h)) {
            val sleeveY = size.height / 2
            drawRoundRect(c.textTertiary, Offset(0f, sleeveY - 3.dp.toPx()), Size(size.width, 6.dp.toPx()), androidx.compose.ui.geometry.CornerRadius(3.dp.toPx()))
            var x = 4.dp.toPx()
            val maxKg = 25.0
            perSide.forEach { p ->
                val kg = p.weight.to(app.liftodroid.domain.WeightUnit.KG).value
                val ph = (size.height * (0.35 + 0.65 * (kg / maxKg).coerceAtMost(1.0))).toFloat()
                val pw = (if (kg >= 10) 9.dp else 6.dp).toPx()
                repeat(p.num) {
                    val corner = androidx.compose.ui.geometry.CornerRadius(2.dp.toPx())
                    drawRoundRect(plateColor(kg), Offset(x, sleeveY - ph / 2), Size(pw, ph), corner)
                    // Hairline edge so white/grey plates still read on a white card.
                    drawRoundRect(c.textTertiary, Offset(x, sleeveY - ph / 2), Size(pw, ph), corner, style = Stroke(1.dp.toPx()))
                    x += pw + 2.dp.toPx()
                }
            }
        }
        Spacer(Modifier.width(FlowSpace.s12))
        Column(Modifier.semantics(mergeDescendants = true) { contentDescription = "Plates per side: " + perSide.joinToString { "${it.num} of ${it.weight.display()}" }.ifEmpty { "none, empty bar" } }) {
            Text("EACH SIDE" + (perSide.firstOrNull()?.weight?.unit?.let { " · ${it.suffix.uppercase()}" } ?: ""), style = Flow.type.caption, color = c.textTertiary)
            Text(
                if (perSide.isEmpty()) "Empty bar" else plateText(perSide),
                style = if (compact) Flow.type.caption else Flow.type.label, color = c.textSecondary,
            )
        }
    }
}

private fun plateColor(kg: Double): Color = when {
    kg >= 24 -> Color(0xFFE5383B)
    kg >= 19 -> Color(0xFF2F6BFF)
    kg >= 14 -> Color(0xFFF5C518)
    kg >= 9 -> Color(0xFF22B35E)
    kg >= 4 -> Color(0xFFE8E8EA)
    else -> Color(0xFF8E8E93)
}

/** Progress ring with a luminous "comet" head at the leading edge: light as progress signal. */
@Composable
fun LuminousRing(progress: Float, color: Color, modifier: Modifier = Modifier) {
    val track = Flow.colors.divider
    Canvas(modifier) {
        val stroke = 14.dp.toPx()
        val inset = stroke / 2 + 8.dp.toPx()
        val arcSize = Size(size.width - inset * 2, size.height - inset * 2)
        val topLeft = Offset(inset, inset)
        val sweep = 360f * progress.coerceIn(0f, 1f)
        drawArc(track, 0f, 360f, false, topLeft, arcSize, style = Stroke(stroke))
        // sweepGradient starts at 3 o'clock; rotate so it starts at 12 and brightens toward the head.
        rotate(-90f) {
            drawArc(
                Brush.sweepGradient(
                    0f to color.copy(alpha = 0.35f),
                    (sweep / 360f).coerceIn(0.001f, 0.998f) to color,
                    1f to color.copy(alpha = 0.35f), // the round start cap wraps to ~360°: keep it dim
                    center = center,
                ),
                0f, sweep, false, topLeft, arcSize, style = Stroke(stroke, cap = StrokeCap.Round),
            )
        }
        if (sweep > 0f) {
            val a = (sweep - 90f) * PI.toFloat() / 180f
            val r = arcSize.width / 2
            val head = Offset(center.x + r * cos(a), center.y + r * sin(a))
            drawCircle(Brush.radialGradient(listOf(color.copy(alpha = 0.55f), Color.Transparent), head, stroke * 1.8f), stroke * 1.8f, head)
            drawCircle(Color.White.copy(alpha = 0.9f), stroke * 0.28f, head)
        }
    }
}

/** Wall-clock that ticks every frame while composed, for smooth ring motion. */
@Composable
fun rememberFrameClock(): Long {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) withFrameMillis { now = System.currentTimeMillis() }
    }
    return now
}

fun formatClock(sec: Int): String = "%d:%02d".format(sec / 60, sec % 60)
