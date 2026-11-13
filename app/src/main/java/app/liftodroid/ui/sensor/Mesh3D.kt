package app.liftodroid.ui.sensor

import android.graphics.Paint
import android.os.Build
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.nativeCanvas
import app.liftodroid.sensor.engine.Mat3
import app.liftodroid.sensor.engine.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * How a surface answers light. [specular] is the strength of its highlight and [shininess] how tight it is;
 * [emissive] (0..1) is how much of its colour shows regardless of light, for screens.
 */
internal class Material(val color: Color, val specular: Float = 0.18f, val shininess: Float = 18f, val emissive: Float = 0f)

/**
 * A triangle mesh with a colour and a normal at every vertex, so it can be shaded smoothly. Each vertex has a
 * [weight]: 1 turns fully with the sensor, 0 stays square to the viewer (shoulders under a turning head), and in
 * between turns part of the way (a neck).
 */
internal class Mesh(
    val pos: FloatArray,
    val nrm: FloatArray,
    val rgb: FloatArray,
    val spec: FloatArray,
    val shin: FloatArray,
    val emis: FloatArray,
    val weight: FloatArray,
    val tris: IntArray,
    /** Per triangle: nudges it toward the viewer when sorting, for things laid on a surface (a screen on a phone). */
    val bias: FloatArray,
) {
    val vertexCount get() = weight.size
    /** True if any vertex turns only part of the way, which costs a little more to draw. */
    val blended: Boolean = weight.any { it > 0.001f && it < 0.999f }
    val triangleCount get() = bias.size
}

/** Builds a [Mesh] out of rounded shapes. Every shape takes the material it is made of. */
internal class MeshBuilder {
    private val pos = ArrayList<Float>()
    private val nrm = ArrayList<Float>()
    private val rgb = ArrayList<Float>()
    private val spec = ArrayList<Float>()
    private val shin = ArrayList<Float>()
    private val emis = ArrayList<Float>()
    private val fixedV = ArrayList<Float>()
    private val tris = ArrayList<Int>()
    private val bias = ArrayList<Float>()

    /** Shapes added while this is true don't turn with the sensor. */
    var fixed = false
    /** Sorting nudge for shapes added from now on. */
    var layer = 0f

    private fun vertex(p: Vec3, n: Vec3, m: Material, c: Color = m.color): Int {
        pos += p.x; pos += p.y; pos += p.z
        val nn = n.normalized()
        nrm += nn.x; nrm += nn.y; nrm += nn.z
        rgb += c.red; rgb += c.green; rgb += c.blue
        spec += m.specular; shin += m.shininess; emis += m.emissive
        fixedV += if (fixed) 0f else 1f
        return fixedV.size - 1
    }

    private fun p(i: Int) = Vec3(pos[i * 3], pos[i * 3 + 1], pos[i * 3 + 2])
    private fun n(i: Int) = Vec3(nrm[i * 3], nrm[i * 3 + 1], nrm[i * 3 + 2])

    /** Adds a triangle, wound so that it faces the way its vertices' normals point. */
    private fun tri(a: Int, b: Int, c: Int) {
        val g = (p(b) - p(a)) cross (p(c) - p(a))
        if (g.length < 1e-9f) return
        if ((g dot (n(a) + n(b) + n(c))) >= 0f) { tris += a; tris += b; tris += c } else { tris += a; tris += c; tris += b }
        bias += layer
    }

    /** A grid of [rows] × [cols] vertices from [at], joined into triangles; [wrap] joins the last column to the first. */
    private fun grid(
        rows: Int, cols: Int, wrap: Boolean, m: Material,
        keep: ((Int, Int) -> Boolean)? = null, at: (Int, Int) -> Pair<Vec3, Vec3>,
    ) {
        val first = fixedV.size
        for (r in 0 until rows) for (c in 0 until cols) at(r, c).let { (pt, nm) -> vertex(pt, nm, m) }
        val cc = if (wrap) cols else cols - 1
        for (r in 0 until rows - 1) for (c in 0 until cc) {
            val c2 = (c + 1) % cols
            if (keep != null && !(keep(r, c) && keep(r, c2) && keep(r + 1, c) && keep(r + 1, c2))) continue
            val i00 = first + r * cols + c
            val i01 = first + r * cols + c2
            val i10 = first + (r + 1) * cols + c
            val i11 = first + (r + 1) * cols + c2
            tri(i00, i10, i11)
            tri(i00, i11, i01)
        }
    }

