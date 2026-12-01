package app.liftodroid.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.unit.dp
import app.liftodroid.ui.theme.Flow
import app.liftodroid.ui.theme.FlowBlur
import app.liftodroid.ui.theme.GlassLevel

/** Surface emphasis. (The name is historical: these are tonal Material containers now, not blurred glass.) */
enum class Glass { Thin, Regular, Thick }

@Composable
fun Glass.level(): GlassLevel = when (this) {
    Glass.Thin -> GlassLevel(FlowBlur.thin, Flow.colors.glassThin)
    Glass.Regular -> GlassLevel(FlowBlur.regular, Flow.colors.glassRegular)
    Glass.Thick -> GlassLevel(FlowBlur.thick, Flow.colors.glassThick)
}

/**
 * Floating chrome surface: a high-emphasis tonal container (Material 3 Expressive has no blur, it has color).
 * [glow] = state as color: the container is tinted toward it and gets a 2dp edge in it (accent / rest / record),
 * animated, so a state change reads as the surface changing color.
 */
@Suppress("UNUSED_PARAMETER")
fun Modifier.glass(
    shape: Shape,
    level: Glass = Glass.Regular,
    glow: Color = Color.Unspecified,
    progressiveTop: Boolean = false,
): Modifier = composed {
    val base = level.level().fill
    tonal(shape, base, glow)
}

/** Content card: a tonal container. [glow] tints it toward a state color and outlines it, as above. */
fun Modifier.flowCard(shape: Shape, glow: Color = Color.Unspecified): Modifier = composed {
    tonal(shape, Flow.colors.surfaceSolid, glow)
}

@Composable
private fun Modifier.tonal(shape: Shape, base: Color, glow: Color): Modifier {
    val motion = Flow.motion
    val glowColor by animateColorAsState(if (glow.isSpecified) glow else Color.Transparent, motion.gentle(), label = "glow")
    val fill by animateColorAsState(
        if (glow.isSpecified) glow.copy(alpha = if (Flow.colors.isDark) 0.16f else 0.12f).compositeOver(base) else base,
        motion.gentle(), label = "fill",
    )
    return this
        .clip(shape)
        .background(fill)
        .then(if (glowColor.alpha > 0f) Modifier.border(2.dp, glowColor, shape) else Modifier)
}

/** A solid tonal container in [color] (primaryContainer, tertiaryContainer, a state tone…): the colorful cards. */
fun Modifier.toneCard(shape: Shape, color: Color): Modifier = this.clip(shape).background(color)

/**
 * One row of a Material 3 Expressive grouped list: rows sit 2dp apart, the group's outer corners are large and
 * the inner ones small, so a list reads as one rounded block made of pieces.
 */
fun Modifier.groupedRow(index: Int, count: Int, color: Color, outer: androidx.compose.ui.unit.Dp = 24.dp, inner: androidx.compose.ui.unit.Dp = 6.dp): Modifier {
    val top = if (index == 0) outer else inner
    val bottom = if (index == count - 1) outer else inner
    return this.clip(androidx.compose.foundation.shape.RoundedCornerShape(top, top, bottom, bottom)).background(color)
}
