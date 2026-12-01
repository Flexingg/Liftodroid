package app.liftodroid.wear.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import app.liftodroid.wear.session.RepUi
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.EmojiEvents
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.CircularProgressIndicator
import androidx.wear.compose.material3.EdgeButtonSize
import androidx.wear.compose.material3.FilledTonalIconButton
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.IconButtonDefaults
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ProgressIndicatorDefaults
import androidx.wear.compose.material3.Text
import app.liftodroid.domain.Weight
import app.liftodroid.ui.workout.SetDraft
import app.liftodroid.ui.workout.SetFlowState
import app.liftodroid.ui.workout.SetTarget
import java.text.DateFormat
import java.util.Date

/** The open-at-the-bottom arc used for every ring, leaving room for the edge button. */
private const val ArcStart = 120f
private const val ArcEnd = 60f

class SetPageActions(
    val onSelect: (Field) -> Unit,
    val onCrown: (Int) -> Unit,
    val onDone: () -> Unit,
    val onStopHold: () -> Unit,
    val onSkipRest: () -> Unit,
    val onAdjustRest: (Int) -> Unit,
    val onFinish: () -> Unit,
    /** What the double pinch does on the set card (start/stop mode starts and stops counting before logging). */
    val onPinch: (() -> Unit)? = null,
    /** Open this lift's history (tap the exercise name). */
    val onHistory: (SetTarget) -> Unit = {},
    /** "Last time 225 lb × 5, 5, 5", if history has it. */
    val lastTime: (SetTarget) -> String? = { null },
)

/**
 * The page you live on during a workout. One card that morphs between the set to do, the rest countdown, a timed
 * hold, and "all done", with the main action always at the bottom edge and on the double pinch.
 */
@Composable
fun SetPage(
    ui: WorkoutUi,
    heartRate: () -> Int?,
    active: Boolean,
    ambient: Boolean,
    actions: SetPageActions,
    reps: () -> RepUi = { RepUi() },
) {
    AnimatedContent(
        targetState = ui.flow,
        contentKey = { it.phaseKey },
        transitionSpec = {
            (fadeIn(spring(stiffness = 400f)) + scaleIn(spring(dampingRatio = 0.75f, stiffness = 380f), initialScale = 0.92f))
                .togetherWith(fadeOut(spring(stiffness = 600f)) + scaleOut(targetScale = 1.04f))
        },
        label = "setCard",
    ) { flow ->
        // While the card morphs, the outgoing card is still composed: only the incoming one may hold the gesture.
        val active = active && flow.phaseKey == ui.flow.phaseKey
        when (flow) {
            is SetFlowState.Ready, is SetFlowState.Logging -> {
                val t = ui.target ?: return@AnimatedContent
                SetCard(ui, t, ui.draft ?: SetDraft.from(t), heartRate, active, actions, reps)
            }
            is SetFlowState.Holding -> HoldCard(ui, flow, heartRate, active, actions)
            is SetFlowState.Resting -> RestCard(ui, flow, heartRate, active, ambient, actions)
            SetFlowState.Complete -> CompleteCard(ui, active, actions)
        }
    }
}

