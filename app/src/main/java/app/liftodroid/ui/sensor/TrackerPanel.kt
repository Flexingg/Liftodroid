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
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Headphones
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
import app.liftodroid.sensor.engine.LearnStage
import app.liftodroid.sensor.engine.MotionAxis
import app.liftodroid.sensor.model.SensorSourceType
import app.liftodroid.sensor.hub.RepMark
import app.liftodroid.sensor.hub.TrackerStatus
import app.liftodroid.sensor.hub.TrackerUi
import app.liftodroid.ui.components.FlowButton
import app.liftodroid.ui.components.FlowButtonStyle
import app.liftodroid.ui.components.flowPressable
import app.liftodroid.ui.theme.Flow
import app.liftodroid.ui.theme.FlowColors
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
    /** Open the Sensors screen: pair, choose or reconnect. */
    val onFixSensors: () -> Unit = {},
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
    TrackerStatus.STANDBY -> if (ui.activeSensor == SensorSourceType.BLUETOOTH_LE && !ui.airpodsActive) "GARMIN READY" else "AIRPODS READY"
    TrackerStatus.CONNECTING -> if (ui.activeSensor == SensorSourceType.BLUETOOTH_LE && !ui.airpodsActive) "CONNECTING GARMIN…" else "CONNECTING…"
    TrackerStatus.NO_AIRPODS -> if (ui.activeSensor == SensorSourceType.BLUETOOTH_LE) "GARMIN NOT CONNECTED" else "NO AIRPODS FOUND"
    TrackerStatus.NEEDS_PERMISSION -> "ALLOW BLUETOOTH"
    TrackerStatus.ERROR -> if (ui.activeSensor == SensorSourceType.BLUETOOTH_LE) "GARMIN DISCONNECTED" else "AIRPODS DISCONNECTED"
    TrackerStatus.UNSUPPORTED -> "NOT TRACKED HERE"
    TrackerStatus.OFF -> ""
}

/** The small line under it. */
internal fun trackerSubline(ui: TrackerUi): String = when (ui.status) {
    TrackerStatus.ARMED -> if (ui.garminActive && ui.airpodsActive) "Head and wrist sensors ready · or tap Start" else if (ui.garminActive) "Garmin watch is on the line · or tap Start" else "AirPods are on the line · or tap Start"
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
            "Tap Done to log · wrong count? Correct it and the counter learns"
        }
    }
    TrackerStatus.STANDBY -> if (ui.activeSensor == SensorSourceType.BLUETOOTH_LE) "Counts ${ui.exercise ?: "your next set"} from wrist" else "Counts your next set"
    TrackerStatus.CONNECTING -> if (ui.activeSensor == SensorSourceType.BLUETOOTH_LE) "Reaching your Garmin watch…" else "Reaching your AirPods…"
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

/** The wrist sensor's colour everywhere it appears; the head sensor takes the panel's own tint. */
internal val WristColor = Color(0xFF00C2DD)

/**
 * The live set tracker, shown on the set card while you're about to lift or lifting: whether the sensors are
 * connected, whether you still need to start the set (and with what gesture) or it's already counting, the rep
 * count, each sensor's live signal, and what the counter has learned about this lift. [state] is read only inside,
 * so the card around it doesn't redraw per sample.
 */
