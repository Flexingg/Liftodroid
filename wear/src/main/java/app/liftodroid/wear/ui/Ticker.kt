package app.liftodroid.wear.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.Text
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.delay

/** Battery saver is on: countdowns tick slower, decorative motion is skipped. */
val LocalBatterySaver = staticCompositionLocalOf { false }

/** The double pinch is in start/stop-set mode: the set card says what the next pinch will do. */
val LocalStartStopPinch = staticCompositionLocalOf { false }

/** Wall clock for countdowns. Tests swap in a fixed one. */
val LocalNow = staticCompositionLocalOf<() -> Long> { System::currentTimeMillis }

/**
 * A clock that ticks every [periodMs], aligned to the period, only while the composable using it is on screen.
 * Read it in a draw lambda (a progress ring) to redraw without recomposing, or through derivedStateOf for text.
 */
@Composable
fun rememberTicker(periodMs: Long): State<Long> {
    val now = LocalNow.current
    return produceState(now(), periodMs) {
        while (true) {
            value = now()
            delay((periodMs - value % periodMs).coerceIn(16, periodMs))
        }
    }
}

/** "32:10" since [startMs], recomposing only itself, once a second. */
@Composable
fun ElapsedText(startMs: Long, style: TextStyle, modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.onSurface, prefix: String = "") {
    val now by rememberTicker(1_000)
    Text(prefix + Fmt.elapsed(now - startMs), style = style, color = color, modifier = modifier, maxLines = 1)
}
