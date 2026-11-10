package app.liftodroid.sensor.engine

import app.liftodroid.sensor.model.SensorSourceType
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

/**
 * One motion signal a sensor gives us that rises and falls once per rep.
 *
 * @param noise the smallest reversal that counts as a turning point at all (sensor jitter is below it).
 * @param floor the smallest swing a rep may have before anything has been learned about the lift.
 * @param activeRate how fast the signal must change (units per second) to count as "moving".
 */
enum class MotionAxis(
    val key: String,
    val label: String,
    val unit: String,
    val noise: Float,
    val floor: Float,
    val activeRate: Float,
) {
    /** Vertical speed, integrated from acceleration (m/s, up positive). */
    VERTICAL("v", "up/down", "m/s", noise = 0.03f, floor = 0.14f, activeRate = 0.20f),
    /** Forward/back tilt of the head, or of the forearm against gravity (degrees). */
    PITCH("p", "tilt", "°", noise = 2f, floor = 9f, activeRate = 5f),
    /** Sideways tilt of the head, or rotation of the wrist (degrees). */
    ROLL("r", "rotation", "°", noise = 2.5f, floor = 12f, activeRate = 5f);

    companion object {
        fun fromKey(k: String?) = entries.firstOrNull { it.key == k }
    }
}

/** One signal of one sensor: what the rep counter can listen to. */
data class ChannelId(val source: SensorSourceType, val axis: MotionAxis) {
    val key: String get() = "${source.id}:${axis.key}"

    companion object {
        fun fromKey(k: String?): ChannelId? {
            val parts = k?.split(':') ?: return null
            if (parts.size != 2) return null
            val src = SensorSourceType.entries.firstOrNull { it.id == parts[0] } ?: return null
            val axis = MotionAxis.fromKey(parts[1]) ?: return null
            return ChannelId(src, axis)
        }
    }
}

/** A place where the signal turned around. [activeMs] is how long it was really moving on the way here. */
data class TurningPoint(val tMs: Long, val value: Float, val activeMs: Long)

/** The signal travelling from one turning point to the next. [dir] is +1 rising, -1 falling. */
data class Swing(val dir: Int, val startMs: Long, val endMs: Long, val amp: Float, val activeMs: Long, val from: Float = 0f, val to: Float = 0f)

/** One counted rep: a swing away and the swing back. [amp] is the size of the swing back, in the axis' unit. */
data class RepSpan(val startMs: Long, val endMs: Long, val amp: Float, val activeMs: Long)

/**
 * Reduces a live signal to its turning points, as it arrives. Everything the rep counter and the learner need from
 * a set is this short list, so a whole set can be re-counted with other settings in microseconds, long after the
 * samples are gone.
 */
class SwingTracker(private val axis: MotionAxis) {
    private val pts = ArrayList<TurningPoint>()
    private var has = false
    private var dir = 0
    private var ext = 0f
    private var extT = 0L
    private var lastX = 0f
    private var lastT = 0L
    /** Moving time since the last confirmed turning point, and how much of it had passed at the running extreme. */
    private var active = 0L
    private var activeAtExt = 0L

    val isEmpty: Boolean get() = !has

    /** +1 while the signal is rising, -1 while falling, 0 before it has moved. */
    val direction: Int get() = dir

    fun feed(tMs: Long, x: Float) {
        if (!has) {
            has = true
            lastX = x; lastT = tMs
            pts += TurningPoint(tMs, x, 0L)
            return
        }
        val dt = (tMs - lastT).coerceIn(0L, 250L)
        if (dt > 0 && abs(x - lastX) / (dt / 1000f) > axis.activeRate) active += dt
        lastX = x; lastT = tMs

        when (dir) {
            0 -> {
                val origin = pts[0].value
                if (abs(x - origin) >= axis.noise) {
                    dir = if (x > origin) 1 else -1
                    ext = x; extT = tMs; activeAtExt = active
                }
            }
            else -> {
                if ((x - ext) * dir >= 0f) {
                    ext = x; extT = tMs; activeAtExt = active
                } else if ((ext - x) * dir >= axis.noise) {
                    pts += TurningPoint(extT, ext, activeAtExt)
                    active -= activeAtExt
                    dir = -dir
                    ext = x; extT = tMs; activeAtExt = active
                }
            }
        }
    }

    /**
     * The turning points so far, ending with the extreme the signal is heading away from or still pushing (so a rep
     * counts the moment its return is far enough, not when the next rep begins). [untilMs] cuts the tail off.
     */
    fun points(untilMs: Long = Long.MAX_VALUE): List<TurningPoint> {
        if (!has) return emptyList()
        val out = ArrayList<TurningPoint>(pts.size + 1)
        for (p in pts) if (p.tMs <= untilMs) out += p
        if (dir != 0 && extT <= untilMs) out += TurningPoint(extT, ext, activeAtExt)
        return out
    }
}

