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
    val body = if (c.isDark) Color(0xFF8C88A6) else Color(0xFFA8A4C2)
    val dark = Color(0xFF26252C)
    val labelStyle = TextStyle(color = c.textSecondary, fontSize = 10.sp)
    val what = when (pose.source) {
        SensorSourceType.AIRPODS -> "Head (AirPods)"
        SensorSourceType.BLUETOOTH_LE -> "Wrist (watch)"
        SensorSourceType.PHONE_IMU -> "Phone"
    }

    Box(modifier.clip(RoundedCornerShape(16.dp)).background(c.bgBase.copy(alpha = 0.55f))) {
        Canvas(
            Modifier.matchParentSize().semantics { contentDescription = "$what moving live in 3D" },
        ) {
            @Suppress("UNUSED_EXPRESSION") frame // redraw every frame
            val scene = Scene(size, pose)
            scene.drawFloor(this, c.textTertiary)
            when (pose.source) {
                SensorSourceType.AIRPODS -> scene.drawHead(this, body, tint, c.textPrimary)
                SensorSourceType.BLUETOOTH_LE -> scene.drawWrist(this, body, dark, tint)
                SensorSourceType.PHONE_IMU -> scene.drawPhone(this, dark, tint)
            }
            // On top: like a laser pointer from the tip, it must stay visible when the tip points at you.
            scene.drawTrail(this, tint)
            scene.drawAccelArrow(this, c.success, c.rest, measurer, labelStyle)
            drawText(measurer.measure(what, labelStyle), topLeft = Offset(10.dp.toPx(), size.height - 18.dp.toPx()))
        }
        if (badge != null) {
            Box(
                Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 10.dp)
                    .clip(RoundedCornerShape(50))
                    .background(badgeColor.copy(alpha = 0.18f))
                    .padding(horizontal = 12.dp, vertical = 4.dp),
            ) { Text(badge, style = Flow.type.label, color = badgeColor) }
        }
    }
}

/** One frame: the camera, and how to draw each model through it. */
private class Scene(val size: Size, val pose: MotionPose) {
    private val view = Mat3.rotX(16f) * Mat3.rotY(-24f)
    private val camDist = 11f
    private val scale = min(size.width / 7.4f, size.height / 6.4f)
    private val centre = Offset(size.width / 2f, size.height * 0.44f)
    private val light = Vec3(-0.35f, 0.75f, 0.6f).normalized()
    private val lift = Vec3(0f, pose.lift, 0f)

    fun toView(world: Vec3): Vec3 = view * world

    fun project(v: Vec3): Offset {
        val s = camDist / (camDist - v.z)
        return Offset(centre.x + v.x * s * scale, centre.y - v.y * s * scale)
    }

    fun screen(world: Vec3) = project(toView(world))

    /** A model-space point, turned and lifted into the world. */
    fun place(model: Vec3) = pose.rotation * model + lift

    fun shade(base: Color, normalView: Vec3): Color {
        val k = 0.38f + 0.62f * max(0f, normalView.normalized() dot light)
        return lerp(Color.Black, base, k).copy(alpha = base.alpha)
    }

    // -------------------------------------------------------------------------------------- floor and trail

    fun drawFloor(d: DrawScope, line: Color) = with(d) {
        val y = -2.45f
        fun ring(r: Float): Path = Path().apply {
            for (i in 0..48) {
                val a = 2f * PI.toFloat() * i / 48
                val p = screen(Vec3(r * cos(a), y, r * sin(a)))
                if (i == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y)
            }
        }
        drawPath(ring(2.4f), line.copy(alpha = 0.35f), style = Stroke(1.dp.toPx()))
        drawPath(ring(1.4f), line.copy(alpha = 0.18f), style = Stroke(1.dp.toPx()))
        // A shadow that shrinks as the model rises.
        val shadow = ring(1.1f - 0.25f * pose.lift)
        drawPath(shadow, Color.Black.copy(alpha = 0.22f))
    }

    fun drawTrail(d: DrawScope, tint: Color) = with(d) {
        val pts = pose.trail
        if (pts.size < 2) return@with
        val newest = pts.last().tMs
        val oldest = pts.first().tMs
        val span = max(1L, newest - oldest).toFloat()
        for (i in 1 until pts.size) {
            val age = (newest - pts[i].tMs) / span
            drawLine(
                tint.copy(alpha = (1f - age) * 0.85f),
                screen(pts[i - 1].p), screen(pts[i].p),
                strokeWidth = (1.5f + 2.5f * (1f - age)) * density,
                cap = StrokeCap.Round,
            )
        }
    }

