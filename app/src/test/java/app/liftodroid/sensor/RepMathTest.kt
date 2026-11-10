package app.liftodroid.sensor

import app.liftodroid.sensor.engine.AngleFilter
import app.liftodroid.sensor.engine.CountingFilter
import app.liftodroid.sensor.engine.ExerciseProfile
import app.liftodroid.sensor.engine.MotionAxis
import app.liftodroid.sensor.engine.RepMath
import app.liftodroid.sensor.engine.RepSpan
import app.liftodroid.sensor.engine.RepTuning
import app.liftodroid.sensor.engine.SampleClock
import app.liftodroid.sensor.engine.SwingTracker
import app.liftodroid.sensor.engine.TurningPoint
import app.liftodroid.sensor.model.HeadMotionSample
import app.liftodroid.sensor.model.SensorSourceType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sin

/** Turning points of one signal over a whole synthetic stream, the way the tracker records them. */
internal fun pointsOf(samples: List<HeadMotionSample>, axis: MotionAxis): List<TurningPoint> {
    val filter = CountingFilter()
    val angle = AngleFilter()
    val tracker = SwingTracker(axis)
    var last = samples.first().timestampMs
    for (s in samples) {
        val dt = (s.timestampMs - last).coerceIn(1L, 250L)
        last = s.timestampMs
        filter.feed(s.verticalAccel, dt)
        val x = when (axis) {
            MotionAxis.VERTICAL -> filter.speed
            MotionAxis.PITCH -> angle.feed(s.pitchDeg, dt)
            MotionAxis.ROLL -> angle.feed(s.rollDeg, dt)
        }
        tracker.feed(s.timestampMs, x)
    }
    return tracker.points()
}

internal fun count(axis: MotionAxis = MotionAxis.VERTICAL, tuning: RepTuning = RepTuning(), script: Signal.() -> Unit): List<RepSpan> =
    RepMath.detect(listOf(pointsOf(Signal().apply(script).samples, axis)), axis, tuning)

/** A little sensor noise on every channel. */
internal fun List<HeadMotionSample>.noisy(accel: Float = 0.012f, deg: Float = 0.6f) = mapIndexed { i, s ->
    s.copy(
        verticalAccel = s.verticalAccel + accel * sin(i * 1.7f) + accel * 0.6f * sin(i * 0.37f),
        pitchDeg = s.pitchDeg + deg * sin(i * 0.9f),
        rollDeg = s.rollDeg + deg * sin(i * 1.3f),
    )
}

class RepMathTest {
    private val down = RepTuning(firstDir = -1)
    private val up = RepTuning(firstDir = 1)

    @Test fun `squats are counted one for one`() {
        assertEquals(5, count(tuning = down) { still(1000); repeat(5) { squatRep() } }.size)
    }

    @Test fun `standing still counts nothing, noise and all`() {
        val pts = pointsOf(Signal().apply { still(12_000) }.samples.noisy(), MotionAxis.VERTICAL)
        assertEquals(0, RepMath.detect(listOf(pts), MotionAxis.VERTICAL, RepTuning()).size)
    }

    @Test fun `noisy reps are counted the same as clean ones`() {
        val samples = Signal().apply { still(1000); repeat(6) { squatRep() } }.samples.noisy()
        assertEquals(6, RepMath.detect(listOf(pointsOf(samples, MotionAxis.VERTICAL)), MotionAxis.VERTICAL, down).size)
    }

    @Test fun `a rep that starts by going up is counted when told so`() {
        assertEquals(4, count(tuning = up) { still(1000); repeat(4) { upFirstRep() } }.size)
    }

    @Test fun `with no idea which way a rep starts, the first movement decides`() {
        assertEquals(4, count { still(1000); repeat(4) { upFirstRep() } }.size)
        assertEquals(4, count { still(1000); repeat(4) { squatRep() } }.size)
    }

