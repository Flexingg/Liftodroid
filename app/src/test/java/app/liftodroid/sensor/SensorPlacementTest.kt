package app.liftodroid.sensor

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.liftodroid.sensor.hub.MotionSensorManager
import app.liftodroid.sensor.model.BodyLocation
import app.liftodroid.sensor.model.ExerciseSensorRule
import app.liftodroid.sensor.model.SensorSourceType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SensorPlacementTest {

    @Test
    fun testBodyLocation_fromId() {
        assertEquals(BodyLocation.EARS, BodyLocation.fromId("ears"))
        assertEquals(BodyLocation.WRIST, BodyLocation.fromId("wrist"))
        assertEquals(BodyLocation.ANKLE, BodyLocation.fromId("ankle"))
        assertEquals(BodyLocation.BARBELL, BodyLocation.fromId("barbell"))
        assertEquals(BodyLocation.EARS, BodyLocation.fromId("unknown_id"))
    }

    @Test
    fun testSensorSourceType_fromId() {
        assertEquals(SensorSourceType.AIRPODS, SensorSourceType.fromId("airpods"))
        assertEquals(SensorSourceType.PHONE_IMU, SensorSourceType.fromId("phone"))
        assertEquals(SensorSourceType.BLUETOOTH_LE, SensorSourceType.fromId("ble"))
        assertEquals(SensorSourceType.AIRPODS, SensorSourceType.fromId(null))
    }

    @Test
    fun testExerciseSensorRule_defaultKeywordMatching() {
        val squatRule = ExerciseSensorRule.DEFAULT_RULES.first { it.categoryName.contains("Squats") }
        assertTrue(squatRule.matches("Barbell Back Squat"))
        assertTrue(squatRule.matches("Front Squat"))
        assertTrue(squatRule.matches("Leg Press 45"))
        assertFalse(squatRule.matches("Overhead Press"))

        val pressRule = ExerciseSensorRule.DEFAULT_RULES.first { it.categoryName.contains("Presses") }
        assertTrue(pressRule.matches("Bench Press"))
        assertTrue(pressRule.matches("Incline Dumbbell Press"))
        assertTrue(pressRule.matches("Overhead Press (OHP)"))
        assertFalse(pressRule.matches("Romanian Deadlift"))
    }

    @Test
    fun testExerciseSensorRule_allowedLocationsResolution() {
        // Squats allow EARS and ANKLE, ignore WRIST
        val squatAllowed = ExerciseSensorRule.allowedLocationsFor("Barbell Back Squat")
        assertTrue(squatAllowed.contains(BodyLocation.EARS))
        assertTrue(squatAllowed.contains(BodyLocation.ANKLE))
        assertFalse(squatAllowed.contains(BodyLocation.WRIST))

        // Bench press allows WRIST and BARBELL, ignores EARS and ANKLE
        val benchAllowed = ExerciseSensorRule.allowedLocationsFor("Flat Barbell Bench Press")
        assertTrue(benchAllowed.contains(BodyLocation.WRIST))
        assertTrue(benchAllowed.contains(BodyLocation.BARBELL))
        assertFalse(benchAllowed.contains(BodyLocation.EARS))
        assertFalse(benchAllowed.contains(BodyLocation.ANKLE))

        // Curls allow WRIST only
        val curlAllowed = ExerciseSensorRule.allowedLocationsFor("Bicep Curl (Dumbbell)")
        assertTrue(curlAllowed.contains(BodyLocation.WRIST))
        assertFalse(curlAllowed.contains(BodyLocation.EARS))
        assertFalse(curlAllowed.contains(BodyLocation.ANKLE))

        // Uncategorized exercise allows all locations by default
        val genericAllowed = ExerciseSensorRule.allowedLocationsFor("Farmer's Carry")
        assertEquals(BodyLocation.entries.toSet(), genericAllowed)
    }

    @Test
    fun testMotionSensorManager_routingLogic() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val manager = MotionSensorManager(context, scope)

        // All sensors are ingested concurrently and allowed across all exercises
        assertTrue(manager.isLocationAllowed("Squat", BodyLocation.EARS))
        assertTrue(manager.isLocationAllowed("Bench Press", BodyLocation.EARS))
        assertTrue(manager.isLocationAllowed("Bench Press", BodyLocation.WRIST))
        assertTrue(manager.isLocationAllowed("Squat", BodyLocation.WRIST))

        // Training data: saved, pinned to a sensor, and forgotten
        manager.saveModel(app.liftodroid.sensor.engine.ExerciseMotionModel("Bench Press", totalSets = 3))
        assertEquals(3, manager.model("bench press ")!!.totalSets)

        manager.pinSensor("Bench Press", SensorSourceType.BLUETOOTH_LE)
        assertEquals(SensorSourceType.BLUETOOTH_LE, manager.model("Bench Press")!!.pinned)
        assertEquals("pinning keeps what was learned", 3, manager.model("Bench Press")!!.totalSets)
        manager.pinSensor("Bench Press", null)
        assertEquals(null, manager.model("Bench Press")!!.pinned)

        manager.pinSensor("Squat", SensorSourceType.AIRPODS)
        assertEquals(2, manager.models.value.size)
        manager.resetModel("Squat")
        assertEquals(null, manager.model("Squat"))
        manager.resetAllModels()
        assertTrue(manager.models.value.isEmpty())
    }

    @Test
    fun testGarminWatchIsOfferedAndLearningGoesThroughTheManager() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val toast = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
        val manager = MotionSensorManager(context, scope, toastMessage = toast)

        // Simulate Garmin connected
        val garminDriver = manager.garminDriver
        val connField = garminDriver.javaClass.getDeclaredField("_connectionState").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val stateFlow = connField.get(garminDriver) as kotlinx.coroutines.flow.MutableStateFlow<app.liftodroid.sensor.garmin.GarminConnectionState>
        stateFlow.value = app.liftodroid.sensor.garmin.GarminConnectionState.Connected("Venu 2", "AA:BB:CC:DD:EE:FF")

        // A connected watch is offered to the tracker, and every lift is allowed on it
        assertTrue(manager.availableSensors().contains(SensorSourceType.BLUETOOTH_LE))
        val source = manager.asSource { true }
        assertTrue("Shoulder Press must be allowed on Garmin wrist", source.isLocationAllowed("Shoulder Press"))

        // What the tracker learns goes through the manager
        source.saveModel(app.liftodroid.sensor.engine.ExerciseMotionModel("Shoulder Press", totalSets = 1))
        assertEquals(1, source.model("Shoulder Press")!!.totalSets)

        // Test calibration notification feedback
        source.notifyCalibration("Shoulder Press", "Counted all 8.")
        assertEquals("Shoulder Press: Counted all 8.", toast.value)
    }
}