    // -------------------------------------------------------------------------------------- boxes

    private class Quad(val pts: List<Offset>, val depth: Float, val color: Color)

    /**
     * Faces of an axis-aligned box in model space, turned with the pose (or fixed in the world with [fixed]), facing
     * the camera, shaded. [top] colours the +z face (a dial, a screen).
     */
    private fun box(
        c: Vec3, h: Vec3, color: Color, top: Color? = null, fixed: Boolean = false,
    ): List<Quad> {
        fun corner(sx: Int, sy: Int, sz: Int) = Vec3(c.x + sx * h.x, c.y + sy * h.y, c.z + sz * h.z)
        val faces = listOf(
            Vec3(1f, 0f, 0f) to listOf(corner(1, -1, -1), corner(1, 1, -1), corner(1, 1, 1), corner(1, -1, 1)),
            Vec3(-1f, 0f, 0f) to listOf(corner(-1, -1, -1), corner(-1, -1, 1), corner(-1, 1, 1), corner(-1, 1, -1)),
            Vec3(0f, 1f, 0f) to listOf(corner(-1, 1, -1), corner(-1, 1, 1), corner(1, 1, 1), corner(1, 1, -1)),
            Vec3(0f, -1f, 0f) to listOf(corner(-1, -1, -1), corner(1, -1, -1), corner(1, -1, 1), corner(-1, -1, 1)),
            Vec3(0f, 0f, 1f) to listOf(corner(-1, -1, 1), corner(1, -1, 1), corner(1, 1, 1), corner(-1, 1, 1)),
            Vec3(0f, 0f, -1f) to listOf(corner(-1, -1, -1), corner(-1, 1, -1), corner(1, 1, -1), corner(1, -1, -1)),
        )
        val out = ArrayList<Quad>()
        for ((n, verts) in faces) {
            val world = verts.map { if (fixed) it + lift else place(it) }
            val nWorld = if (fixed) n else pose.rotation * n
            val v = world.map(::toView)
            val nView = view * nWorld
            val mid = Vec3(v.sumOf { it.x.toDouble() }.toFloat() / 4, v.sumOf { it.y.toDouble() }.toFloat() / 4, v.sumOf { it.z.toDouble() }.toFloat() / 4)
            if ((nView dot (Vec3(0f, 0f, camDist) - mid)) <= 0f) continue // facing away
            val base = if (top != null && n.z > 0.5f) top else color
            out += Quad(v.map(::project), mid.z, shade(base, nView))
        }
        return out
    }

    private fun DrawScope.paint(quads: List<Quad>) {
        for (q in quads.sortedBy { it.depth }) {
            val path = Path().apply {
                moveTo(q.pts[0].x, q.pts[0].y)
                for (i in 1 until q.pts.size) lineTo(q.pts[i].x, q.pts[i].y)
                close()
            }
            drawPath(path, q.color)
            drawPath(path, Color.Black.copy(alpha = 0.18f), style = Stroke(0.75f * density))
        }
    }

    fun drawWrist(d: DrawScope, body: Color, dark: Color, tint: Color) = with(d) {
        paint(
            box(Vec3(-1.05f, 0f, -0.32f), Vec3(1.35f, 0.4f, 0.3f), body) +   // forearm, toward the elbow
                box(Vec3(0.75f, 0f, -0.36f), Vec3(0.42f, 0.48f, 0.16f), body) + // hand
                box(Vec3(0f, 0f, 0.06f), Vec3(0.34f, 0.38f, 0.1f), dark, top = tint.copy(alpha = 1f)), // the watch
        )
    }

    fun drawPhone(d: DrawScope, dark: Color, tint: Color) = with(d) {
        paint(box(Vec3.ZERO, Vec3(0.58f, 1.15f, 0.07f), dark, top = lerp(dark, tint, 0.75f)))
        // The top edge, so you can tell which way up it is.
        val a = screen(place(Vec3(-0.3f, 1.0f, 0.075f)))
        val b = screen(place(Vec3(0.3f, 1.0f, 0.075f)))
        if (place(Vec3(0f, 0f, 1f)).minus(place(Vec3.ZERO)).let { view * it }.z > 0f) {
            drawLine(Color.White.copy(alpha = 0.7f), a, b, strokeWidth = 2f * density, cap = StrokeCap.Round)
        }
    }

