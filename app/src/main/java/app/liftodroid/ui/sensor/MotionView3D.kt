package app.liftodroid.ui.sensor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.liftodroid.sensor.engine.Mat3
import app.liftodroid.sensor.engine.MotionPose
import app.liftodroid.sensor.engine.Vec3
import app.liftodroid.sensor.model.SensorSourceType
import app.liftodroid.ui.theme.Flow
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** The colour each sensor is drawn in, everywhere. */
@Composable
internal fun sensorColor(s: SensorSourceType): Color = when (s) {
    SensorSourceType.AIRPODS -> Flow.colors.accent
    SensorSourceType.BLUETOOTH_LE -> WristColor
    SensorSourceType.PHONE_IMU -> Flow.colors.record
}

/**
 * The sensor drawn in 3D, moving as it moves: a head for AirPods, a forearm with a watch for a Garmin, the phone
 * itself for the phone. A fading line follows the path of its tip (the nose, the hand, the top of the phone) over the
 * last couple of seconds, so a gesture leaves its shape behind; the arrow at the side is vertical acceleration; and
 * a squat or a curl moves the model up and down.
 *
 * [pose] is read on every frame, so feed it and this redraws without recomposing anything around it.
 * [badge] (a recognised gesture, say) is shown in a pill at the top while non-null.
 */
@Composable
fun MotionView3D(
    pose: MotionPose,
    modifier: Modifier = Modifier,
    badge: String? = null,
    badgeColor: Color = Flow.colors.success,
) {
    val c = Flow.colors
    val measurer = rememberTextMeasurer()
    var frame by remember { mutableLongStateOf(0L) }
    LaunchedEffect(Unit) { while (true) withFrameMillis { frame = it } }

    val tint = sensorColor(pose.source)
    val assets = androidx.compose.ui.platform.LocalContext.current.assets
    val renderer = remember(pose.source, tint) { MeshRenderer(SensorModels.build(pose.source, tint, assets)) }
    val labelStyle = TextStyle(color = c.textSecondary, fontSize = 10.sp)
    val what = when (pose.source) {
        SensorSourceType.AIRPODS -> "Head (AirPods)"
        SensorSourceType.BLUETOOTH_LE -> "Wrist (watch)"
        SensorSourceType.PHONE_IMU -> "Phone"
    }
    val backdrop = if (c.isDark) listOf(Color(0xFF2C2A38), Color(0xFF15141B)) else listOf(Color(0xFFF4F3FA), Color(0xFFDAD8E6))

    Box(modifier.clip(RoundedCornerShape(16.dp))) {
        Canvas(
            Modifier.matchParentSize().semantics { contentDescription = "$what moving live in 3D" },
        ) {
            @Suppress("UNUSED_EXPRESSION") frame // redraw every frame
            // A lit backdrop: brightest behind the model, falling off to the corners.
            drawRect(Brush.radialGradient(backdrop, center = Offset(size.width / 2f, size.height * 0.4f), radius = max(size.width, size.height) * 0.75f))
            val scene = Scene(size, pose)
            val bust = pose.source == SensorSourceType.AIRPODS
            if (!bust) scene.drawFloor(this, if (c.isDark) Color.White else Color.Black)
            renderer.draw(this, pose.rotation, scene.view, pose.lift, scene.centre.x, scene.centre.y, scene.scale, scene.camDist)
            // A bust has no floor to stand on: its shoulders fade into the backdrop instead.
            if (bust) {
                val from = scene.screen(Vec3(0f, -1.25f + pose.lift, 0.6f)).y
                val to = scene.screen(Vec3(0f, -2.25f + pose.lift, 0.6f)).y
                val dark = lerp(backdrop.first(), backdrop.last(), 0.7f)
                drawRect(
                    Brush.verticalGradient(listOf(dark.copy(alpha = 0f), dark), startY = from, endY = to),
                    topLeft = Offset(0f, from), size = Size(size.width, size.height - from),
                )
            }
            // On top: like a laser pointer from the tip, it must stay visible when the tip points at you.
            scene.drawTrail(this, tint)
            drawGauge(pose.accelUp, c.success, c.rest, c.textTertiary, measurer, labelStyle)
            drawText(measurer.measure(what, labelStyle), topLeft = Offset(12.dp.toPx(), size.height - 20.dp.toPx()))
        }
        if (badge != null) {
            Box(
                Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 10.dp)
                    .clip(RoundedCornerShape(50))
                    .background(Color.Black.copy(alpha = 0.35f))
                    .background(badgeColor.copy(alpha = 0.22f))
                    .padding(horizontal = 12.dp, vertical = 4.dp),
            ) { Text(badge, style = Flow.type.label, color = badgeColor) }
        }
    }
}

/**
 * Vertical acceleration as a slim gauge down the right edge: the bar grows up (green) or down (blue) from the
 * middle, full at ±0.75 g, with the value under it.
 */
