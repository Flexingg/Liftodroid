@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package app.liftodroid.ui.quest

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.EmojiEvents
import androidx.compose.material.icons.rounded.LocalFireDepartment
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.Undo
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.liftodroid.domain.quest.GrooveWindow
import app.liftodroid.domain.quest.NodeState
import app.liftodroid.domain.quest.PushupTree
import app.liftodroid.domain.quest.QuestEngine
import app.liftodroid.domain.quest.QuestSet
import app.liftodroid.domain.quest.Rank
import app.liftodroid.ui.components.FlowButton
import app.liftodroid.ui.components.FlowButtonStyle
import app.liftodroid.ui.components.FlowTonalIconButton
import app.liftodroid.ui.components.flowCard
import app.liftodroid.ui.components.flowPressable
import app.liftodroid.ui.theme.Flow
import app.liftodroid.ui.theme.FlowRadius
import app.liftodroid.ui.theme.FlowSpace
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Everything the screen can do, so [QuestContent] renders from plain data (and in screenshot tests). */
data class QuestActions(
    val setReps: (Int) -> Unit = {},
    val log: () -> Unit = {},
    val undo: (Long) -> Unit = {},
    val focus: (String) -> Unit = {},
    val startTrial: (String) -> Unit = {},
    val cancelTrial: () -> Unit = {},
    val openSheet: (String?) -> Unit = {},
    val dismissCelebration: () -> Unit = {},
    val setReminders: (Boolean) -> Unit = {},
    val startGauntlet: () -> Unit = {},
    val cancelGauntlet: () -> Unit = {},
    val addLink: (String) -> Unit = {},
    val setLink: (Int, Int) -> Unit = { _, _ -> },
    val removeLink: (Int) -> Unit = {},
    val finishGauntlet: () -> Unit = {},
)

private val Bronze = Color(0xFFCD8A4B)
private val Silver = Color(0xFFB8C2CC)
private val Gold = Color(0xFFF5C542)

fun rankColor(r: Rank): Color = when (r) {
    Rank.NONE -> Color.Transparent
    Rank.BRONZE -> Bronze
    Rank.SILVER -> Silver
    Rank.GOLD -> Gold
}

@Composable
fun QuestScreen(vm: QuestViewModel, bottomInset: Dp) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val u = ui ?: return
    QuestContent(
        u,
        QuestActions(
            vm::setReps, { vm.log() }, { vm.undo(it) }, { vm.focus(it) }, vm::startTrial, vm::cancelTrial, vm::openSheet,
            vm::dismissCelebration, { vm.setReminders(it) }, vm::startGauntlet, vm::cancelGauntlet, vm::addLink, vm::setLink,
            vm::removeLink, { vm.finishGauntlet() },
        ),
        bottomInset,
    )
}

@Composable
fun QuestContent(u: QuestUi, a: QuestActions, bottomInset: Dp = 0.dp) {
    val c = Flow.colors
    Box(Modifier.fillMaxSize().background(c.bgBase)) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).statusBarsPadding()
                .padding(horizontal = FlowSpace.screenMargin).padding(bottom = bottomInset + 16.dp),
            verticalArrangement = Arrangement.spacedBy(FlowSpace.s16),
        ) {
            Spacer(Modifier.height(FlowSpace.s8))
            Hero(u)
            Groove(u)
            if (u.local.gauntlet != null) GauntletBuilder(u, a) else QuickLog(u, a)
            Quests(u)
            SkillTree(u, a)
            if (u.local.gauntlet == null) GauntletCard(u, a)
            TodayLog(u, a)
            Footer(u, a)
        }
        u.local.sheet?.let { NodeSheet(u, u.state.node(it), a) }
        Celebrate(u, a)
    }
}

// ---------------------------------------------------------------- hero

