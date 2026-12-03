package app.liftodroid.live

import androidx.test.core.app.ApplicationProvider
import app.liftodroid.data.ActiveWorkout
import app.liftodroid.data.FakeCacheDao
import app.liftodroid.data.FakeServer
import app.liftodroid.data.FakeWorkoutDao
import app.liftodroid.data.WorkoutRepository
import app.liftodroid.data.local.SettingsStore
import app.liftodroid.data.remote.CompletedSet
import app.liftodroid.data.remote.EntryDto
import app.liftodroid.data.remote.SetDto
import app.liftodroid.data.remote.WorkoutDto
import app.liftodroid.domain.WeightUnit
import app.liftodroid.ui.workout.SetFlow
import app.liftodroid.wear.HrPt
import app.liftodroid.wear.LiveData
import app.liftodroid.wear.LiveTelemetry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.HttpURLConnection
import java.net.URL

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LiveCastTest {
    private val t0 = 1_760_000_000_000L
    private fun set(id: String, done: Boolean = false, w: String = "100kg") =
        SetDto(setId = id, index = 0, reps = 5, weight = w, timer = 120, completed = if (done) CompletedSet(reps = 5, weight = w) else null)

    private val workout = WorkoutDto(
        programName = "GZCLP", dayName = "A1", startTime = t0,
        entries = listOf(
            EntryDto("squat", "squat", "barbell", "Squat", sets = listOf(set("a1", true), set("a2"), set("a3"))),
            EntryDto("bench", "bench_press", "barbell", "Bench Press", sets = listOf(set("b1", w = "60kg"))),
        ),
    )
    private fun active(restEnds: Long = 0) = ActiveWorkout(workout, true, 0, emptySet(), restEnds, 120, false)

    @Test fun boardShowsTheSetAndWhatsNext() {
        val now = t0 + 600_000
        val b = Board.build(active(), LiveData(hr = listOf(HrPt(now - 1_000, 142))), 190, WeightUnit.KG, now)
        assertEquals("set", b.phase)
        assertEquals("Squat", b.current!!.exercise)
        assertEquals("Set 2 of 3", b.current!!.label)
        assertEquals("5 reps × 100 kg", b.current!!.prescription)
        assertEquals("Squat", b.next!!.exercise); assertEquals("Set 3 of 3", b.next!!.label)
        assertEquals(142, b.hr)
        // Resting: no current set, the next one is the one coming up.
        val r = Board.build(active(restEnds = now + 60_000), LiveData(), 190, WeightUnit.KG, now)
        assertEquals("rest", r.phase); assertNull(r.current); assertEquals("Set 2 of 3", r.next!!.label)
        assertEquals("none", Board.build(null, LiveData(), 190, WeightUnit.KG, now).phase)
    }

    @Test fun nextAfterWrapsToWhatsLeftAbove() {
        val targets = SetFlow.targets(workout, unit = WeightUnit.KG)
        assertEquals("a3", nextAfter(targets, "a2")!!.setId)
        assertEquals("a2", nextAfter(targets, "b1")!!.setId) // the last one: back to what's left above
        assertNull(nextAfter(targets.filter { it.setId == "a2" }, "a2"))
    }

    @Test fun servesThePageAndStateOnlyWithTheKey() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val repo = WorkoutRepository(FakeServer().apply { online = false }.api(), FakeWorkoutDao(), FakeCacheDao(), scheduler = {}, now = { System.currentTimeMillis() })
        repo.start(workout)
        val tele = LiveTelemetry(ctx, repo, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined))
        val server = LiveCastServer(ctx, repo, tele, SettingsStore(ctx, "test"), address = { "127.0.0.1" })
        val r = server.start()!!
        try {
            assertTrue(r.url.startsWith("http://127.0.0.1:"))
            val base = "http://127.0.0.1:${r.port}"
            val (code, page) = get("$base/")
            assertEquals(200, code); assertTrue(page.contains("LiftoDroid Live"))
            assertEquals(403, get("$base/state").first)
            assertEquals(403, get("$base/state?k=wrong").first)
            val (ok, body) = get("$base/state?" + r.url.substringAfter('?'))
            assertEquals(200, ok)
            val b = Json { ignoreUnknownKeys = true }.decodeFromString(Board.serializer(), body)
            assertEquals("A1 · GZCLP", b.title); assertEquals("set", b.phase); assertEquals("Squat", b.current!!.exercise)
        } finally {
            server.stop()
        }
        assertNull(server.running.value)
    }

    @Test fun nanFromTheWatchStillGivesValidJson() {
        val now = t0 + 600_000
        val live = LiveData(setId = "a2", tracking = true, reps = listOf(app.liftodroid.wearsync.RepMark(1, 2, Float.NaN)),
            trace = listOf(app.liftodroid.wearsync.TracePt(1, Float.NaN), app.liftodroid.wearsync.TracePt(2, 0.4f)), kcal = Double.NaN)
        val json = Json.encodeToString(Board.serializer(), Board.build(active(), live, 190, WeightUnit.KG, now))
        assertTrue(!json.contains("NaN"))
        assertEquals(listOf(0f, 0.4f), Json.decodeFromString(Board.serializer(), json).trace)
    }

    @Test fun timedAndUnloadedSetsReadRight() {
        val plank = SetFlow.targets(workout, unit = WeightUnit.KG).first().copy(holdSec = 60, weight = app.liftodroid.domain.Weight(0.0, WeightUnit.LB), reps = 1)
        assertEquals("60 s hold", plank.prescription())
        assertEquals("1 rep", plank.copy(holdSec = null).prescription())
    }

    @Test fun answersABrowserStyleRequest() = runBlocking {
        val ctx = ApplicationProvider.getApplicationContext<android.content.Context>()
        val repo = WorkoutRepository(FakeServer().apply { online = false }.api(), FakeWorkoutDao(), FakeCacheDao(), scheduler = {}, now = { System.currentTimeMillis() })
        repo.start(workout)
        val tele = LiveTelemetry(ctx, repo, CoroutineScope(SupervisorJob() + Dispatchers.Unconfined))
        val server = LiveCastServer(ctx, repo, tele, SettingsStore(ctx, "test"), address = { "127.0.0.1" })
        val r = server.start()!!
        try {
            // A real browser sends a dozen headers and reads until the server closes: the whole answer must arrive.
            java.net.Socket("127.0.0.1", r.port).use { sock ->
                sock.soTimeout = 3_000
                val headers = (1..12).joinToString("") { "X-Header-$it: ${"v".repeat(40)}\r\n" }
                sock.getOutputStream().write("GET /state?${r.url.substringAfter('?')} HTTP/1.1\r\nHost: 127.0.0.1\r\n$headers\r\n".toByteArray())
                val all = sock.getInputStream().readBytes().decodeToString()
                assertTrue(all.startsWith("HTTP/1.1 200 OK"))
                val body = all.substringAfter("\r\n\r\n")
                assertEquals("set", Json { ignoreUnknownKeys = true }.decodeFromString(Board.serializer(), body).phase)
            }
        } finally { server.stop() }
    }

    private fun get(u: String): Pair<Int, String> {
        val c = URL(u).openConnection() as HttpURLConnection
        c.connectTimeout = 3_000; c.readTimeout = 3_000
        return try {
            val code = c.responseCode
            code to ((if (code < 400) c.inputStream else c.errorStream)?.use { it.readBytes().decodeToString() } ?: "")
        } finally { c.disconnect() }
    }
}
