package app.liftodroid.ui.theme

import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/*
 * Living Flow tokens for LiftoDroid. Values follow the attached spec (best-estimate approximations of
 * ColorOS 17's language, not official OPPO values), with three gym-driven deviations, each marked GYM:
 *   1. Contrast is pushed past 4.5:1 and glass is thicker, for harsh overhead lighting.
 *   2. Touch targets for in-workout controls are 64–88dp, not 48dp: chalky, sweaty, gloved fingers.
 *   3. Numerals that matter mid-set are display-sized and tabular so they read from a bench.
 */

@Immutable
data class FlowColors(
    val accent: Color,
    val accentPressed: Color,
    val onAccent: Color,
    val bgBase: Color,
    val surfaceSolid: Color,
    val surfaceRaised: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val textTertiary: Color,
    val divider: Color,
    val success: Color,
    val warning: Color,
    val danger: Color,
    /** Rest state hue: cool, calm. Distinct from accent so state is legible by colour alone at a glance. */
    val rest: Color,
    /** PR celebration hue. */
    val record: Color,
    /** Single-series chart mark. Validated separately from accent: dark accent is too light for marks. */
    val chartSeries: Color,
    val glassThin: Color,
    val glassRegular: Color,
    val glassThick: Color,
    val scrim: Color,
    val contourTop: Color,
    val contourBottom: Color,
    val touchGlow: Color,
    val isDark: Boolean,
)

/**
 * The Flow tokens, derived from the Material 3 color scheme (dynamic or the purple fallback). Surfaces are tonal
 * containers; there is no glass, so the old glass and contour tokens resolve to containers and transparent.
 */
fun flowColors(s: androidx.compose.material3.ColorScheme, dark: Boolean) = FlowColors(
    accent = s.primary,
    accentPressed = s.primary,
    onAccent = s.onPrimary,
    bgBase = s.surface,
    surfaceSolid = s.surfaceContainer,
    surfaceRaised = s.surfaceContainerHigh,
    textPrimary = s.onSurface,
    textSecondary = s.onSurfaceVariant,
    textTertiary = s.outline,
    divider = s.outlineVariant,
    success = if (dark) Color(0xFF7DDC9A) else Color(0xFF1B6D35),
    warning = if (dark) Color(0xFFFFB870) else Color(0xFF8A5100),
    danger = s.error,
    rest = if (dark) Color(0xFF5CDBCB) else Color(0xFF006A61),
    record = if (dark) Color(0xFFF5C84B) else Color(0xFF7A5900),
    chartSeries = s.primary,
    glassThin = s.surfaceContainerHigh,
    glassRegular = s.surfaceContainerHigh,
    glassThick = s.surfaceContainerHighest,
    scrim = s.scrim.copy(alpha = 0.32f),
    contourTop = Color.Transparent,
    contourBottom = Color.Transparent,
    touchGlow = Color.Transparent,
    isDark = dark,
)

/** Kept for source compatibility (it used to make glass opaque); surfaces are always opaque now. */
fun FlowColors.opaque(): FlowColors = this

/** A tonal swatch: [container] fill, [content] text and icons on it, [accent] rings and highlights. */
@Immutable
data class Tone(val container: Color, val content: Color, val accent: Color)

/**
 * Fixed-hue state tones, the same ones the watch uses, so a state reads the same on both: rest is calm teal,
 * warm-ups amber, records gold, heart rate red, done green. Everything else follows the dynamic theme.
 */
@Immutable
data class FlowTones(val rest: Tone, val warmup: Tone, val record: Tone, val heart: Tone, val done: Tone) {
    companion object {
        val dark = FlowTones(
            rest = Tone(Color(0xFF00504A), Color(0xFFD5FFF8), Color(0xFF5CDBCB)),
            warmup = Tone(Color(0xFF6B3B00), Color(0xFFFFE0C2), Color(0xFFFFB870)),
            record = Tone(Color(0xFF5C4A00), Color(0xFFFFF0C2), Color(0xFFF5C84B)),
            heart = Tone(Color(0xFF6E1A22), Color(0xFFFFDADA), Color(0xFFFF8A8F)),
            done = Tone(Color(0xFF0F5223), Color(0xFFD6F8DC), Color(0xFF7DDC9A)),
        )
        val light = FlowTones(
            rest = Tone(Color(0xFFA6F2E6), Color(0xFF00201D), Color(0xFF006A61)),
            warmup = Tone(Color(0xFFFFDCBE), Color(0xFF2D1600), Color(0xFF8A5100)),
            record = Tone(Color(0xFFFFE08B), Color(0xFF261A00), Color(0xFF7A5900)),
            heart = Tone(Color(0xFFFFDAD8), Color(0xFF410007), Color(0xFFB3262E)),
            done = Tone(Color(0xFFB4F1BE), Color(0xFF00210B), Color(0xFF1B6D35)),
        )
    }
}

