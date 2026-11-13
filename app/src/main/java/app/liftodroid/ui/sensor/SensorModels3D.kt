package app.liftodroid.ui.sensor

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import app.liftodroid.sensor.engine.Mat3
import app.liftodroid.sensor.engine.Vec3
import app.liftodroid.sensor.model.SensorSourceType

/**
 * The three things a sensor can be worn on or be, as meshes. Each is built in the sensor's own axes (see
 * [app.liftodroid.sensor.engine.MotionPose]) at a size of roughly one unit per head radius, and faces the viewer at
 * rest. [tint] is the sensor's colour: it lights the watch face and the phone screen.
 */
internal object SensorModels {
    private val skin = Material(Color(0xFFD9D2EA), specular = 0.10f, shininess = 10f)
    private val rubber = Material(Color(0xFF2A2932), specular = 0.12f, shininess = 10f)
    private val metal = Material(Color(0xFF45444F), specular = 0.7f, shininess = 36f)
    private val glass = Material(Color(0xFF101014), specular = 0.9f, shininess = 70f)

    fun build(source: SensorSourceType, tint: Color): Mesh = when (source) {
        SensorSourceType.AIRPODS -> head()
        SensorSourceType.BLUETOOTH_LE -> wrist(tint)
        SensorSourceType.PHONE_IMU -> phone(tint)
    }

    // ------------------------------------------------------------------------------------------ head

    private val clay = Material(Color(0xFFEFEDF2), specular = 0.06f, shininess = 10f)
    private val clayDeep = Material(Color(0xFF9D99A6), specular = 0.03f, shininess = 8f)
    private val podWhite = Material(Color(0xFFFCFCFE), specular = 0.75f, shininess = 46f)

    /**
     * One push or pull on the face: points near [c] (measured across the face, in x and y, with reach [sx], [sy])
     * move by [v]. [both] does the same on the other side of the face, mirrored.
     */
    private class Push(val c: Vec3, val sx: Float, val sy: Float, val v: Vec3, val both: Boolean = false)

    /** The face, sculpted: every feature is a push out or a pull in on a smooth head shape. */
    private val face = listOf(
        // Forehead and brow: a gentle ridge, no furrow between.
        Push(Vec3(0f, 0.5f, 0f), 0.55f, 0.26f, Vec3(0f, 0f, 0.025f)),
        Push(Vec3(0.28f, 0.26f, 0f), 0.24f, 0.08f, Vec3(0f, 0f, 0.035f), both = true),
        Push(Vec3(0f, 0.24f, 0f), 0.16f, 0.09f, Vec3(0f, 0f, 0.03f)),
        // Eyes: a shallow socket, the eyeball under its lid, and the fold of the upper lid.
        Push(Vec3(0.3f, 0.1f, 0f), 0.15f, 0.08f, Vec3(0f, 0f, -0.05f), both = true),
        Push(Vec3(0.3f, 0.095f, 0f), 0.09f, 0.048f, Vec3(0f, 0f, 0.04f), both = true),
        Push(Vec3(0.3f, 0.125f, 0f), 0.09f, 0.016f, Vec3(0f, 0f, 0.01f), both = true),
        // Nose: bridge, body, tip, wings, and the tuck underneath.
        Push(Vec3(0f, 0.12f, 0f), 0.08f, 0.16f, Vec3(0f, 0f, 0.055f)),
        Push(Vec3(0f, -0.09f, 0f), 0.1f, 0.15f, Vec3(0f, 0f, 0.15f)),
        Push(Vec3(0f, -0.2f, 0f), 0.09f, 0.07f, Vec3(0f, -0.01f, 0.11f)),
        Push(Vec3(0.12f, -0.23f, 0f), 0.065f, 0.055f, Vec3(0.01f, 0f, 0.045f), both = true),
        Push(Vec3(0f, -0.33f, 0f), 0.12f, 0.035f, Vec3(0f, 0f, -0.022f)),
        // Cheeks: full over the cheekbone, easing into the jaw.
        Push(Vec3(0.45f, -0.08f, 0f), 0.22f, 0.16f, Vec3(0.02f, 0f, 0.045f), both = true),
        Push(Vec3(0.38f, -0.36f, 0f), 0.22f, 0.2f, Vec3(0f, 0f, 0.035f), both = true),
        // The corner of the jaw, under each ear.
        Push(Vec3(0.6f, -0.62f, 0f), 0.17f, 0.15f, Vec3(0.045f, -0.02f, 0.02f), both = true),
        // Mouth: the mound it sits on, both lips, the line between them, the corners, and the dip above the chin.
        Push(Vec3(0f, -0.5f, 0f), 0.28f, 0.15f, Vec3(0f, 0f, 0.05f)),
        Push(Vec3(0f, -0.458f, 0f), 0.15f, 0.034f, Vec3(0f, 0f, 0.03f)),
        Push(Vec3(0f, -0.562f, 0f), 0.13f, 0.042f, Vec3(0f, 0f, 0.035f)),
        Push(Vec3(0f, -0.508f, 0f), 0.17f, 0.013f, Vec3(0f, 0f, -0.022f)),
        Push(Vec3(0.2f, -0.512f, 0f), 0.04f, 0.03f, Vec3(0f, 0f, -0.014f), both = true),
        Push(Vec3(0f, -0.66f, 0f), 0.16f, 0.04f, Vec3(0f, 0f, -0.022f)),
        // Chin: forward and square-ish.
        Push(Vec3(0f, -0.82f, 0f), 0.26f, 0.13f, Vec3(0f, -0.03f, 0.12f)),
    )

