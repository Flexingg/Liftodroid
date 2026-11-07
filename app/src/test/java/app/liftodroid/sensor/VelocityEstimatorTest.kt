package app.liftodroid.sensor

import app.liftodroid.sensor.engine.ConcentricLobes
import app.liftodroid.sensor.engine.Lobe
import app.liftodroid.sensor.engine.VelocityEstimator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class VelocityEstimatorTest {
    private fun rep(ve: Float = 0.5f, vc: Float = 0.6f) = Signal().apply { still(1000); physicalRep(ve, vc) }.samples

    @Test fun `the live trace follows a rep and settles back to zero`() {
        val est = VelocityEstimator()
        val v = rep().map { it to est.process(it) }
        val min = v.minOf { it.second }
        val max = v.maxOf { it.second }
        assertEquals("down speed", -0.5f, min, 0.2f)
        assertEquals("up speed", 0.6f, max, 0.2f)
        assertTrue("goes down first, then up", v.indexOfFirst { it.second == min } < v.indexOfFirst { it.second == max })
        assertEquals("at rest afterwards", 0f, est.velocity, 0.05f)
    }

    @Test fun `a constant sensor offset does not run away`() {
        val est = VelocityEstimator()
        val s = Signal().apply { repeat(200) { still(40); } }.samples.map { it.copy(verticalAccel = 0.03f) }
        s.forEach(est::process)
        assertTrue("v=${est.velocity}", abs(est.velocity) < 0.1f)
    }

    @Test fun `drift between reps is cleared by stillness`() {
        val est = VelocityEstimator()
        val s = Signal().apply { still(500); physicalRep(); still(1500); physicalRep(); still(1500) }.samples
        s.forEach(est::process)
        assertEquals(0f, est.velocity, 0.02f)
    }

    private fun lobesOf(samples: List<app.liftodroid.sensor.model.HeadMotionSample>): List<Lobe> {
        val est = VelocityEstimator()
        val finder = ConcentricLobes()
        return samples.mapNotNull { finder.feed(it.timestampMs, est.process(it)) }
    }

    @Test fun `each rep's push is found, with its peak and mean speed`() {
        val lobes = lobesOf(Signal().apply { still(1000); repeat(3) { physicalRep(0.5f, 0.6f) }; still(500) }.samples)
        assertEquals(3, lobes.size)
        assertTrue(lobes.all { abs(it.peak - 0.6f) < 0.2f })
        assertTrue(lobes.all { abs(it.mean - 0.6f * 2f / Math.PI.toFloat()) < 0.15f })
    }

    @Test fun `a slower push is measured slower`() {
        val fast = lobesOf(Signal().apply { still(800); physicalRep(0.5f, 0.7f, upMs = 700) }.samples).single()
        val slow = lobesOf(Signal().apply { still(800); physicalRep(0.5f, 0.4f, upMs = 1100) }.samples).single()
        assertTrue(slow.mean < fast.mean)
        assertTrue(VelocityEstimator.lossPercent(fast.mean, slow.mean) > 25f)
    }

    @Test fun `a constant sensor offset doesn't change a push's speed much`() {
        val clean = Signal().apply { still(800); physicalRep(0.5f, 0.6f) }.samples
        val biased = clean.map { it.copy(verticalAccel = it.verticalAccel + 0.04f) }
        assertEquals(lobesOf(clean).single().peak, lobesOf(biased).single().peak, 0.1f)
    }

    @Test fun `twitches and head wobble are not pushes`() {
        val wobble = Signal().apply { still(800); sway(3f, 500, 6); still(500) }.samples.map { it.copy(verticalAccel = 0.02f * (if (it.timestampMs / 40 % 2 == 0L) 1 else -1)) }
        assertTrue(lobesOf(wobble).isEmpty())
    }

    @Test fun `loss percent is zero for the fastest rep and never negative`() {
        assertEquals(0f, VelocityEstimator.lossPercent(0.5f, 0.5f), 0f)
        assertEquals(0f, VelocityEstimator.lossPercent(0.5f, 0.6f), 0f)
        assertEquals(20f, VelocityEstimator.lossPercent(0.5f, 0.4f), 0.01f)
        assertEquals(0f, VelocityEstimator.lossPercent(0f, 0.4f), 0f)
    }
}
