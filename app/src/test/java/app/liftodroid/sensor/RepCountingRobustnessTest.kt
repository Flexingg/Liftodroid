package app.liftodroid.sensor

import app.liftodroid.sensor.engine.ChannelId
import app.liftodroid.sensor.engine.ExerciseMotionModel
import app.liftodroid.sensor.engine.ExerciseProfile
import app.liftodroid.sensor.engine.MotionAxis
import app.liftodroid.sensor.engine.RepLearner
import app.liftodroid.sensor.engine.RepMath
import app.liftodroid.sensor.engine.RepTuning
import app.liftodroid.sensor.engine.SetRecording
import app.liftodroid.sensor.model.HeadMotionSample
import app.liftodroid.sensor.model.SensorSourceType
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * Randomised sets that look more like a gym than a test bench: reps of uneven depth and tempo that slow towards the
 * end, pauses, a walkout before and a re-rack after, sensor noise, a constant offset, and gravity leaking into the
 * vertical axis as the head tips forward. The counter has to get most sets exactly right from scratch, and nearly
 * all of them once it has learned the lift.
 */
class RepCountingRobustnessTest {
    private val head = SensorSourceType.AIRPODS
    private val wrist = SensorSourceType.BLUETOOTH_LE

    /** One body part moving: position in metres (up positive) and a tilt in degrees, sampled into what a sensor reports. */
    private class Body(val rnd: Random, val hz: Int, val source: SensorSourceType) {
        val out = ArrayList<HeadMotionSample>()
        var t = 1000L
        private var z = 0.0
        private var prevZ = 0.0
        private var prevPrevZ = 0.0
        private var tilt = 0.0
        private val dt = 1.0 / hz
        private val offset = rnd.nextDouble(-0.03, 0.03) // constant sensor bias, in g
        private var n = 0

        private fun emit() {
            val acc = (z - 2 * prevZ + prevPrevZ) / (dt * dt) / 9.80665
            prevPrevZ = prevZ; prevZ = z
            // Tipping the head forward takes a little of gravity off the vertical axis.
            val leak = cos(Math.toRadians(tilt)) - 1.0
            val noise = (rnd.nextDouble() - 0.5) * 0.03 + 0.008 * sin(n * 0.11)
            out += HeadMotionSample(
                timestampMs = t,
                pitchDeg = (-tilt + (rnd.nextDouble() - 0.5) * 1.5).toFloat(),
                yawDeg = ((rnd.nextDouble() - 0.5) * 2.0).toFloat(),
                rollDeg = ((rnd.nextDouble() - 0.5) * 1.5).toFloat(),
                verticalAccel = (acc + leak + offset + noise).toFloat(),
                source = source,
            )
            t += (1000 / hz).toLong()
            n++
        }

        fun hold(sec: Double) { repeat((sec * hz).toInt()) { emit() } }

        /** Move to [toZ] and [toTilt] over [sec], smoothly (minimum jerk). */
        fun move(toZ: Double, toTilt: Double, sec: Double) {
            val steps = (sec * hz).toInt().coerceAtLeast(2)
            val z0 = z; val t0 = tilt
            for (i in 1..steps) {
                val s = i.toDouble() / steps
                val k = 10 * s * s * s - 15 * s * s * s * s + 6 * s * s * s * s * s
                z = z0 + (toZ - z0) * k
                tilt = t0 + (toTilt - t0) * k
                emit()
            }
        }

        fun steps(count: Int) = repeat(count) {
            move(0.015 + rnd.nextDouble() * 0.01, 0.0, 0.22); move(0.0, 0.0, 0.22); hold(rnd.nextDouble(0.05, 0.25))
        }
    }

    private class Lift(
        val name: String,
        /** Metres the head travels, and degrees it tips, at the far end of a rep. */
        val headTravel: Double, val headTilt: Double,
        val wristTravel: Double,
        val downFirst: Boolean,
        val walkout: Boolean,
    )

    private val squat = Lift("Squat", headTravel = -0.45, headTilt = 25.0, wristTravel = -0.42, downFirst = true, walkout = true)
    private val bench = Lift("Bench Press", headTravel = 0.0, headTilt = 0.0, wristTravel = -0.35, downFirst = true, walkout = false)
    private val deadlift = Lift("Deadlift", headTravel = 0.35, headTilt = -35.0, wristTravel = 0.55, downFirst = false, walkout = false)
    private val curl = Lift("Bicep Curl", headTravel = 0.0, headTilt = 0.0, wristTravel = 0.5, downFirst = false, walkout = false)
    private val pullUp = Lift("Pull-up", headTravel = 0.5, headTilt = 0.0, wristTravel = 0.0, downFirst = false, walkout = false)

