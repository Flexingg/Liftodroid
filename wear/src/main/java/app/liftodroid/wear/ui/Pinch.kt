package app.liftodroid.wear.ui

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.wear.compose.material3.ButtonColors
import androidx.wear.compose.material3.EdgeButton
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.EdgeButtonSize
import androidx.wear.compose.material3.onehandedgesture.OneHandedGestureAction
import androidx.wear.compose.material3.onehandedgesture.OneHandedGestureClickIndicator
import androidx.wear.compose.material3.onehandedgesture.OneHandedGestureClickIndicatorState
import androidx.wear.compose.material3.onehandedgesture.OneHandedGesturePriority
import androidx.wear.compose.material3.onehandedgesture.oneHandedGesture
import androidx.wear.compose.material3.onehandedgesture.rememberOneHandedGestureConfiguration
import kotlinx.coroutines.launch

/**
 * The screen's one main action, at the bottom edge, also answering the Pixel Watch's double pinch (Wear OS 7's
 * one-handed "primary action" gesture). Mid-set your other hand is on a bar or a dumbbell, so "log this set",
 * "skip rest" and "start" all work without touching the screen. Only one control per screen may hold the gesture,
 * so pages that are composed but not shown (pager neighbours) pass [pinchActive] = false. On watches without the
 * gesture the modifier does nothing and the button works as usual.
 */
@Composable
fun PinchEdgeButton(
    onClick: () -> Unit,
    pinchLabel: String,
    /** What the gesture does, if not the same as a tap. */
    onPinch: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    pinchActive: Boolean = true,
    buttonSize: EdgeButtonSize = EdgeButtonSize.Medium,
    colors: ButtonColors = ButtonDefaults.buttonColors(),
    content: @Composable RowScope.() -> Unit,
) {
    val config = rememberOneHandedGestureConfiguration(
        action = OneHandedGestureAction.Primary,
        priority = OneHandedGesturePriority.Clickable,
    )
    val indicator = remember { OneHandedGestureClickIndicatorState() }
    val interaction = remember { MutableInteractionSource() }
    val scope = rememberCoroutineScope()
    EdgeButton(
        onClick = onClick,
        enabled = enabled,
        buttonSize = buttonSize,
        colors = colors,
        interactionSource = interaction,
        modifier = modifier.then(
            if (enabled && pinchActive) {
                Modifier.oneHandedGesture(
                    gestureConfiguration = config,
                    onGestureLabel = pinchLabel,
                    interactionSource = interaction,
                    onGestureAvailable = { scope.launch { indicator.showIndicator() } },
                    onGesture = { (onPinch ?: onClick)() },
                )
            } else {
                Modifier
            },
        ),
    ) {
        OneHandedGestureClickIndicator(config, indicator) {
            Row(verticalAlignment = Alignment.CenterVertically, content = content)
        }
    }
}