    /**
     * A sculpted bust in pale clay with AirPods in: a head with a brow, eye sockets and closed lids, a nose, lips,
     * cheekbones, a jaw and ears, on a neck and shoulders. The head turns; the neck and shoulders stay square to
     * you.
     *
     * Triangles are sorted one by one, which goes wrong where two surfaces pass through each other, so the head is
     * one continuous surface (a sphere pulled into shape, finest around the face) and the neck and shoulders another,
     * told to sort behind the head wherever the two overlap.
     */
    private fun head(): Mesh = MeshBuilder().apply {
        fixed = true
        layer = -5f
        // Neck and shoulders in one piece, turned on a lathe that runs up the spine: (height, half-width, half-depth).
        lathe(
            // Traps slope from the neck to the shoulders; the chest is deep; the whole column leans a little forward.
            listOf(
                Triple(-4.4f, 1.7f, 0.82f), Triple(-3.5f, 1.86f, 0.9f), Triple(-2.8f, 1.98f, 0.9f), Triple(-2.4f, 1.96f, 0.84f),
                Triple(-2.15f, 1.8f, 0.76f), Triple(-1.95f, 1.5f, 0.68f), Triple(-1.75f, 1.12f, 0.6f), Triple(-1.55f, 0.82f, 0.55f),
                Triple(-1.35f, 0.62f, 0.52f), Triple(-1.1f, 0.53f, 0.5f), Triple(-0.8f, 0.5f, 0.49f), Triple(-0.5f, 0.49f, 0.48f),
            ),
            clay, seg = 52, rot = Mat3.rotX(10f) * Mat3.rotZ(90f), at = Vec3(0f, 0.08f, -0.08f),
            // The jaw shades the top of the neck at the front, so the head sits on it instead of ending in a line.
            shade = { r, u ->
                val high = ((r - 7) / 3f).coerceIn(0f, 1f)
                val front = kotlin.math.sin(u).coerceAtLeast(0f)
                1f - 0.7f * high * high * (0.6f + 0.4f * front)
            },
        )
        fixed = false
        layer = 0f

        // The head. Rings of the grid run around the nose-to-nape axis, drawn tighter at the front, so the face gets
        // most of the detail.
        val rows = 86
        val cols = 96
        fun dir(i: Int, j: Int): Vec3 {
            val theta = Math.PI * Math.pow(i.toDouble() / (rows - 1), 1.3)
            val phi = 2.0 * Math.PI * j / cols
            return Vec3((Math.sin(theta) * Math.cos(phi)).toFloat(), (Math.sin(theta) * Math.sin(phi)).toFloat(), Math.cos(theta).toFloat())
        }
        fun smooth(lo: Float, hi: Float, x: Float): Float = ((x - lo) / (hi - lo)).coerceIn(0f, 1f).let { it * it * (3f - 2f * it) }

        /** The head before the face goes on, and how far in or out the face then moves this point. */
        fun shape(d: Vec3): Pair<Vec3, Vec3> {
            val down = (-d.y).coerceAtLeast(0f)
            // An egg: widest above the ears, drawn in to the jaw at the front and to the nape at the back. The front is
            // flatter than a sphere's (a face is closer to a plane than a ball), and the underside of the jaw is
            // nearly flat, which is what gives a jawline.
            val up = d.y.coerceAtLeast(0f)
            val front = d.z.coerceAtLeast(0f)
            var x = 0.8f * d.x * (1f - 0.16f * down * down)
            var y = 1.03f * d.y + 0.03f
            // The underside of the jaw: flatter than a ball's, but rounded into, not cut.
            if (y < -0.72f) y = -0.72f + (y + 0.72f) * 0.6f
            var z = (if (d.z > 0f) 0.86f * Math.pow(d.z.toDouble(), 0.6).toFloat() else 0.98f * d.z) - 0.05f
            // A forehead that rises nearly upright before curving back, and a lower face that stays forward under
            // the nose instead of falling away to the throat.
            z += front * (0.14f * smooth(0.05f, 0.55f, up) * (1f - smooth(0.6f, 0.95f, up)) + 0.1f * smooth(0.2f, 0.75f, down))
            if (d.z < 0f) z *= 1f - 0.45f * down * down
            if (d.z < 0f) x *= 1f - 0.25f * down * down
            val base = Vec3(x, y, z)

            val onFace = smooth(0.12f, 0.42f, d.z)
            var move = Vec3.ZERO
            if (onFace > 0f) for (f in face) for (side in if (f.both) listOf(1f, -1f) else listOf(1f)) {
                val dx = (x - side * f.c.x) / f.sx
                val dy = (y - f.c.y) / f.sy
                val w = kotlin.math.exp(-(dx * dx + dy * dy))
                if (w > 0.002f) move = move + Vec3(side * f.v.x, f.v.y, f.v.z) * (w * onFace)
            }
            return base to move
        }
        sculpted(
            rows, cols, clay,
            outward = { i, j -> dir(i, j) },
            // Hollows (eye sockets, between the lips, under the nose) catch less light than a single lamp can show.
            shade = { i, j -> 1f - (-shape(dir(i, j)).second.z * 1.5f).coerceIn(0f, 0.06f) },
        ) { i, j -> shape(dir(i, j)).let { (base, move) -> base + move } }

        // Ears: the outer ear, its rim, and the shadowed bowl the AirPod sits in.
        for (s in listOf(-1f, 1f)) {
            val tilt = Mat3.rotZ(s * -8f) * Mat3.rotY(s * 16f)
            ellipsoid(Vec3(s * 0.8f, 0.0f, -0.1f), Vec3(0.075f, 0.235f, 0.15f), clay, rot = tilt, lat = 12, lon = 18)
            layer = 0.03f
            ellipsoid(Vec3(s * 0.845f, -0.02f, -0.075f), Vec3(0.035f, 0.15f, 0.085f), clayDeep, rot = tilt, lat = 8, lon = 14)
            layer = 0f
        }

        // AirPods: the bud in the bowl of each ear, its stem pointing down toward the jaw, with a dark vent and tip.
        layer = 0.08f
        for (s in listOf(-1f, 1f)) {
            ellipsoid(Vec3(s * 0.89f, -0.03f, -0.045f), Vec3(0.075f, 0.1f, 0.105f), podWhite, lat = 10, lon = 14)
            capsule(Vec3(s * 0.92f, -0.08f, -0.01f), Vec3(s * 0.93f, -0.4f, 0.075f), 0.04f, podWhite, seg = 12)
            layer = 0.12f
            ellipsoid(Vec3(s * 0.95f, 0.0f, -0.04f), Vec3(0.02f, 0.045f, 0.03f), glass, lat = 6, lon = 8)
            ellipsoid(Vec3(s * 0.932f, -0.43f, 0.082f), Vec3(0.03f, 0.022f, 0.03f), metal, lat = 6, lon = 8)
            layer = 0.08f
        }
    }.build()

