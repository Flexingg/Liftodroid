package app.liftodroid.ui.sensor

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.Watch
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.liftodroid.sensor.engine.GestureStrength
import app.liftodroid.sensor.engine.HeadGesture
import app.liftodroid.sensor.hub.RepMark
import app.liftodroid.sensor.hub.TrackerStatus
import app.liftodroid.sensor.hub.TrackerUi
import app.liftodroid.ui.components.FlowButton
import app.liftodroid.ui.components.FlowButtonStyle
import app.liftodroid.ui.components.flowPressable
import app.liftodroid.ui.theme.Flow
import app.liftodroid.ui.theme.FlowColors
import app.liftodroid.ui.theme.FlowRadius
import app.liftodroid.ui.theme.FlowSpace
import app.liftodroid.ui.workout.rememberFrameClock
import kotlin.math.abs
import kotlin.math.max

/** What the panel's buttons do. */
class TrackerActions(
    val onStart: () -> Unit = {},
    val onStop: () -> Unit = {},
    val onRestart: () -> Unit = {},
    val onRetry: () -> Unit = {},
    val onAllowBluetooth: () -> Unit = {},
    val onCorrect: () -> Unit = {},
    val onToggleSensor: () -> Unit = {},
)

/** How long a stretch of the speed trace the graph shows. */
const val GRAPH_WINDOW_MS = 8000L

// ----------------------------------------------------------------------------------------------- wording

/** "Nod" / "Nod twice": how to say a gesture out loud. */
internal fun gestureWords(g: HeadGesture, strength: GestureStrength): String =
    g.label.lowercase().replaceFirstChar(Char::uppercase) + if (strength == GestureStrength.DOUBLE) " twice" else ""

/** The big line: what the lifter needs to do or know right now. */
internal fun trackerHeadline(ui: TrackerUi): String = when (ui.status) {
    TrackerStatus.ARMED -> {
        val custom = ui.config.customStartGestureName
        if (!custom.isNullOrBlank()) {
            "${custom.uppercase()} TO START"
        } else {
            ui.config.start?.let { gestureWords(it, ui.config.strength).uppercase() + " TO START" } ?: "TAP TO START"
        }
    }
    TrackerStatus.COUNTING -> "COUNTING"
    TrackerStatus.STOPPED -> if (ui.reps == 1) "1 REP COUNTED" else "${ui.reps} REPS COUNTED"
    TrackerStatus.STANDBY -> if (ui.activeSensor == app.liftodroid.sensor.model.SensorSourceType.BLUETOOTH_LE && !ui.airpodsActive) "GARMIN READY" else "AIRPODS READY"
    TrackerStatus.CONNECTING -> if (ui.activeSensor == app.liftodroid.sensor.model.SensorSourceType.BLUETOOTH_LE && !ui.airpodsActive) "CONNECTING GARMIN…" else "CONNECTING…"
    TrackerStatus.NO_AIRPODS -> if (ui.activeSensor == app.liftodroid.sensor.model.SensorSourceType.BLUETOOTH_LE) "GARMIN NOT CONNECTED" else "NO AIRPODS FOUND"
    TrackerStatus.NEEDS_PERMISSION -> "ALLOW BLUETOOTH"
    TrackerStatus.ERROR -> if (ui.activeSensor == app.liftodroid.sensor.model.SensorSourceType.BLUETOOTH_LE) "GARMIN DISCONNECTED" else "AIRPODS DISCONNECTED"
    TrackerStatus.UNSUPPORTED -> "NOT TRACKED HERE"
    TrackerStatus.OFF -> ""
}

