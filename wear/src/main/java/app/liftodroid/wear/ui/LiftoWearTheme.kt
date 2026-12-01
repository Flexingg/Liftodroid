package app.liftodroid.wear.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.wear.compose.material3.ColorScheme
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.dynamicColorScheme

/**
 * Material 3 Expressive for Wear OS, following the watch's dynamic color theme (Wear OS 6+) like the system apps,
 * with a Liftosaur-purple tonal palette when dynamic color is off.
 */
private val FallbackScheme = ColorScheme(
    primary = Color(0xFFCDBDFF),
    primaryDim = Color(0xFFAE96FF),
    primaryContainer = Color(0xFF4F2BB8),
    onPrimary = Color(0xFF32128F),
    onPrimaryContainer = Color(0xFFE8DDFF),
    secondary = Color(0xFFCAC3DC),
    secondaryDim = Color(0xFFACA5BE),
    secondaryContainer = Color(0xFF494458),
    onSecondary = Color(0xFF322E41),
    onSecondaryContainer = Color(0xFFE7DFF8),
    tertiary = Color(0xFFEEB8C8),
    tertiaryDim = Color(0xFFD09BAB),
    tertiaryContainer = Color(0xFF633B48),
    onTertiary = Color(0xFF4A2532),
    onTertiaryContainer = Color(0xFFFFD9E3),
    surfaceContainerLow = Color(0xFF141218),
    surfaceContainer = Color(0xFF211F26),
    surfaceContainerHigh = Color(0xFF2B2930),
    onSurface = Color(0xFFE6E0E9),
    onSurfaceVariant = Color(0xFFCAC4D0),
    outline = Color(0xFF948F99),
    outlineVariant = Color(0xFF49454E),
    background = Color.Black,
    onBackground = Color(0xFFE6E0E9),
    error = Color(0xFFFFB4AB),
    errorDim = Color(0xFFFF897D),
    errorContainer = Color(0xFF93000A),
    onError = Color(0xFF690005),
    onErrorContainer = Color(0xFFFFDAD6),
)

/** A tonal swatch: [container] body, [content] text/icons, [accent] rings and highlights. */
@Immutable
data class Tone(val container: Color, val content: Color, val accent: Color)

/**
 * Workout states keep fixed hues across every watch theme, so state reads at a glance from across the rack:
 * rest is cool teal (calm, "wait"), warm-ups are amber, records gold, heart rate red. Lifting itself follows the
 * dynamic primary color.
 */
object LiftoTones {
    val Rest = Tone(container = Color(0xFF00504A), content = Color(0xFFD5FFF8), accent = Color(0xFF5CDBCB))
    val Warmup = Tone(container = Color(0xFF6B3B00), content = Color(0xFFFFE0C2), accent = Color(0xFFFFB870))
    val Record = Tone(container = Color(0xFF5C4A00), content = Color(0xFFFFF0C2), accent = Color(0xFFF5C84B))
    val Heart = Tone(container = Color(0xFF6E1A22), content = Color(0xFFFFDADA), accent = Color(0xFFFF8A8F))
    val Done = Tone(container = Color(0xFF0F5223), content = Color(0xFFD6F8DC), accent = Color(0xFF7DDC9A))

    @Composable
    fun lift(): Tone {
        val s = MaterialTheme.colorScheme
        return Tone(container = s.primaryContainer, content = s.onPrimaryContainer, accent = s.primary)
    }
}

@Composable
fun LiftoWearTheme(content: @Composable () -> Unit) {
    val scheme = dynamicColorScheme(LocalContext.current) ?: FallbackScheme
    MaterialTheme(colorScheme = scheme, content = content)
}