    /** A forearm and hand with a round watch. x runs toward the fingers, z out of the dial. */
    private fun wrist(tint: Color): Mesh = MeshBuilder().apply {
        // Forearm: thick at the elbow end, narrowing to the wrist.
        lathe(
            listOf(
                Triple(-2.75f, 0.2f, 0.18f), Triple(-2.65f, 0.42f, 0.38f), Triple(-2.4f, 0.52f, 0.46f), Triple(-1.7f, 0.52f, 0.45f),
                Triple(-0.9f, 0.43f, 0.36f), Triple(-0.2f, 0.36f, 0.27f), Triple(0.35f, 0.37f, 0.25f), Triple(0.6f, 0.4f, 0.2f),
            ),
            skin, seg = 24,
        )
        // Palm, fingers curling slightly down, thumb.
        ellipsoid(Vec3(1.02f, 0f, -0.02f), Vec3(0.52f, 0.47f, 0.17f), skin, e1 = 0.8f, e2 = 0.75f, lat = 10, lon = 22)
        for ((i, y) in listOf(-0.32f, -0.11f, 0.1f, 0.31f).withIndex()) {
            val reach = if (i == 1 || i == 2) 0.08f else 0f
            capsule(Vec3(1.4f, y, -0.02f), Vec3(1.78f + reach, y * 1.04f, -0.1f), 0.1f, skin, rb = 0.09f, seg = 10)
            capsule(Vec3(1.78f + reach, y * 1.04f, -0.1f), Vec3(2.02f + reach, y * 1.05f, -0.26f), 0.088f, skin, rb = 0.078f, seg = 10)
        }
        capsule(Vec3(0.78f, 0.4f, -0.05f), Vec3(1.12f, 0.72f, -0.1f), 0.12f, skin, rb = 0.1f, seg = 10)
        capsule(Vec3(1.12f, 0.72f, -0.1f), Vec3(1.4f, 0.8f, -0.14f), 0.095f, skin, rb = 0.08f, seg = 10)

        // Strap, then the watch on top of it.
        lathe(listOf(Triple(-0.21f, 0.37f, 0.28f), Triple(-0.18f, 0.415f, 0.325f), Triple(0.18f, 0.415f, 0.32f), Triple(0.21f, 0.37f, 0.27f)), rubber, seg = 24)
        ellipsoid(Vec3(0f, 0f, 0.36f), Vec3(0.37f, 0.37f, 0.1f), metal, e1 = 0.45f, lat = 10, lon = 28)
        for (y in listOf(0.12f, -0.12f)) ellipsoid(Vec3(0.36f, y, 0.36f), Vec3(0.05f, 0.05f, 0.035f), metal, lat = 6, lon = 8)
        layer = 0.15f
        val face = Material(tint, specular = 0.35f, shininess = 50f, emissive = 0.85f)
        plate(0f, 0f, 0.462f, 0.3f, 0.3f, 0.3f, face, top = lerp(tint, Color.White, 0.25f), bottom = lerp(tint, Color.Black, 0.45f))
        layer = 0.3f
        // Hands on the dial, so its rotation shows.
        val hands = Material(Color.White, emissive = 1f)
        capsule(Vec3(0f, 0f, 0.468f), Vec3(0f, 0.2f, 0.468f), 0.018f, hands, seg = 6)
        capsule(Vec3(0f, 0f, 0.468f), Vec3(0.13f, -0.05f, 0.468f), 0.018f, hands, seg = 6)
    }.build()