    /**
     * An ellipsoid, or with [e1]/[e2] below 1 a rounded box: [e1] squares it off top to bottom (along the local z
     * axis), [e2] around. [rot] turns it about its centre.
     *
     * [warp] reshapes it: it is given each point on the unit sphere and the point's place on the ellipsoid, and
     * returns where that point should go instead (a jaw narrower than the skull). [only] keeps just the part of the
     * surface whose unit-sphere points it accepts (hair over the top and back of a head, not the face). [tilt] turns
     * the grid the surface is made of without turning the shape, so that a cut made with [only] can follow a grid
     * line and come out smooth instead of stepped.
     */
    fun ellipsoid(
        c: Vec3, r: Vec3, m: Material, e1: Float = 1f, e2: Float = 1f, rot: Mat3 = Mat3.IDENTITY, lat: Int = 14, lon: Int = 22,
        warp: ((Vec3, Vec3) -> Vec3)? = null, only: ((Vec3) -> Boolean)? = null, tilt: Mat3? = null,
    ) {
        fun pw(x: Float, e: Float) = sign(x) * abs(x).pow(e)
        fun unit(i: Int, j: Int): Vec3 {
            val v = (-0.5f + i.toFloat() / lat) * PI.toFloat()
            val u = j.toFloat() / lon * 2f * PI.toFloat()
            val p = Vec3(cos(v) * cos(u), cos(v) * sin(u), sin(v))
            return if (tilt != null) tilt * p else p
        }
        grid(lat + 1, lon, wrap = true, m, keep = only?.let { f -> { i, j -> f(unit(i, j)) } }) { i, j ->
            val v = (-0.5f + i.toFloat() / lat) * PI.toFloat()
            val u = j.toFloat() / lon * 2f * PI.toFloat()
            val cv = cos(v); val sv = sin(v); val cu = cos(u); val su = sin(u)
            var local = Vec3(r.x * pw(cv, e1) * pw(cu, e2), r.y * pw(cv, e1) * pw(su, e2), r.z * pw(sv, e1))
            var normal = Vec3(pw(cv, 2f - e1) * pw(cu, 2f - e2) / r.x, pw(cv, 2f - e1) * pw(su, 2f - e2) / r.y, pw(sv, 2f - e1) / r.z)
            if (tilt != null) {
                // The same (plain) ellipsoid, but with its grid lines running around the tilted axis.
                val t = unit(i, j)
                local = Vec3(r.x * t.x, r.y * t.y, r.z * t.z)
                normal = Vec3(t.x / r.x, t.y / r.y, t.z / r.z)
            }
            if (warp != null) local = warp(unit(i, j), local)
            (c + rot * local) to (rot * normal)
        }
    }

    /** A rounded rod from [a] to [b], [ra] thick at one end and [rb] at the other. */
    fun capsule(a: Vec3, b: Vec3, ra: Float, m: Material, rb: Float = ra, seg: Int = 12) {
        val axis = (b - a).normalized()
        val side = (if (abs(axis.y) < 0.9f) Vec3.UP else Vec3(1f, 0f, 0f)).cross(axis).normalized()
        val up = axis.cross(side)
        val caps = 4
        val rows = caps * 2 + 2
        grid(rows, seg, wrap = true, m) { i, j ->
            val u = j.toFloat() / seg * 2f * PI.toFloat()
            val radial = side * cos(u) + up * sin(u)
            // Rows run from the tip of one rounded end, along the rod, to the tip of the other.
            val (centre, rad, lift) = when {
                i <= caps -> { val t = (1f - i.toFloat() / caps) * PI.toFloat() / 2f; Triple(a, ra, -sin(t)) }
                else -> { val t = ((i - caps - 1).toFloat() / caps) * PI.toFloat() / 2f; Triple(b, rb, sin(t)) }
            }
            val ring = sqrt(max(0f, 1f - lift * lift))
            val normal = radial * ring + axis * lift
            (centre + normal * rad) to normal
        }
    }