@Composable
fun TrackerPanel(state: State<TrackerUi>, actions: TrackerActions, modifier: Modifier = Modifier) {
    val ui = state.value
    if (ui.status == TrackerStatus.OFF) return
    val c = Flow.colors
    val tint = statusColor(ui.status, ui.lossPct)
    val tintAnimated by androidx.compose.animation.animateColorAsState(tint, Flow.motion.gentle(), label = "trackerTint")
    val showGraph = ui.status == TrackerStatus.ARMED || ui.status == TrackerStatus.COUNTING || ui.status == TrackerStatus.STOPPED
    val twoLanes = ui.airpodsActive && ui.garminActive || (ui.status == TrackerStatus.STOPPED && ui.trace.isNotEmpty() && ui.garminTrace.isNotEmpty())

    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(tintAnimated.copy(alpha = if (ui.status == TrackerStatus.COUNTING) 0.14f else 0.09f))
            .padding(horizontal = FlowSpace.s12, vertical = FlowSpace.s12)
            .semantics(mergeDescendants = false) {
                liveRegion = LiveRegionMode.Polite
                contentDescription = "Rep tracking: " + trackerHeadline(ui).lowercase() + ". " + trackerSubline(ui)
            },
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            StatusDot(ui.status, tintAnimated, ui.reps)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(trackerHeadline(ui), style = Flow.type.headline, color = tintAnimated, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    if (ui.heartRate != null && ui.heartRate > 0) {
                        Spacer(Modifier.width(8.dp))
                        Text("♥ ${ui.heartRate}", style = Flow.type.caption, color = c.danger, maxLines = 1)
                    }
                }
                Text(trackerSubline(ui), style = Flow.type.caption, color = c.textSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            if (ui.status == TrackerStatus.COUNTING || ui.status == TrackerStatus.STOPPED) {
                Spacer(Modifier.width(8.dp))
                RepNumeral(ui.reps, c.textPrimary)
            }
            if (ui.status != TrackerStatus.STOPPED) {
                Spacer(Modifier.width(8.dp))
                PanelAction(ui, actions)
            }
        }

        if (showGraph) {
            Spacer(Modifier.height(FlowSpace.s8))
            SignalGraph(state, Modifier.fillMaxWidth().height(if (twoLanes) 124.dp else 88.dp))
            Spacer(Modifier.height(FlowSpace.s8))
            SensorChips(ui, actions.onToggleSensor)
            SpeedSummary(ui)
            LearningLine(ui)
        }

        if (ui.status == TrackerStatus.STOPPED) {
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                PanelAction(ui, actions)
            }
        }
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
        TrackerStatus.NO_AIRPODS, TrackerStatus.ERROR -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FlowButton("Retry", a.onRetry, style = FlowButtonStyle.Tonal, height = 40.dp)
            FlowButton("Fix", a.onFixSensors, style = FlowButtonStyle.Tonal, height = 40.dp, color = Flow.colors.warning)
        }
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

/** The smallest full-scale a lane zooms in to, so sensor noise on a still body doesn't fill the graph. */
internal fun graphFloor(axis: MotionAxis): Float = when (axis) {
    MotionAxis.VERTICAL -> 0.35f
    MotionAxis.PITCH, MotionAxis.ROLL -> 12f
}

/** A signal's value as a person would read it. */
internal fun axisValue(axis: MotionAxis, v: Float, signed: Boolean = false): String {
    val f = if (signed) "%+" else "%"
    return when (axis) {
        MotionAxis.VERTICAL -> "${"$f.2f".format(v)} m/s"
        MotionAxis.PITCH, MotionAxis.ROLL -> "${"$f.0f".format(v)}°"
    }
}

/** What a sensor's signal is, in a word or two, for its lane label. */
internal fun axisWords(axis: MotionAxis): String = when (axis) {
    MotionAxis.VERTICAL -> "speed"
    MotionAxis.PITCH -> "tilt"
    MotionAxis.ROLL -> "rotation"
}

/**
 * The sensors' live signals, scrolling right to left, one lane each. The sensor doing the counting gets the big
 * lane, the rep markers and the speed colours (green, then gold, orange, red as you slow down); the other sensor
 * runs underneath in its own scale, so a small signal isn't flattened by a big one and you can see at a glance which
 * of the two is really moving on this lift. While the set is stopped the last stretch stays put to look back at.
 */