@Composable
private fun SetCard(ui: WorkoutUi, t: SetTarget, d: SetDraft, heartRate: () -> Int?, active: Boolean, actions: SetPageActions, reps: () -> RepUi) {
    val logging = ui.flow as? SetFlowState.Logging
    val adding = logging?.adding != null
    val fields = ui.fields(t)
    Box(Modifier.fillMaxSize().crownSteps(active) { actions.onCrown(it) }) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(top = 26.dp, start = 18.dp, end = 18.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                val label = when {
                    adding -> if (t.isWarmup) "New warm-up" else "New set"
                    ui.editing -> "Editing set ${t.number}"
                    t.isWarmup -> "Warm-up ${t.number}/${t.count}"
                    else -> "Set ${t.number} of ${t.count}"
                }
                Pill(label, if (t.isWarmup) LiftoTones.Warmup else LiftoTones.lift())
                t.supersetLabel?.let { Pill("SS $it", LiftoTones.Rest) }
                if (t.isAmrap) Pill("AMRAP", LiftoTones.Record)
                HeartRate(heartRate)
            }
            CenterText(
                t.exerciseName, MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(top = 4.dp).clickable(onClickLabel = "History", role = androidx.compose.ui.semantics.Role.Button) { actions.onHistory(t) },
            )
            Spacer(Modifier.height(4.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                val showWeight = Field.Weight in fields
                if (showWeight) {
                    ValueBox(
                        value = Fmt.weight(d.weight), unit = d.weight?.unit?.suffix ?: ui.unit.suffix,
                        selected = ui.focus == Field.Weight, onClick = { actions.onSelect(Field.Weight) },
                        a11y = "Weight ${d.weight?.display() ?: "none"}",
                    )
                    Text("×", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 4.dp))
                }
                if (t.isTimed) {
                    ValueBox(
                        value = Fmt.clock((d.holdSec ?: t.holdSec ?: 0) * 1000L), unit = "hold",
                        selected = false, onClick = {}, a11y = "Hold ${t.holdSec} seconds",
                    )
                } else {
                    ValueBox(
                        value = "${d.reps}", unit = if (t.isUnilateral) "R" else if (t.isAmrap) "max" else "reps",
                        selected = ui.focus == Field.Reps, onClick = { actions.onSelect(Field.Reps) },
                        a11y = "${d.reps} reps",
                        style = if (showWeight) MaterialTheme.typography.numeralMedium else MaterialTheme.typography.numeralLarge,
                    )
                }
            }
            val extras = fields.filter { it != Field.Weight && it != Field.Reps }
            if (extras.isNotEmpty()) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.padding(top = 2.dp)) {
                    extras.take(3).forEach { f ->
                        val (v, u) = when (f) {
                            Field.RepsLeft -> "${d.repsLeft ?: d.reps}" to "L"
                            Field.Rpe -> Fmt.rpe(d.rpe ?: t.targetRpe) to "RPE"
                            is Field.Var -> Fmt.num(d.userVars[f.name] ?: 0.0) to f.name
                            else -> "" to ""
                        }
                        ValueBox(v, u, ui.focus == f, { actions.onSelect(f) }, "$u $v", style = MaterialTheme.typography.titleMedium)
                    }
                }
            }
            RepOrInfo(t, d, showInfo = extras.isEmpty(), reps = reps)
        }
        val startStop = LocalStartStopPinch.current && !t.isTimed && logging == null
        PinchEdgeButton(
            onClick = actions.onDone,
            onPinch = if (startStop) actions.onPinch else null,
            pinchLabel = if (t.isTimed && logging == null) "Start hold" else if (startStop) "Start or stop the set" else "Log set",
            pinchActive = active,
            buttonSize = EdgeButtonSize.Medium,
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            val (icon, text) = when {
                t.isTimed && logging == null -> Icons.Rounded.PlayArrow to "Start"
                ui.editing -> Icons.Rounded.Check to "Update"
                adding -> Icons.Rounded.Add to "Add"
                else -> Icons.Rounded.Check to "Done"
            }
            Icon(icon, contentDescription = null, modifier = Modifier.size(ButtonDefaults.SmallIconSize))
            Text(text, modifier = Modifier.padding(start = 4.dp))
        }
    }
}

/**
 * While the wrist is counting: one bar per rep (height = its concentric speed, green → amber → red as the set slows)
 * and the last rep's speed and loss. Before the first rep: the plates line. Reads [reps] itself, so a counted rep
 * redraws this strip, not the card.
 */