    /**
     * A shape turned on a lathe along the x axis: at each [profile] station (x, half-width in y, half-height in z)
     * the cross-section is an ellipse. The ends are closed. [rot] and [at] stand it somewhere else.
     */
    fun lathe(profile: List<Triple<Float, Float, Float>>, m: Material, seg: Int = 22, rot: Mat3 = Mat3.IDENTITY, at: Vec3 = Vec3.ZERO) {
        val first = fixedV.size
        val rows = profile.size
        for (r in 0 until rows) {
            val (x, ry, rz) = profile[r]
            // The slope of the outline tilts the normal forward or back.
            val prev = profile[max(0, r - 1)]
            val next = profile[min(rows - 1, r + 1)]
            val dx = (next.first - prev.first).coerceAtLeast(1e-4f)
            val slope = -((next.second + next.third) - (prev.second + prev.third)) / 2f / dx
            for (j in 0 until seg) {
                val u = j.toFloat() / seg * 2f * PI.toFloat()
                val ny = cos(u) / max(ry, 1e-3f)
                val nz = sin(u) / max(rz, 1e-3f)
                val len = sqrt(ny * ny + nz * nz)
                vertex(at + rot * Vec3(x, ry * cos(u), rz * sin(u)), rot * Vec3(slope, ny / len, nz / len), m)
            }
        }
        for (r in 0 until rows - 1) for (j in 0 until seg) {
            val j2 = (j + 1) % seg
            val a = first + r * seg + j; val b = first + r * seg + j2
            val c = first + (r + 1) * seg + j; val d = first + (r + 1) * seg + j2
            tri(a, c, d); tri(a, d, b)
        }
        for ((r, dir) in listOf(0 to -1f, rows - 1 to 1f)) {
            val centre = vertex(at + rot * Vec3(profile[r].first, 0f, 0f), rot * Vec3(dir, 0f, 0f), m)
            for (j in 0 until seg) tri(centre, first + r * seg + j, first + r * seg + (j + 1) % seg)
        }
    }

    /**
     * A flat rounded rectangle facing +z at height [z] (a circle when [corner] is the half-size), fading from [top]
     * to [bottom]. For screens and what is shown on them.
     */
    fun plate(cx: Float, cy: Float, z: Float, hw: Float, hh: Float, corner: Float, m: Material, top: Color = m.color, bottom: Color = top) {
        val up = Vec3(0f, 0f, 1f)
        fun colourAt(y: Float): Color {
            val k = ((y - (cy - hh)) / (2f * hh)).coerceIn(0f, 1f)
            return Color(bottom.red + (top.red - bottom.red) * k, bottom.green + (top.green - bottom.green) * k, bottom.blue + (top.blue - bottom.blue) * k)
        }
        val centre = vertex(Vec3(cx, cy, z), up, m, colourAt(cy))
        val rim = ArrayList<Int>()
        val steps = 7
        val corners = listOf(Triple(1f, 1f, 0f), Triple(-1f, 1f, 90f), Triple(-1f, -1f, 180f), Triple(1f, -1f, 270f))
        for ((sx, sy, start) in corners) for (k in 0..steps) {
            val ang = Math.toRadians((start + 90f * k / steps).toDouble())
            val x = cx + sx * (hw - corner) + corner * cos(ang).toFloat()
            val y = cy + sy * (hh - corner) + corner * sin(ang).toFloat()
            rim += vertex(Vec3(x, y, z), up, m, colourAt(y))
        }
        for (k in rim.indices) tri(centre, rim[k], rim[(k + 1) % rim.size])
    }

    /**
     * Adds a ready-made mesh (a scan): [pos] and [nrm] are x, y, z per vertex, [weights] one per vertex (see
     * [Mesh.weight]), [idx] three per triangle, counter-clockwise seen from outside.
     */
    fun raw(pos: FloatArray, nrm: FloatArray, weights: FloatArray, idx: IntArray, m: Material) {
        val first = fixedV.size
        for (i in weights.indices) {
            vertex(Vec3(pos[i * 3], pos[i * 3 + 1], pos[i * 3 + 2]), Vec3(nrm[i * 3], nrm[i * 3 + 1], nrm[i * 3 + 2]), m)
            fixedV[fixedV.size - 1] = weights[i]
        }
        var t = 0
        while (t < idx.size) {
            tris += first + idx[t]; tris += first + idx[t + 1]; tris += first + idx[t + 2]
            bias += layer
            t += 3
        }
    }

    fun build() = Mesh(
        pos.toFloatArray(), nrm.toFloatArray(), rgb.toFloatArray(), spec.toFloatArray(), shin.toFloatArray(), emis.toFloatArray(),
        fixedV.toFloatArray(), tris.toIntArray(), bias.toFloatArray(),
    )
}

/**
 * Draws a [Mesh]: turns it, lights every vertex (a key light from the upper left, a soft fill from the right, a
 * highlight, and a faint rim so edges read against a dark background), sorts the triangles back to front and hands
 * them to the canvas in one call with a colour per vertex, so the shading is smooth across each face.
 */