    // -------------------------------------------------------------------------------------- head

    fun drawHead(d: DrawScope, body: Color, tint: Color, ink: Color) = with(d) {
        // Shoulders stay square to you (only the head turns), but bob with it.
        // Seen from a little above, the head always covers the shoulders, never the other way round.
        paint(box(Vec3(0f, -1.95f, -0.15f), Vec3(1.35f, 0.32f, 0.45f), lerp(body, Color.Black, 0.15f), fixed = true))
        val headCentre = toView(lift)

        // The head is a sphere: always a circle on screen, shaded toward the light.
        val c = project(headCentre)
        val r = 1f * camDist / (camDist - headCentre.z) * scale
        drawCircle(
            Brush.radialGradient(
                listOf(lerp(body, Color.White, 0.35f), body, lerp(body, Color.Black, 0.55f)),
                center = c + Offset(light.x, -light.y) * (0.45f * r),
                radius = r * 1.5f,
            ),
            radius = r, center = c,
        )

        // Features sit on the sphere and show only on the side facing you.
        fun at(m: Vec3) = toView(place(m))
        fun facing(m: Vec3, margin: Float = 0f) = (at(m) - headCentre).z > margin
        fun dot(m: Vec3, rad: Float, col: Color) {
            if (facing(m)) drawCircle(col, rad * r, project(at(m)))
        }
        for (side in listOf(-1f, 1f)) dot(Vec3(side * 0.34f, 0.22f, 0.92f), 0.09f, ink.copy(alpha = 0.85f))
        // Mouth.
        val mouth = (0..8).map { i -> val x = -0.26f + 0.52f * i / 8; Vec3(x, -0.4f - 0.06f * (1f - (x / 0.26f) * (x / 0.26f)), 0.86f) }
        if (facing(mouth[4])) {
            for (i in 1 until mouth.size) drawLine(ink.copy(alpha = 0.6f), project(at(mouth[i - 1])), project(at(mouth[i])), strokeWidth = 0.05f * r, cap = StrokeCap.Round)
        }
        // Nose: points where you look.
        if (facing(Vec3(0f, 0f, 1f), -0.2f)) {
            drawLine(lerp(body, Color.Black, 0.3f), project(at(Vec3(0f, 0.04f, 0.98f))), project(at(Vec3(0f, -0.08f, 1.16f))), strokeWidth = 0.2f * r, cap = StrokeCap.Round)
        }
        // AirPods, in the sensor's colour.
        for (side in listOf(-1f, 1f)) {
            if (facing(Vec3(side * 1f, 0f, 0f), -0.45f)) {
                drawLine(tint, project(at(Vec3(side * 1.02f, 0.06f, 0.08f))), project(at(Vec3(side * 1.05f, -0.45f, 0.2f))), strokeWidth = 0.15f * r, cap = StrokeCap.Round)
            }
        }

    }

    // -------------------------------------------------------------------------------------- acceleration

    fun drawAccelArrow(
        d: DrawScope, up: Color, down: Color,
        measurer: androidx.compose.ui.text.TextMeasurer, style: TextStyle,
    ) = with(d) {
        val g = pose.accelUp
        val base = Vec3(2.7f, -0.4f, 0f)
        val len = (g * 2.4f).coerceIn(-1.7f, 1.7f)
        val from = screen(base)
        val to = screen(base + Vec3(0f, len, 0f))
        val col = if (g >= 0f) up else down
        drawLine(col.copy(alpha = 0.25f), screen(base + Vec3(0f, -1.7f, 0f)), screen(base + Vec3(0f, 1.7f, 0f)), strokeWidth = 1f * density)
        if (abs(to.y - from.y) > 3f * density) {
            drawLine(col, from, to, strokeWidth = 3f * density, cap = StrokeCap.Round)
            val dir = if (to.y < from.y) -1f else 1f
            val head = 6f * density
            drawLine(col, to, to + Offset(-head * 0.7f, -dir * head), strokeWidth = 3f * density, cap = StrokeCap.Round)
            drawLine(col, to, to + Offset(head * 0.7f, -dir * head), strokeWidth = 3f * density, cap = StrokeCap.Round)
        }
        val label = measurer.measure("%+.2f g".format(g), style)
        drawText(label, topLeft = Offset(from.x - label.size.width / 2f, screen(base + Vec3(0f, -1.95f, 0f)).y))
    }
}
