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
}