internal class MeshRenderer(private val mesh: Mesh) {
    private val n = mesh.vertexCount
    private val vx = FloatArray(n); private val vy = FloatArray(n); private val vz = FloatArray(n)
    private val sx = FloatArray(n); private val sy = FloatArray(n)
    private val argb = IntArray(n)
    private val keys = LongArray(mesh.triangleCount)
    private val outPos = FloatArray(mesh.triangleCount * 6)
    private val outCol = IntArray(mesh.triangleCount * 6) // twice what is used: some platform versions check for it
    private val paint = Paint().apply { isAntiAlias = true; style = Paint.Style.FILL }
    private val path = android.graphics.Path()

    /**
     * [rotation] turns the model, [view] is the camera's own turn, [lift] moves everything up or down; a view-space
     * point lands on screen at [cx] + x·s, [cy] − y·s with s = [scale]·[camDist]/([camDist] − z).
     */
    fun draw(d: DrawScope, rotation: Mat3, view: Mat3, lift: Float, cx: Float, cy: Float, scale: Float, camDist: Float) {
        val v = view.toFloatArray()
        val liftX = v[1] * lift; val liftY = v[4] * lift; val liftZ = v[7] * lift
        val pos = mesh.pos; val nrm = mesh.nrm; val rgb = mesh.rgb
        // One matrix per step of the way from not turned (0) to fully turned (LEVELS): a vertex takes the nearest.
        // Turning part of the way is a smaller turn about the same axis, so even a half-turned neck stays round.
        val steps = if (mesh.blended) LEVELS else 1
        if (steps == 1) {
            levels[0] = v
            levels[1] = (view * rotation).toFloatArray()
        } else {
            // A neck only turns so far: past that, the body has turned too. The shoulders take the part of the
            // heading beyond MAX_NECK_TURN and the neck the rest, so looking behind you never wrings the neck.
            val f = rotation * Vec3(0f, 0f, 1f)
            val heading = Math.toDegrees(kotlin.math.atan2(f.x.toDouble(), f.z.toDouble())).toFloat()
            val body = Mat3.rotY(heading - heading.coerceIn(-MAX_NECK_TURN, MAX_NECK_TURN))
            val neck = body.transposed() * rotation
            for (k in 0..steps) levels[k] = (view * body * partOf(neck, k.toFloat() / steps)).toFloatArray()
        }

        for (i in 0 until n) {
            val m = levels[(mesh.weight[i] * steps + 0.5f).toInt().coerceIn(0, steps)]
            val px = pos[i * 3]; val py = pos[i * 3 + 1]; val pz = pos[i * 3 + 2]
            val x = m[0] * px + m[1] * py + m[2] * pz + liftX
            val y = m[3] * px + m[4] * py + m[5] * pz + liftY
            val z = m[6] * px + m[7] * py + m[8] * pz + liftZ
            vx[i] = x; vy[i] = y; vz[i] = z
            val s = camDist / (camDist - z) * scale
            sx[i] = cx + x * s; sy[i] = cy - y * s

            val a = nrm[i * 3]; val b = nrm[i * 3 + 1]; val c = nrm[i * 3 + 2]
            val nx = m[0] * a + m[1] * b + m[2] * c
            val ny = m[3] * a + m[4] * b + m[5] * c
            val nz = m[6] * a + m[7] * b + m[8] * c

            val key = max(0f, nx * KEY_X + ny * KEY_Y + nz * KEY_Z)
            val fill = max(0f, nx * FILL_X + ny * FILL_Y + nz * FILL_Z)
            val half = max(0f, nx * HALF_X + ny * HALF_Y + nz * HALF_Z)
            val highlight = mesh.spec[i] * half.pow(mesh.shin[i])
            val rim = (1f - max(0f, nz)).let { it * it * it } * 0.22f * max(0f, ny * 0.6f + 0.6f)
            val e = mesh.emis[i]
            val lit = (AMBIENT + 0.78f * key + 0.22f * fill) * (1f - e) + e
            val r = rgb[i * 3] * lit + highlight + rim * 0.75f
            val g = rgb[i * 3 + 1] * lit + highlight + rim * 0.78f
            val bl = rgb[i * 3 + 2] * lit + highlight + rim
            argb[i] = (0xFF shl 24) or (channel(r) shl 16) or (channel(g) shl 8) or channel(bl)
        }

        // Keep the triangles that face the camera, nearest last.
        val tris = mesh.tris
        var count = 0
        for (t in 0 until mesh.triangleCount) {
            val a = tris[t * 3]; val b = tris[t * 3 + 1]; val c = tris[t * 3 + 2]
            val ux = vx[b] - vx[a]; val uy = vy[b] - vy[a]; val uz = vz[b] - vz[a]
            val wx = vx[c] - vx[a]; val wy = vy[c] - vy[a]; val wz = vz[c] - vz[a]
            val gx = uy * wz - uz * wy; val gy = uz * wx - ux * wz; val gz = ux * wy - uy * wx
            if (gx * -vx[a] + gy * -vy[a] + gz * (camDist - vz[a]) <= 0f) continue
            val depth = (vz[a] + vz[b] + vz[c]) / 3f + mesh.bias[t]
            keys[count++] = (((depth + 64f) * 4096f).toLong() shl 24) or t.toLong()
        }
        java.util.Arrays.sort(keys, 0, count)

        val canvas = d.drawContext.canvas.nativeCanvas
        if (Build.VERSION.SDK_INT >= 29) {
            for (k in 0 until count) {
                val t = (keys[k] and 0xFFFFFF).toInt()
                for (corner in 0 until 3) {
                    val i = tris[t * 3 + corner]
                    outPos[k * 6 + corner * 2] = sx[i]
                    outPos[k * 6 + corner * 2 + 1] = sy[i]
                    outCol[k * 3 + corner] = argb[i]
                }
            }
            paint.color = android.graphics.Color.WHITE
            canvas.drawVertices(android.graphics.Canvas.VertexMode.TRIANGLES, count * 6, outPos, 0, null, 0, outCol, 0, null, 0, 0, paint)
        } else {
            // Older phones can't draw shaded triangles on a hardware canvas: one flat colour per triangle instead.
            for (k in 0 until count) {
                val t = (keys[k] and 0xFFFFFF).toInt()
                val a = tris[t * 3]; val b = tris[t * 3 + 1]; val c = tris[t * 3 + 2]
                path.rewind()
                path.moveTo(sx[a], sy[a]); path.lineTo(sx[b], sy[b]); path.lineTo(sx[c], sy[c]); path.close()
                paint.color = mix(argb[a], argb[b], argb[c])
                canvas.drawPath(path, paint)
            }
        }
    }

