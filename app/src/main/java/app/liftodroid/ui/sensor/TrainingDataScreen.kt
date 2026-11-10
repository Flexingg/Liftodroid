package app.liftodroid.ui.sensor

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Watch
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.liftodroid.AppContainer
import app.liftodroid.sensor.engine.ChannelId
import app.liftodroid.sensor.engine.ChannelModel
import app.liftodroid.sensor.engine.ExerciseMotionModel
import app.liftodroid.sensor.engine.ExerciseProfile
import app.liftodroid.sensor.engine.LearnStage
import app.liftodroid.sensor.engine.MotionAxis
import app.liftodroid.sensor.engine.RepLearner
import app.liftodroid.sensor.engine.SetOutcome
import app.liftodroid.sensor.model.SensorSourceType
import app.liftodroid.ui.components.FlowButton
import app.liftodroid.ui.components.FlowButtonStyle
import app.liftodroid.ui.components.FlowSegmented
import app.liftodroid.ui.components.flowCard
import app.liftodroid.ui.theme.Flow
import app.liftodroid.ui.theme.FlowColors
import app.liftodroid.ui.theme.FlowRadius
import app.liftodroid.ui.theme.FlowSpace
import app.liftodroid.ui.theme.FlowTargets
import kotlin.math.abs

/** "3 lifts · 41 sets" for the settings row; empty when nothing has been learned. */
fun trainingSummary(models: Collection<ExerciseMotionModel>): String {
    val trained = models.filter { it.totalSets > 0 }
    if (trained.isEmpty()) return "Nothing learned yet. Log a tracked set and it starts."
    val sets = trained.sumOf { it.totalSets }
    return "${trained.size} ${if (trained.size == 1) "lift" else "lifts"} · $sets ${if (sets == 1) "set" else "sets"} learned"
}

/** Share of recent sets, over every lift, that were counted exactly right; null before there are any. */
internal fun overallAccuracy(models: Collection<ExerciseMotionModel>): Int? {
    val recent = models.flatMap { it.history.takeLast(ExerciseMotionModel.RECENT) }
    if (recent.isEmpty()) return null
    return recent.count { it.detected == it.confirmed } * 100 / recent.size
}

/** "0.84 m/s" / "38°": a typical rep's swing on [id], as a person would read it. */
internal fun ampText(id: ChannelId, amp: Float): String = axisValue(id.axis, amp)

internal fun startText(id: ChannelId, dir: Int): String = when {
    dir == 0 -> "either way"
    id.axis != MotionAxis.VERTICAL -> if (dir > 0) "rising first" else "falling first"
    dir > 0 -> "up first"
    else -> "down first"
}

/**
 * Everything the rep counter has learned, lift by lift: which sensor and signal it counts on, how big and how fast
 * your reps are there, and how its count has compared with what you logged. Each lift can be handed to a sensor of
 * your choosing or forgotten, and the lot can be wiped.
 */
@Composable
fun TrainingDataScreen(app: AppContainer, onClose: () -> Unit) {
    val models by app.motion.models.collectAsStateWithLifecycle()
    TrainingDataContent(
        models = models.values.sortedWith(compareByDescending<ExerciseMotionModel> { it.history.lastOrNull()?.atMs ?: 0L }.thenBy { it.name }),
        onPin = { name, sensor -> app.motion.pinSensor(name, sensor) },
        onForget = { app.motion.resetModel(it) },
        onForgetAll = { app.motion.resetAllModels() },
        onClose = onClose,
    )
}