/** The small line under it. */
internal fun trackerSubline(ui: TrackerUi): String = when (ui.status) {
    TrackerStatus.ARMED -> if (ui.garminActive && ui.airpodsActive) "Sensors ready · or tap Start" else if (ui.garminActive) "Garmin watch is on the line · or tap Start" else "AirPods are on the line · or tap Start"
    TrackerStatus.COUNTING -> {
        val customStop = ui.config.customStopGestureName
        if (!customStop.isNullOrBlank()) {
            "$customStop to stop · or tap Stop"
        } else {
            ui.config.stop?.let { "${gestureWords(it, ui.config.strength)} to stop · or tap Stop" } ?: "Tap Stop when you're done"
        }
    }
    TrackerStatus.STOPPED -> {
        val customStop = ui.config.customStopGestureName
        if (!customStop.isNullOrBlank() && ui.config.logOnStopWhenStopped) {
            "Tap Done to log · or $customStop again to log"
        } else {
            "Tap Done to log · or tap Correct to train model"
        }
    }
    TrackerStatus.STANDBY -> if (ui.activeSensor == app.liftodroid.sensor.model.SensorSourceType.BLUETOOTH_LE) "Counts ${ui.exercise ?: "your next set"} from wrist" else "Counts your next set"
    TrackerStatus.CONNECTING -> if (ui.activeSensor == app.liftodroid.sensor.model.SensorSourceType.BLUETOOTH_LE) "Reaching your Garmin watch…" else "Reaching your AirPods…"
    TrackerStatus.NO_AIRPODS, TrackerStatus.ERROR, TrackerStatus.UNSUPPORTED -> ui.message.orEmpty()
    TrackerStatus.NEEDS_PERMISSION -> "Needed to read motion sensors"
    TrackerStatus.OFF -> ""
}

/** The set's slowdown against the fastest rep: green on pace, gold, orange, red past 30 %. */
internal fun lossColorFor(c: FlowColors, lossPct: Float?): Color = when {
    lossPct == null -> c.accent
    lossPct <= 10f -> c.success
    lossPct <= 20f -> c.record
    lossPct <= 30f -> c.warning
    else -> c.danger
}

@Composable
internal fun lossColor(lossPct: Float?): Color = lossColorFor(Flow.colors, lossPct)

@Composable
internal fun statusColor(s: TrackerStatus, lossPct: Float? = null): Color {
    val c = Flow.colors
    return when (s) {
        TrackerStatus.ARMED -> c.accent
        // Steady green while counting: how fast each rep was is told along the graph and on the bars, not by alarming the panel.
        TrackerStatus.COUNTING -> c.success
        TrackerStatus.STOPPED -> c.record
        TrackerStatus.STANDBY -> c.success
        TrackerStatus.CONNECTING -> c.rest
        TrackerStatus.NEEDS_PERMISSION -> c.warning
        TrackerStatus.NO_AIRPODS, TrackerStatus.UNSUPPORTED, TrackerStatus.OFF -> c.textTertiary
        TrackerStatus.ERROR -> c.danger
    }
}

// ----------------------------------------------------------------------------------------------- panel

/**
 * The live set tracker, shown on the set card while you're about to lift or lifting: whether the AirPods are
 * connected, whether you still need to start the set (and with what gesture) or it's already counting, the rep
 * count, and the live speed graph. [state] is read only inside, so the card around it doesn't redraw per sample.
 */