/** How to turn swings into reps. */
data class RepRules(
    val minSwing: Float,
    /** Which way a rep starts: -1 down first (squat, bench), +1 up first (deadlift, press), 0 whichever comes first. */
    val firstDir: Int,
    /** The way back must cover at least this share of the way out. */
    val balance: Float = 0.65f,
    /**
     * True for a signal that rests at zero and goes one way then the other within a rep (speed): the way back must
     * then carry on through zero, rather than be measured against the way out. On speed the way out starts from the
     * previous rep's push, so a slow grind after a fast rep would look "unbalanced" though it is a full rep; and
     * merely stopping at the bottom brings speed back to zero without anything having come back up.
     */
    val throughZero: Boolean = false,
    val minActiveMs: Long = 450L,
    val maxActiveMs: Long = 14_000L,
)

/** What the counter knows about the lift when it counts. */
data class RepTuning(
    val firstDir: Int = 0,
    /** A rep's swing must be at least this share of a typical rep's. */
    val frac: Float = DEFAULT_FRAC,
    /** The typical swing learned from earlier sets, if any. */
    val learnedAmp: Float? = null,
    /** Scales how big a movement must be: below 1 is more lenient, above 1 stricter. */
    val strictness: Float = 1f,
    val minActiveMs: Long = 450L,
) {
    companion object {
        const val DEFAULT_FRAC = 0.45f
    }
}

object RepMath {
    /** How much of a swing the first movement out of rest must be to start a rep. */
    private const val ORIGIN_SHARE = 0.35f
    /** How far past zero the way back must go, as a share of how far from zero it started. */
    private const val THROUGH_SHARE = 0.33f

    /**
     * Drops every reversal smaller than [minSwing]: what is left alternates between highs and lows that are at least
     * that far apart (the last point may be closer: it's still in progress).
     */
    fun coarsen(pts: List<TurningPoint>, minSwing: Float): List<TurningPoint> {
        if (pts.size < 2) return pts
        val cum = LongArray(pts.size)
        var acc = 0L
        for (i in pts.indices) { acc += pts[i].activeMs; cum[i] = acc }

        val out = ArrayList<TurningPoint>()
        var lastIdx = 0
        fun emit(i: Int) {
            out += TurningPoint(pts[i].tMs, pts[i].value, if (out.isEmpty()) 0L else cum[i] - cum[lastIdx])
            lastIdx = i
        }

        var dir = 0
        var lo = 0
        var hi = 0
        var ext = 0
        for (i in 1 until pts.size) {
            val v = pts[i].value
            if (dir == 0) {
                if (v > pts[hi].value) hi = i
                if (v < pts[lo].value) lo = i
                if (pts[hi].value - pts[lo].value >= minSwing) {
                    val first = minOf(lo, hi)
                    // Counting starts from rest. A first movement away from rest that is a fair part of a swing is
                    // the start of the first rep, even if it is smaller than the swings between later reps (on the
                    // speed signal it is half the size: rest to full speed, not full speed one way to the other).
                    if (first > 0 && abs(pts[first].value - pts[0].value) >= ORIGIN_SHARE * minSwing) emit(0)
                    emit(first)
                    if (lo < hi) { dir = 1; ext = hi } else { dir = -1; ext = lo }
                }
            } else if ((v - pts[ext].value) * dir >= 0f) {
                ext = i
            } else if ((pts[ext].value - v) * dir >= minSwing) {
                emit(ext)
                dir = -dir
                ext = i
            }
        }
        if (dir != 0) emit(ext)
        return out
    }

    fun swings(pts: List<TurningPoint>): List<Swing> {
        if (pts.size < 2) return emptyList()
        val out = ArrayList<Swing>(pts.size - 1)
        for (i in 1 until pts.size) {
            val a = pts[i - 1]
            val b = pts[i]
            out += Swing(if (b.value >= a.value) 1 else -1, a.tMs, b.tMs, abs(b.value - a.value), b.activeMs, a.value, b.value)
        }
        return out
    }