    private val levels = Array(LEVELS + 1) { FloatArray(9) }

    /** [t] of the way through the turn [r] (0 = none, 1 = all of it), about the same axis. */
    private fun partOf(r: Mat3, t: Float): Mat3 {
        if (t >= 0.999f) return r
        if (t <= 0.001f) return Mat3.IDENTITY
        val m = r.toFloatArray()
        val cosA = ((m[0] + m[4] + m[8] - 1f) / 2f).coerceIn(-1f, 1f)
        val angle = kotlin.math.acos(cosA)
        if (angle < 1e-4f) return Mat3.IDENTITY
        val s = sin(angle)
        val axis = if (s > 1e-3f) {
            Vec3(m[7] - m[5], m[2] - m[6], m[3] - m[1]) * (1f / (2f * s))
        } else {
            // Half a turn: the axis is in the diagonal.
            Vec3(sqrt(max(0f, (m[0] + 1f) / 2f)), sqrt(max(0f, (m[4] + 1f) / 2f)), sqrt(max(0f, (m[8] + 1f) / 2f))).let { a ->
                Vec3(a.x, if (m[1] < 0f) -a.y else a.y, if (m[2] < 0f) -a.z else a.z)
            }
        }.normalized()
        val a = angle * t
        val c = cos(a); val sn = sin(a); val k = 1f - c
        val x = axis.x; val y = axis.y; val z = axis.z
        return Mat3(floatArrayOf(
            c + x * x * k, x * y * k - z * sn, x * z * k + y * sn,
            y * x * k + z * sn, c + y * y * k, y * z * k - x * sn,
            z * x * k - y * sn, z * y * k + x * sn, c + z * z * k,
        ))
    }

    private fun channel(x: Float) = (x.coerceIn(0f, 1f) * 255f + 0.5f).toInt()

    private fun mix(a: Int, b: Int, c: Int): Int {
        fun ch(shift: Int) = (((a shr shift) and 0xFF) + ((b shr shift) and 0xFF) + ((c shr shift) and 0xFF)) / 3
        return (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    private companion object {
        /** Steps between not turned and fully turned, for vertices that turn part of the way. */
        const val LEVELS = 24
        /** How far the head turns left or right before the shoulders turn with it, in degrees. */
        const val MAX_NECK_TURN = 60f
        const val AMBIENT = 0.30f
        // Directions in view space (x right, y up, z toward the viewer), unit length.
        const val KEY_X = -0.42f; const val KEY_Y = 0.74f; const val KEY_Z = 0.52f
        const val FILL_X = 0.80f; const val FILL_Y = 0.05f; const val FILL_Z = 0.60f
        // Halfway between the key light and the viewer: where highlights sit.
        const val HALF_X = -0.24f; const val HALF_Y = 0.42f; const val HALF_Z = 0.87f
    }
}