@Composable
fun TrackerPanel(state: State<TrackerUi>, actions: TrackerActions, modifier: Modifier = Modifier) {
    val ui = state.value
    if (ui.status == TrackerStatus.OFF) return
    val c = Flow.colors
    val tint = statusColor(ui.status, ui.lossPct)
    val tintAnimated by androidx.compose.animation.animateColorAsState(tint, Flow.motion.gentle(), label = "trackerTint")
    val showGraph = ui.status == TrackerStatus.ARMED || ui.status == TrackerStatus.COUNTING || ui.status == TrackerStatus.STOPPED

    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(tintAnimated.copy(alpha = if (ui.status == TrackerStatus.COUNTING) 0.14f else 0.09f))
            .padding(horizontal = FlowSpace.s12, vertical = FlowSpace.s12)
            .semantics(mergeDescendants = false) {
                liveRegion = LiveRegionMode.Polite
                contentDescription = "AirPods tracking: " + trackerHeadline(ui).lowercase() + ". " + trackerSubline(ui)
            },
    ) {
        if (ui.status == TrackerStatus.STOPPED) {
            // Un-cramped stopped layout: Headline, subline & dominance on top row, action buttons on dedicated row
            Row(verticalAlignment = Alignment.CenterVertically) {
                StatusDot(ui.status, tintAnimated, ui.reps)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(trackerHeadline(ui), style = Flow.type.headline, color = tintAnimated, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (ui.heartRate != null && ui.heartRate > 0) {
                            Spacer(Modifier.width(8.dp))
                            Text("❤️ ${ui.heartRate} bpm", style = Flow.type.caption, color = c.danger)
                        }
                    }
                    Text(trackerSubline(ui), style = Flow.type.caption, color = c.textSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    SensorDominancePill(ui, actions, tintAnimated)
                }
                Spacer(Modifier.width(8.dp))
                RepNumeral(ui.reps, c.textPrimary)
            }
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PanelAction(ui, actions)
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                StatusDot(ui.status, tintAnimated, ui.reps)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(trackerHeadline(ui), style = Flow.type.headline, color = tintAnimated, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (ui.heartRate != null && ui.heartRate > 0) {
                            Spacer(Modifier.width(8.dp))
                            Text("❤️ ${ui.heartRate} bpm", style = Flow.type.caption, color = c.danger)
                        }
                    }
                    Text(trackerSubline(ui), style = Flow.type.caption, color = c.textSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    SensorDominancePill(ui, actions, tintAnimated)
                }
                if (ui.status == TrackerStatus.COUNTING) {
                    Spacer(Modifier.width(8.dp))
                    RepNumeral(ui.reps, c.textPrimary)
                }
                Spacer(Modifier.width(8.dp))
                PanelAction(ui, actions)
            }
        }

        if (showGraph) {
            Spacer(Modifier.height(FlowSpace.s8))
            VelocityGraph(state, Modifier.fillMaxWidth().height(84.dp))
            MultiSensorLegend(ui, onToggleDominance = actions.onToggleSensor)
            SpeedSummary(ui)
        }
    }
}

@Composable
private fun SensorDominancePill(
    ui: TrackerUi,
    actions: TrackerActions,
    tintAnimated: Color,
) {
    val c = Flow.colors
    val isWrist = ui.dominantSensor == app.liftodroid.sensor.model.SensorSourceType.BLUETOOTH_LE
    val garminColor = Color(0xFF00E5FF)

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .padding(top = 4.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(c.surfaceSolid.copy(alpha = 0.5f))
            .clickable { actions.onToggleSensor() }
            .padding(horizontal = 8.dp, vertical = 3.dp)
    ) {
        Icon(
            if (isWrist) Icons.Rounded.Watch else Icons.Rounded.Headphones,
            contentDescription = null,
            tint = if (isWrist) garminColor else tintAnimated,
            modifier = Modifier.size(13.dp)
        )
        Spacer(Modifier.width(4.dp))
        Text(
            if (isWrist) "Wrist Dominant" else "Head Dominant",
            style = Flow.type.caption,
            color = if (isWrist) garminColor else c.textSecondary
        )
        Spacer(Modifier.width(5.dp))
        Icon(
            Icons.Rounded.SwapHoriz,
            contentDescription = "Swap dominance",
            tint = c.accent,
            modifier = Modifier.size(13.dp)
        )
    }
}