    @Test fun `touch and go reps with no pause are counted`() {
        // Continuous: the speed is a plain sine wave, one cycle per rep.
        val samples = Signal().apply {
            still(1000)
            val n = 6 * 50
            for (i in 0 until n) {
                val w = 2f * Math.PI.toFloat() / 2f // 2 s per rep
                val tSec = i * 0.04f
                samples += HeadMotionSample(t, 0f, 0f, verticalAccel = -0.5f * w * kotlin.math.cos(w * tSec) / 9.80665f)
                t += 40
            }
            still(800)
        }.samples
        val reps = RepMath.detect(listOf(pointsOf(samples, MotionAxis.VERTICAL)), MotionAxis.VERTICAL, down)
        assertEquals(6, reps.size)
    }

    @Test fun `slow grinders at the end of a set still count`() {
        val reps = count(tuning = down) {
            still(1000)
            repeat(4) { squatRep() }
            physicalRep(ve = 0.4f, vc = 0.3f, downMs = 1300, upMs = 2200)
            physicalRep(ve = 0.4f, vc = 0.25f, downMs = 1400, upMs = 2800)
        }
        assertEquals(6, reps.size)
    }

    @Test fun `walking the bar out is not counted once there are real reps to compare with`() {
        val reps = count(tuning = down) { still(600); steps(4); still(1500); repeat(5) { squatRep() } }
        assertEquals(5, reps.size)
    }

    @Test fun `a quick twitch is not a rep`() {
        assertEquals(0, count { still(1000); physicalRep(0.5f, 0.5f, downMs = 120, upMs = 120); still(1500) }.size)
    }

    @Test fun `a rep that goes down and never comes back up is not counted`() {
        val reps = count(tuning = down) {
            still(1000); repeat(3) { squatRep() }
            physicalRep(ve = 0.5f, vc = 0.02f, downMs = 1000, upMs = 400); still(2500)
        }
        assertEquals(3, reps.size)
    }

    @Test fun `what was learned keeps small movements out from the very first rep`() {
        val script: Signal.() -> Unit = { still(600); steps(2); still(1500); squatRep() }
        assertTrue("with nothing learned the steps may pass", count(tuning = down, script = script).size >= 1)
        val learned = RepMath.median(count(tuning = down) { still(1000); repeat(5) { squatRep() } }.map { it.amp })
        assertEquals(1, count(tuning = down.copy(learnedAmp = learned), script = script).size)
    }

    @Test fun `strict wants a full rep, lenient takes a shallow one`() {
        val script: Signal.() -> Unit = { still(1000); repeat(4) { squatRep() }; squatRep(speed = 0.27f) }
        assertEquals(4, count(tuning = down.copy(strictness = 1.3f), script = script).size)
        assertEquals(5, count(tuning = down.copy(strictness = 0.75f), script = script).size)
    }

    @Test fun `reps seen only as a tilt are counted on the tilt signal and not on speed`() {
        val script: Signal.() -> Unit = { still(1000); repeat(5) { tiltRep(40f) } }
        assertEquals(5, count(MotionAxis.PITCH, script = script).size)
        assertEquals(0, count(MotionAxis.VERTICAL, script = script).size)
    }

    @Test fun `a nod is too quick and too small to be a tilt rep`() {
        assertEquals(0, count(MotionAxis.PITCH) { still(1000); nod(7f, 400); still(1000) }.size)
    }

    @Test fun `rotation across the 180 degree seam is one smooth movement`() {
        val f = AngleFilter(smoothMs = 1f)
        var v = 0f
        for (deg in listOf(170f, 175f, 179f, -177f, -172f, -168f)) v = f.feed(deg, 40)
        assertEquals(192f, v, 1f)
    }

    @Test fun `coarsening keeps the big swings and their moving time`() {
        val pts = listOf(
            TurningPoint(0, 0f, 0), TurningPoint(1000, -1f, 800), TurningPoint(1200, -0.9f, 100),
            TurningPoint(1500, -1.05f, 150), TurningPoint(2600, 0.1f, 900),
        )
        val coarse = RepMath.coarsen(pts, 0.5f)
        assertEquals(listOf(0f, -1.05f, 0.1f), coarse.map { it.value })
        assertEquals(1050L, coarse[1].activeMs)
        assertEquals(900L, coarse[2].activeMs)
        // The first movement out of rest is kept even when it is only half a swing.
        val fromRest = listOf(TurningPoint(0, 0f, 0), TurningPoint(900, -0.5f, 800), TurningPoint(1800, 0.55f, 800), TurningPoint(2700, -0.5f, 800))
        assertEquals(listOf(0f, -0.5f, 0.55f, -0.5f), RepMath.coarsen(fromRest, 0.9f).map { it.value })
    }

