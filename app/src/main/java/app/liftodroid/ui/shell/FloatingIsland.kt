package app.liftodroid.ui.shell

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.liftodroid.ui.components.flowPressable
import app.liftodroid.ui.theme.Flow

data class IslandTab(val label: String, val icon: ImageVector, val selectedIcon: ImageVector)

/**
 * Material 3 Expressive floating navigation: a tonal pill floating over the content. The selected tab springs open
 * into a primary-colored capsule with its label; the others are icons that squish when pressed. A horizontal swipe
 * across the bar switches tabs with a tick per tab crossed.
 */
@Composable
fun FloatingIsland(tabs: List<IslandTab>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    val s = MaterialTheme.colorScheme
    val motion = Flow.motion
    val haptic = LocalHapticFeedback.current
    var widthPx by remember { mutableIntStateOf(0) }
    var dragAcc by remember { mutableFloatStateOf(0f) }
    fun select(i: Int) {
        if (i == selected || i !in tabs.indices) return
        haptic.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
        onSelect(i)
    }
    Row(
        modifier
            .height(68.dp)
            .shadow(6.dp, RoundedCornerShape(50), ambientColor = androidx.compose.ui.graphics.Color.Black, spotColor = androidx.compose.ui.graphics.Color.Black)
            .clip(RoundedCornerShape(50))
            .background(s.surfaceContainerHigh)
            .padding(6.dp)
            .onSizeChanged { widthPx = it.width }
            .pointerInput(selected, widthPx) {
                detectHorizontalDragGestures(onDragEnd = { dragAcc = 0f }) { _, dx ->
                    dragAcc += dx
                    val step = widthPx / tabs.size * 0.6f
                    if (dragAcc > step) { select(selected + 1); dragAcc = 0f }
                    if (dragAcc < -step) { select(selected - 1); dragAcc = 0f }
                }
            }
            .selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        tabs.forEachIndexed { i, t ->
            val on = i == selected
            val weight by animateFloatAsState(if (on) 2.4f else 1f, motion.release(), label = "tabWeight")
            val bg by animateColorAsState(if (on) s.primary else s.surfaceContainerHigh, motion.gentle(), label = "tabBg")
            val fg by animateColorAsState(if (on) s.onPrimary else s.onSurfaceVariant, motion.gentle(), label = "tabFg")
            Box(
                Modifier
                    .weight(weight)
                    .fillMaxHeight()
                    .semantics { role = Role.Tab; this.selected = on; contentDescription = t.label }
                    .flowPressable(small = true) { select(i) }
                    .clip(RoundedCornerShape(50))
                    .background(bg),
                contentAlignment = Alignment.Center,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(if (on) t.selectedIcon else t.icon, null, tint = fg)
                    AnimatedVisibility(on, enter = fadeIn() + expandHorizontally(), exit = fadeOut() + shrinkHorizontally()) {
                        Text(t.label, style = Flow.type.label, color = fg, maxLines = 1, modifier = Modifier.padding(start = 6.dp))
                    }
                }
            }
        }
    }
}
