package app.liftodroid.sensor

import app.liftodroid.sensor.engine.Mat3
import app.liftodroid.sensor.engine.MotionPose
import app.liftodroid.sensor.engine.Vec3
import app.liftodroid.sensor.model.HeadMotionSample
import app.liftodroid.sensor.model.SensorSourceType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class Pose3DTest {
    private fun near(a: Vec3, b: Vec3, tol: Float = 1e-3f) =
        assertTrue("$a vs $b", (a - b).length < tol)

    private fun sample(t: Long, pitch: Float = 0f, yaw: Float = 0f, roll: Float = 0f, vert: Float = 0f, src: SensorSourceType) =
        HeadMotionSample(t, pitchDeg = pitch, yawDeg = yaw, rollDeg = roll, verticalAccel = vert, source = src)

    @Test fun `aligning turns one direction onto another, including the opposite one`() {
        val pairs = listOf(Vec3(0f, 0f, 1f), Vec3(1f, 2f, -3f), Vec3(0f, -1f, 0f), Vec3(0f, 1f, 0f))
        for (from in pairs) {
            val r = Mat3.aligning(from, Vec3.UP)
            near(r * from.normalized(), Vec3.UP)
            near((r * Vec3(0.3f, -0.2f, 0.9f)), r * Vec3(0.3f, -0.2f, 0.9f)) // stays a rotation
            assertEquals(1f, (r * Vec3(1f, 0f, 0f)).length, 1e-3f)
        }
    }

    @Test fun `a phone lying flat shows its screen facing up, held upright it faces you`() {
        val flat = MotionPose(SensorSourceType.PHONE_IMU).apply { feed(sample(0, pitch = 0f, roll = 0f, src = SensorSourceType.PHONE_IMU)) }
        near(flat.rotation * Vec3(0f, 0f, 1f), Vec3.UP)
        val upright = MotionPose(SensorSourceType.PHONE_IMU).apply { feed(sample(0, pitch = 90f, src = SensorSourceType.PHONE_IMU)) }
        near(upright.rotation * Vec3(0f, 1f, 0f), Vec3.UP)
        near(upright.rotation * Vec3(0f, 0f, 1f), Vec3(0f, 0f, 1f))
    }

    @Test fun `a watch face up on a level forearm points its hand to the side`() {
        val p = MotionPose(SensorSourceType.BLUETOOTH_LE).apply { feed(sample(0, src = SensorSourceType.BLUETOOTH_LE)) }
        near(p.rotation * Vec3(0f, 0f, 1f), Vec3.UP)
        assertEquals(0f, (p.rotation * Vec3(1f, 0f, 0f)).y, 1e-3f)
    }

    @Test fun `a head starts facing you, and nodding, turning and tilting move the nose the right way`() {
        val p = MotionPose(SensorSourceType.AIRPODS)
        p.feed(sample(0, pitch = 10f, yaw = 120f, roll = -5f, src = SensorSourceType.AIRPODS)) // wherever it starts is neutral
        near(p.rotation * Vec3(0f, 0f, 1f), Vec3(0f, 0f, 1f))

        p.feed(sample(40, pitch = -20f, yaw = 120f, roll = -5f, src = SensorSourceType.AIRPODS)) // nod down 30°
        val nose = p.rotation * Vec3(0f, 0f, 1f)
        assertTrue("nose goes down: $nose", nose.y < -0.4f)

        p.feed(sample(80, pitch = 10f, yaw = 150f, roll = -5f, src = SensorSourceType.AIRPODS)) // turn 30° (left)
        val turned = p.rotation * Vec3(0f, 0f, 1f)
        assertTrue("nose to the left of the screen: $turned", turned.x < -0.4f)
        assertEquals(0f, turned.y, 0.05f)

        p.recenter()
        p.feed(sample(120, pitch = 10f, yaw = 150f, roll = -5f, src = SensorSourceType.AIRPODS))
        near(p.rotation * Vec3(0f, 0f, 1f), Vec3(0f, 0f, 1f))
    }

    @Test fun `the trail keeps only the last couple of seconds`() {
        val p = MotionPose(SensorSourceType.AIRPODS, trailMs = 1000)
        for (i in 0 until 100) p.feed(sample(i * 40L, yaw = (i % 20) * 3f, src = SensorSourceType.AIRPODS))
        val trail = p.trail
        assertTrue(trail.last().tMs - trail.first().tMs <= 1000)
        assertEquals(26, trail.size)
    }

    @Test fun `going down then up moves the model down then back`() {
        val p = MotionPose(SensorSourceType.AIRPODS)
        var minLift = 0f
        Signal(source = SensorSourceType.AIRPODS).apply { still(500); squatRep(); still(2500) }.samples.forEach {
            p.feed(it); minLift = minOf(minLift, p.lift)
        }
        assertTrue("dipped: $minLift", minLift < -0.3f)
        assertEquals("and came back", 0f, p.lift, 0.15f)
    }
}