@Composable
private fun RepOrInfo(t: SetTarget, d: SetDraft, showInfo: Boolean, reps: () -> RepUi) {
    val r = reps()
    val startStop = LocalStartStopPinch.current && !t.isTimed
    val mine = r.setId == t.setId
    // Start/stop mode: say what the next pinch does, so the set runs without looking.
    if (startStop && (!mine || r.count == 0)) {
        val text = when {
            !mine || (!r.tracking && r.phase != app.liftodroid.wear.session.RepPhase.STOPPED) -> "Pinch to start counting"
            r.phase == app.liftodroid.wear.session.RepPhase.ARMING -> {
                val now by rememberTicker(250)
                "Get set… ${((r.countsFromMs - now).coerceAtLeast(0) + 999) / 1000}"
            }
            r.tracking -> "Counting · pinch to stop"
            else -> "No reps seen · pinch to log"
        }
        Text(text, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, maxLines = 1, modifier = Modifier.padding(top = 2.dp))
        return
    }
    if (!mine || r.count == 0) {
        if (showInfo) InfoLine(t, d)
        return
    }
    val best = r.best
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 2.dp)) {
        if (best != null) {
            androidx.compose.foundation.Canvas(Modifier.size(width = (r.speeds.size.coerceAtMost(12) * 6).dp, height = 16.dp)) {
                val shown = r.speeds.takeLast(12)
                val w = size.width / shown.size
                shown.forEachIndexed { i, v ->
                    val frac = (v / best).coerceIn(0.1f, 1f)
                    val loss = 1f - frac
                    val color = when {
                        loss < 0.10f -> LiftoTones.Done.accent
                        loss < 0.25f -> LiftoTones.Warmup.accent
                        else -> LiftoTones.Heart.accent
                    }
                    drawRoundRect(
                        color, topLeft = androidx.compose.ui.geometry.Offset(i * w + w * 0.15f, size.height * (1 - frac)),
                        size = androidx.compose.ui.geometry.Size(w * 0.7f, size.height * frac),
                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(w * 0.3f),
                    )
                }
            }
        }
        val last = r.speeds.lastOrNull()?.takeIf { it > 0f }
        Text(
            // The count itself is already in the reps box; this line is how fast the last rep moved, and the loss.
            listOfNotNull(
                last?.let { "%.2f m/s".format(java.util.Locale.US, it) } ?: "${r.count} counted",
                r.lossPct?.takeIf { it > 0 }?.let { "−$it%" },
                if (startStop && r.phase == app.liftodroid.wear.session.RepPhase.STOPPED) "· pinch to log" else null,
            ).joinToString(" "),
            style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
        )
    }
}

@Composable
private fun InfoLine(t: SetTarget, d: SetDraft) {
    val plates = t.plates.takeIf { it.isNotEmpty() && d.weight == t.weight }
        ?.joinToString(" · ") { p -> Fmt.num(p.weight.value) + if (p.num > 1) "×${p.num}" else "" }
    val hint = when {
        t.rewritePending -> "Target may update after sync"
        plates != null -> "$plates /side"
        t.originalWeight?.endsWith("%") == true -> "${t.originalWeight} of 1RM"
        else -> null
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 2.dp)) {
        hint?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1) }
    }
}

@Composable
private fun RestCard(ui: WorkoutUi, r: SetFlowState.Resting, heartRate: () -> Int?, active: Boolean, ambient: Boolean, actions: SetPageActions) {
    val totalMs = (r.totalSec * 1000L).coerceAtLeast(1)
    // 5 Hz for the ring (read only while drawing it), and the numerals recompose once a second.
    val clock = rememberTicker(if (ambient) 60_000L else if (LocalBatterySaver.current) 1_000L else 200L)
    val secondsLeft by remember(r.endsAtMs) { derivedStateOf { ((r.endsAtMs - clock.value).coerceAtLeast(0) + 999) / 1000 } }
    Box(Modifier.fillMaxSize().crownSteps(active, threshold = 90f) { actions.onAdjustRest(it * 15) }) {
        if (!ambient) {
            CircularProgressIndicator(
                progress = { (r.endsAtMs - clock.value).coerceAtLeast(0).toFloat() / totalMs },
                modifier = Modifier.fillMaxSize().padding(3.dp),
                startAngle = ArcStart, endAngle = ArcEnd, strokeWidth = 9.dp,
                colors = ProgressIndicatorDefaults.colors(indicatorColor = LiftoTones.Rest.accent, trackColor = LiftoTones.Rest.container),
            )
        }
        Column(
            Modifier.fillMaxWidth().padding(top = 28.dp, start = 20.dp, end = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("REST", style = MaterialTheme.typography.labelMedium, color = LiftoTones.Rest.accent)
                HeartRate(heartRate)
            }
            if (ambient) {
                Text("until " + DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(r.endsAtMs)), style = MaterialTheme.typography.titleLarge)
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    FilledTonalIconButton(onClick = { actions.onAdjustRest(-15) }, modifier = Modifier.size(IconButtonDefaults.ExtraSmallButtonSize)) {
                        Icon(Icons.Rounded.Remove, contentDescription = "15 seconds less")
                    }
                    Text(Fmt.clock(secondsLeft * 1000), style = MaterialTheme.typography.numeralMedium, color = MaterialTheme.colorScheme.onSurface)
                    FilledTonalIconButton(onClick = { actions.onAdjustRest(15) }, modifier = Modifier.size(IconButtonDefaults.ExtraSmallButtonSize)) {
                        Icon(Icons.Rounded.Add, contentDescription = "15 seconds more")
                    }
                }
            }
            r.next?.let { n ->
                CenterText("Next · ${n.exerciseName}", MaterialTheme.typography.labelMedium, MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                Text(targetLine(n), style = MaterialTheme.typography.labelLarge, maxLines = 1)
                actions.lastTime(n)?.let { CenterText(it, MaterialTheme.typography.labelSmall, MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1) }
            }
        }
        if (!ambient) {
            PinchEdgeButton(
                onClick = actions.onSkipRest,
                pinchLabel = "Skip rest",
                pinchActive = active,
                buttonSize = EdgeButtonSize.Small,
                colors = ButtonDefaults.buttonColors(containerColor = LiftoTones.Rest.container, contentColor = LiftoTones.Rest.content),
                modifier = Modifier.align(Alignment.BottomCenter),
            ) {
                Icon(Icons.AutoMirrored.Rounded.ArrowForward, contentDescription = "Skip rest", modifier = Modifier.size(ButtonDefaults.SmallIconSize))
            }
        }
    }
}