    /**
     * A rep is a swing in the starting direction followed by enough of a swing back. The swing back is what sizes
     * the rep: it runs between the rep's own two extremes, so it is the same size for the first rep out of a
     * standstill as for the ones in the middle of the set.
     */
    fun pair(swings: List<Swing>, rules: RepRules): List<RepSpan> {
        if (swings.isEmpty()) return emptyList()
        val first = if (rules.firstDir != 0) rules.firstDir else swings[0].dir
        val out = ArrayList<RepSpan>()
        var i = 0
        while (i < swings.size - 1) {
            val a = swings[i]
            val b = swings[i + 1]
            if (a.dir != first) { i++; continue }
            val active = a.activeMs + b.activeMs
            val back = if (rules.throughZero) {
                b.amp >= rules.minSwing && b.to * b.dir > 0f && abs(b.to) >= THROUGH_SHARE * abs(b.from)
            } else {
                b.amp >= max(rules.minSwing, rules.balance * a.amp)
            }
            if (back && active in rules.minActiveMs..rules.maxActiveMs) {
                out += RepSpan(a.startMs, b.endMs, b.amp, active)
                i += 2
            } else {
                i++
            }
        }
        return out
    }

    /**
     * Counts the reps in one set, given as one list of turning points per stretch of counting (a set that was
     * stopped and picked up again has two).
     *
     * Two passes: the first finds anything that could be a rep; the second keeps only those that are a fair share
     * ([RepTuning.frac]) of a typical rep, where "typical" is what earlier sets taught, blended with this set's own
     * median once it has three reps to go by. So a walkout, a re-grip or a half-hearted wobble drops out as soon as
     * there are real reps to compare it with.
     */
    fun detect(segments: List<List<TurningPoint>>, axis: MotionAxis, t: RepTuning): List<RepSpan> {
        val floor = axis.floor * t.strictness
        fun run(minSwing: Float): List<RepSpan> = segments.flatMap { pts ->
            pair(swings(coarsen(pts, minSwing)), RepRules(minSwing, t.firstDir, minActiveMs = t.minActiveMs, throughZero = axis == MotionAxis.VERTICAL))
        }

        val rough = run(floor)
        val own = if (rough.size >= 3) median(rough.map { it.amp }) else null
        val ref = when {
            t.learnedAmp != null && own != null -> 0.5f * t.learnedAmp + 0.5f * own
            else -> t.learnedAmp ?: own
        } ?: return rough
        val min = max(floor, t.frac * t.strictness * ref)
        if (min <= floor) return rough
        val fine = run(min)
        // What was learned no longer fits (lighter variation, sensor worn differently): trust this set instead.
        if (fine.isEmpty() && own != null) return run(max(floor, t.frac * t.strictness * own))
        return fine
    }

    fun median(values: List<Float>): Float {
        if (values.isEmpty()) return 0f
        val s = values.sorted()
        val m = s.size / 2
        return if (s.size % 2 == 1) s[m] else (s[m - 1] + s[m]) / 2f
    }

    /** Typical time from one rep to the next, in ms (0 with fewer than two reps). */
    fun period(reps: List<RepSpan>): Float {
        if (reps.size < 2) return 0f
        return median((1 until reps.size).map { (reps[it].endMs - reps[it - 1].endMs).toFloat() })
    }

    /** 1 when every rep looks like every other (same size, same rhythm), falling towards 0 as they scatter. */
    fun regularity(reps: List<RepSpan>): Float {
        if (reps.size < 2) return 0.5f
        val cvAmp = cv(reps.map { it.amp })
        val gaps = (1 until reps.size).map { (reps[it].endMs - reps[it - 1].endMs).toFloat() }
        val cvGap = if (gaps.size >= 2) cv(gaps) else 0f
        return 1f / (1f + cvAmp + cvGap)
    }

    private fun cv(values: List<Float>): Float {
        val mean = values.average().toFloat()
        if (mean <= 1e-6f) return 0f
        var v = 0f
        for (x in values) v += (x - mean) * (x - mean)
        return sqrt(v / values.size) / mean
    }

    /**
     * With nothing learned about a lift yet, which signal looks most like someone doing reps? Given what every
     * signal counts so far, stay on [current] unless another is plainly better: it sees reps where the current one
     * sees none, or it sees a steady run of them while the current one's are ragged.
     */
    fun pickUnlearned(counts: Map<ChannelId, List<RepSpan>>, current: ChannelId, allowed: (ChannelId) -> Boolean = { true }): ChannelId {
        val mine = counts[current].orEmpty()
        val others = counts.filter { (id, reps) -> id != current && allowed(id) && reps.size >= 2 }
        if (others.isEmpty()) return current
        if (mine.isEmpty()) return others.maxBy { (_, reps) -> reps.size * regularity(reps) }.key
        val best = others.filter { it.value.size >= 3 }.maxByOrNull { regularity(it.value) } ?: return current
        return if (regularity(best.value) > regularity(mine) + STEADIER_BY) best.key else current
    }

    private const val STEADIER_BY = 0.15f
}
