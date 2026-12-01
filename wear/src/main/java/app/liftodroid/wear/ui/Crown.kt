package app.liftodroid.wear.ui

import androidx.compose.foundation.focusable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.rotary.onRotaryScrollEvent
import androidx.compose.ui.platform.LocalHapticFeedback

/**
 * Turns the crown into discrete steps (one per [threshold] pixels of rotation) with a haptic detent on each, like
 * a system picker. [active] = this screen/page is the one showing; it takes rotary focus then.
 */
@Composable
fun Modifier.crownSteps(active: Boolean, threshold: Float = 42f, onStep: (Int) -> Unit): Modifier {
    val focus = remember { FocusRequester() }
    val haptics = LocalHapticFeedback.current
    val step by rememberUpdatedState(onStep)
    var acc by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(active) { if (active) runCatching { focus.requestFocus() } }
    return this
        .onRotaryScrollEvent { e ->
            if (!active) return@onRotaryScrollEvent false
            acc += e.verticalScrollPixels
            while (acc >= threshold) { acc -= threshold; step(+1); haptics.performHapticFeedback(HapticFeedbackType.SegmentTick) }
            while (acc <= -threshold) { acc += threshold; step(-1); haptics.performHapticFeedback(HapticFeedbackType.SegmentTick) }
            true
        }
        .focusRequester(focus)
        .focusable()
}