@Composable
private fun Hero(u: QuestUi) {
    val c = Flow.colors
    val s = u.state
    val progress by animateFloatAsState(s.levelProgress, Flow.motion.gentle(), label = "xp")
    Column(Modifier.fillMaxWidth().flowCard(FlowRadius.card, glow = c.accent).padding(FlowSpace.s20)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(64.dp).clip(CircleShape).background(c.accent), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("LV", style = Flow.type.caption, color = c.onAccent)
                    Text("${s.level}", style = Flow.type.titleLg.copy(fontWeight = FontWeight.Bold, lineHeight = 28.sp), color = c.onAccent)
                }
            }
            Column(Modifier.padding(start = FlowSpace.s16).weight(1f)) {
                Text("Pushup Quest", style = Flow.type.caption, color = c.textSecondary)
                Text(s.title, style = Flow.type.titleMd, color = c.textPrimary)
                Text("${s.xp - s.levelFloor} / ${s.levelCeil - s.levelFloor} XP to level ${s.level + 1}", style = Flow.type.caption, color = c.textSecondary)
            }
            Column(horizontalAlignment = Alignment.End) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.LocalFireDepartment, null, tint = if (s.streak > 0) c.warning else c.textTertiary, modifier = Modifier.size(22.dp))
                    Text("${s.streak}", style = Flow.type.titleMd, color = c.textPrimary)
                }
                Text(if (s.streak == 1) "day" else "days", style = Flow.type.caption, color = c.textSecondary)
            }
        }
        Spacer(Modifier.height(FlowSpace.s12))
        Bar(progress, c.accent, 10.dp)
        Spacer(Modifier.height(FlowSpace.s8))
        Text(
            "Today: ${s.today.reps} reps · +${s.today.xp} XP" + (s.bestGauntlet?.let { " · Gauntlet best ${it.score}" } ?: ""),
            style = Flow.type.label, color = c.textSecondary,
        )
    }
}

@Composable
private fun Bar(progress: Float, color: Color, height: Dp = 6.dp) {
    Box(Modifier.fillMaxWidth().height(height).clip(FlowRadius.pill).background(Flow.colors.divider)) {
        Box(Modifier.fillMaxWidth(progress.coerceIn(0f, 1f)).height(height).clip(FlowRadius.pill).background(color))
    }
}

// ---------------------------------------------------------------- groove windows

@Composable
private fun Groove(u: QuestUi) {
    val c = Flow.colors
    val zone = ZoneId.systemDefault()
    val current = QuestEngine.windowOf(u.now, zone)
    val lit = u.state.today.windows
    Column(Modifier.fillMaxWidth().flowCard(FlowRadius.card).padding(FlowSpace.s16)) {
        Text("Grease the groove", style = Flow.type.headline, color = c.textPrimary)
        Text(
            when {
                lit.size == GrooveWindow.entries.size -> "Full day! Every window lit."
                current in lit -> "${current.label} done. Next bonus: ${GrooveWindow.entries.firstOrNull { it.ordinal > current.ordinal }?.label?.lowercase() ?: "tomorrow morning"}."
                else -> "${current.label} window is open: your first set in it earns +50% XP."
            },
            style = Flow.type.caption, color = c.textSecondary,
        )
        Spacer(Modifier.height(FlowSpace.s12))
        Row(horizontalArrangement = Arrangement.spacedBy(FlowSpace.s8)) {
            GrooveWindow.entries.forEach { w ->
                val on = w in lit
                val now = w == current
                val past = w.ordinal < current.ordinal
                Column(
                    Modifier.weight(1f).clip(FlowRadius.pill)
                        .background(if (on) c.accent else if (now) c.accent.copy(alpha = 0.14f) else c.textPrimary.copy(alpha = if (past) 0.04f else 0.08f))
                        .then(if (now && !on) Modifier.border(1.5.dp, c.accent, FlowRadius.pill) else Modifier)
                        .padding(vertical = 8.dp)
                        .semantics { contentDescription = "${w.label}: " + if (on) "done" else if (now) "open now" else if (past) "missed" else "later" },
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    if (on) Icon(Icons.Rounded.Check, null, tint = c.onAccent, modifier = Modifier.size(16.dp))
                    else Text("${w.fromHour % 24}h", style = Flow.type.caption, color = if (now) c.accent else c.textTertiary)
                    Text(w.label, style = Flow.type.caption.copy(fontSize = 11.sp), color = if (on) c.onAccent else if (now) c.accent else c.textSecondary, maxLines = 1)
                }
            }
        }
    }
}