@Composable
fun TrainingDataContent(
    models: List<ExerciseMotionModel>,
    onPin: (String, SensorSourceType?) -> Unit,
    onForget: (String) -> Unit,
    onForgetAll: () -> Unit,
    onClose: () -> Unit,
) {
    val c = Flow.colors
    var confirmWipe by remember { mutableStateOf(false) }
    Column(
        Modifier
            .fillMaxSize()
            .background(c.bgBase)
            .statusBarsPadding()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = FlowSpace.screenMargin)
            .padding(bottom = FlowSpace.s24),
        verticalArrangement = Arrangement.spacedBy(FlowSpace.s12),
    ) {
        Row(Modifier.fillMaxWidth().padding(vertical = FlowSpace.s8), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back", tint = c.textPrimary) }
            Column(Modifier.weight(1f)) {
                Text("Training data", style = Flow.type.titleLg, color = c.textPrimary)
                Text("What the rep counter has learned from the sets you logged", style = Flow.type.caption, color = c.textSecondary)
            }
        }

        Overview(models)

        if (models.isEmpty()) {
            Column(Modifier.fillMaxWidth().flowCard(FlowRadius.card).padding(FlowSpace.s24), horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(Icons.Rounded.AutoAwesome, null, tint = c.textTertiary, modifier = Modifier.size(32.dp))
                Spacer(Modifier.height(FlowSpace.s8))
                Text("Nothing learned yet", style = Flow.type.headline, color = c.textPrimary)
                Text(
                    "Count a set with your sensors, then log it with the reps you really did. Every set you log teaches the counter which sensor to listen to on that lift and what your reps look like.",
                    style = Flow.type.caption, color = c.textSecondary,
                )
            }
        } else {
            Text("LIFTS", style = Flow.type.caption, color = c.textSecondary, modifier = Modifier.padding(top = FlowSpace.s8, start = 4.dp))
            models.forEach { m -> LiftCard(m, onPin = { onPin(m.name, it) }, onForget = { onForget(m.name) }) }

            Spacer(Modifier.height(FlowSpace.s8))
            if (confirmWipe) {
                Column(Modifier.fillMaxWidth().flowCard(FlowRadius.card, glow = c.danger).padding(FlowSpace.s16), verticalArrangement = Arrangement.spacedBy(FlowSpace.s12)) {
                    Text("Forget everything the counter has learned?", style = Flow.type.bodyLg, color = c.textPrimary)
                    Text("Every lift goes back to its first guess and starts learning again. This can't be undone.", style = Flow.type.caption, color = c.textSecondary)
                    Row(horizontalArrangement = Arrangement.spacedBy(FlowSpace.s8)) {
                        FlowButton("Keep it", { confirmWipe = false }, Modifier.weight(1f), style = FlowButtonStyle.Tonal, height = FlowTargets.min)
                        FlowButton("Forget all", { confirmWipe = false; onForgetAll() }, Modifier.weight(1f), style = FlowButtonStyle.Danger, height = FlowTargets.min)
                    }
                }
            } else {
                FlowButton("Forget all training data", { confirmWipe = true }, Modifier.fillMaxWidth(), style = FlowButtonStyle.Tonal, height = FlowTargets.min, color = c.danger)
            }
        }
    }
}

@Composable
private fun Overview(models: List<ExerciseMotionModel>) {
    val c = Flow.colors
    val trained = models.filter { it.totalSets > 0 }
    val accuracy = overallAccuracy(trained)
    Column(Modifier.fillMaxWidth().flowCard(FlowRadius.card).padding(FlowSpace.s16), verticalArrangement = Arrangement.spacedBy(FlowSpace.s12)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(FlowSpace.s8)) {
            Stat("${trained.size}", if (trained.size == 1) "lift" else "lifts", Modifier.weight(1f))
            Stat("${trained.sumOf { it.totalSets }}", "sets learned", Modifier.weight(1f))
            Stat(accuracy?.let { "$it%" } ?: "–", "counted exactly", Modifier.weight(1f))
        }
        Text(
            "During a set, every signal from every sensor is recorded as a handful of turning points. When you log the set, the counter checks which signals would have counted exactly the reps you logged, retunes the ones that were off, and counts on the most reliable signal next time. Nothing leaves your phone.",
            style = Flow.type.caption, color = c.textSecondary,
        )
    }
}

