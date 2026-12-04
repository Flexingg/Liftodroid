package app.liftodroid.health

import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.PowerRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.TotalCaloriesBurnedRecord
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.testing.FakeHealthConnectClient
import androidx.health.connect.client.testing.FakePermissionController
import androidx.health.connect.client.time.TimeRangeFilter
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/**
 * The real write path, against Google's fake Health Connect (which checks permissions and keeps what's written):
 * what lands, what a rewrite does, and what happens with only some permissions.
 */
class HealthConnectWriteTest {
    private val t0 = 1_760_000_000_000L

    private fun workout(version: Long, hr: Int = 600) = HealthWorkout(
        startTime = t0, endTime = t0 + 3_600_000, title = "A1 · GZCLP", notes = "felt good", version = version,
        sets = listOf(
            HealthSet("Squat", "squat", start = t0 + 60_000, end = t0 + 90_000, reps = 5, weight = "100kg", rpe = 8.0, setId = "a",
                speeds = listOf(0.6f, 0.55f, 0.5f, 0.45f, 0.4f), repEnds = (1..5).map { t0 + 62_000 + it * 5_000L }),
            HealthSet("Bench Press", "benchPress", start = t0 + 300_000, end = t0 + 330_000, reps = 8, weight = "60kg", setId = "b"),
            HealthSet("Plank", "plank", start = t0 + 600_000, end = t0 + 660_000, reps = 0, holdSec = 60, setId = "c"),
        ),
        heartRate = (0 until hr).map { HrSample(t0 + it * 5_000L, 90 + it % 50) },
        totalKcal = 312.0, steps = 420,
    )

    private fun fake(perms: Set<String>) = FakeHealthConnectClient(permissionController = FakePermissionController(grantAll = false).apply { grantPermissions(perms) })

    private suspend inline fun <reified T : androidx.health.connect.client.records.Record> FakeHealthConnectClient.all(): List<T> =
        readRecords(ReadRecordsRequest(T::class, TimeRangeFilter.between(Instant.ofEpochMilli(t0 - 1), Instant.ofEpochMilli(t0 + 7_200_000)))).records

    @Test fun everythingLandsWithAllPermissions() = runTest {
        val hc = fake(HealthConnectWriter.ALL_PERMISSIONS + HealthConnectWriter.ALL_PERMISSIONS.map { it.replace("WRITE_", "READ_") })
        val r = HealthConnectWriter(null) { hc }.write(workout(version = 1))
        assertTrue(r.toString(), r is HealthWriteResult.Saved)
        val session = hc.all<ExerciseSessionRecord>().single()
        assertEquals("A1 · GZCLP", session.title)
        assertEquals(ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING, session.exerciseType)
        assertEquals(5, session.segments.size) // 3 sets + 2 rests
        assertEquals(listOf(5, 8, 0), session.segments.filter { it.segmentType != androidx.health.connect.client.records.ExerciseSegment.EXERCISE_SEGMENT_TYPE_REST }.map { it.repetitions })
        assertTrue(session.notes!!.contains("Squat: 100 kg × 5"))
        assertEquals(600, hc.all<HeartRateRecord>().sumOf { it.samples.size })
        assertEquals(312.0, hc.all<TotalCaloriesBurnedRecord>().single().energy.inKilocalories, 0.01)
        assertEquals(420L, hc.all<StepsRecord>().single().count)
        assertEquals(5, hc.all<PowerRecord>().sumOf { it.samples.size })
    }

    @Test fun aRewriteReplacesInsteadOfDuplicating() = runTest {
        val hc = fake(HealthConnectWriter.ALL_PERMISSIONS + HealthConnectWriter.ALL_PERMISSIONS.map { it.replace("WRITE_", "READ_") })
        val w = HealthConnectWriter(null) { hc }
        // The phone writes first without heart rate; the watch's copy lands later and the merged one is rewritten.
        w.write(workout(version = 1, hr = 0))
        w.write(workout(version = 2, hr = 600))
        assertEquals(1, hc.all<ExerciseSessionRecord>().size)
        assertEquals(600, hc.all<HeartRateRecord>().sumOf { it.samples.size })
        assertEquals(1, hc.all<TotalCaloriesBurnedRecord>().size)
    }

    @Test fun optionalPermissionsCanBeLeftOut() = runTest {
        val hc = fake(HealthConnectWriter.PERMISSIONS + HealthConnectWriter.PERMISSIONS.map { it.replace("WRITE_", "READ_") } +
            HealthPermission.getReadPermission(StepsRecord::class) + HealthPermission.getReadPermission(PowerRecord::class))
        val r = HealthConnectWriter(null) { hc }.write(workout(version = 1))
        assertTrue(r.toString(), r is HealthWriteResult.Saved)
        assertEquals(1, hc.all<ExerciseSessionRecord>().size)
        assertEquals(0, hc.all<StepsRecord>().size)
        assertEquals(0, hc.all<PowerRecord>().size)
    }

    @Test fun withoutTheCorePermissionsItWaits() = runTest {
        val hc = fake(setOf(HealthPermission.getWritePermission(ExerciseSessionRecord::class)))
        assertEquals(HealthWriteResult.NeedsPermission, HealthConnectWriter(null) { hc }.write(workout(version = 1)))
    }
}