// ---------------------------------------------------------------- quick log

@Composable
private fun QuickLog(u: QuestUi, a: QuestActions) {
    val c = Flow.colors
    val n = u.state.node(u.focus)
    val trial = u.local.trial != null
    Column(
        Modifier.fillMaxWidth().flowCard(FlowRadius.card, glow = if (trial) c.record else Color.Unspecified).padding(FlowSpace.s16).testTag("quicklog"),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(if (trial) "TRIAL" else "DROP AND DO", style = Flow.type.caption.copy(fontWeight = FontWeight.Bold), color = if (trial) c.record else c.accent)
                Text(n.node.name, style = Flow.type.titleMd, color = c.textPrimary, modifier = Modifier.flowPressable(small = true) { a.openSheet(n.node.id) })
            }
            RankBadge(n, 40.dp)
        }
        Text(
            when {
                trial -> "Hit ${n.node.ranks[0]} in one set to unlock it and skip everything before it."
                n.best > 0 -> "Easy set: about half your best (${n.best}). Fresh reps all day beat one grind. Going for a max? A new best earns +${QuestEngine.BEST_XP} XP."
                else -> "First go: try for ${n.node.ranks[0]} for Bronze."
            },
            style = Flow.type.caption, color = c.textSecondary, modifier = Modifier.padding(top = 4.dp),
        )
        Spacer(Modifier.height(FlowSpace.s12))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center, modifier = Modifier.fillMaxWidth()) {
            FlowTonalIconButton(Icons.Rounded.Remove, "Fewer reps", { a.setReps(u.reps - 1) }, size = 56.dp)
            Text(
                "${u.reps}", style = Flow.type.numeralLarge, color = c.textPrimary, textAlign = TextAlign.Center,
                modifier = Modifier.width(120.dp).semantics { contentDescription = "${u.reps} reps" },
            )
            FlowTonalIconButton(Icons.Rounded.Add, "More reps", { a.setReps(u.reps + 1) }, size = 56.dp)
        }
        val nextRank = n.rank.next
        if (nextRank != null && !trial) {
            val gap = n.node.threshold(nextRank) - u.reps
            Text(
                if (gap <= 0) "${nextRank.label} if you hit this!" else "$gap more for ${nextRank.label}",
                style = Flow.type.caption, color = if (gap <= 0) rankColor(nextRank) else c.textTertiary,
                modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center,
            )
        }
        Spacer(Modifier.height(FlowSpace.s12))
        Row(horizontalArrangement = Arrangement.spacedBy(FlowSpace.s8)) {
            if (trial) FlowButton("Cancel", a.cancelTrial, style = FlowButtonStyle.Tonal, height = 56.dp)
            FlowButton(
                "Log ${u.reps}", a.log, Modifier.weight(1f).testTag("log"), height = 64.dp,
                color = if (trial) c.record else Color.Unspecified,
            )
        }
        if (!trial && u.state.unlocked.size > 1) {
            Spacer(Modifier.height(FlowSpace.s12))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                u.state.unlocked.forEach { s -> Chip(s.node.name, s.node.id == u.focus, rankColor(s.rank)) { a.focus(s.node.id) } }
            }
        }
    }
}

@Composable
private fun Chip(text: String, selected: Boolean, dot: Color = Color.Transparent, onClick: () -> Unit) {
    val c = Flow.colors
    Row(
        Modifier.clip(FlowRadius.pill).background(if (selected) c.accent.copy(alpha = 0.18f) else c.textPrimary.copy(alpha = 0.08f))
            .then(if (selected) Modifier.border(1.dp, c.accent, FlowRadius.pill) else Modifier)
            .flowPressable(small = true, onClick = onClick).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (dot != Color.Transparent) Box(Modifier.padding(end = 6.dp).size(8.dp).clip(CircleShape).background(dot))
        Text(text, style = Flow.type.caption, color = if (selected) c.accent else c.textPrimary)
    }
}