@Composable
private fun PanelAction(ui: TrackerUi, a: TrackerActions) {
    when (ui.status) {
        TrackerStatus.ARMED -> FlowButton("Start", a.onStart, style = FlowButtonStyle.Tonal, height = 44.dp)
        TrackerStatus.COUNTING -> FlowButton("Stop", a.onStop, style = FlowButtonStyle.Tonal, height = 44.dp, color = Flow.colors.warning)
        TrackerStatus.STOPPED -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FlowButton("Correct", a.onCorrect, style = FlowButtonStyle.Tonal, height = 40.dp, color = Flow.colors.accent)
            FlowButton("Redo", a.onRestart, style = FlowButtonStyle.Tonal, height = 40.dp)
        }
        TrackerStatus.NEEDS_PERMISSION -> FlowButton("Allow", a.onAllowBluetooth, style = FlowButtonStyle.Tonal, height = 44.dp, color = Flow.colors.warning)
        TrackerStatus.NO_AIRPODS, TrackerStatus.ERROR -> FlowButton("Retry", a.onRetry, style = FlowButtonStyle.Tonal, height = 44.dp)
        else -> Unit
    }
}

/** The rep count, rolling up each time it changes. */
@Composable
private fun RepNumeral(reps: Int, color: Color) {
    AnimatedContent(
        targetState = reps,
        transitionSpec = {
            (slideInVertically(spring(stiffness = Spring.StiffnessMediumLow)) { it / 2 } + fadeIn(tween(140))) togetherWith
                (slideOutVertically(tween(160)) { -it / 2 } + fadeOut(tween(100)))
        },
        label = "reps",
    ) { n ->
        Text(
            "$n", style = Flow.type.numeralLarge, color = color,
            modifier = Modifier.semantics { contentDescription = "$n reps counted" },
        )
    }
}

/**
 * The light that says what the sensor link is doing: a breathing halo while waiting to start, a faster one while
 * counting (and a pop on every rep), a steady dot when stopped or not connected.
 */
@Composable
private fun StatusDot(status: TrackerStatus, color: Color, reps: Int) {
    val transition = rememberInfiniteTransition(label = "dot")
    val period = when (status) {
        TrackerStatus.COUNTING -> 700
        TrackerStatus.ARMED -> 1500
        TrackerStatus.CONNECTING -> 1000
        else -> 0
    }
    val pulse by transition.animateFloat(
        0f, 1f,
        infiniteRepeatable(tween(if (period == 0) 1000 else period, easing = FastOutSlowInEasing), RepeatMode.Restart),
        label = "pulse",
    )
    // A bounce on the dot each time a rep is counted.
    val kick = remember { Animatable(0f) }
    LaunchedEffect(reps) {
        if (reps > 0) {
            kick.snapTo(1f)
            kick.animateTo(0f, spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessLow))
        }
    }
    Box(Modifier.size(28.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(28.dp)) {
            val r = 6.dp.toPx() * (1f + 0.55f * kick.value)
            if (period > 0) {
                drawCircle(color.copy(alpha = 0.35f * (1f - pulse)), r + 7.dp.toPx() * pulse, center)
            }
            drawCircle(color.copy(alpha = 0.22f), r + 3.dp.toPx(), center)
            drawCircle(color, r, center)
        }
    }
}

// ----------------------------------------------------------------------------------------------- graph

/**
 * Live vertical speed, scrolling right to left: up is positive, the dashed line is zero. The line takes the set's
 * speed colour (green, then gold, orange, red as you slow down), a rep marker lands on the graph as each rep is
 * counted, and while the set is stopped the last stretch stays put to look back at.
 */
