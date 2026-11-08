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

        // AirPods on ears: should track squats, ignore bench
        manager.airpodsLocation.value = BodyLocation.EARS
        assertTrue(manager.isLocationAllowed("Squat", manager.airpodsLocation.value))
        assertFalse(manager.isLocationAllowed("Bench Press", manager.airpodsLocation.value))

        // Smartwatch on wrist: should track bench, ignore squat
        manager.phoneLocation.value = BodyLocation.WRIST
        assertTrue(manager.isLocationAllowed("Bench Press", manager.phoneLocation.value))
        assertFalse(manager.isLocationAllowed("Squat", manager.phoneLocation.value))

        // Custom rule customization: allow Wrist for Squat
        val updatedRules = manager.exerciseRules.value.map { rule ->
            if (rule.categoryName.contains("Squats")) {
                rule.copy(allowedLocations = rule.allowedLocations + BodyLocation.WRIST)
            } else {
                rule
            }
        }
        manager.exerciseRules.value = updatedRules

        // Now Wrist is allowed for Squat
        assertTrue(manager.isLocationAllowed("Squat", BodyLocation.WRIST))
    }

    @Test
    fun testGarminWatchShoulderPressSelectionAndLocationAllowed() {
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

        // When user navigates to Shoulder Press, Garmin should be auto-selected because WRIST is allowed for presses
        val sensor = manager.selectSensorForExercise("Shoulder Press")
        assertEquals(SensorSourceType.BLUETOOTH_LE, sensor)

        manager.onExerciseChanged("Shoulder Press")
        assertEquals(SensorSourceType.BLUETOOTH_LE, manager.activeSensorSource.value)

        val source = manager.asSource { true }
        // Location check through MotionSource should evaluate active sensor (Garmin = WRIST), which is allowed for Shoulder Press!
        assertTrue("Shoulder Press must be allowed on Garmin wrist", source.isLocationAllowed("Shoulder Press"))
        assertEquals(SensorSourceType.BLUETOOTH_LE, source.activeSensor())

        // Test calibration notification feedback
        source.notifyCalibration("Shoulder Press", "Lowered threshold to 0.58 to capture grinder reps")
        assertEquals("⚡ Shoulder Press: Lowered threshold to 0.58 to capture grinder reps", toast.value)
    }
}