@Composable
fun SignalGraph(state: State<TrackerUi>, modifier: Modifier = Modifier) {
    val c = Flow.colors
    val measurer = rememberTextMeasurer()
    val frozenNow = state.value.status == TrackerStatus.STOPPED
    val wall = rememberFrameClock()
    var mainScale by remember { mutableFloatStateOf(0.4f) }
    var sideScale by remember { mutableFloatStateOf(0.4f) }
    val sp = { v: Float -> androidx.compose.ui.unit.TextUnit(v, androidx.compose.ui.unit.TextUnitType.Sp) }
    val markStyle = TextStyle(color = c.onAccent, fontSize = sp(10f))
    val labelStyle = TextStyle(color = c.textSecondary, fontSize = sp(10f))

    Canvas(
        modifier
            .clip(RoundedCornerShape(14.dp))
            .background(c.bgBase.copy(alpha = 0.35f))
            .semantics { contentDescription = "Live sensor signals" },
    ) {
        val ui = state.value
        val wristCounts = ui.dominantSensor == SensorSourceType.BLUETOOTH_LE
        val headPts = ui.trace
        val wristPts = ui.garminTrace
        val latest = max(headPts.lastOrNull()?.tMs ?: 0L, wristPts.lastOrNull()?.tMs ?: 0L)
        val right = if (frozenNow && latest > 0L) latest else wall
        val left = right - GRAPH_WINDOW_MS

        val mainPts = (if (wristCounts) wristPts else headPts).filter { it.tMs >= left - 200 }
        val sidePts = (if (wristCounts) headPts else wristPts).filter { it.tMs >= left - 200 }
        val mainAxis = if (wristCounts) ui.wristAxis else ui.headAxis
        val sideAxis = if (wristCounts) ui.headAxis else ui.wristAxis
        val sideLive = if (wristCounts) ui.airpodsActive else ui.garminActive
        val hasSide = sidePts.size >= 2 || sideLive
        val mainColorBase = if (wristCounts) WristColor else null
        val sideColor = if (wristCounts) c.accent else WristColor

        fun x(t: Long) = ((t - left).toFloat() / GRAPH_WINDOW_MS) * size.width

        // Each lane zooms smoothly to its own signal.
        fun floorFor(axis: MotionAxis) = graphFloor(axis)
        mainScale += (max(floorFor(mainAxis), (mainPts.maxOfOrNull { abs(it.v) } ?: 0f) * 1.25f) - mainScale) * 0.12f
        sideScale += (max(floorFor(sideAxis), (sidePts.maxOfOrNull { abs(it.v) } ?: 0f) * 1.25f) - sideScale) * 0.12f

        val gap = 6.dp.toPx()
        val mainH = if (hasSide) size.height * 0.64f else size.height
        val sideTop = mainH + gap / 2f
        val sideH = size.height - sideTop
        val dash = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 6.dp.toPx()))

        // ---- the counting sensor's lane
        val padV = 12.dp.toPx()
        val mid = mainH / 2f + 2.dp.toPx()
        val amp = mainH / 2f - padV
        fun y(v: Float) = mid - (v / mainScale).coerceIn(-1f, 1f) * amp
        drawLine(c.textTertiary.copy(alpha = 0.45f), Offset(0f, mid), Offset(size.width, mid), 1.dp.toPx(), pathEffect = dash)

        val marks = ui.marks
        fun colorAt(t: Long): Color {
            if (mainColorBase != null && marks.none { it.hasSpeed }) return mainColorBase
            val m = marks.firstOrNull { it.tMs >= t } ?: marks.lastOrNull()
            return if (m == null) (mainColorBase ?: if (ui.status == TrackerStatus.COUNTING) c.success else c.accent)
            else if (m.hasSpeed) lossColorFor(c, m.lossPct) else (mainColorBase ?: c.success)
        }
        if (mainPts.size >= 2) {
            var i = 0
            while (i < mainPts.size - 1) {
                val col = colorAt(mainPts[i + 1].tMs)
                var j = i + 1
                while (j < mainPts.size - 1 && colorAt(mainPts[j + 1].tMs) == col) j++
                val path = Path().apply {
                    moveTo(x(mainPts[i].tMs), y(mainPts[i].v))
                    for (k in i + 1..j) lineTo(x(mainPts[k].tMs), y(mainPts[k].v))
                }
                val area = Path().apply {
                    addPath(path)
                    lineTo(x(mainPts[j].tMs), mid)
                    lineTo(x(mainPts[i].tMs), mid)
                    close()
                }
                // Above the line (the push, on the speed signal) in the speed colour, below it in blue.
                clipRect(0f, 0f, size.width, mid) { drawPath(area, col.copy(alpha = 0.26f)) }
                clipRect(0f, mid, size.width, mainH) { drawPath(area, c.rest.copy(alpha = 0.16f)) }
                val fade = Brush.horizontalGradient(
                    0f to col.copy(alpha = 0f), 0.35f to col.copy(alpha = 0.85f), 1f to col,
                    startX = 0f, endX = size.width,
                )
                drawPath(path, fade, style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                i = j
            }
            if (!frozenNow) {
                val last = mainPts.last()
                val col = colorAt(last.tMs)
                drawCircle(col.copy(alpha = 0.25f), 8.dp.toPx(), Offset(x(last.tMs), y(last.v)))
                drawCircle(col, 3.5.dp.toPx(), Offset(x(last.tMs), y(last.v)))
            }
        }

        // Rep markers: a pill with the rep number in that rep's speed colour.
        marks.filter { it.tMs in left..right }.forEach { m ->
            val mx = x(m.tMs)
            val top = 5.dp.toPx()
            val markColor = if (m.hasSpeed) lossColorFor(c, m.lossPct) else c.record
            drawLine(markColor.copy(alpha = 0.4f), Offset(mx, top + 8.dp.toPx()), Offset(mx, mid), 1.dp.toPx())
            drawCircle(markColor, 8.dp.toPx(), Offset(mx, top + 4.dp.toPx()))
            val text = measurer.measure(m.index.toString(), markStyle)
            drawText(text, topLeft = Offset(mx - text.size.width / 2f, top + 4.dp.toPx() - text.size.height / 2f))
        }

        val mainLabel = (if (wristCounts) "WRIST" else "HEAD") + " · " + axisWords(mainAxis)
        drawText(measurer.measure(mainLabel, labelStyle), topLeft = Offset(8.dp.toPx(), mainH - 15.dp.toPx()))

        // ---- the other sensor's lane
        if (hasSide) {
            drawLine(c.divider, Offset(0f, mainH), Offset(size.width, mainH), 1.dp.toPx())
            val sMid = sideTop + sideH / 2f
            val sAmp = sideH / 2f - 5.dp.toPx()
            fun sy(v: Float) = sMid - (v / sideScale).coerceIn(-1f, 1f) * sAmp
            drawLine(c.textTertiary.copy(alpha = 0.3f), Offset(0f, sMid), Offset(size.width, sMid), 1.dp.toPx(), pathEffect = dash)
            if (sidePts.size >= 2) {
                val path = Path().apply {
                    moveTo(x(sidePts[0].tMs), sy(sidePts[0].v))
                    for (k in 1 until sidePts.size) lineTo(x(sidePts[k].tMs), sy(sidePts[k].v))
                }
                val fade = Brush.horizontalGradient(
                    0f to sideColor.copy(alpha = 0f), 0.35f to sideColor.copy(alpha = 0.55f), 1f to sideColor.copy(alpha = 0.8f),
                    startX = 0f, endX = size.width,
                )
                drawPath(path, fade, style = Stroke(1.75.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
            val sideLabel = (if (wristCounts) "HEAD" else "WRIST") + " · " + axisWords(sideAxis)
            drawText(measurer.measure(sideLabel, labelStyle), topLeft = Offset(8.dp.toPx(), size.height - 15.dp.toPx()))
        }
    }
}

// ----------------------------------------------------------------------------------------------- sensors

/**
 * One chip per sensor that is sending: how much it's moving right now, whether it is the one counting, and what it
 * would count on its own. Tapping the other sensor's chip hands the counting to it and remembers that for this lift.
 */
@Composable
private fun SensorChips(ui: TrackerUi, onSwitch: () -> Unit) {
    val head = ui.airpodsActive || ui.trace.isNotEmpty()
    val wrist = ui.garminActive || ui.garminTrace.isNotEmpty()
    if (!head && !wrist) return
    val wristCounts = ui.dominantSensor == SensorSourceType.BLUETOOTH_LE
    val both = head && wrist
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (head) SensorChip(
            icon = Icons.Rounded.Headphones, name = "Head", color = Flow.colors.accent,
            counting = !wristCounts, level = ui.headLevel, reps = ui.headReps, live = ui.airpodsActive,
            onClick = if (both && wristCounts) onSwitch else null, modifier = Modifier.weight(1f),
        )
        if (wrist) SensorChip(
            icon = Icons.Rounded.Watch, name = "Wrist", color = WristColor,
            counting = wristCounts, level = ui.wristLevel, reps = ui.wristReps, live = ui.garminActive,
            onClick = if (both && !wristCounts) onSwitch else null, modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun SensorChip(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    name: String,
    color: Color,
    counting: Boolean,
    level: Float,
    reps: Int?,
    live: Boolean,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val c = Flow.colors
    val role = when {
        !live -> "not sending"
        counting -> "counting"
        else -> "tap to count here"
    }
    Row(
        modifier
            .clip(RoundedCornerShape(12.dp))
            .background(if (counting) color.copy(alpha = 0.16f) else c.surfaceSolid.copy(alpha = 0.45f))
            .let { if (onClick != null) it.clickable(onClickLabel = "Count on the $name sensor", onClick = onClick) else it }
            .padding(horizontal = 10.dp, vertical = 7.dp)
            .semantics(mergeDescendants = true) {
                contentDescription = "$name sensor, $role" + (reps?.let { ", sees $it reps" } ?: "")
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = if (live) color else c.textTertiary, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(6.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(name, style = Flow.type.label, color = c.textPrimary, maxLines = 1)
                Spacer(Modifier.width(6.dp))
                LevelMeter(if (live) level else 0f, color)
            }
            Text(role, style = Flow.type.caption, color = if (counting) color else c.textTertiary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (reps != null) {
            Spacer(Modifier.width(6.dp))
            Text("$reps", style = Flow.type.titleMd, color = if (counting) c.textPrimary else c.textSecondary)
        }
    }
}

/** Four bars that fill with how much the sensor is moving. */
@Composable
private fun LevelMeter(level: Float, color: Color) {
    val c = Flow.colors
    val shown by animateFloatAsState(level.coerceIn(0f, 1f), tween(160), label = "level")
    Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.Bottom, modifier = Modifier.height(12.dp)) {
        for (i in 0 until 4) {
            val on = shown > i / 4f + 0.04f
            Box(
                Modifier
                    .width(3.dp)
                    .height((5 + i * 2.33f).dp)
                    .clip(RoundedCornerShape(1.dp))
                    .background(if (on) color else c.textTertiary.copy(alpha = 0.35f)),
            )
        }
    }
}

/** One line under the sensors: the latest rep's speed, how far you've slowed, and the set's rhythm. */
@Composable
private fun SpeedSummary(ui: TrackerUi) {
    val c = Flow.colors
    val last = ui.marks.lastOrNull { it.hasSpeed }
    val tempo = if (ui.tempoMs > 0) "${"%.1f".format(ui.tempoMs / 1000f)} s a rep" else null
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        when {
            ui.marks.isEmpty() -> Text(
                if (ui.status == TrackerStatus.ARMED) "Each rep's speed and size show here once you start" else "Waiting for your first rep…",
                style = Flow.type.caption, color = c.textTertiary,
            )
            else -> {
                RepBars(ui.marks, Modifier.weight(1f))
                Spacer(Modifier.width(12.dp))
                Column(horizontalAlignment = Alignment.End) {
                    if (last != null) {
                        Text(
                            if (last.lossPct < 0.5f) "Fastest rep" else "−${last.lossPct.toInt()}% speed",
                            style = Flow.type.label, color = lossColor(last.lossPct),
                        )
                        Text(listOfNotNull("≈ ${"%.2f".format(last.mean)} m/s", tempo).joinToString(" · "), style = Flow.type.caption, color = c.textSecondary)
                    } else {
                        Text("Rep size", style = Flow.type.label, color = c.textSecondary)
                        Text(tempo ?: "against your usual", style = Flow.type.caption, color = c.textSecondary)
                    }
                }
            }
        }
    }
}

/**
 * A bar per rep. With a speed for every rep: sized by how fast its push was and coloured by how much slower than
 * your best. Otherwise (a signal with no speed in it, such as tilt): sized by how big the movement was against your
 * usual rep, so a short one stands out.
 */
@Composable
private fun RepBars(marks: List<RepMark>, modifier: Modifier = Modifier) {
    val c = Flow.colors
    val bySpeed = marks.count { it.hasSpeed } * 2 >= marks.size
    val shown = (if (bySpeed) marks.filter { it.hasSpeed } else marks).takeLast(14)
    if (shown.isEmpty()) { Spacer(modifier); return }
    val best = if (bySpeed) shown.maxOf { it.mean } else shown.maxOf { it.sizePct }.toFloat().coerceAtLeast(100f)
    Row(modifier.height(30.dp), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.Bottom) {
        shown.forEach { m ->
            val share = if (bySpeed) m.mean / best else m.sizePct / best
            val h by animateFloatAsState(
                share.coerceIn(0.15f, 1f), spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessMediumLow), label = "bar",
            )
            Box(
                Modifier
                    .width(10.dp)
                    .height((30 * h).dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(if (bySpeed) lossColor(m.lossPct) else if (m.sizePct < 70) c.warning else c.accent),
            )
        }
    }
}

// ----------------------------------------------------------------------------------------------- learning

/** What the counter knows about this lift, in a line. */
internal fun learningText(ui: TrackerUi): String {
    val l = ui.learning
    val how = if (l.pinned) "you chose" else "counts on"
    val on = "$how ${l.channel}"
    return when (l.stage) {
        LearnStage.NEW -> "New lift · $on · log a set to start training"
        LearnStage.LEARNING -> "Learning · ${l.sets} ${if (l.sets == 1) "set" else "sets"} · $on"
        LearnStage.TUNED -> "Tuned · ${l.sets} sets · ${l.accuracyPct ?: 0}% exact · $on"
    }
}

@Composable
private fun LearningLine(ui: TrackerUi) {
    val c = Flow.colors
    val tuned = ui.learning.stage == LearnStage.TUNED
    Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.AutoAwesome, null, tint = if (tuned) c.success else c.textTertiary, modifier = Modifier.size(13.dp))
            Spacer(Modifier.width(5.dp))
            Text(learningText(ui), style = Flow.type.caption, color = if (tuned) c.success else c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        val note = ui.learning.note
        if (note != null && ui.status == TrackerStatus.ARMED) {
            Text("Last set: $note", style = Flow.type.caption, color = c.textTertiary, maxLines = 2, overflow = TextOverflow.Ellipsis)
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
