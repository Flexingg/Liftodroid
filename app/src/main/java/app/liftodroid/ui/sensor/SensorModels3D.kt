package app.liftodroid.ui.sensor

import android.content.res.AssetManager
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

    fun build(source: SensorSourceType, tint: Color, assets: AssetManager): Mesh = when (source) {
        SensorSourceType.AIRPODS -> head(assets)
        SensorSourceType.BLUETOOTH_LE -> wrist(tint)
        SensorSourceType.PHONE_IMU -> phone(tint)
    }

    // ------------------------------------------------------------------------------------------ head

    private val clay = Material(Color(0xFFEDEBF0), specular = 0.08f, shininess = 14f)
    private val podWhite = Material(Color(0xFFFCFCFE), specular = 0.75f, shininess = 46f)

    /**
     * A head-and-shoulders bust from a real 3D head scan, in pale clay, with AirPods in. The head turns; the
     * shoulders stay square to you; the neck blends between them (see [Mesh.weight]).
     *
     * The scan is "Infinite, 3D Head Scan" by Lee Perry-Smith (Infinite-Realities, based on a work at
     * triplegangers.com), CC BY 3.0, as shipped with three.js; tools/convert_head_scan.py turns it into
     * assets/models/head.bin. Its origin is the top of the neck, where the head turns about.
     */
    private fun head(assets: AssetManager): Mesh = MeshBuilder().apply {
        val scan = HeadScan.load(assets)
        raw(scan.pos, scan.nrm, scan.weight, scan.idx, clay)

        // AirPods: the bud in the bowl of each ear, its stem pointing down toward the jaw, with a dark vent and tip.
        layer = 0.08f
        for (s in listOf(-1f, 1f)) {
            ellipsoid(Vec3(s * 0.77f, 0.17f, 0.18f), Vec3(0.07f, 0.09f, 0.095f), podWhite, lat = 10, lon = 14)
            capsule(Vec3(s * 0.8f, 0.13f, 0.21f), Vec3(s * 0.83f, -0.17f, 0.29f), 0.036f, podWhite, seg = 12)
            layer = 0.12f
            ellipsoid(Vec3(s * 0.83f, 0.19f, 0.16f), Vec3(0.018f, 0.04f, 0.028f), glass, lat = 6, lon = 8)
            ellipsoid(Vec3(s * 0.832f, -0.2f, 0.295f), Vec3(0.027f, 0.02f, 0.027f), metal, lat = 6, lon = 8)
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

/** The head scan, read once from assets/models/head.bin (format: see tools/convert_head_scan.py). */
internal class HeadScan(val pos: FloatArray, val nrm: FloatArray, val weight: FloatArray, val idx: IntArray) {
    companion object {
        @Volatile private var cached: HeadScan? = null

        fun load(assets: AssetManager): HeadScan = cached ?: synchronized(this) {
            cached ?: read(assets.open("models/head.bin").use { it.readBytes() }).also { cached = it }
        }

        fun read(bytes: ByteArray): HeadScan {
            val b = java.nio.ByteBuffer.wrap(bytes).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            val magic = ByteArray(4).also { b.get(it) }
            require(String(magic) == "LDM1") { "Not a head mesh" }
            val n = b.int
            val t = b.int
            val pos = FloatArray(n * 3).also { b.asFloatBuffer().get(it) }
            b.position(b.position() + n * 3 * 4)
            val nrm = FloatArray(n * 3).also { b.asFloatBuffer().get(it) }
            b.position(b.position() + n * 3 * 4)
            val weight = FloatArray(n).also { b.asFloatBuffer().get(it) }
            b.position(b.position() + n * 4)
            val idx = IntArray(t * 3) { b.short.toInt() and 0xFFFF }
            return HeadScan(pos, nrm, weight, idx)
        }
    }
}