    @Test fun `regular reps score as more regular than ragged ones`() {
        fun reps(amps: List<Float>, gaps: List<Long>): List<RepSpan> {
            var t = 0L
            return amps.mapIndexed { i, a -> t += gaps[i]; RepSpan(t - 1000, t, a, 1000) }
        }
        val even = reps(listOf(1f, 1f, 1f, 1f), listOf(2000, 2000, 2000, 2000))
        val ragged = reps(listOf(1f, 0.4f, 1.6f, 0.7f), listOf(2000, 900, 4000, 1500))
        assertTrue(RepMath.regularity(even) > RepMath.regularity(ragged))
        assertEquals(2000f, RepMath.period(even), 1f)
    }

    // ------------------------------------------------------------------------------------------ profiles

    @Test fun `exercise names land on the right starting guess`() {
        fun p(n: String) = ExerciseProfile.forExercise(n)
        assertEquals(ExerciseProfile.SQUAT, p("Barbell Back Squat"))
        assertEquals(ExerciseProfile.LEG_MACHINE, p("Leg Press"))
        assertEquals(ExerciseProfile.LEG_MACHINE, p("Leg Extension"))
        assertEquals(ExerciseProfile.HINGE_FROM_TOP, p("Romanian Deadlift"))
        assertEquals(ExerciseProfile.DEADLIFT, p("Deadlift"))
        assertEquals(ExerciseProfile.BENCH, p("Bench Press"))
        assertEquals(ExerciseProfile.OVERHEAD, p("Overhead Press"))
        assertEquals(ExerciseProfile.ARM, p("Incline Dumbbell Curl"))
        assertEquals(ExerciseProfile.ARM, p("Overhead Triceps Extension"))
        assertEquals(ExerciseProfile.PULL_UP, p("Chin-up"))
        assertEquals(ExerciseProfile.PULLDOWN, p("Triceps Pushdown"))
        assertEquals(ExerciseProfile.ROW, p("Bent Over Row"))
        assertEquals(ExerciseProfile.GENERIC, p("Farmer's Carry"))
    }

    @Test fun `the starting sensor is the one that moves, if it is sending`() {
        val head = SensorSourceType.AIRPODS
        val wrist = SensorSourceType.BLUETOOTH_LE
        assertEquals(wrist, ExerciseProfile.BENCH.defaultChannel(setOf(head, wrist)).source)
        assertEquals(head, ExerciseProfile.BENCH.defaultChannel(setOf(head)).source)
        assertEquals(head, ExerciseProfile.SQUAT.defaultChannel(setOf(head, wrist)).source)
        assertEquals(head, ExerciseProfile.BENCH.defaultChannel(setOf(head, wrist), pin = head).source)
        assertEquals(MotionAxis.PITCH, ExerciseProfile.DEADLIFT.defaultChannel(setOf(head)).axis)
    }

    // ------------------------------------------------------------------------------------------ sample clock

    @Test fun `samples that arrive in bursts are spread out evenly`() {
        val clock = SampleClock()
        val stamps = ArrayList<Long>()
        // 25 Hz, five samples to a packet: a packet every 200 ms.
        for (packet in 0 until 60) repeat(5) { stamps += clock.stamp(10_000L + packet * 200L) }
        assertEquals(40f, clock.period, 3f)
        val late = stamps.drop(150)
        val gaps = late.zipWithNext { a, b -> b - a }
        assertTrue("never backwards: $gaps", gaps.all { it >= 1 })
        assertTrue("no pile-ups once settled: $gaps", gaps.count { abs(it - 40) <= 12 } >= gaps.size * 9 / 10)
        assertTrue("never ahead of the wall clock", stamps.last() <= 10_000L + 59 * 200L)
    }
}