@Composable
private fun RankBadge(n: NodeState, size: Dp) {
    val c = Flow.colors
    Box(
        Modifier.size(size).clip(CircleShape).background(if (n.rank == Rank.NONE) c.divider else rankColor(n.rank)),
        contentAlignment = Alignment.Center,
    ) {
        Text(if (n.best > 0) "${n.best}" else "–", style = Flow.type.label.copy(fontWeight = FontWeight.Bold), color = if (n.rank == Rank.NONE) c.textSecondary else Color(0xFF1B1B1B))
    }
}

// ---------------------------------------------------------------- daily quests

@Composable
private fun Quests(u: QuestUi) {
    val c = Flow.colors
    Column(Modifier.fillMaxWidth().flowCard(FlowRadius.card).padding(FlowSpace.s16), verticalArrangement = Arrangement.spacedBy(FlowSpace.s12)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Today's quests", style = Flow.type.headline, color = c.textPrimary, modifier = Modifier.weight(1f))
            Text("${u.state.today.quests.count { it.done }}/${u.state.today.quests.size}", style = Flow.type.label, color = c.textSecondary)
        }
        u.state.today.quests.forEach { q ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(24.dp).clip(CircleShape).background(if (q.done) c.success else c.divider),
                    contentAlignment = Alignment.Center,
                ) { if (q.done) Icon(Icons.Rounded.Check, null, tint = Color.White, modifier = Modifier.size(16.dp)) }
                Column(Modifier.weight(1f).padding(horizontal = FlowSpace.s12)) {
                    Text(q.title, style = Flow.type.body, color = if (q.done) c.textSecondary else c.textPrimary)
                    Spacer(Modifier.height(4.dp))
                    Bar(q.progress.toFloat() / q.target, if (q.done) c.success else c.accent, 4.dp)
                }
                Text("+${q.reward}", style = Flow.type.label, color = if (q.done) c.success else c.textSecondary)
            }
        }
    }
}

// ---------------------------------------------------------------- skill tree

@Composable
private fun SkillTree(u: QuestUi, a: QuestActions) {
    val c = Flow.colors
    val rowH = 96.dp
    val bubble = 52.dp
    Column(Modifier.fillMaxWidth().flowCard(FlowRadius.card).padding(vertical = FlowSpace.s16)) {
        Text("Skill tree", style = Flow.type.headline, color = c.textPrimary, modifier = Modifier.padding(horizontal = FlowSpace.s16))
        Text(
            "Rank up a skill with reps in one set. Tap a skill for its ranks. Already strong? Take a trial and skip ahead.",
            style = Flow.type.caption, color = c.textSecondary, modifier = Modifier.padding(horizontal = FlowSpace.s16),
        )
        Spacer(Modifier.height(FlowSpace.s12))
        BoxWithConstraints(Modifier.fillMaxWidth().height(rowH * PushupTree.rows)) {
            val colW = maxWidth / PushupTree.COLS
            fun center(n: NodeState) = (colW * n.node.col + colW / 2) to (rowH * n.node.row + bubble / 2 + 4.dp)
            val lineOn = c.accent
            val lineOff = c.divider
            Canvas(Modifier.fillMaxSize()) {
                for (n in u.state.nodes.values) {
                    val parent = n.node.requires?.first?.let { u.state.nodes[it] } ?: continue
                    val (x1, y1) = center(parent)
                    val (x2, y2) = center(n)
                    drawLine(
                        if (n.unlocked) lineOn else lineOff, Offset(x1.toPx(), y1.toPx()), Offset(x2.toPx(), y2.toPx()),
                        strokeWidth = if (n.unlocked) 4.dp.toPx() else 2.dp.toPx(), cap = StrokeCap.Round,
                    )
                }
            }
            for (n in u.state.nodes.values) {
                Column(
                    Modifier.offset(x = colW * n.node.col, y = rowH * n.node.row + 4.dp).width(colW)
                        .clickable(interactionSource = MutableInteractionSource(), indication = null) { a.openSheet(n.node.id) }
                        .semantics { contentDescription = "${n.node.name}, ${if (n.unlocked) n.rank.label else "locked"}" },
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    TreeBubble(n, bubble, n.node.id == u.focus)
                    Text(
                        n.node.name.removeSuffix(" Push-up"),
                        style = Flow.type.caption.copy(fontSize = 10.sp, lineHeight = 12.sp),
                        color = if (n.unlocked) c.textPrimary else c.textTertiary,
                        textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        // The card colour behind the label keeps the tree's lines from running through the text.
                        modifier = Modifier.padding(top = 2.dp).clip(FlowRadius.pill)
                            .background(if (c.isDark) c.surfaceRaised else c.surfaceSolid).padding(horizontal = 4.dp),
                    )
                }
            }
        }
        Row(Modifier.padding(horizontal = FlowSpace.s16), horizontalArrangement = Arrangement.spacedBy(FlowSpace.s12)) {
            listOf(Rank.BRONZE, Rank.SILVER, Rank.GOLD).forEach { r ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(10.dp).clip(CircleShape).background(rankColor(r)))
                    Text(" ${r.label}", style = Flow.type.caption, color = c.textSecondary)
                }
            }
        }
    }
}

