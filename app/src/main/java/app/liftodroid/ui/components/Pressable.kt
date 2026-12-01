package app.liftodroid.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.liftodroid.ui.theme.Flow
import app.liftodroid.ui.theme.FlowTargets

/** Shared press state, so a control can both squish (scale) and morph its shape on the same touch. */
class PressState { var pressed by mutableStateOf(false) }

/**
 * Expressive press feedback: squish on press, spring back with an overshoot on release, a haptic tick. Long-press
 * support lets steppers repeat. Pass a [PressState] to also drive a shape morph from the same touch.
 */
fun Modifier.flowPressable(
    enabled: Boolean = true,
    small: Boolean = false,
    onLongPress: (() -> Unit)? = null,
    press: PressState? = null,
    onClick: () -> Unit,
): Modifier = composed {
    val motion = Flow.motion
    val haptic = LocalHapticFeedback.current
    val state = press ?: remember { PressState() }
    val scale by animateFloatAsState(
        targetValue = if (state.pressed) (if (small) motion.pressScaleSmall else motion.pressScale) else 1f,
        animationSpec = if (state.pressed) motion.press() else motion.release(),
        label = "press",
    )
    this
        .semantics { role = Role.Button }
        .graphicsLayer { scaleX = scale; scaleY = scale }
        .alpha(if (enabled) 1f else 0.38f)
        .then(
            if (!enabled) Modifier else Modifier.pointerInput(onClick, onLongPress) {
                detectTapGestures(
                    onPress = {
                        state.pressed = true
                        haptic.performHapticFeedback(HapticFeedbackType.SegmentTick)
                        tryAwaitRelease()
                        state.pressed = false
                    },
                    onLongPress = onLongPress?.let { lp -> { _ -> haptic.performHapticFeedback(HapticFeedbackType.LongPress); lp() } },
                    onTap = { onClick() },
                )
            },
        )
}

/**
 * The corner radius of an expressive control: fully round at rest, morphing to a rounded square while pressed
 * (Material 3 Expressive's shape morph), on a bouncy spring.
 */
@Composable
fun morphCorner(press: PressState, height: Dp, pressedFraction: Float = 0.3f): Dp {
    val motion = Flow.motion
    val corner by animateDpAsState(
        if (press.pressed) height * pressedFraction else height / 2,
        if (press.pressed) motion.press() else motion.release(),
        label = "morph",
    )
    return corner
}

enum class FlowButtonStyle { Primary, Tonal, Glass, Danger }

@Composable
fun FlowButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    style: FlowButtonStyle = FlowButtonStyle.Primary,
    height: Dp = FlowTargets.primary,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    color: Color = Color.Unspecified,
) {
    val s = MaterialTheme.colorScheme
    val (bg, fg) = when (style) {
        FlowButtonStyle.Primary -> if (color.isSpecified) color to contentOn(color) else s.primary to s.onPrimary
        FlowButtonStyle.Danger -> s.error to s.onError
        FlowButtonStyle.Tonal -> if (color.isSpecified) color.copy(alpha = 0.2f) to color else s.secondaryContainer to s.onSecondaryContainer
        FlowButtonStyle.Glass -> s.surfaceContainerHighest to s.onSurface
    }
    val bgAnim by animateColorAsState(bg, Flow.motion.gentle(), label = "btnBg")
    val press = remember { PressState() }
    val shape = RoundedCornerShape(morphCorner(press, height))
    Box(
        modifier = modifier
            .defaultMinSize(minHeight = height, minWidth = height)
            .flowPressable(enabled = enabled, press = press, onClick = onClick)
            .clip(shape)
            .background(bgAnim),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 24.dp)) {
            if (icon != null) Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.padding(end = 10.dp))
            Text(text, style = Flow.type.headline, color = fg, maxLines = 1)
        }
    }
}

/** Readable content on an arbitrary fill. */
fun contentOn(c: Color): Color = if (c.luminance() > 0.45f) Color(0xFF1B1B1F) else Color.White

private fun Color.luminance(): Float = 0.2126f * red + 0.7152f * green + 0.0722f * blue

/** Round icon control (steppers, timer nudges). Morphs circle → squircle when pressed. */
@Composable
fun FlowIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = FlowTargets.stepper,
    onLongPress: (() -> Unit)? = null,
    tint: Color = Color.Unspecified,
    content: (@Composable BoxScope.() -> Unit)? = null,
) {
    val s = MaterialTheme.colorScheme
    val press = remember { PressState() }
    Box(
        modifier
            .defaultMinSize(size, size)
            .flowPressable(small = true, onLongPress = onLongPress, press = press, onClick = onClick)
            .clip(RoundedCornerShape(morphCorner(press, size)))
            .background(s.secondaryContainer)
            .semantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center,
    ) {
        content?.invoke(this) ?: Icon(icon, contentDescription = null, tint = if (tint.isSpecified) tint else s.onSecondaryContainer)
    }
}

/** Smaller tonal icon button for lists and headers. Same morph. */
@Composable
fun FlowTonalIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = FlowTargets.min,
    tint: Color = Color.Unspecified,
) {
    val s = MaterialTheme.colorScheme
    val press = remember { PressState() }
    val fg = if (tint.isSpecified) tint else s.onSurfaceVariant
    Box(
        modifier
            .defaultMinSize(size, size)
            .flowPressable(small = true, press = press, onClick = onClick)
            .clip(RoundedCornerShape(morphCorner(press, size)))
            .background(if (tint.isSpecified) tint.copy(alpha = 0.16f) else s.surfaceContainerHighest)
            .semantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center,
    ) { Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(22.dp)) }
}