@Composable
private fun Stat(value: String, label: String, modifier: Modifier = Modifier) {
    val c = Flow.colors
    Column(
        modifier.clip(RoundedCornerShape(14.dp)).background(c.accent.copy(alpha = 0.10f)).padding(vertical = FlowSpace.s12, horizontal = FlowSpace.s8)
            .semantics(mergeDescendants = true) { contentDescription = "$value $label" },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(value, style = Flow.type.titleLg, color = c.textPrimary)
        Text(label, style = Flow.type.caption, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

private fun stageColor(c: FlowColors, stage: LearnStage): Color = when (stage) {
    LearnStage.TUNED -> c.success
    LearnStage.LEARNING -> c.record
    LearnStage.NEW -> c.textTertiary
}

@Composable
private fun LiftCard(m: ExerciseMotionModel, onPin: (SensorSourceType?) -> Unit, onForget: () -> Unit) {
    val c = Flow.colors
    var open by rememberSaveable(m.name) { mutableStateOf(false) }
    val profile = remember(m.name) { ExerciseProfile.forExercise(m.name) }
    val active = m.activeChannel
    val cm = active?.let { m.channels[it.key] }
    val stageTint = stageColor(c, m.stage)

    Column(Modifier.fillMaxWidth().flowCard(FlowRadius.card)) {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(onClickLabel = if (open) "Show less" else "Show more") { open = !open }
                .padding(FlowSpace.s16),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(m.name, style = Flow.type.bodyLg, color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    Spacer(Modifier.width(FlowSpace.s8))
                    Box(Modifier.clip(RoundedCornerShape(50)).background(stageTint.copy(alpha = 0.16f)).padding(horizontal = 8.dp, vertical = 2.dp)) {
                        Text(m.stage.label, style = Flow.type.caption, color = stageTint, maxLines = 1)
                    }
                }
                Spacer(Modifier.height(2.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val src = m.pinned ?: active?.source ?: profile.prefer
                    Icon(
                        if (src == SensorSourceType.BLUETOOTH_LE) Icons.Rounded.Watch else Icons.Rounded.Headphones, null,
                        tint = if (src == SensorSourceType.BLUETOOTH_LE) WristColor else c.accent, modifier = Modifier.size(14.dp),
                    )
                    Spacer(Modifier.width(5.dp))
                    Text(
                        when {
                            active != null && (m.pinned == null || m.pinned == active.source) -> "Counts on ${RepLearner.describe(active)}" + if (m.pinned != null) " (your choice)" else ""
                            m.pinned != null -> "Counts on the ${RepLearner.sourceWord(m.pinned!!)} (your choice)"
                            else -> "First guess: ${RepLearner.sourceWord(profile.prefer)}"
                        },
                        style = Flow.type.caption, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    listOfNotNull(
                        "${m.totalSets} ${if (m.totalSets == 1) "set" else "sets"}",
                        m.accuracyPct?.let { "$it% exact lately" },
                        if (m.history.size >= 3 && m.meanError > 0f) "off by ${"%.1f".format(m.meanError)} on average" else null,
                    ).joinToString(" · "),
                    style = Flow.type.caption, color = c.textTertiary,
                )
                if (m.history.isNotEmpty()) {
                    Spacer(Modifier.height(FlowSpace.s8))
                    HistoryStrip(m.history.takeLast(16))
                }
            }
            Spacer(Modifier.width(FlowSpace.s8))
            Icon(if (open) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, null, tint = c.textTertiary)
        }

        AnimatedVisibility(open) {
            Column(Modifier.fillMaxWidth().padding(start = FlowSpace.s16, end = FlowSpace.s16, bottom = FlowSpace.s16), verticalArrangement = Arrangement.spacedBy(FlowSpace.s12)) {
                if (active != null && cm != null && cm.amp > 0f) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(FlowSpace.s8)) {
                        Fact("Typical rep", ampText(active, cm.amp), Modifier.weight(1f))
                        Fact("Rhythm", if (cm.periodMs > 0f) "${"%.1f".format(cm.periodMs / 1000f)} s a rep" else "–", Modifier.weight(1f))
                        Fact("Counts from", "${(cm.frac * 100).toInt()}% of that", Modifier.weight(1f))
                    }
                }

                Text("Sensor for this lift", style = Flow.type.label, color = c.textPrimary)
                FlowSegmented(
                    options = listOf<Pair<SensorSourceType?, String>>(null to "Auto", SensorSourceType.AIRPODS to "Head", SensorSourceType.BLUETOOTH_LE to "Wrist"),
                    selected = m.pinned,
                    onSelect = onPin,
                )
                Text(
                    if (m.pinned == null) "Auto: the counter uses whichever signal has matched your logged reps most reliably."
                    else "The counter stays on this sensor and keeps learning which of its signals fits best.",
                    style = Flow.type.caption, color = c.textSecondary,
                )

                val rows = m.channels.entries.mapNotNull { (k, v) -> ChannelId.fromKey(k)?.let { it to v } }.sortedByDescending { it.second.score }
                if (rows.isNotEmpty()) {
                    Text("Signals", style = Flow.type.label, color = c.textPrimary)
                    rows.forEach { (id, v) -> SignalRow(id, v, counting = id == active) }
                    Text(
                        "The bar is how reliably a signal has counted what you logged. Recent sets weigh more.",
                        style = Flow.type.caption, color = c.textTertiary,
                    )
                }

                FlowButton("Forget this lift", onForget, Modifier.fillMaxWidth(), style = FlowButtonStyle.Tonal, height = FlowTargets.min, color = c.danger)
            }
        }
    }
}

@Composable
private fun Fact(label: String, value: String, modifier: Modifier = Modifier) {
    val c = Flow.colors
    Column(
        modifier.clip(RoundedCornerShape(12.dp)).background(c.bgBase.copy(alpha = 0.6f)).padding(horizontal = FlowSpace.s8, vertical = FlowSpace.s8)
            .semantics(mergeDescendants = true) { contentDescription = "$label: $value" },
    ) {
        Text(label, style = Flow.type.caption, color = c.textTertiary, maxLines = 1)
        Text(value, style = Flow.type.label, color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/**
 * The last sets, oldest first: a green dot where the count was exactly what you logged, otherwise how far off it was
 * (−2 = two reps missed, +1 = one too many).
 */
@Composable
private fun HistoryStrip(history: List<SetOutcome>) {
    val c = Flow.colors
    val exact = history.count { it.detected == it.confirmed }
    Row(
        Modifier.semantics(mergeDescendants = true) { contentDescription = "Last ${history.size} sets: $exact counted exactly" },
        horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        history.forEach { o ->
            val diff = o.detected - o.confirmed
            if (diff == 0) {
                Box(Modifier.size(9.dp).clip(CircleShape).background(c.success))
            } else {
                val tint = if (abs(diff) == 1) c.warning else c.danger
                Box(Modifier.clip(RoundedCornerShape(5.dp)).background(tint.copy(alpha = 0.18f)).padding(horizontal = 4.dp)) {
                    Text(if (diff > 0) "+$diff" else "−${-diff}", style = Flow.type.caption, color = tint, maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun SignalRow(id: ChannelId, m: ChannelModel, counting: Boolean) {
    val c = Flow.colors
    val tint = if (id.source == SensorSourceType.BLUETOOTH_LE) WristColor else c.accent
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(if (counting) tint.copy(alpha = 0.12f) else c.bgBase.copy(alpha = 0.6f))
            .padding(horizontal = FlowSpace.s12, vertical = FlowSpace.s8)
            .semantics(mergeDescendants = true) {
                contentDescription = "${RepLearner.describe(id)}: reliability ${(m.score * 100).toInt()} percent, matched ${m.sets} sets" + if (counting) ", counting" else ""
            },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(if (id.source == SensorSourceType.BLUETOOTH_LE) Icons.Rounded.Watch else Icons.Rounded.Headphones, null, tint = tint, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(FlowSpace.s8))
        Column(Modifier.weight(1f)) {
            Text(
                RepLearner.describe(id).replaceFirstChar(Char::uppercase) + if (counting) " · counting" else "",
                style = Flow.type.label, color = if (counting) tint else c.textPrimary, maxLines = 1,
            )
            Text(
                if (m.sets == 0) "Hasn't matched a logged set yet"
                else listOfNotNull(
                    "matched ${m.sets} ${if (m.sets == 1) "set" else "sets"}",
                    if (m.amp > 0f) ampText(id, m.amp) else null,
                    startText(id, m.firstDir),
                ).joinToString(" · "),
                style = Flow.type.caption, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(FlowSpace.s8))
        // Reliability meter.
        Box(Modifier.width(56.dp).height(6.dp).clip(RoundedCornerShape(3.dp)).background(c.textTertiary.copy(alpha = 0.25f))) {
            Box(Modifier.fillMaxWidth(m.score.coerceIn(0f, 1f)).height(6.dp).clip(RoundedCornerShape(3.dp)).background(tint))
        }
    }
}
