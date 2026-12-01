package app.liftodroid.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.liftodroid.ui.theme.Flow
import app.liftodroid.ui.theme.FlowTargets

/**
 * Material 3 Expressive connected button group: segments sit 2dp apart with small inner corners; the selected one
 * fills with the primary color, rounds fully and grows a little wider on a bouncy spring.
 */
@Composable
fun <T> FlowSegmented(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit, modifier: Modifier = Modifier) {
    val s = MaterialTheme.colorScheme
    val motion = Flow.motion
    val h = FlowTargets.min
    Row(modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        options.forEachIndexed { i, (value, label) ->
            val on = value == selected
            val bg by animateColorAsState(if (on) s.primary else s.secondaryContainer, motion.gentle(), label = "segBg")
            val fg by animateColorAsState(if (on) s.onPrimary else s.onSecondaryContainer, motion.gentle(), label = "segFg")
            val inner by animateDpAsState(if (on) h / 2 else 8.dp, motion.release(), label = "segCorner")
            val weight by animateFloatAsState(if (on) 1.15f else 1f, motion.release(), label = "segWeight")
            val outer = h / 2
            val shape = RoundedCornerShape(
                topStart = if (i == 0) outer else inner, bottomStart = if (i == 0) outer else inner,
                topEnd = if (i == options.lastIndex) outer else inner, bottomEnd = if (i == options.lastIndex) outer else inner,
            )
            Box(
                Modifier
                    .weight(weight)
                    .height(h)
                    .clip(shape)
                    .background(bg)
                    .selectable(selected = on, role = Role.RadioButton, onClick = { onSelect(value) }),
                contentAlignment = Alignment.Center,
            ) { Text(label, style = Flow.type.label, color = fg, maxLines = 1) }
        }
    }
}