@Composable
private fun TreeBubble(n: NodeState, size: Dp, focused: Boolean) {
    val c = Flow.colors
    val ring = c.accent
    val track = c.divider
    Box(Modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val stroke = 4.dp.toPx()
            drawCircle(track, style = Stroke(stroke))
            if (n.unlocked && n.rank != Rank.GOLD) drawArc(ring, -90f, 360f * n.toNext, false, style = Stroke(stroke, cap = StrokeCap.Round))
            if (n.rank == Rank.GOLD) drawCircle(Gold, style = Stroke(stroke))
        }
        Box(
            Modifier.size(size - 12.dp).clip(CircleShape)
                .background(
                    when {
                        !n.unlocked -> c.textPrimary.copy(alpha = 0.08f)
                        n.rank == Rank.NONE -> c.accent.copy(alpha = 0.16f)
                        else -> rankColor(n.rank)
                    },
                )
                .then(if (focused) Modifier.border(2.dp, c.textPrimary, CircleShape) else Modifier),
            contentAlignment = Alignment.Center,
        ) {
            when {
                !n.unlocked && n.trialOpen -> Icon(Icons.Rounded.Bolt, null, tint = c.record, modifier = Modifier.size(20.dp))
                !n.unlocked -> Icon(Icons.Rounded.Lock, null, tint = c.textTertiary, modifier = Modifier.size(16.dp))
                n.best == 0 && n.rank != Rank.NONE -> Icon(Icons.Rounded.Check, "Passed by a trial", tint = Color(0xFF1B1B1B), modifier = Modifier.size(20.dp))
                else -> Text(
                    if (n.best > 0) "${n.best}" else "NEW", style = Flow.type.label.copy(fontWeight = FontWeight.Bold, fontSize = if (n.best > 0) 14.sp else 10.sp),
                    color = if (n.rank == Rank.NONE) c.accent else Color(0xFF1B1B1B),
                )
            }
        }
    }
}

