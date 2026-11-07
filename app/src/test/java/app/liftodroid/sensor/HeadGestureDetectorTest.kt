package app.liftodroid.sensor

import app.liftodroid.sensor.engine.GestureEvent
import app.liftodroid.sensor.engine.GestureSensitivity
import app.liftodroid.sensor.engine.GestureStrength
import app.liftodroid.sensor.engine.HeadGesture
import app.liftodroid.sensor.engine.HeadGestureDetector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HeadGestureDetectorTest {
    private fun run(
        signal: Signal,
        strength: GestureStrength = GestureStrength.DOUBLE,
        sensitivity: GestureSensitivity = GestureSensitivity.NORMAL,
    ): List<GestureEvent> {
        val d = HeadGestureDetector(strength, sensitivity)
        return signal.samples.mapNotNull(d::process)
    }

    private fun nods(count: Int, amp: Float = 15f, gapMs: Long = 120L) = Signal().apply {
        still(800)
        repeat(count) { nod(amp); still(gapMs) }
        still(1000)
    }

    @Test fun `one nod fires in single mode and not in double mode`() {
        assertEquals(listOf(HeadGesture.NOD), run(nods(1), GestureStrength.SINGLE).map { it.gesture })
        assertTrue(run(nods(1), GestureStrength.DOUBLE).isEmpty())
    }

    @Test fun `two nods fire in double mode, once`() {
        val e = run(nods(2), GestureStrength.DOUBLE)
        assertEquals(listOf(HeadGesture.NOD), e.map { it.gesture })
        assertTrue(e.single().endMs > e.single().startMs)
    }

    @Test fun `a shake is a shake, in single and double`() {
        val one = Signal().apply { still(800); shake(20f, cycles = 1f); still(1000) }
        assertEquals(listOf(HeadGesture.SHAKE), run(one, GestureStrength.SINGLE).map { it.gesture })
        assertTrue(run(one, GestureStrength.DOUBLE).isEmpty())
        val two = Signal().apply { still(800); shake(20f, cycles = 2f); still(1000) }
        assertEquals(listOf(HeadGesture.SHAKE), run(two, GestureStrength.DOUBLE).map { it.gesture })
    }

    @Test fun `a nod is never a shake and a shake is never a nod`() {
        val n = run(nods(2), GestureStrength.SINGLE)
        assertTrue(n.all { it.gesture == HeadGesture.NOD })
        val s = run(Signal().apply { still(800); shake(20f, 2f); still(800) }, GestureStrength.SINGLE)
        assertTrue(s.all { it.gesture == HeadGesture.SHAKE })
    }

    @Test fun `looking down at the phone is not a nod`() {
        val s = Signal().apply { still(800); glance(25f, 1800); still(800) }
        assertTrue(run(s, GestureStrength.SINGLE).isEmpty())
    }

    @Test fun `the slow head movement of a squat is ignored`() {
        val s = Signal().apply { still(800); sway(8f, 2000, 5); still(800) }
        assertTrue(run(s, GestureStrength.SINGLE).isEmpty())
    }

    @Test fun `a diagonal wobble is neither a nod nor a shake`() {
        val s = Signal().apply { still(800); nod(15f, yawAlong = 15f); nod(15f, yawAlong = 15f); still(800) }
        assertTrue(run(s, GestureStrength.SINGLE).isEmpty())
    }

    @Test fun `a repeat inside the cooldown is swallowed`() {
        val s = Signal().apply { still(800); nod(15f); still(100); nod(15f); still(100); nod(15f); still(1000) }
        assertEquals(1, run(s, GestureStrength.SINGLE).size)
    }

    @Test fun `a shake across the plus-minus 180 yaw wrap still counts`() {
        val s = Signal().apply { still(800, yaw = 175f); shake(20f, 1f, centre = 175f); still(800, yaw = 175f) }
        assertEquals(listOf(HeadGesture.SHAKE), run(s, GestureStrength.SINGLE).map { it.gesture })
    }

    @Test fun `sensitivity decides whether a small nod counts`() {
        fun small() = nods(1, amp = 7f)
        assertTrue(run(small(), GestureStrength.SINGLE, GestureSensitivity.LOW).isEmpty())
        assertTrue(run(small(), GestureStrength.SINGLE, GestureSensitivity.NORMAL).isEmpty())
        assertNotNull(run(small(), GestureStrength.SINGLE, GestureSensitivity.HIGH).firstOrNull())
        assertNotNull(run(nods(1, amp = 22f), GestureStrength.SINGLE, GestureSensitivity.LOW).firstOrNull())
    }

    @Test fun `a normal nod of 10 to 22 degrees is caught at any normal speed`() {
        for (amp in listOf(10f, 12f, 15f, 22f)) for (ms in listOf(300L, 500L, 700L)) {
            val s = Signal().apply { still(800); nod(amp, ms); still(1000) }
            assertEquals("nod $amp° over $ms ms", listOf(HeadGesture.NOD), run(s, GestureStrength.SINGLE).map { it.gesture })
        }
    }

    @Test fun `slow looks, slow squat sway and jitter never fire, in either mode`() {
        for (strength in GestureStrength.entries) {
            for (sig in listOf(
                Signal().apply { still(800); glance(25f, 1800); still(800) },
                Signal().apply { still(800); sway(8f, 2000, 5); still(800) },
                Signal().apply { still(800); sway(15f, 1600, 5); still(800) },
                Signal().apply { still(800); sway(2f, 300, 8); still(800) },
            )) assertTrue(run(sig, strength).isEmpty())
        }
    }

    @Test fun `rapid repeated head tilting is, by nature, indistinguishable from nodding`() {
        // Documented limit: speed reps that tilt the head a lot look like a nod, which is why Shake is the default stop.
        val s = Signal().apply { still(800); sway(15f, 1000, 5); still(800) }
        assertTrue(run(s, GestureStrength.DOUBLE).all { it.gesture == HeadGesture.NOD })
    }

    @Test fun `two separate nods a second apart are not a double nod`() {
        val s = Signal().apply { still(800); nod(15f); still(1200); nod(15f); still(1000) }
        assertTrue(run(s, GestureStrength.DOUBLE).isEmpty())
    }

    @Test fun `a stalled stream does not join two half gestures`() {
        val d = HeadGestureDetector(GestureStrength.SINGLE)
        val a = Signal().apply { still(400); nod(15f, 500) }.samples
        // Cut the second half and resume a second later.
        val half = a.take(a.size / 2 + 3)
        val rest = a.drop(a.size / 2 + 3).map { it.copy(timestampMs = it.timestampMs + 1500) }
        assertNull((half + rest).mapNotNull(d::process).firstOrNull())
    }
}
