package app.liftodroid.ui.live

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.liftodroid.ui.components.FlowButton
import app.liftodroid.ui.components.FlowButtonStyle
import app.liftodroid.ui.components.FlowTonalIconButton
import app.liftodroid.ui.components.flowCard
import app.liftodroid.ui.theme.Flow
import app.liftodroid.ui.theme.FlowRadius
import app.liftodroid.ui.theme.FlowSpace
import app.liftodroid.ui.workout.SetFlowEvent
import app.liftodroid.ui.workout.SetFlowState
import app.liftodroid.ui.workout.SetTarget
import app.liftodroid.live.prescription
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.CastConnected
import app.liftodroid.wear.HrPt
import app.liftodroid.wear.LiveData
import app.liftodroid.wear.RestSpan
import kotlinx.coroutines.delay
import kotlin.math.max
import kotlin.math.roundToInt

/** Heart-rate zones as a fraction of max: 50/60/70/80/90 %. */
internal fun hrZone(bpm: Int, maxHr: Int): Int {
    val f = bpm.toFloat() / maxHr
    return when {
        f < 0.6f -> 1
        f < 0.7f -> 2
        f < 0.8f -> 3
        f < 0.9f -> 4
        else -> 5
    }
}

@Composable
private fun zoneColor(zone: Int): Color {
    val c = Flow.colors
    return when (zone) {
        1 -> c.textTertiary
        2 -> c.rest
        3 -> c.success
        4 -> c.warning
        else -> c.danger
    }
}

/** Heart-rate drop since the rest started (positive = recovering), or null when there's not enough data. */
internal fun recoveryBpm(hr: List<HrPt>, rest: RestSpan?, now: Long): Int? {
    if (rest == null || now < rest.start) return null
    val atStart = hr.lastOrNull { it.t <= rest.start + 2_000 } ?: hr.firstOrNull { it.t >= rest.start } ?: return null
    val latest = hr.lastOrNull()?.takeIf { it.t > atStart.t } ?: return null
    return atStart.bpm - latest.bpm
}

/**
 * Companion mode, phase B: the phone as a second screen while the watch is on your wrist. Big set card or rest ring,
 * live heart rate with zones (rest periods shaded), the set's bar-speed trace with a bar per rep, and how fast your
 * heart rate comes down during rest. Portrait stacks it; landscape (phone propped on the rack) splits it in two.
 */
@Composable
fun LiveScreen(
    flow: SetFlowState?,
    live: LiveData,
    maxHr: Int,
    watchLinked: Boolean,
    onEvent: (SetFlowEvent) -> Unit,
    onClose: () -> Unit,
    subscribe: suspend () -> Unit = {},
    ask: app.liftodroid.wear.AskResult? = null,
    /** The set after the one on the card, for the "Up next" bar. */
    next: SetTarget? = null,
    /** "Show on another screen": the phone's web server, if it's running. */
    cast: app.liftodroid.live.LiveCastServer.Running? = null,
    onCastStart: () -> Boolean = { false },
    onCastStop: () -> Unit = {},
    /** Space the app's floating navigation bar takes at the bottom, to keep the cards clear of it. */
    bottomInset: androidx.compose.ui.unit.Dp = 0.dp,
) {
    var castOpen by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }
    if (castOpen) CastSheet(cast, onCastStart, onCastStop, onDismiss = { castOpen = false })
    BackHandler(onBack = onClose)
    val view = LocalView.current
    DisposableEffect(Unit) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
    LaunchedEffect(Unit) { subscribe() }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); delay(250) } }

    val c = Flow.colors
    BoxWithConstraints(
        Modifier.fillMaxSize().background(c.bgBase).windowInsetsPadding(WindowInsets.safeDrawing).testTag("live_screen"),
    ) {
        val landscape = maxWidth > maxHeight
        val compact = maxHeight < 480.dp
        // Landscape has no room to scroll, so it stops above the navigation bar instead.
        Column(Modifier.fillMaxSize().padding(FlowSpace.screenMargin).padding(bottom = if (landscape) bottomInset else 0.dp)) {
            LiveTopBar(live, maxHr, now, watchLinked, onClose, ask, casting = cast != null, onCast = { castOpen = true })
            Spacer(Modifier.height(FlowSpace.s12))
            if (landscape) {
                Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(FlowSpace.s12)) {
                    Box(Modifier.weight(0.42f).fillMaxHeight()) { Hero(flow, live, now, onEvent, Modifier.fillMaxSize(), compact = compact, next = next) }
                    Column(Modifier.weight(0.58f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(FlowSpace.s12)) {
                        VelocityCard(live, Modifier.weight(1f))
                        HrCard(live, maxHr, now, Modifier.weight(1f))
                    }
                }
            } else {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(FlowSpace.s12)) {
                    Hero(flow, live, now, onEvent, Modifier.fillMaxWidth().height(360.dp), next = next)
                    VelocityCard(live, Modifier.fillMaxWidth().height(240.dp))
                    HrCard(live, maxHr, now, Modifier.fillMaxWidth().height(220.dp))
                    // Room to scroll the last card clear of the floating navigation bar.
                    Spacer(Modifier.height(bottomInset))
                }
            }
        }
    }
}