    /** A phone. y runs up the screen, z out of it. */
    private fun phone(tint: Color): Mesh = MeshBuilder().apply {
        val body = Material(Color(0xFF2B2A33), specular = 0.55f, shininess = 30f)
        ellipsoid(Vec3.ZERO, Vec3(0.62f, 1.26f, 0.075f), body, e1 = 0.35f, e2 = 0.2f, lat = 12, lon = 44)
        // Side buttons.
        ellipsoid(Vec3(0.62f, 0.45f, 0f), Vec3(0.02f, 0.16f, 0.03f), metal, e2 = 0.5f, lat = 6, lon = 8)
        ellipsoid(Vec3(-0.62f, 0.55f, 0f), Vec3(0.02f, 0.09f, 0.03f), metal, e2 = 0.5f, lat = 6, lon = 8)
        // Camera island on the back.
        ellipsoid(Vec3(-0.3f, 0.9f, -0.08f), Vec3(0.2f, 0.24f, 0.03f), metal, e1 = 0.5f, e2 = 0.4f, lat = 6, lon = 20)
        for (y in listOf(1.0f, 0.8f)) ellipsoid(Vec3(-0.3f, y, -0.105f), Vec3(0.075f, 0.075f, 0.02f), glass, lat = 6, lon = 12)

        // The screen, lit, with a little of an app on it.
        layer = 0.3f
        val screen = Material(tint, specular = 0.3f, shininess = 60f, emissive = 0.9f)
        plate(0f, 0f, 0.0755f, 0.565f, 1.2f, 0.13f, screen, top = lerp(tint, Color(0xFF14131A), 0.55f), bottom = lerp(tint, Color(0xFF14131A), 0.88f))
        layer = 0.6f
        val ui = Material(Color.White, emissive = 1f)
        val soft = lerp(tint, Color.White, 0.15f)
        plate(0f, 1.08f, 0.0765f, 0.13f, 0.035f, 0.035f, Material(Color(0xFF0B0B0E), emissive = 1f))        // camera cut-out
        plate(0f, 0.52f, 0.0765f, 0.44f, 0.3f, 0.09f, ui, top = soft, bottom = lerp(tint, Color.Black, 0.25f)) // a card
        plate(-0.2f, -0.02f, 0.0765f, 0.24f, 0.05f, 0.05f, ui, top = lerp(tint, Color.White, 0.6f))
        plate(-0.08f, -0.2f, 0.0765f, 0.36f, 0.04f, 0.04f, ui, top = lerp(tint, Color(0xFF14131A), 0.35f))
        plate(-0.14f, -0.36f, 0.0765f, 0.3f, 0.04f, 0.04f, ui, top = lerp(tint, Color(0xFF14131A), 0.35f))
        plate(0f, -0.9f, 0.0765f, 0.3f, 0.11f, 0.11f, ui, top = lerp(tint, Color.White, 0.35f))                // a button
        plate(0f, -1.13f, 0.0765f, 0.16f, 0.014f, 0.014f, ui, top = Color(0xFFDDDDE4))                         // home bar
    }.build()
}