    /** One set: both sensors' samples, and the reps really done. */
    private fun simulate(lift: Lift, reps: Int, rnd: Random): Pair<List<HeadMotionSample>, List<HeadMotionSample>> {
        val h = Body(rnd, 25, head)
        val w = Body(rnd, 25, wrist)
        fun both(block: Body.() -> Unit) { h.block(); w.block() }
        both { hold(1.2) }
        if (lift.walkout) { h.steps(rnd.nextInt(2, 5)); w.hold((h.t - w.t) / 1000.0) }
        both { hold(rnd.nextDouble(0.6, 1.5)) }
        for (i in 0 until reps) {
            val fatigue = 1.0 + 0.9 * (i.toDouble() / reps).let { it * it } * rnd.nextDouble(0.5, 1.5)
            val depth = rnd.nextDouble(0.82, 1.08)
            val out = rnd.nextDouble(0.8, 1.4) * (if (lift.downFirst) 1.0 else fatigue)
            val back = rnd.nextDouble(0.7, 1.2) * (if (lift.downFirst) fatigue else 1.0)
            val pauseFar = if (rnd.nextInt(4) == 0) rnd.nextDouble(0.3, 0.9) else rnd.nextDouble(0.0, 0.2)
            val pauseNear = rnd.nextDouble(0.25, 1.6)
            h.move(lift.headTravel * depth, lift.headTilt * depth, out); w.move(lift.wristTravel * depth, 0.0, out)
            both { hold(pauseFar) }
            h.move(0.0, 0.0, back); w.move(0.0, 0.0, back)
            both { hold(pauseNear) }
        }
        if (lift.walkout) { h.steps(rnd.nextInt(1, 3)); w.hold((h.t - w.t) / 1000.0) }
        both { hold(0.8) }
        return h.out to w.out
    }

    private fun record(h: List<HeadMotionSample>, w: List<HeadMotionSample>): SetRecording = buildMap {
        for ((src, samples) in listOf(head to h, wrist to w)) for (axis in MotionAxis.entries) put(ChannelId(src, axis), listOf(pointsOf(samples, axis)))
    }

    private fun countWith(model: ExerciseMotionModel?, profile: ExerciseProfile, rec: SetRecording): Pair<ChannelId, Int> {
        fun reps(id: ChannelId): List<app.liftodroid.sensor.engine.RepSpan> {
            val cm = model?.channels?.get(id.key)
            val tuning = RepTuning(
                firstDir = cm?.firstDir?.takeIf { it != 0 } ?: profile.firstDirFor(id),
                frac = cm?.frac ?: RepTuning.DEFAULT_FRAC,
                learnedAmp = cm?.amp?.takeIf { it > 0f },
                minActiveMs = profile.minActiveMs,
            )
            return RepMath.detect(rec.getValue(id), id.axis, tuning)
        }
        // As the tracker does it: the learned signal, or the first guess corrected by what plainly moves.
        val learned = model?.activeChannel
        val id = learned ?: RepMath.pickUnlearned(rec.keys.associateWith(::reps), profile.defaultChannel(setOf(head, wrist), model?.pinned))
        return id to reps(id).size
    }

    private class Score(var sets: Int = 0, var exact: Int = 0, var within1: Int = 0, var absErr: Int = 0) {
        fun add(detected: Int, truth: Int) {
            sets++; if (detected == truth) exact++; if (abs(detected - truth) <= 1) within1++; absErr += abs(detected - truth)
        }
        val exactPct get() = exact * 100 / sets
        val within1Pct get() = within1 * 100 / sets
        override fun toString() = "$exactPct% exact, $within1Pct% within one, mean miss ${"%.2f".format(absErr.toDouble() / sets)} (n=$sets)"
    }

    /** A lifter doing [sets] sets of [lift], logging the truth each time: how the counter does early on and once trained. */
    private fun career(lift: Lift, sets: Int, lifters: Int, seed: Int): Triple<Score, Score, String> {
        val early = Score()
        val trained = Score()
        var lastChannel = ""
        for (lifter in 0 until lifters) {
            val rnd = Random(seed * 1000 + lifter)
            val profile = ExerciseProfile.forExercise(lift.name)
            var model: ExerciseMotionModel? = null
            for (s in 0 until sets) {
                val truth = rnd.nextInt(3, 13)
                val (h, w) = simulate(lift, truth, rnd)
                val rec = record(h, w)
                val (id, detected) = countWith(model, profile, rec)
                (if (s < 3) early else trained).add(detected, truth)
                val r = RepLearner.learn(model ?: ExerciseMotionModel(lift.name), rec, id, detected, truth, 1f, profile::firstDirFor, s.toLong())
                model = r.model
                lastChannel = model.active.orEmpty()
            }
        }
        return Triple(early, trained, lastChannel)
    }

    @Test fun `realistic sets are counted well from scratch and better once learned`() {
        val report = StringBuilder()
        var ok = true
        for (lift in listOf(squat, bench, deadlift, curl, pullUp)) {
            val (early, trained, channel) = career(lift, sets = 12, lifters = 25, seed = lift.name.hashCode() and 0xfff)
            report.appendLine("${lift.name.padEnd(12)} first 3 sets: $early")
            report.appendLine("${"".padEnd(12)} after that:  $trained   -> counts on $channel")
            if (trained.exactPct < 85 || trained.within1Pct < 97 || early.within1Pct < 80) ok = false
        }
        println(report)
        assertTrue(report.toString(), ok)
    }
}