@Composable
private fun LiveTopBar(
    live: LiveData, maxHr: Int, now: Long, watchLinked: Boolean, onClose: () -> Unit, ask: app.liftodroid.wear.AskResult? = null,
    casting: Boolean = false, onCast: () -> Unit = {},
) {
    val c = Flow.colors
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        FlowTonalIconButton(Icons.Rounded.Close, "Close live view", onClose, size = 44.dp)
        Spacer(Modifier.width(FlowSpace.s12))
        Column(Modifier.weight(1f)) {
            Text("Live", style = Flow.type.titleMd, color = c.textPrimary)
            val status = liveStatus(live, now, watchLinked, ask)
            Text(status, style = Flow.type.caption, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        FlowTonalIconButton(if (casting) Icons.Rounded.CastConnected else Icons.Rounded.Cast,
            if (casting) "Showing on another screen" else "Show on another screen", onCast, size = 44.dp)
        Spacer(Modifier.width(FlowSpace.s12))
        val bpm = live.hr.lastOrNull()?.takeIf { now - it.t < 15_000 }?.bpm
        val zc = if (bpm != null) zoneColor(hrZone(bpm, maxHr)) else c.textTertiary
        Icon(Icons.Rounded.Favorite, null, tint = zc, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(6.dp))
        Text(bpm?.toString() ?: "--", style = Flow.type.display, color = c.textPrimary,
            modifier = Modifier.semantics { contentDescription = "Heart rate ${bpm ?: "unknown"}" })
        live.kcal?.let {
            Spacer(Modifier.width(FlowSpace.s12))
            Text("${it.roundToInt()} kcal", style = Flow.type.label, color = c.textSecondary)
        }
    }
}

/** The status line: streaming, or exactly where the link to the watch is stuck. */
internal fun liveStatus(live: LiveData, now: Long, watchLinked: Boolean, ask: app.liftodroid.wear.AskResult?): String = when {
    now - live.lastFrameAt < 5_000 -> "Streaming from your watch"
    !watchLinked -> "Watch not connected"
    ask == null -> "Asking your watch…"
    ask.error != null -> "Couldn't reach your watch: ${ask.error}"
    ask.watches.isEmpty() -> "LiftoDroid isn't running on a watch in reach"
    live.lastFrameAt > 0 -> "Your watch stopped sending · asking again"
    else -> "Asked ${ask.watches.joinToString()} · no answer yet. Open LiftoDroid on the watch"
}

@Composable
private fun Hero(flow: SetFlowState?, live: LiveData, now: Long, onEvent: (SetFlowEvent) -> Unit, modifier: Modifier, compact: Boolean = false, next: SetTarget? = null) {
    val c = Flow.colors
    Box(modifier.flowCard(FlowRadius.card).padding(FlowSpace.s16), contentAlignment = Alignment.Center) {
        AnimatedContent(flow?.phaseKey ?: "none", label = "live-hero") { _ ->
            when (flow) {
                is SetFlowState.Resting -> RestHero(flow, live, now, onEvent, compact)
                is SetFlowState.Ready -> SetHero(flow.target, live, next)
                is SetFlowState.Logging -> SetHero(flow.target, live, next)
                is SetFlowState.Holding -> SetHero(flow.target, live, next)
                SetFlowState.Complete -> Text("All sets done", style = Flow.type.display, color = c.success, textAlign = TextAlign.Center)
                null -> Text("—", style = Flow.type.display, color = c.textTertiary)
            }
        }
    }
}


@Composable
private fun SetHero(t: SetTarget, live: LiveData, next: SetTarget? = null) {
    val c = Flow.colors
    val trackingThis = live.setId == t.setId && (live.tracking || live.reps.isNotEmpty())
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(t.exerciseName, style = Flow.type.headline, color = c.textPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
        Text(
            (if (t.isWarmup) "Warm-up " else "Set ") + "${t.number} of ${t.count}",
            style = Flow.type.label, color = if (t.isWarmup) Flow.tones.warmup.accent else c.accent,
        )
        Text(t.prescription(), style = Flow.type.display, color = c.textPrimary, textAlign = TextAlign.Center)
        if (trackingThis) {
            Text("${live.reps.size}", style = Flow.type.numeralHero, color = c.accent,
                modifier = Modifier.semantics { contentDescription = "${live.reps.size} reps counted by your watch" })
            Text(
                when (live.phase) { "ARMING" -> "Get set…"; "COUNTING" -> "Counting on your wrist"; else -> "Counted on your wrist" },
                style = Flow.type.caption, color = c.textSecondary,
            )
        }
        next?.let { Spacer(Modifier.height(FlowSpace.s8)); UpNext(it) }
    }
}

/** A slim bar under the set: what comes after it. */
@Composable
internal fun UpNext(n: SetTarget) {
    val c = Flow.colors
    Row(
        Modifier.fillMaxWidth().background(c.surfaceRaised, androidx.compose.foundation.shape.RoundedCornerShape(16.dp))
            .padding(horizontal = FlowSpace.s16, vertical = 10.dp)
            .semantics { contentDescription = "Up next: ${n.exerciseName}, ${n.prescription()}" },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(FlowSpace.s8),
    ) {
        Text("UP NEXT", style = Flow.type.caption, color = c.accent)
        Text(n.exerciseName, style = Flow.type.label, color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        Text(n.prescription(), style = Flow.type.label, color = c.textSecondary, maxLines = 1)
    }
}

@Composable
private fun RestHero(r: SetFlowState.Resting, live: LiveData, now: Long, onEvent: (SetFlowEvent) -> Unit, compact: Boolean) {
    val c = Flow.colors
    val leftMs = (r.endsAtMs - now).coerceAtLeast(0)
    val frac by animateFloatAsState(if (r.totalSec > 0) (leftMs / (r.totalSec * 1000f)).coerceIn(0f, 1f) else 0f, label = "rest")
    val rec = recoveryBpm(live.hr, live.rests.lastOrNull(), now)
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(if (compact) 4.dp else FlowSpace.s8)) {
        Box(Modifier.size(if (compact) 120.dp else 168.dp), contentAlignment = Alignment.Center) {
            val track = c.divider; val arc = c.rest
            Canvas(Modifier.fillMaxSize()) {
                val sw = 14.dp.toPx()
                drawArc(track, -90f, 360f, false, style = Stroke(sw, cap = StrokeCap.Round), topLeft = Offset(sw / 2, sw / 2), size = Size(size.width - sw, size.height - sw))
                drawArc(arc, -90f, 360f * frac, false, style = Stroke(sw, cap = StrokeCap.Round), topLeft = Offset(sw / 2, sw / 2), size = Size(size.width - sw, size.height - sw))
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                val s = (leftMs / 1000).toInt()
                Text("%d:%02d".format(s / 60, s % 60), style = if (compact) Flow.type.display else Flow.type.numeralLarge, color = c.textPrimary)
                Text("rest", style = Flow.type.caption, color = c.textSecondary)
            }
        }
        if (rec != null) {
            Text(
                if (rec >= 0) "Heart rate down $rec bpm" else "Heart rate up ${-rec} bpm",
                style = Flow.type.label, color = if (rec >= 20) c.success else c.textSecondary,
            )
        }
        r.next?.let { n ->
            Text("Next: ${n.exerciseName} · ${n.prescription()}", style = Flow.type.label, color = c.textPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(FlowSpace.s8)) {
            FlowButton("+30s", { onEvent(SetFlowEvent.NudgeRest(30)) }, style = FlowButtonStyle.Tonal, height = 48.dp, color = c.rest)
            FlowButton("Skip", { onEvent(SetFlowEvent.SkipRest) }, style = FlowButtonStyle.Tonal, height = 48.dp)
        }
    }
}

@Composable
private fun HrCard(live: LiveData, maxHr: Int, now: Long, modifier: Modifier) {
    val c = Flow.colors
    val zoneColors = (1..5).map { zoneColor(it) }
    val restShade = c.rest.copy(alpha = 0.14f)
    val grid = c.divider
    Column(modifier.flowCard(FlowRadius.card).padding(FlowSpace.s16)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Heart rate", style = Flow.type.label, color = c.textPrimary, modifier = Modifier.weight(1f))
            val pts = live.hr
            if (pts.isNotEmpty()) {
                Text("avg ${pts.map { it.bpm }.average().roundToInt()} · max ${pts.maxOf { it.bpm }}", style = Flow.type.caption, color = c.textSecondary)
            }
        }
        Spacer(Modifier.height(FlowSpace.s8))
        if (live.hr.size < 2) {
            Empty("Heart rate appears here once your watch is streaming")
            return@Column
        }
        val start = live.workoutStart?.takeIf { it < live.hr.first().t } ?: live.hr.first().t
        val end = max(now, live.hr.last().t)
        val lo = (maxHr * 0.4f)
        val hi = maxHr.toFloat()
        Canvas(Modifier.fillMaxSize().semantics { contentDescription = "Heart rate chart for this workout, rest periods shaded" }) {
            val span = (end - start).coerceAtLeast(1L).toFloat()
            fun x(t: Long) = (t - start) / span * size.width
            fun y(b: Float) = size.height * (1f - ((b - lo) / (hi - lo)).coerceIn(0f, 1f))
            live.rests.forEach { r ->
                val x0 = x(r.start).coerceAtLeast(0f); val x1 = x(minOf(r.end, end))
                if (x1 > x0) drawRect(restShade, Offset(x0, 0f), Size(x1 - x0, size.height))
            }
            listOf(0.6f, 0.7f, 0.8f, 0.9f).forEach { f ->
                val yy = y(maxHr * f)
                drawLine(grid, Offset(0f, yy), Offset(size.width, yy), strokeWidth = 1f)
            }
            // Line coloured by zone, segment by segment.
            val sw = 3.dp.toPx()
            live.hr.zipWithNext().forEach { (a, b) ->
                if (b.t - a.t > 30_000) return@forEach // gap: don't bridge
                drawLine(zoneColors[hrZone(b.bpm, maxHr) - 1], Offset(x(a.t), y(a.bpm.toFloat())), Offset(x(b.t), y(b.bpm.toFloat())), strokeWidth = sw, cap = StrokeCap.Round)
            }
        }
    }
}

@Composable
private fun VelocityCard(live: LiveData, modifier: Modifier) {
    val c = Flow.colors
    val line = c.chartSeries
    val bar = c.accent
    val lossBar = c.warning
    Column(modifier.flowCard(FlowRadius.card).padding(FlowSpace.s16)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Bar speed", style = Flow.type.label, color = c.textPrimary, modifier = Modifier.weight(1f))
            live.lossPct?.let {
                Text("loss $it%", style = Flow.type.label, color = if (it >= 30) c.danger else if (it >= 20) c.warning else c.success)
            }
        }
        Spacer(Modifier.height(FlowSpace.s8))
        if (live.reps.isEmpty() && live.trace.size < 2) {
            Empty("Start a set on your watch to see each rep's speed")
            return@Column
        }
        val best = live.reps.maxOfOrNull { it.speed } ?: 0f
        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(FlowSpace.s12)) {
            // Trace of the set so far.
            Canvas(Modifier.weight(1f).fillMaxHeight().semantics { contentDescription = "Speed trace of the current set" }) {
                val tr = live.trace
                if (tr.size < 2) return@Canvas
                val t0 = tr.first().t; val t1 = tr.last().t
                val vmax = max(tr.maxOf { it.v }, 0.1f)
                val path = Path()
                tr.forEachIndexed { i, p ->
                    val xx = (p.t - t0).toFloat() / (t1 - t0).coerceAtLeast(1) * size.width
                    val yy = size.height * (1f - (p.v / vmax).coerceIn(0f, 1f))
                    if (i == 0) path.moveTo(xx, yy) else path.lineTo(xx, yy)
                }
                drawPath(path, line, style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round))
            }
            // One bar per rep; the ones that dropped 20 % or more off the best turn amber.
            if (live.reps.isNotEmpty()) {
                Column(Modifier.width(140.dp).fillMaxHeight()) {
                    Canvas(Modifier.weight(1f).fillMaxWidth().semantics { contentDescription = "${live.reps.size} reps, best ${"%.2f".format(best)} metres per second" }) {
                        val n = live.reps.size
                        val gap = 4.dp.toPx()
                        val w = ((size.width - gap * (n - 1)) / n).coerceAtLeast(2f)
                        live.reps.forEachIndexed { i, r ->
                            val h = if (best > 0) r.speed / best * size.height else 0f
                            val drop = best > 0 && r.speed / best <= 0.8f
                            drawRoundRect(if (drop) lossBar else bar, Offset(i * (w + gap), size.height - h), Size(w, h),
                                cornerRadius = androidx.compose.ui.geometry.CornerRadius(w / 3))
                        }
                    }
                    Text("${live.reps.size} rep${if (live.reps.size == 1) "" else "s"} · best ${"%.2f".format(best)} m/s", style = Flow.type.caption, color = c.textSecondary, maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun Empty(text: String) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(text, style = Flow.type.caption, color = Flow.colors.textTertiary, textAlign = TextAlign.Center)
    }
}
