package app.liftodroid.sensor

import app.liftodroid.sensor.hub.HeadDevices
import app.liftodroid.sensor.hub.PairedDevice
import app.liftodroid.sensor.hub.SensorFix
import app.liftodroid.sensor.hub.SensorHealth
import app.liftodroid.sensor.hub.SensorSnapshot
import app.liftodroid.sensor.hub.WatchLink
import app.liftodroid.sensor.model.CountSensor
import app.liftodroid.sensor.model.GestureSensor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SensorHealthTest {
    private val pods = PairedDevice("AA", "Joe's AirPods Pro", isAudio = true, connected = false)
    private val podsOn = pods.copy(connected = true)
    private val buds = PairedDevice("BB", "Galaxy Buds2", isAudio = true, connected = true)
    private val car = PairedDevice("CC", "My Car", isAudio = false, connected = false)
    private val watch = PairedDevice("DD", "Venu 2", isAudio = false, connected = true)

    @Test fun `the chosen earbuds win while they're paired`() {
        assertEquals("BB", HeadDevices.pick(listOf(podsOn, buds, car), "BB")?.address)
    }

    @Test fun `otherwise connected AirPods, then any AirPods, then connected earbuds`() {
        assertEquals("AA", HeadDevices.pick(listOf(buds, podsOn), null)?.address)
        assertEquals("AA", HeadDevices.pick(listOf(buds, pods), null)?.address)
        assertEquals("BB", HeadDevices.pick(listOf(buds.copy(name = "Buds"), car), null)?.address)
        assertEquals("a forgotten choice falls back", "AA", HeadDevices.pick(listOf(pods), "ZZ")?.address)
    }

    @Test fun `cars and watches aren't earbuds`() {
        assertNull(HeadDevices.pick(listOf(car, watch), null))
        assertEquals(listOf("AA", "BB"), HeadDevices.candidates(listOf(car, buds, pods, watch)).map { it.address })
    }

    private fun snap(
        bt: Boolean = true, perm: Boolean = true, on: Boolean = true, head: PairedDevice? = podsOn, candidates: Int = 1,
        watch: WatchLink = WatchLink.NONE_SAVED, g: GestureSensor = GestureSensor.HEAD, c: CountSensor = CountSensor.AUTO,
    ) = SensorSnapshot(bt, perm, on, head, candidates, headChosen = false, watch = watch, watchName = "Venu 2", gestures = g, counting = c)

    @Test fun `all good with connected AirPods and no watch`() {
        val checks = SensorHealth.checklist(snap())
        assertTrue(checks.joinToString { "${it.title}=${it.ok}" }, checks.all { it.ok })
        assertFalse("no watch row when nothing needs one", checks.any { it.title.contains("watch") })
    }

    @Test fun `the first problems are Bluetooth, permission and the switch, each with its fix`() {
        val checks = SensorHealth.checklist(snap(bt = false, perm = false, on = false))
        assertEquals(listOf(SensorFix.TURN_ON_BLUETOOTH, SensorFix.ALLOW_BLUETOOTH, SensorFix.TURN_ON_TRACKING), checks.take(3).map { it.fix })
    }

    @Test fun `earbuds that are paired but not in your ears offer to connect`() {
        val head = SensorHealth.checklist(snap(head = pods)).first { it.title == "AirPods" }
        assertFalse(head.ok)
        assertEquals(SensorFix.CONNECT_EARBUDS, head.fix)
        val none = SensorHealth.checklist(snap(head = null, candidates = 0)).first { it.title == "AirPods" }
        assertEquals(SensorFix.PAIR_EARBUDS, none.fix)
    }

    @Test fun `watch roles need a watch`() {
        val checks = SensorHealth.checklist(snap(g = GestureSensor.WRIST, c = CountSensor.WRIST))
        val w = checks.first { it.title == "Garmin watch" }
        assertEquals(SensorFix.FIND_WATCH, w.fix)
        assertEquals("Gestures are set to the watch, but no watch is set up.", SensorHealth.roleWarning(snap(g = GestureSensor.WRIST)))
        assertNull(SensorHealth.roleWarning(snap(g = GestureSensor.WRIST, watch = WatchLink.CONNECTED)))
        assertEquals(SensorFix.RECONNECT_WATCH, SensorHealth.checklist(snap(watch = WatchLink.DISCONNECTED, c = CountSensor.WRIST)).first { it.title == "Garmin watch" }.fix)
    }

    @Test fun `with everything on the watch, missing AirPods aren't a problem`() {
        val checks = SensorHealth.checklist(snap(head = null, candidates = 0, watch = WatchLink.CONNECTED, g = GestureSensor.WRIST, c = CountSensor.WRIST))
        assertTrue(checks.joinToString { "${it.title}=${it.ok}" }, checks.all { it.ok })
    }
}
