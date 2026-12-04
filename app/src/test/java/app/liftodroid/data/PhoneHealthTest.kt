package app.liftodroid.data

import androidx.test.core.app.ApplicationProvider
import app.liftodroid.data.local.SettingsStore
import app.liftodroid.health.HealthSet
import app.liftodroid.health.HealthWorkout
import app.liftodroid.health.HealthWriteResult
import app.liftodroid.health.HrSample
import app.liftodroid.health.WorkoutMeta
import app.liftodroid.report.SetTrace
import app.liftodroid.wear.PhoneHealth
import app.liftodroid.wear.SessionStore
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Every workout to Health Connect: the phone's sets and the watch's heart rate end up in one record. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PhoneHealthTest {
    private val t0 = 1_760_000_000_000L

    @Test fun mergesPhoneSetsWithWatchHeartRateAndWaitsWithoutHealthConnect() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val cache = FakeCacheDao()
        val sessions = SessionStore(cache)
        val health = PhoneHealth(ctx, cache, sessions, SettingsStore(ctx, "test"))
        health.saveMeta(WorkoutMeta(t0, t0 + 1_800_000, "A1 · GZCLP", "solid"))
        sessions.recordPhoneSet(t0, SetTrace("a", "Squat", "100kg", 5, false, t0 + 60_000, t0 + 90_000, listOf(0.6f, 0.5f), "phone",
            exerciseId = "squat", rpe = 8.0, repEnds = listOf(t0 + 75_000, t0 + 88_000)))
        // Phone alone so far.
        assertEquals("phone", health.merged(t0)!!.recordedOn)
        health.saveWatch(HealthWorkout(t0, t0 + 1_790_000, "A1", sets = listOf(HealthSet("Bench Press", "benchPress", start = t0 + 300_000, end = t0 + 330_000, reps = 8, weight = "60kg", setId = "b")),
            heartRate = listOf(HrSample(t0 + 1_000, 120), HrSample(t0 + 2_000, 125)), totalKcal = 210.0, steps = 300))
        val m = health.merged(t0)!!
        assertEquals("A1 · GZCLP", m.title)
        assertEquals(listOf("a", "b"), m.sets.map { it.setId })
        assertEquals(listOf(t0 + 75_000, t0 + 88_000), m.sets.first().repEnds)
        assertEquals(2, m.heartRate.size); assertEquals(300L, m.steps); assertEquals("watch", m.recordedOn)
        // No Health Connect under Robolectric: it waits for later instead of losing the workout.
        val r = health.sync(t0)
        assertTrue(r == HealthWriteResult.Unavailable || r is HealthWriteResult.Failed)
    }

    @Test fun aPhoneWorkoutThenTheWatchsHeartRateEndUpInHealthConnectOnce() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val hc = androidx.health.connect.client.testing.FakeHealthConnectClient(
            permissionController = androidx.health.connect.client.testing.FakePermissionController(grantAll = true),
        )
        val cache = FakeCacheDao()
        val sessions = SessionStore(cache)
        val health = PhoneHealth(ctx, cache, sessions, SettingsStore(ctx, "test"), app.liftodroid.health.HealthConnectWriter(null) { hc })
        // Finished on the phone: three sets, one timed by the phone's counter, two logged by NFC / headphones.
        fun h(id: String) = HealthSet("Squat", "squat", start = 0, end = 0, reps = 5, weight = "100kg", setId = id)
        health.saveMeta(WorkoutMeta(t0, t0 + 1_800_000, "A1 · GZCLP", sets = listOf(h("a"), h("b"), h("c"))))
        sessions.recordPhoneSet(t0, SetTrace("b", "Squat", "100kg", 5, false, t0 + 600_000, t0 + 630_000, listOf(0.6f), "phone", exerciseId = "squat"))
        assertTrue(health.sync(t0) is HealthWriteResult.Saved)
        // The watch's heart rate arrives afterwards: the same workout is rewritten with it.
        health.saveWatch(HealthWorkout(t0, t0 + 1_790_000, "A1", heartRate = (0 until 300).map { HrSample(t0 + it * 5_000L, 110) }, totalKcal = 250.0))
        assertTrue(health.sync(t0) is HealthWriteResult.Saved)

        val range = androidx.health.connect.client.time.TimeRangeFilter.between(java.time.Instant.ofEpochMilli(t0 - 1), java.time.Instant.ofEpochMilli(t0 + 3_600_000))
        val sessionsInHc = hc.readRecords(androidx.health.connect.client.request.ReadRecordsRequest(androidx.health.connect.client.records.ExerciseSessionRecord::class, range)).records
        assertEquals(1, sessionsInHc.size)
        assertEquals(3, sessionsInHc.single().segments.count { it.segmentType != androidx.health.connect.client.records.ExerciseSegment.EXERCISE_SEGMENT_TYPE_REST })
        val hr = hc.readRecords(androidx.health.connect.client.request.ReadRecordsRequest(androidx.health.connect.client.records.HeartRateRecord::class, range)).records
        assertEquals(300, hr.sumOf { it.samples.size })
        // And Settings shows it: one line for the workout, saved, with what went in.
        val line = health.log.first().single()
        assertEquals("saved", line.outcome); assertEquals(3, line.sets); assertEquals(300, line.heartRate); assertEquals(250, line.kcal)
    }
}