@Composable
private fun NodeSheet(u: QuestUi, n: NodeState, a: QuestActions) {
    val c = Flow.colors
    ModalBottomSheet(onDismissRequest = { a.openSheet(null) }, containerColor = c.surfaceSolid) {
        Column(Modifier.padding(horizontal = FlowSpace.s24).padding(bottom = FlowSpace.s24).navigationBarsPadding()) {
            Text(n.node.branch.label.uppercase(), style = Flow.type.caption.copy(fontWeight = FontWeight.Bold), color = c.accent)
            Text(n.node.name, style = Flow.type.titleLg, color = c.textPrimary)
            Text(n.node.cue, style = Flow.type.body, color = c.textSecondary, modifier = Modifier.padding(top = 4.dp))
            Spacer(Modifier.height(FlowSpace.s16))
            Row(horizontalArrangement = Arrangement.spacedBy(FlowSpace.s8)) {
                listOf(Rank.BRONZE, Rank.SILVER, Rank.GOLD).forEach { r ->
                    val got = n.rank >= r
                    Column(
                        Modifier.weight(1f).clip(FlowRadius.card).background(if (got) rankColor(r) else c.textPrimary.copy(alpha = 0.08f)).padding(vertical = 12.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text("${n.node.threshold(r)}", style = Flow.type.titleMd, color = if (got) Color(0xFF1B1B1B) else c.textPrimary)
                        Text(r.label + if (n.node.perSide) " /side" else "", style = Flow.type.caption, color = if (got) Color(0xFF1B1B1B) else c.textSecondary)
                    }
                }
            }
            Spacer(Modifier.height(FlowSpace.s12))
            Text(
                buildString {
                    append(if (n.best > 0) "Your best: ${n.best} in one set. " else "No sets yet. ")
                    append("${n.node.power} XP a rep. ")
                    if (n.node.savedAsParent) append("Saved to Liftosaur as ${n.node.liftosaur} (it has no exercise of its own), and named in the workout notes.")
                    else append("Saved to Liftosaur as ${n.node.liftosaur}.")
                },
                style = Flow.type.caption, color = c.textSecondary,
            )
            val req = n.node.requires
            if (!n.unlocked && req != null) {
                val p = u.state.node(req.first)
                Text(
                    "Unlocks at ${req.second.label} on ${p.node.name} (${p.node.threshold(req.second)} in one set; your best is ${p.best}).",
                    style = Flow.type.body, color = c.textPrimary, modifier = Modifier.padding(top = FlowSpace.s12),
                )
            }
            val unlocks = PushupTree.children(n.node.id)
            if (unlocks.isNotEmpty()) {
                Text(
                    "Leads to: " + unlocks.joinToString { "${it.name} (${it.requires!!.second.label})" },
                    style = Flow.type.caption, color = c.textSecondary, modifier = Modifier.padding(top = FlowSpace.s8),
                )
            }
            Spacer(Modifier.height(FlowSpace.s20))
            when {
                n.unlocked -> FlowButton("Train this", { a.focus(n.node.id) }, Modifier.fillMaxWidth())
                n.trialOpen -> FlowButton("Take the trial: ${n.node.ranks[0]} reps", { a.startTrial(n.node.id) }, Modifier.fillMaxWidth(), color = c.record)
                else -> FlowButton(
                    "Take the trial: ${n.node.ranks[0]} reps", { a.startTrial(n.node.id) }, Modifier.fillMaxWidth(), style = FlowButtonStyle.Tonal,
                )
            }
            if (!n.unlocked) {
                Text(
                    "A trial is one set. Reach ${n.node.ranks[0]} and this skill unlocks, with everything before it counted as passed.",
                    style = Flow.type.caption, color = c.textTertiary, modifier = Modifier.padding(top = FlowSpace.s8),
                )
            }
        }
    }
}

// ---------------------------------------------------------------- gauntlet

@Composable
private fun GauntletCard(u: QuestUi, a: QuestActions) {
    val c = Flow.colors
    val best = u.state.bestGauntlet
    Column(Modifier.fillMaxWidth().flowCard(FlowRadius.card).padding(FlowSpace.s16)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.EmojiEvents, null, tint = c.record)
            Text("The Gauntlet", style = Flow.type.headline, color = c.textPrimary, modifier = Modifier.padding(start = 8.dp).weight(1f))
            if (best != null) Text("Best ${best.score}", style = Flow.type.label, color = c.record)
        }
        Text(
            "One unbroken set: chain as many variations as you can without resting, hardest first. Score = reps × difficulty, +25% for every extra variation.",
            style = Flow.type.caption, color = c.textSecondary, modifier = Modifier.padding(top = 4.dp),
        )
        if (best != null && best.links.size > 1) {
            Text(
                best.links.joinToString(" → ") { "${PushupTree.node(it.node).name.removeSuffix(" Push-up")} ${it.reps}" },
                style = Flow.type.caption, color = c.textPrimary, modifier = Modifier.padding(top = 6.dp),
            )
        }
        Spacer(Modifier.height(FlowSpace.s12))
        FlowButton(
            "Run the Gauntlet", a.startGauntlet, Modifier.fillMaxWidth(), style = FlowButtonStyle.Tonal, height = 56.dp,
            enabled = u.state.unlocked.size >= 2, color = c.record,
        )
        if (u.state.unlocked.size < 2) Text("Unlock a second skill to chain them.", style = Flow.type.caption, color = c.textTertiary, modifier = Modifier.padding(top = 6.dp))
    }
}

