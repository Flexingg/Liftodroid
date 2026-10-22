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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.liftodroid.domain.AppIcon
import kotlin.math.PI
import kotlin.math.cos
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

private val Blue = Color(0xFF4CC2FF)
private val Violet = Color(0xFF9E7BFF)
private val VioletLight = Color(0xFFD2C2FF)
private val VioletDeep = Color(0xFF6E3DF5)
private val Gold = Color(0xFFFFC94D)
private val Ink = Color(0xFF140D26)

/**
 * The cold-start splash for [icon]. Each one builds that icon out of motion, then opens a hole onto the app: the plate's
 * hub widens, the lift's line rises like a tide, the flow ring melts outward. [timeMs] pins a single frame (previews).
 */
@Composable
fun AnimatedSplash(icon: AppIcon, onFinished: () -> Unit, modifier: Modifier = Modifier, timeMs: Float? = null) {
    val clock = remember { Animatable(0f) }
    LaunchedEffect(icon, timeMs) {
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
            clipPath(revealHole(icon, exit, art, t), ClipOp.Difference) {
                drawRect(SplashBackground)
                drawGlow(icon, t, art)
                when (icon) {
                    AppIcon.PLATE -> plate(t, art)
                    AppIcon.LIFT -> lift(t, art)
                    AppIcon.FLOW -> flow(t, art)
                }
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
private fun inOutCubic(x: Float) = if (x < 0.5f) 4 * x * x * x else 1 - (-2 * x + 2).pow(3) / 2
private fun outBack(x: Float, s: Float = 1.70158f) = 1 + (s + 1) * (x - 1).pow(3) + s * (x - 1).pow(2)
private fun lerp(a: Float, b: Float, f: Float) = a + (b - a) * f

private fun DrawScope.drawGlow(icon: AppIcon, t: Float, art: Art) {
    val tint = when (icon) { AppIcon.PLATE -> VioletDeep; AppIcon.LIFT -> Violet; AppIcon.FLOW -> Blue }
    val a = 0.32f * seg(t, 0f, 700f)
    drawCircle(Brush.radialGradient(listOf(tint.copy(alpha = a), Color.Transparent), art.c, 90 * art.u), 90 * art.u, art.c)
}

/** Where the app shows through as the splash leaves. */
private fun DrawScope.revealHole(icon: AppIcon, e: Float, art: Art, t: Float): Path {
    val path = Path()
    if (e <= 0f) return path
    val diag = hypot(size.width, size.height)
    when (icon) {
        // The plate's hub opens up and swallows the screen.
        AppIcon.PLATE -> path.addOval(androidx.compose.ui.geometry.Rect(art.c, 4 * art.u + inCubic(e) * diag))
        // A tide rises from the bottom, its surface rippling.
        AppIcon.LIFT -> {
            val top = size.height * (1 - inOutCubic(e)) - 40.dp.toPx() * inOutCubic(e)
            val amp = 18.dp.toPx() * sin(PI.toFloat() * e)
            path.moveTo(0f, size.height)
            var x = 0f
            while (x <= size.width) {
                path.lineTo(x, top + amp * sin(x / size.width * 2 * PI.toFloat() * 1.5f + t / 90f))
                x += 8f
            }
            path.lineTo(size.width, size.height)
            path.close()
        }
        // A blob of light melts outward from the ring.
        AppIcon.FLOW -> {
            val r = inCubic(e) * diag * 0.8f
            val n = 72
            for (i in 0..n) {
                val th = i * 2 * PI.toFloat() / n
                val rr = r * (1 + 0.07f * sin(5 * th + t / 70f) + 0.04f * sin(3 * th - t / 110f))
                val pt = Offset(art.c.x + rr * cos(th), art.c.y + rr * sin(th))
                if (i == 0) path.moveTo(pt.x, pt.y) else path.lineTo(pt.x, pt.y)
            }
            path.close()
        }
    }
    path.fillType = PathFillType.NonZero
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

// ------------------------------------------------------------------------------------------------ LIFT

/** The bar draws out from the middle, plates slam on, a trend line climbs, and the bar presses up; on exit it launches. */
private fun DrawScope.lift(t: Float, art: Art) {
    val u = art.u
    val exit = seg(t, EXIT_AT, SPLASH_MS.toFloat())
    // Trend line underneath.
    val tr = outCubic(seg(t, 650f, 1100f))
    if (tr > 0f) {
        val line = Path().apply {
            moveTo(art.p(30f, 76f).x, art.p(30f, 76f).y)
            listOf(44f to 66f, 54f to 70f, 74f to 56f).forEach { (x, y) -> art.p(x, y).let { lineTo(it.x, it.y) } }
        }
        val m = PathMeasure().apply { setPath(line, false) }
        val part = Path()
        m.getSegment(0f, m.length * tr, part, true)
        val a = 0.4f * (1 - exit)
        drawPath(part, Color.White.copy(alpha = a), style = Stroke(4 * u, cap = StrokeCap.Round, join = StrokeJoin.Round))
        val head = seg(t, 1000f, 1150f)
        if (head > 0f) {
            val arrow = Path().apply {
                art.p(68f, 55f).let { moveTo(it.x, it.y) }
                art.p(75f, 55.5f).let { lineTo(it.x, it.y) }
                art.p(74f, 62.5f).let { lineTo(it.x, it.y) }
            }
            drawPath(arrow, Color.White.copy(alpha = a * head), style = Stroke(4 * u, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
    // The press, then lift-off.
    val press = seg(t, 800f, 1250f)
    val dy = -10 * u * outBack(press) - size.height * 0.7f * inCubic(exit)
    val speed = if (exit > 0f) inCubic(exit) else sin(PI.toFloat() * press) * 0.4f
    // Motion trail: fading copies behind a moving bar.
    for (k in 3 downTo 1) {
        if (speed < 0.02f) break
        translate(0f, dy + k * 9 * u * speed * (if (exit > 0f) 6 else 1)) { barbell(t, art, alpha = 0.16f * k / 3 * min(1f, speed * 3)) }
    }
    translate(0f, dy) { barbell(t, art, alpha = 1f) }
}

private fun DrawScope.barbell(t: Float, art: Art, alpha: Float) {
    val u = art.u
    val half = 32 * outCubic(seg(t, 0f, 420f))
    if (half <= 0f) return
    drawLine(Color.White.copy(alpha = alpha), art.p(54 - half, 46f), art.p(54 + half, 46f), 3.5f * u, StrokeCap.Round)
    fun plate(x: Float, w: Float, h: Float, at: Float, a: Float) {
        val k = outBack(seg(t, at, at + 320f), 2.2f).coerceAtLeast(0f)
        if (k <= 0f) return
        val hh = h * k
        drawRoundRect(
            Color.White.copy(alpha = alpha * a), art.p(x, 46 - hh / 2), Size(w * u, hh * u), CornerRadius(2 * u),
        )
    }
    plate(31f, 10f, 24f, 300f, 1f)
    plate(67f, 10f, 24f, 360f, 1f)
    plate(25.5f, 5.5f, 14f, 440f, 0.9f)
    plate(77f, 5.5f, 14f, 500f, 0.9f)
}

// ------------------------------------------------------------------------------------------------ FLOW

/** A comet sweeps the ring, rest-blue to accent to gold; the ring pulses, a dumbbell pops in, and light blooms. */
private fun DrawScope.flow(t: Float, art: Art) {
    val u = art.u
    val c = art.c
    val exit = seg(t, EXIT_AT, SPLASH_MS.toFloat())
    val sweep = 300f * inOutCubic(seg(t, 0f, 950f))
    val settle = seg(t, 950f, 1250f)
    val ringScale = 1 + 2.4f * inCubic(exit)
    val width = 7 * u * (1 + 0.35f * sin(PI.toFloat() * settle)) * (1 - 0.7f * exit)
    val bloom = seg(t, 1000f, 1450f)
    if (bloom in 0.001f..0.999f) {
        drawCircle(
            Brush.radialGradient(listOf(Violet.copy(alpha = 0.45f * (1 - bloom)), Color.Transparent), c, 26 * u * (1 + 1.6f * bloom)),
            26 * u * (1 + 1.6f * bloom), c,
        )
    }
    scale(ringScale, c) {
        if (sweep > 0.5f) rotate(-90f, c) {
            drawArc(
                Brush.sweepGradient(0f to Blue, 0.42f to Violet, 0.83f to Gold, 0.9f to Gold, 1f to Blue, center = c),
                0f, sweep, false, art.p(28f, 28f), Size(52 * u, 52 * u), alpha = 1 - exit,
                style = Stroke(width, cap = StrokeCap.Round),
            )
        }
        // The comet head and its sparks.
        val headDeg = -90f + sweep
        fun at(deg: Float, r: Float = 26f): Offset {
            val a = Math.toRadians(deg.toDouble())
            return Offset(c.x + r * u * cos(a).toFloat(), c.y + r * u * sin(a).toFloat())
        }
        val headColor = lerpColor(Blue, Gold, sweep / 300f)
        if (sweep > 0.5f) {
            val pulse = 1 + 0.4f * sin(PI.toFloat() * settle)
            for (k in 1..6) {
                val back = headDeg - k * 7f * (1 - settle)
                drawCircle(headColor.copy(alpha = (0.5f - k * 0.07f) * (1 - settle) * (1 - exit)), (4.5f - k * 0.5f) * u, at(back, 26f + sin(k * 1.7f + t / 60f) * 2f))
            }
            drawCircle(headColor.copy(alpha = 0.25f * (1 - exit)), 9 * u * pulse, at(headDeg))
            drawCircle(Color(0xFFFFF3D6).copy(alpha = 1 - exit), 5 * u * pulse, at(headDeg))
        }
    }
    // The dumbbell at the heart.
    val d = outBack(seg(t, 650f, 1050f), 2f) * (1 - exit)
    if (d > 0f) scale(d, c) {
        drawLine(Color.White, art.p(45f, 54f), art.p(63f, 54f), 3 * u, StrokeCap.Round)
        drawRoundRect(Color.White, art.p(41f, 47f), Size(6 * u, 14 * u), CornerRadius(1.5f * u))
        drawRoundRect(Color.White, art.p(61f, 47f), Size(6 * u, 14 * u), CornerRadius(1.5f * u))
    }
}

private fun lerpColor(a: Color, b: Color, f: Float): Color {
    val k = f.coerceIn(0f, 1f)
    return Color(lerp(a.red, b.red, k), lerp(a.green, b.green, k), lerp(a.blue, b.blue, k), lerp(a.alpha, b.alpha, k))
}