@Composable
fun VelocityGraph(state: State<TrackerUi>, modifier: Modifier = Modifier) {
    val c = Flow.colors
    val measurer = rememberTextMeasurer()
    val frozenNow = state.value.status == TrackerStatus.STOPPED
    val wall = rememberFrameClock()
    var scale by remember { mutableFloatStateOf(0.4f) }
    val markStyle = TextStyle(color = c.onAccent, fontSize = androidx.compose.ui.unit.TextUnit(10f, androidx.compose.ui.unit.TextUnitType.Sp))
    val garminColor = Color(0xFF00E5FF)

    Canvas(
        modifier
            .clip(RoundedCornerShape(14.dp))
            .background(c.bgBase.copy(alpha = 0.35f))
            .semantics { contentDescription = "Live speed graph" },
    ) {
        val ui = state.value
        val pts = ui.trace
        val garminPts = ui.garminTrace
        val latestTime = max(pts.lastOrNull()?.tMs ?: 0L, garminPts.lastOrNull()?.tMs ?: 0L)
        val right = if (frozenNow) (if (latestTime > 0L) latestTime else wall) else wall
        val left = right - GRAPH_WINDOW_MS
        val inWindow = pts.filter { it.tMs >= left - 200 }
        val garminInWindow = garminPts.filter { it.tMs >= left - 200 }

        // Zoom smoothly to what's on screen across both sensors
        val peakAirpods = inWindow.maxOfOrNull { abs(it.v) } ?: 0f
        val peakGarmin = garminInWindow.maxOfOrNull { abs(it.v) } ?: 0f
        val peak = max(peakAirpods, peakGarmin)
        scale += (max(0.35f, peak * 1.25f) - scale) * 0.12f

        val padV = 10.dp.toPx()
        val mid = size.height / 2f
        val amp = mid - padV
        fun x(t: Long) = ((t - left).toFloat() / GRAPH_WINDOW_MS) * size.width
        fun y(v: Float) = mid - (v / scale).coerceIn(-1f, 1f) * amp

        // Zero line.
        drawLine(
            c.textTertiary.copy(alpha = 0.45f), Offset(0f, mid), Offset(size.width, mid), 1.dp.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 6.dp.toPx())),
        )

        // 1. Garmin Watch (Cyan Line)
        if (garminInWindow.size >= 2) {
            val gPath = Path().apply {
                moveTo(x(garminInWindow[0].tMs), y(garminInWindow[0].v))
                for (k in 1 until garminInWindow.size) {
                    lineTo(x(garminInWindow[k].tMs), y(garminInWindow[k].v))
                }
            }
            val gArea = Path().apply {
                addPath(gPath)
                lineTo(x(garminInWindow.last().tMs), mid)
                lineTo(x(garminInWindow.first().tMs), mid)
                close()
            }
            drawPath(gArea, garminColor.copy(alpha = 0.10f))
            val garminFade = Brush.horizontalGradient(
                0f to garminColor.copy(alpha = 0f), 0.35f to garminColor.copy(alpha = 0.75f), 1f to garminColor,
                startX = 0f, endX = size.width,
            )
            drawPath(gPath, garminFade, style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))

            if (!frozenNow) {
                val lastG = garminInWindow.last()
                drawCircle(garminColor.copy(alpha = 0.25f), 7.dp.toPx(), Offset(x(lastG.tMs), y(lastG.v)))
                drawCircle(garminColor, 3.5.dp.toPx(), Offset(x(lastG.tMs), y(lastG.v)))
            }
        }

        // 2. AirPods (Head) Line with dynamic speed/loss colouring
        val marks = ui.marks
        fun colorAt(t: Long): Color {
            val m = marks.firstOrNull { it.tMs >= t } ?: marks.lastOrNull()
            return if (m == null) (if (ui.status == TrackerStatus.COUNTING) c.success else c.accent)
            else if (m.hasSpeed) lossColorFor(c, m.lossPct) else c.success
        }
        if (inWindow.size >= 2) {
            var i = 0
            while (i < inWindow.size - 1) {
                val col = colorAt(inWindow[i + 1].tMs)
                var j = i + 1
                while (j < inWindow.size - 1 && colorAt(inWindow[j + 1].tMs) == col) j++
                val path = Path().apply {
                    moveTo(x(inWindow[i].tMs), y(inWindow[i].v))
                    for (k in i + 1..j) lineTo(x(inWindow[k].tMs), y(inWindow[k].v))
                }
                val area = Path().apply {
                    addPath(path)
                    lineTo(x(inWindow[j].tMs), mid)
                    lineTo(x(inWindow[i].tMs), mid)
                    close()
                }
                // Up (the push) in the speed colour, down (the lowering) in blue.
                clipRect(0f, 0f, size.width, mid) { drawPath(area, col.copy(alpha = 0.26f)) }
                clipRect(0f, mid, size.width, size.height) { drawPath(area, c.rest.copy(alpha = 0.16f)) }
                val fade = Brush.horizontalGradient(
                    0f to col.copy(alpha = 0f), 0.35f to col.copy(alpha = 0.85f), 1f to col,
                    startX = 0f, endX = size.width,
                )
                drawPath(path, fade, style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                i = j
            }

            // The head of the line.
            val last = inWindow.last()
            if (!frozenNow) {
                val col = colorAt(last.tMs)
                drawCircle(col.copy(alpha = 0.25f), 8.dp.toPx(), Offset(x(last.tMs), y(last.v)))
                drawCircle(col, 3.5.dp.toPx(), Offset(x(last.tMs), y(last.v)))
            }
        }

        // Rep markers: a pill with the rep number in that rep's speed colour.
        ui.marks.filter { it.tMs in left..right }.forEach { m ->
            val mx = x(m.tMs)
            val top = padV * 0.6f
            val markColor = if (m.hasSpeed) lossColorFor(c, m.lossPct) else c.record
            drawLine(markColor.copy(alpha = 0.4f), Offset(mx, top + 8.dp.toPx()), Offset(mx, mid), 1.dp.toPx())
            drawCircle(markColor, 8.dp.toPx(), Offset(mx, top + 4.dp.toPx()))
            val text = measurer.measure(m.index.toString(), markStyle)
            drawText(text, topLeft = Offset(mx - text.size.width / 2f, top + 4.dp.toPx() - text.size.height / 2f))
        }
    }
}