@Composable
private fun GauntletBuilder(u: QuestUi, a: QuestActions) {
    val c = Flow.colors
    val links = u.local.gauntlet.orEmpty()
    val score = QuestEngine.gauntletScore(links.mapIndexed { i, (n, r) -> QuestSet(i.toLong(), n, r) })
    Column(Modifier.fillMaxWidth().flowCard(FlowRadius.card, glow = c.record).padding(FlowSpace.s16).testTag("gauntlet")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("GAUNTLET", style = Flow.type.caption.copy(fontWeight = FontWeight.Bold), color = c.record)
                Text("Score $score", style = Flow.type.titleMd, color = c.textPrimary)
            }
            FlowTonalIconButton(Icons.Rounded.Close, "Cancel the Gauntlet", a.cancelGauntlet)
        }
        Text(
            if (links.isEmpty()) "Pick your first variation. Tap the next one the moment you switch; fix the rep counts after."
            else "Keep going: add the variation you switched to.",
            style = Flow.type.caption, color = c.textSecondary,
        )
        links.forEachIndexed { i, (id, reps) ->
            Row(Modifier.padding(top = FlowSpace.s8), verticalAlignment = Alignment.CenterVertically) {
                Text("${i + 1}", style = Flow.type.label, color = c.record, modifier = Modifier.width(20.dp))
                Text(PushupTree.node(id).name, style = Flow.type.body, color = c.textPrimary, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                FlowTonalIconButton(Icons.Rounded.Remove, "Fewer", { if (reps <= 1) a.removeLink(i) else a.setLink(i, reps - 1) }, size = 40.dp)
                Text("$reps", style = Flow.type.headline, color = c.textPrimary, textAlign = TextAlign.Center, modifier = Modifier.width(44.dp))
                FlowTonalIconButton(Icons.Rounded.Add, "More", { a.setLink(i, reps + 1) }, size = 40.dp)
            }
        }
        Spacer(Modifier.height(FlowSpace.s12))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            u.state.unlocked.sortedByDescending { it.node.power }.forEach { s ->
                Chip("+ " + s.node.name, false, rankColor(s.rank)) { a.addLink(s.node.id) }
            }
        }
        Spacer(Modifier.height(FlowSpace.s12))
        FlowButton("Finish · $score", a.finishGauntlet, Modifier.fillMaxWidth(), height = 64.dp, enabled = links.isNotEmpty(), color = c.record)
    }
}

// ---------------------------------------------------------------- today

@Composable
private fun TodayLog(u: QuestUi, a: QuestActions) {
    val c = Flow.colors
    val sets = u.state.today.sets.sortedByDescending { it.at }
    if (sets.isEmpty()) return
    val fmt = DateTimeFormatter.ofPattern("H:mm")
    Column(Modifier.fillMaxWidth().flowCard(FlowRadius.card).padding(FlowSpace.s16)) {
        Text("Today", style = Flow.type.headline, color = c.textPrimary)
        sets.forEach { s ->
            Row(Modifier.padding(top = FlowSpace.s8), verticalAlignment = Alignment.CenterVertically) {
                Text(Instant.ofEpochMilli(s.at).atZone(ZoneId.systemDefault()).format(fmt), style = Flow.type.caption, color = c.textTertiary, modifier = Modifier.width(44.dp))
                Column(Modifier.weight(1f)) {
                    Text("${s.reps} × ${PushupTree[s.node]?.name ?: s.node}", style = Flow.type.body, color = c.textPrimary)
                    val tag = listOfNotNull("Gauntlet".takeIf { s.gauntlet != null }, "Trial".takeIf { s.trial }).joinToString(" · ")
                    if (tag.isNotEmpty()) Text(tag, style = Flow.type.caption, color = c.record)
                }
                Text("+${u.state.setXp[s.at] ?: 0}", style = Flow.type.label, color = c.accent, modifier = Modifier.padding(end = 4.dp))
                FlowTonalIconButton(Icons.Rounded.Undo, "Undo this set", { a.undo(s.at) }, size = 40.dp, tint = c.textSecondary)
            }
        }
    }
}

