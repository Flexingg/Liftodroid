package app.liftodroid.ui.theme

import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

val LocalFlowColors = staticCompositionLocalOf { flowColors(darkFallback, dark = true) }
val LocalFlowType = staticCompositionLocalOf { flowType() }
val LocalFlowMotion = staticCompositionLocalOf { FlowMotion(reduced = false) }
val LocalFlowTones = staticCompositionLocalOf { FlowTones.dark }
/** Kept for source compatibility: there is no glass any more, surfaces are tonal (Material 3 Expressive). */
val LocalGlassEnabled = staticCompositionLocalOf { false }
/** User setting (Settings → Exercise images). Read by every place that would show an exercise picture. */
val LocalShowExerciseImages = staticCompositionLocalOf { true }

object Flow {
    val colors: FlowColors @Composable get() = LocalFlowColors.current
    val type: FlowType @Composable get() = LocalFlowType.current
    val motion: FlowMotion @Composable get() = LocalFlowMotion.current
    /** Fixed-hue state tones (rest, warm-up, record, heart, done), the same ones the watch uses. */
    val tones: FlowTones @Composable get() = LocalFlowTones.current
}

/** Liftosaur purple, as a full Material 3 tonal palette, for phones without dynamic color (Android < 12). */
private val darkFallback = darkColorScheme(
    primary = Color(0xFFCDBDFF), onPrimary = Color(0xFF33148F), primaryContainer = Color(0xFF4A2BB0), onPrimaryContainer = Color(0xFFE8DDFF),
    inversePrimary = Color(0xFF6A4BD6),
    secondary = Color(0xFFCAC3DC), onSecondary = Color(0xFF322E41), secondaryContainer = Color(0xFF494458), onSecondaryContainer = Color(0xFFE7DFF8),
    tertiary = Color(0xFFFFB0CB), onTertiary = Color(0xFF5E1134), tertiaryContainer = Color(0xFF7B294A), onTertiaryContainer = Color(0xFFFFD9E3),
    background = Color(0xFF141218), onBackground = Color(0xFFE6E0E9), surface = Color(0xFF141218), onSurface = Color(0xFFE6E0E9),
    surfaceVariant = Color(0xFF49454E), onSurfaceVariant = Color(0xFFCAC4D0),
    surfaceContainerLowest = Color(0xFF0F0D13), surfaceContainerLow = Color(0xFF1D1B20), surfaceContainer = Color(0xFF211F26),
    surfaceContainerHigh = Color(0xFF2B2930), surfaceContainerHighest = Color(0xFF36343B),
    outline = Color(0xFF948F99), outlineVariant = Color(0xFF49454E),
    error = Color(0xFFFFB4AB), onError = Color(0xFF690005), errorContainer = Color(0xFF93000A), onErrorContainer = Color(0xFFFFDAD6),
)

private val lightFallback = lightColorScheme(
    primary = Color(0xFF6A4BD6), onPrimary = Color.White, primaryContainer = Color(0xFFE8DDFF), onPrimaryContainer = Color(0xFF22005D),
    inversePrimary = Color(0xFFCDBDFF),
    secondary = Color(0xFF615B71), onSecondary = Color.White, secondaryContainer = Color(0xFFE7DFF8), onSecondaryContainer = Color(0xFF1D192B),
    tertiary = Color(0xFF9A3F62), onTertiary = Color.White, tertiaryContainer = Color(0xFFFFD9E3), onTertiaryContainer = Color(0xFF3E001E),
    background = Color(0xFFFDF7FF), onBackground = Color(0xFF1D1B20), surface = Color(0xFFFDF7FF), onSurface = Color(0xFF1D1B20),
    surfaceVariant = Color(0xFFE7E0EB), onSurfaceVariant = Color(0xFF49454E),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFF7F2FA), surfaceContainer = Color(0xFFF2ECF4),
    surfaceContainerHigh = Color(0xFFECE6EE), surfaceContainerHighest = Color(0xFFE6E0E9),
    outline = Color(0xFF7A757F), outlineVariant = Color(0xFFCAC4D0),
    error = Color(0xFFBA1A1A), onError = Color.White, errorContainer = Color(0xFFFFDAD6), onErrorContainer = Color(0xFF410002),
)

/** Bigger, rounder corners: Expressive leans on shape. */
private val ExpressiveShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(20.dp),
    large = RoundedCornerShape(28.dp),
    extraLarge = RoundedCornerShape(36.dp),
)

private fun expressiveTypography(): Typography {
    val t = Typography()
    return t.copy(
        displayLarge = t.displayLarge.copy(fontWeight = FontWeight.SemiBold),
        displayMedium = t.displayMedium.copy(fontWeight = FontWeight.SemiBold),
        headlineLarge = t.headlineLarge.copy(fontWeight = FontWeight.SemiBold),
        headlineMedium = t.headlineMedium.copy(fontWeight = FontWeight.SemiBold),
        titleLarge = t.titleLarge.copy(fontWeight = FontWeight.SemiBold),
        titleMedium = t.titleMedium.copy(fontWeight = FontWeight.SemiBold),
        labelLarge = t.labelLarge.copy(fontWeight = FontWeight.SemiBold),
    )
}

/**
 * Material 3 Expressive, matched to the watch app: the wallpaper's dynamic colors on Android 12+ (Liftosaur purple
 * otherwise), the expressive motion scheme (springy, with overshoot), big rounded shapes and bolder type. The Flow
 * tokens every screen reads are derived from the Material color scheme, so the whole app follows the theme.
 */
@Composable
fun FlowTheme(
    dark: Boolean = isSystemInDarkTheme(),
    @Suppress("UNUSED_PARAMETER") reduceTransparency: Boolean = false,
    dynamic: Boolean = true,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    // ANIMATOR_DURATION_SCALE = 0 is Android's "Remove animations": swap springs for fades.
    val reducedMotion = remember {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }
    val scheme: ColorScheme = when {
        dynamic && Build.VERSION.SDK_INT >= 31 -> if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        dark -> darkFallback
        else -> lightFallback
    }
    CompositionLocalProvider(
        LocalFlowColors provides flowColors(scheme, dark),
        LocalFlowMotion provides FlowMotion(reducedMotion),
        LocalFlowTones provides if (dark) FlowTones.dark else FlowTones.light,
    ) {
        MaterialExpressiveTheme(
            colorScheme = scheme,
            motionScheme = if (reducedMotion) MotionScheme.standard() else MotionScheme.expressive(),
            shapes = ExpressiveShapes,
            typography = expressiveTypography(),
            content = content,
        )
    }
}

/** For places that need raw Material tokens next to Flow ones. */
val scheme: ColorScheme @Composable get() = MaterialTheme.colorScheme