@Composable
private fun MultiSensorLegend(
    ui: TrackerUi,
    onToggleDominance: (() -> Unit)? = null,
) {
    val c = Flow.colors
    val garminColor = Color(0xFF00E5FF)
    val hasAirpods = ui.trace.isNotEmpty() || ui.airpodsActive
    val hasGarmin = ui.garminTrace.isNotEmpty() || ui.garminActive

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp, start = 2.dp, end = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (hasAirpods || !hasGarmin) {
            Box(Modifier.size(7.dp).clip(CircleShape).background(c.accent))
            Spacer(Modifier.width(4.dp))
            Text("AirPods (Head)", style = Flow.type.caption, color = c.textSecondary)
            Spacer(Modifier.width(10.dp))
        }

        if (hasGarmin || !hasAirpods) {
            Box(Modifier.size(7.dp).clip(CircleShape).background(garminColor))
            Spacer(Modifier.width(4.dp))
            Text("Garmin (Wrist)", style = Flow.type.caption, color = garminColor)
        }

        if (ui.dominantSensor != null) {
            Spacer(Modifier.weight(1f))
            val isWrist = ui.dominantSensor == app.liftodroid.sensor.model.SensorSourceType.BLUETOOTH_LE
            Row(
                modifier = Modifier
                    .then(if (onToggleDominance != null) Modifier.clip(FlowRadius.pill).clickable { onToggleDominance() } else Modifier)
                    .padding(horizontal = 4.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    if (isWrist) "🧠 Model: Wrist dominant ⇄" else "🧠 Model: Head dominant ⇄",
                    style = Flow.type.caption,
                    color = if (isWrist) garminColor else c.accent,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

/** One line under the graph: the latest rep's speed and how far you've slowed. */
@Composable
private fun SpeedSummary(ui: TrackerUi) {
    val c = Flow.colors
    val last = ui.marks.lastOrNull { it.hasSpeed }
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        when {
            ui.marks.isEmpty() -> Text(
                if (ui.status == TrackerStatus.ARMED) "Your speed shows here as soon as you start" else "Waiting for your first rep…",
                style = Flow.type.caption, color = c.textTertiary,
            )
            last == null -> Text("Reps counted. Speed needs a clear push up out of the bottom.", style = Flow.type.caption, color = c.textTertiary)
            else -> {
                RepBars(ui.marks, Modifier.weight(1f))
                Spacer(Modifier.width(12.dp))
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        if (last.lossPct < 0.5f) "Fastest rep" else "−${last.lossPct.toInt()}% speed",
                        style = Flow.type.label, color = lossColor(last.lossPct),
                    )
                    Text("≈ ${"%.2f".format(last.mean)} m/s", style = Flow.type.caption, color = c.textSecondary)
                }
            }
        }
    }
}

/** A bar per rep, sized by how fast its push was and coloured by how much slower than your best it was. */
@Composable
private fun RepBars(marks: List<RepMark>, modifier: Modifier = Modifier) {
    val c = Flow.colors
    val shown = marks.filter { it.hasSpeed }.takeLast(14)
    val best = shown.maxOfOrNull { it.mean } ?: return
    Row(modifier.height(30.dp), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.Bottom) {
        shown.forEach { m ->
            val h by animateFloatAsState(
                (m.mean / best).coerceIn(0.15f, 1f), spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessMediumLow), label = "bar",
            )
            Box(
                Modifier
                    .width(10.dp)
                    .height((30 * h).dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(lossColor(m.lossPct)),
            )
        }
    }
}

// ----------------------------------------------------------------------------------------------- pill

/** Short text for the header and folded card: what the sensors are doing, at a glance. */
internal fun trackerPillText(ui: TrackerUi): String = when (ui.status) {
    TrackerStatus.OFF -> ""
    TrackerStatus.CONNECTING -> "Connecting"
    TrackerStatus.NO_AIRPODS -> "No AirPods"
    TrackerStatus.NEEDS_PERMISSION -> "Allow Bluetooth"
    TrackerStatus.ERROR -> "Reconnecting"
    TrackerStatus.STANDBY -> "AirPods"
    TrackerStatus.ARMED -> {
        val custom = ui.config.customStartGestureName
        if (!custom.isNullOrBlank()) "$custom to start"
        else ui.config.start?.let { gestureWords(it, ui.config.strength) + " to start" } ?: "Ready"
    }
    TrackerStatus.COUNTING -> "Counting ${ui.reps}"
    TrackerStatus.STOPPED -> if (ui.reps == 1) "1 rep" else "${ui.reps} reps"
    TrackerStatus.UNSUPPORTED -> "Not tracked"
}

/**
 * A small pill for the workout header: headphone icon, a dot in the status colour, and a few words. Tonal (not
 * glass), since it sits inside the scrolling list. Tapping it fixes what it says is wrong.
 */
@Composable
fun TrackerPill(state: State<TrackerUi>, actions: TrackerActions, modifier: Modifier = Modifier) {
    val ui = state.value
    if (ui.status == TrackerStatus.OFF) return
    val tint = statusColor(ui.status, ui.lossPct)
    val onClick: (() -> Unit)? = when (ui.status) {
        TrackerStatus.NEEDS_PERMISSION -> actions.onAllowBluetooth
        TrackerStatus.NO_AIRPODS, TrackerStatus.ERROR -> actions.onRetry
        TrackerStatus.ARMED -> actions.onStart
        TrackerStatus.COUNTING -> actions.onStop
        else -> null
    }
    Row(
        modifier
            .clip(RoundedCornerShape(50))
            .background(tint.copy(alpha = 0.14f))
            .let { if (onClick != null) it.flowPressable(small = true, onClick = onClick) else it }
            .padding(horizontal = 10.dp, vertical = 6.dp)
            .semantics(mergeDescendants = true) { contentDescription = "AirPods: " + trackerPillText(ui) },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.Headphones, null, tint = tint, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(5.dp))
        Text(trackerPillText(ui), style = Flow.type.caption, color = tint, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
    }
}
