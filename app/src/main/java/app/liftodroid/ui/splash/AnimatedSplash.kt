package app.liftodroid.ui.splash

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/** The splash backdrop. The system splash (Android 12+) is set to the same colour with no icon, so the hand-off is seamless. */
val SplashBackground = Color(0xFF07060C)

/** Whole animation, intro and exit. Tap anywhere to skip. */
const val SPLASH_MS = 2000
private const val EXIT_AT = 1450f

private val Violet = Color(0xFF9E7BFF)
private val VioletLight = Color(0xFFD2C2FF)
private val VioletDeep = Color(0xFF6E3DF5)
private val Ink = Color(0xFF140D26)

/**
 * The cold-start splash: a drop falls and ripples out across the screen, the iron plate (the app icon) spins up out
 * of it, a glint runs the rim, and then the plate's hub widens into the app. [timeMs] pins a single frame (previews).
 */
@Composable
fun AnimatedSplash(onFinished: () -> Unit, modifier: Modifier = Modifier, timeMs: Float? = null) {
    val clock = remember { Animatable(0f) }
    LaunchedEffect(timeMs) {
        if (timeMs != null) return@LaunchedEffect
        clock.snapTo(0f)
        clock.animateTo(SPLASH_MS.toFloat(), tween(SPLASH_MS, easing = LinearEasing))
        onFinished()
    }
    val t = timeMs ?: clock.value
    Box(
        modifier.fillMaxSize()
            .pointerInput(Unit) { detectTapGestures { onFinished() } }
            .semantics { contentDescription = "LiftoDroid" },
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val s = min(size.width, size.height) * 0.72f
            val art = Art(Offset(center.x - s / 2, center.y - s * 0.62f), s / 108f)
            val exit = seg(t, EXIT_AT, SPLASH_MS.toFloat())
            clipPath(revealHole(exit, art), ClipOp.Difference) {
                drawRect(SplashBackground)
                drawGlow(t, art)
                plate(t, art)
            }
        }
        val word = seg(t, 900f, 1300f) * (1f - seg(t, EXIT_AT, EXIT_AT + 220f))
        Text(
            "LiftoDroid",
            style = TextStyle(color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (0.06f + 0.3f * (1 - outCubic(word))).em),
            modifier = Modifier.align(Alignment.Center).offset(y = (128 + 14 * (1 - outCubic(word))).dp).alpha(word),
        )
    }
}

/** Icon space: the launcher icon's 108-unit canvas, placed and scaled on screen. */
private class Art(val origin: Offset, val u: Float) {
    fun p(x: Float, y: Float) = Offset(origin.x + x * u, origin.y + y * u)
    val c get() = p(54f, 54f)
}

private fun seg(t: Float, a: Float, b: Float) = ((t - a) / (b - a)).coerceIn(0f, 1f)
private fun outCubic(x: Float) = 1 - (1 - x).pow(3)
private fun inCubic(x: Float) = x * x * x
private fun outBack(x: Float, s: Float = 1.70158f) = 1 + (s + 1) * (x - 1).pow(3) + s * (x - 1).pow(2)
private fun lerp(a: Float, b: Float, f: Float) = a + (b - a) * f

private fun DrawScope.drawGlow(t: Float, art: Art) {
    val tint = VioletDeep
    val a = 0.32f * seg(t, 0f, 700f)
    drawCircle(Brush.radialGradient(listOf(tint.copy(alpha = a), Color.Transparent), art.c, 90 * art.u), 90 * art.u, art.c)
}

/** Where the app shows through as the splash leaves: the plate's hub opens up and swallows the screen. */
private fun DrawScope.revealHole(e: Float, art: Art): Path {
    val path = Path()
    if (e <= 0f) return path
    path.addOval(androidx.compose.ui.geometry.Rect(art.c, 4 * art.u + inCubic(e) * hypot(size.width, size.height)))
    return path
}

// ------------------------------------------------------------------------------------------------ PLATE

/** A drop falls, ripples out across the screen, and the iron plate spins up out of the splash; a glint runs the rim. */
private fun DrawScope.plate(t: Float, art: Art) {
    val u = art.u
    val c = art.c
    // The drop.
    if (t < 340f) {
        val d = seg(t, 0f, 320f)
        val y = lerp(c.y - size.height * 0.38f, c.y, inCubic(d))
        val stretch = 1 + 1.6f * inCubic(d)
        drawOval(VioletLight, Offset(c.x - 5 * u, y - 5 * u * stretch), Size(10 * u, 10 * u * stretch))
    }
    // Ripples from the impact.
    val maxR = max(size.width, size.height) * 0.62f
    for (i in 0..2) {
        val r = seg(t, 320f + i * 130f, 1150f + i * 130f)
        if (r <= 0f || r >= 1f) continue
        drawCircle(Violet.copy(alpha = (1 - r) * 0.75f), outCubic(r) * maxR, c, style = Stroke((1 - r) * 6 * u + 1f))
    }
    // The plate.
    val p = seg(t, 420f, 1050f)
    if (p <= 0f) return
    val sc = outBack(p, 1.4f)
    val exit = seg(t, EXIT_AT, SPLASH_MS.toFloat())
    rotate(-140f * (1 - outCubic(p)) + 25f * inCubic(exit), c) {
        scale(sc * (1 + 0.15f * inCubic(exit)), c) {
            drawCircle(Brush.linearGradient(listOf(VioletLight, VioletDeep), art.p(30f, 26f), art.p(80f, 84f)), 30 * u, c, alpha = seg(t, 420f, 560f))
            drawCircle(Color.White.copy(alpha = 0.35f), 26 * u, c, style = Stroke(1.5f * u))
            val slot = 70f * outCubic(seg(t, 650f, 1050f))
            for (mid in listOf(-90f, 30f, 150f)) {
                drawArc(
                    Ink, mid - slot / 2, slot, false, art.p(36f, 36f), Size(36 * u, 36 * u),
                    style = Stroke(7 * u, cap = StrokeCap.Round),
                )
            }
            drawCircle(Color(0xFFF4EFFF), 8 * u, c)
            drawCircle(Ink, 4 * u, c)
        }
    }
    // Glint round the rim.
    val g = seg(t, 1050f, 1420f)
    if (g in 0.001f..0.999f) {
        drawArc(
            Color.White.copy(alpha = 0.75f * sin(PI.toFloat() * g)), -90f + 360f * outCubic(g), 46f, false,
            art.p(26f, 26f), Size(56 * u, 56 * u), style = Stroke(3 * u, cap = StrokeCap.Round),
        )
    }
}