@Composable
private fun HoldCard(ui: WorkoutUi, h: SetFlowState.Holding, heartRate: () -> Int?, active: Boolean, actions: SetPageActions) {
    val t = h.target
    val targetMs = ((t.holdSec ?: 0) * 1000L).coerceAtLeast(1)
    val clock = rememberTicker(200L)
    val heldSec by remember(h.startedAtMs) { derivedStateOf { (clock.value - h.startedAtMs).coerceAtLeast(0) / 1000 } }
    Box(Modifier.fillMaxSize()) {
        CircularProgressIndicator(
            progress = { ((clock.value - h.startedAtMs).coerceAtLeast(0).toFloat() / targetMs).coerceAtMost(1f) },
            modifier = Modifier.fillMaxSize().padding(3.dp),
            startAngle = ArcStart, endAngle = ArcEnd, strokeWidth = 9.dp,
            colors = ProgressIndicatorDefaults.colors(
                indicatorColor = if (heldSec * 1000 >= targetMs) LiftoTones.Done.accent else MaterialTheme.colorScheme.primary,
                trackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            ),
        )
        Column(Modifier.fillMaxWidth().padding(top = 34.dp, start = 22.dp, end = 22.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            if (t.isUnilateral) Pill(if (h.leftSideDoneSec == null) "Right side" else "Left side", LiftoTones.lift())
            CenterText(t.exerciseName, MaterialTheme.typography.titleSmall, maxLines = 1)
            Text(Fmt.clock(heldSec * 1000), style = MaterialTheme.typography.numeralLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("of ${Fmt.clock(targetMs)}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                HeartRate(heartRate)
            }
        }
        PinchEdgeButton(
            onClick = actions.onStopHold, pinchLabel = "Stop hold", pinchActive = active,
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            Icon(Icons.Rounded.Stop, contentDescription = null, modifier = Modifier.size(ButtonDefaults.SmallIconSize))
            Text("Stop", modifier = Modifier.padding(start = 4.dp))
        }
    }
}

@Composable
private fun CompleteCard(ui: WorkoutUi, active: Boolean, actions: SetPageActions) {
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxWidth().padding(top = 36.dp, start = 24.dp, end = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            IconBadge(Icons.Rounded.EmojiEvents, LiftoTones.Record, size = 44.dp)
            CenterText("Every set done", MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 6.dp))
            ElapsedText(
                ui.active.workout.startTime, MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant, prefix = "${ui.loggedSets} sets · ",
            )
        }
        PinchEdgeButton(onClick = actions.onFinish, pinchLabel = "Finish workout", pinchActive = active, modifier = Modifier.align(Alignment.BottomCenter)) {
            Icon(Icons.Rounded.Flag, contentDescription = null, modifier = Modifier.size(ButtonDefaults.SmallIconSize))
            Text("Finish", modifier = Modifier.padding(start = 4.dp))
        }
    }
}

/** "225 lb × 5", "Bodyweight × 12", "60s hold". */
fun targetLine(t: SetTarget): String {
    val c = t.completed
    val w = Weight.parse(c?.weight) ?: t.weight
    val reps = c?.reps ?: t.reps
    return when {
        t.isTimed -> "${c?.setTimer ?: t.holdSec}s hold" + (w?.takeIf { it.value > 0 }?.let { " · ${it.display()}" } ?: "")
        w == null || w.value <= 0.0 -> "${reps ?: 0}${if (t.isAmrap && c == null) "+" else ""} reps"
        else -> "${w.display()} × ${if (c == null) t.repsLabel else reps}"
    }
}