private fun DrawScope.drawGauge(
    g: Float, up: Color, down: Color, track: Color,
    measurer: androidx.compose.ui.text.TextMeasurer, style: TextStyle,
) {
    val x = size.width - 22.dp.toPx()
    val top = size.height * 0.16f
    val bottom = size.height * 0.74f
    val mid = (top + bottom) / 2f
    val w = 5.dp.toPx()
    drawLine(track.copy(alpha = 0.35f), Offset(x, top), Offset(x, bottom), strokeWidth = w, cap = StrokeCap.Round)
    drawLine(track, Offset(x - w * 1.4f, mid), Offset(x + w * 1.4f, mid), strokeWidth = 1.dp.toPx())
    val reach = (g / 0.75f).coerceIn(-1f, 1f) * (mid - top)
    if (abs(reach) > 1.dp.toPx()) {
        drawLine(if (g >= 0f) up else down, Offset(x, mid), Offset(x, mid - reach), strokeWidth = w, cap = StrokeCap.Round)
    }
    val label = measurer.measure("%+.2f g".format(g), style)
    drawText(label, topLeft = Offset(size.width - label.size.width - 10.dp.toPx(), bottom + 8.dp.toPx()))
}

/** One frame's camera, and the parts of the scene that aren't the model: the floor, the shadow, the trail. */
private class Scene(val size: Size, val pose: MotionPose) {
    val view = Mat3.rotX(14f) * Mat3.rotY(-22f)
    val camDist = 12f
    /** Each model fills its card: the arm is wide, the phone tall, the head and shoulders somewhere between. */
    val scale = when (pose.source) {
        SensorSourceType.AIRPODS -> min(size.width / 5.0f, size.height / 4.3f)
        SensorSourceType.BLUETOOTH_LE -> min(size.width / 6.6f, size.height / 5.6f)
        SensorSourceType.PHONE_IMU -> min(size.width / 5.4f, size.height / 4.7f)
    }
    val centre = Offset(size.width / 2f - 8f, size.height * if (pose.source == SensorSourceType.AIRPODS) 0.42f else 0.45f)

    fun screen(world: Vec3): Offset {
        val v = view * world
        val s = camDist / (camDist - v.z)
        return Offset(centre.x + v.x * s * scale, centre.y - v.y * s * scale)
    }

    /** A disc of floor that fades out, two faint rings for depth, and a soft shadow that shrinks as the model rises. */
    fun drawFloor(d: DrawScope, ink: Color) = with(d) {
        val y = if (pose.source == SensorSourceType.AIRPODS) -3.05f else -2.2f
        fun ring(r: Float, stretch: Float = 1f): Path = Path().apply {
            for (i in 0..56) {
                val a = 2f * PI.toFloat() * i / 56
                val p = screen(Vec3(r * stretch * cos(a), y, r * sin(a)))
                if (i == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y)
            }
            close()
        }
        val mid = screen(Vec3(0f, y, 0f))
        val reach = (screen(Vec3(3.2f, y, 0f)) - mid).getDistance()
        drawPath(ring(3.2f), Brush.radialGradient(listOf(ink.copy(alpha = 0.09f), ink.copy(alpha = 0f)), center = mid, radius = reach))
        drawPath(ring(2.5f), ink.copy(alpha = 0.10f), style = Stroke(1.dp.toPx()))
        drawPath(ring(1.45f), ink.copy(alpha = 0.07f), style = Stroke(1.dp.toPx()))

        val wide = when (pose.source) {
            SensorSourceType.AIRPODS -> 1.5f
            SensorSourceType.BLUETOOTH_LE -> 1.9f
            SensorSourceType.PHONE_IMU -> 1.0f
        }
        val shrink = 1f - 0.22f * pose.lift
        val edge = (screen(Vec3(1.2f * wide * shrink, y, 0f)) - mid).getDistance()
        drawPath(
            ring(1.2f * shrink, wide),
            Brush.radialGradient(listOf(Color.Black.copy(alpha = 0.42f), Color.Black.copy(alpha = 0f)), center = mid, radius = edge),
        )
    }

    /** The path of the tip: a soft glow under a bright core, fading with age, ending in a dot at the tip. */
    fun drawTrail(d: DrawScope, tint: Color) = with(d) {
        val pts = pose.trail
        if (pts.size < 2) return@with
        val newest = pts.last().tMs
        val span = max(1L, newest - pts.first().tMs).toFloat()
        val bright = lerp(tint, Color.White, 0.35f)
        for (pass in 0..1) for (i in 1 until pts.size) {
            val fresh = 1f - (newest - pts[i].tMs) / span
            val a = screen(pts[i - 1].p)
            val b = screen(pts[i].p)
            if (pass == 0) drawLine(tint.copy(alpha = 0.16f * fresh), a, b, strokeWidth = (2f + 5f * fresh) * density, cap = StrokeCap.Round)
            else drawLine(bright.copy(alpha = 0.95f * fresh), a, b, strokeWidth = (0.75f + 1.5f * fresh) * density, cap = StrokeCap.Round)
        }
        val tip = screen(pts.last().p)
        drawCircle(tint.copy(alpha = 0.3f), 5f * density, tip)
        drawCircle(bright, 2.2f * density, tip)
    }
}