@Immutable
data class GlassLevel(val blur: Dp, val fill: Color)

object FlowRadius {
    val xs = 8.dp
    val sm = 12.dp
    val md = 16.dp
    val lg = 28.dp
    val xl = 36.dp
    val card = RoundedCornerShape(lg)
    val sheet = RoundedCornerShape(topStart = xl, topEnd = xl)
    val dialog = RoundedCornerShape(xl)
    val pill = RoundedCornerShape(percent = 50)
}

object FlowSpace {
    val s4 = 4.dp
    val s8 = 8.dp
    val s12 = 12.dp
    val s16 = 16.dp
    val s20 = 20.dp
    val s24 = 24.dp
    val s32 = 32.dp
    val s40 = 40.dp
    val s48 = 48.dp
    val screenMargin = 16.dp
}

/** GYM: in-workout touch targets. */
object FlowTargets {
    val min = 48.dp
    val stepper = 72.dp
    val primary = 76.dp
    val hero = 88.dp
}

object FlowBlur {
    val thin = 24.dp
    val regular = 32.dp
    val thick = 44.dp
}

@Immutable
data class FlowType(
    /** Giant tabular numerals: weight and countdown. Readable at ~1m. */
    val numeralHero: TextStyle,
    val numeralLarge: TextStyle,
    val display: TextStyle,
    val titleLg: TextStyle,
    val titleMd: TextStyle,
    val headline: TextStyle,
    val bodyLg: TextStyle,
    val body: TextStyle,
    val label: TextStyle,
    val caption: TextStyle,
)

private const val TABULAR = "tnum"

fun flowType(family: FontFamily = FontFamily.SansSerif) = FlowType(
    numeralHero = TextStyle(fontFamily = family, fontSize = 88.sp, lineHeight = 92.sp, fontWeight = FontWeight.Medium, fontFeatureSettings = TABULAR, letterSpacing = (-2).sp),
    numeralLarge = TextStyle(fontFamily = family, fontSize = 56.sp, lineHeight = 60.sp, fontWeight = FontWeight.Medium, fontFeatureSettings = TABULAR, letterSpacing = (-1).sp),
    display = TextStyle(fontFamily = family, fontSize = 40.sp, lineHeight = 48.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = TABULAR),
    titleLg = TextStyle(fontFamily = family, fontSize = 30.sp, lineHeight = 36.sp, fontWeight = FontWeight.SemiBold),
    titleMd = TextStyle(fontFamily = family, fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold),
    headline = TextStyle(fontFamily = family, fontSize = 18.sp, lineHeight = 24.sp, fontWeight = FontWeight.SemiBold),
    bodyLg = TextStyle(fontFamily = family, fontSize = 16.sp, lineHeight = 24.sp),
    body = TextStyle(fontFamily = family, fontSize = 15.sp, lineHeight = 22.sp),
    label = TextStyle(fontFamily = family, fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold),
    caption = TextStyle(fontFamily = family, fontSize = 12.sp, lineHeight = 16.sp, fontFeatureSettings = TABULAR),
)

/** Spring-first motion. Reduced motion swaps every spec for a short fade-friendly tween or a snap. */
@Immutable
data class FlowMotion(val reduced: Boolean) {
    fun <T> press(): FiniteAnimationSpec<T> = if (reduced) snap() else spring(dampingRatio = 0.80f, stiffness = 800f)
    fun <T> release(): FiniteAnimationSpec<T> = if (reduced) snap() else spring(dampingRatio = 0.42f, stiffness = 420f)
    fun <T> morph(): FiniteAnimationSpec<T> = if (reduced) tween(150) else spring(dampingRatio = 0.7f, stiffness = 380f)
    fun <T> gentle(): FiniteAnimationSpec<T> = if (reduced) tween(150) else spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 200f)

    val pressScale get() = if (reduced) 1f else 0.94f
    val pressScaleSmall get() = if (reduced) 1f else 0.88f
}