@Composable
private fun Footer(u: QuestUi, a: QuestActions) {
    val c = Flow.colors
    val waiting = u.save.dirty.size
    val error = u.save.errors.values.firstOrNull()
    Column(Modifier.fillMaxWidth().flowCard(FlowRadius.card).padding(FlowSpace.s16)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Reminders through the day", style = Flow.type.body, color = c.textPrimary)
                Text("One nudge per window you haven't trained in, 8:00–22:00. Log from the notification.", style = Flow.type.caption, color = c.textSecondary)
            }
            Switch(u.save.reminders, a.setReminders)
        }
        Spacer(Modifier.height(FlowSpace.s12))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(if (waiting == 0 && error == null) Icons.Rounded.CloudDone else Icons.Rounded.CloudOff, null, tint = if (error != null) c.danger else c.textSecondary, modifier = Modifier.size(18.dp))
            Text(
                when {
                    error != null -> "Liftosaur refused a day: $error"
                    waiting > 0 -> "$waiting day${if (waiting == 1) "" else "s"} waiting to save to Liftosaur"
                    else -> "Each day is one \"Pushup Quest\" workout in your Liftosaur history. Your program doesn't move."
                },
                style = Flow.type.caption, color = if (error != null) c.danger else c.textSecondary, modifier = Modifier.padding(start = 8.dp),
            )
        }
    }
}

// ---------------------------------------------------------------- celebration

@Composable
private fun Celebrate(u: QuestUi, a: QuestActions) {
    val c = Flow.colors
    val cel = u.local.celebration
    AnimatedVisibility(cel != null, enter = fadeIn(), exit = fadeOut()) {
        Box(
            Modifier.fillMaxSize().background(c.scrim).clickable(interactionSource = MutableInteractionSource(), indication = null) { a.dismissCelebration() },
            contentAlignment = Alignment.Center,
        ) {
            if (cel != null) {
                AnimatedVisibility(true, enter = scaleIn(Flow.motion.release(), 0.6f)) {
                    Column(
                        Modifier.padding(FlowSpace.s24).fillMaxWidth().flowCard(FlowRadius.dialog, glow = c.record).padding(FlowSpace.s24),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Icon(Icons.Rounded.EmojiEvents, null, tint = c.record, modifier = Modifier.size(56.dp))
                        Text(cel.title, style = Flow.type.titleLg, color = c.textPrimary, textAlign = TextAlign.Center)
                        if (cel.xp > 0) Text("+${cel.xp} XP", style = Flow.type.display, color = c.accent)
                        Spacer(Modifier.height(FlowSpace.s12))
                        val shown = cel.events.take(5)
                        shown.forEach { e ->
                            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(e.title, style = Flow.type.label, color = c.textPrimary)
                                    Text(e.detail, style = Flow.type.caption, color = c.textSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                }
                                if (e.xp > 0) Text("+${e.xp}", style = Flow.type.label, color = c.accent)
                            }
                        }
                        if (cel.events.size > shown.size) Text("and ${cel.events.size - shown.size} more", style = Flow.type.caption, color = c.textTertiary)
                        if (cel.events.isEmpty() && cel.title == "Not this time") {
                            Text("The set still counts for XP. Rest, and try again later.", style = Flow.type.body, color = c.textSecondary, textAlign = TextAlign.Center)
                        }
                        Spacer(Modifier.height(FlowSpace.s16))
                        FlowButton("Onward", a.dismissCelebration, Modifier.fillMaxWidth(), height = 56.dp)
                    }
                }
            }
        }
    }
}
