package app.liftodroid.data

import app.liftodroid.data.remote.DashboardCreate
import app.liftodroid.data.remote.DashboardUpdate
import app.liftodroid.data.remote.ExerciseDataUpdate
import app.liftodroid.data.remote.LiftosaurApi.Companion.LiftoJson
import app.liftodroid.data.remote.ProgramUpdate
import app.liftodroid.data.remote.WarmupDefaultSetDto
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Phase1bRepositoriesTest {

    private val server = FakeServer()
    private val cache = FakeCacheDao()
    private var clock = 1_738_274_512_000L

    @Test fun `ExerciseDataDto partial update encodes explicit nulls and omits untouched keys`() {
        val rm1Clear = ExerciseDataUpdate.rm1(null)
        assertEquals(JsonNull, rm1Clear["rm1"])
        assertFalse(rm1Clear.containsKey("warmups"))
        assertFalse(rm1Clear.containsKey("notes"))

        val warmupsUpdate = ExerciseDataUpdate.warmups(
            listOf(WarmupDefaultSetDto(numberOfSets = 1, reps = 5, percentage = 0.5, timer = 60)),
        )
        assertTrue(warmupsUpdate.containsKey("warmups"))
        assertFalse(warmupsUpdate.containsKey("rm1"))
    }

    @Test fun `LiftosaurApi URL-encodes path segments for exerciseData, friends, and dashboards`() = runTest {
        val api = server.api()
        server.handler = { path, _ ->
            when {
                path.startsWith("exercise-data/") -> json("""{"data":{"key":"squat barbell","exerciseName":"Squat","rm1":"140kg","notes":"belt","warmups":[]}}""")
                path.startsWith("programs/") -> json("""{"data":{"id":"p1","name":"GZCLP","text":"## A1","isCurrent":true}}""")
                path == "friends" -> json("""{"data":{"friends":[{"userId":"u 1","nickname":"Alex","canSeeNotes":true,"canEditPrograms":false}]}}""")
                path.startsWith("friends/") && path.endsWith("/history") -> json("""{"data":{"ownerId":"u 1","records":[],"nextCursor":null}}""")
                path.startsWith("friends/") && path.endsWith("/programs") -> json("""{"data":{"ownerId":"u 1","programs":[{"id":"fp 1","name":"PPL","isCurrent":true}]}}""")
                path.contains("/programs/") -> json("""{"data":{"ownerId":"u 1","id":"fp 1","name":"PPL","isCurrent":true,"text":"## Push","base":"abc"}}""")
                path == "dashboards" -> json("""{"data":{"dashboards":[{"id":"d1","name":"Main","isCurrent":true}]}}""")
                path.startsWith("dashboards/") -> json("""{"data":{"id":"d1","name":"Main","text":"# Stats","isCurrent":true}}""")
                path == "dashboard-preview" -> json("""{"data":{"evaluatedAt":"2026-11-24T00:00:00Z","errors":[],"widgets":[{"kind":"stat","row":1,"name":"Workouts","value":12.0}]}}""")
                else -> error("unexpected path: $path")
            }
        }

        val ex = api.exerciseData("squat barbell")
        assertEquals("squat barbell", ex.key)
        assertTrue(server.urls.last().endsWith("exercise-data/squat%20barbell"))

        api.updateProgram("p1", ProgramUpdate(text = "## A1", name = "GZCLP"))
        assertEquals("PUT programs/p1", server.requests.last().first)

        assertEquals(1, api.friends().size)
        api.friendHistory("u 1", limit = 20, cursor = "c1", startDate = "2026-01-01")
        assertTrue(server.urls.last().contains("friends/u%201/history"))

        api.friendProgram("u 1", "fp 1")
        assertTrue(server.urls.last().endsWith("friends/u%201/programs/fp%201"))

        val preview = api.previewDashboard("# Stats")
        assertEquals(1, preview.widgets.size)
        assertEquals(12.0, preview.widgets.first().value!!, 0.001)
    }

    @Test fun `ExerciseDataRepository caches, updates rm1 and warmups, and syncs timers`() = runTest {
        val repo = ExerciseDataRepository(server.api(), cache, now = { clock })
        server.handler = { path, body ->
            when {
                path == "exercise-data" -> json("""{"data":{"exerciseData":[{"key":"squat_barbell","exerciseName":"Squat","rm1":"140kg"}]}}""")
                path == "exercise-data/squat_barbell" -> {
                    val obj = LiftoJson.parseToJsonElement(body).jsonObject
                    if (obj.containsKey("rm1")) {
                        val rm1Val = obj["rm1"]?.takeUnless { it is JsonNull }?.jsonPrimitive?.content
                        val rm1Json = rm1Val?.let { "\"$it\"" } ?: "null"
                        json("""{"data":{"key":"squat_barbell","exerciseName":"Squat","rm1":$rm1Json}}""")
                    } else {
                        json("""{"data":{"key":"squat_barbell","exerciseName":"Squat","rm1":"145kg","warmups":[{"numberOfSets":1,"reps":5,"percentage":0.5}]}}""")
                    }
                }
                path == "settings" -> json("""{"data":{"settings":{"units":"kg","timers":{"warmup":60,"workout":120,"superset":45}}}}""")
                else -> error(path)
            }
        }

        val all = repo.all()
        assertEquals(1, all.size)
        assertNotNull(repo.findByNameOrKey("Squat", "barbell"))

        val updated = repo.updateRm1("squat_barbell", "145kg")
        assertEquals("145kg", updated.rm1)

        val cleared = repo.updateRm1("squat_barbell", null)
        assertNull(cleared.rm1)

        val withWarmups = repo.updateWarmups("squat_barbell", listOf(WarmupDefaultSetDto(reps = 5, percentage = 0.5)))
        assertEquals(1, withWarmups.warmups?.size)

        val timers = repo.syncSettingsTimers()!!
        assertEquals(60, timers.warmup)
        assertEquals(120, timers.workout)
        assertEquals(45, timers.superset)

        server.online = false
        assertEquals(1, repo.all(forceRefresh = true).size)
        assertEquals(120, repo.syncSettingsTimers()?.workout)
    }

    @Test fun `FriendsRepository caches friends and merges feed chronologically`() = runTest {
        val repo = FriendsRepository(server.api(), cache, now = { clock })
        server.handler = { path, _ ->
            when (path) {
                "friends" -> json("""{"data":{"friends":[{"userId":"u1","nickname":"Alice"},{"userId":"u2","nickname":"Bob"}]}}""")
                "friends/u1/history" -> json("""{"data":{"ownerId":"u1","records":[{"id":1700000100000,"text":"2026-01-01T10:00:00Z / dayName: \"A1\"\nexercises: {\nSquat / 3x5 100kg\n}"}]}}""")
                "friends/u2/history" -> json("""{"data":{"ownerId":"u2","records":[{"id":1700000200000,"text":"2026-01-02T10:00:00Z / dayName: \"B1\"\nexercises: {\nBench / 3x5 80kg\n}"}]}}""")
                else -> error(path)
            }
        }

        val feed = repo.feed(forceRefresh = true)
        assertEquals(listOf("u2", "u1"), feed.map { it.friend.userId })

        server.online = false
        val offlineFeed = repo.feed(forceRefresh = false)
        assertEquals(listOf("u2", "u1"), offlineFeed.map { it.friend.userId })
    }

    @Test fun `DashboardsRepository performs CRUD and caches previews`() = runTest {
        val repo = DashboardsRepository(server.api(), cache, now = { clock })
        server.handler = { path, _ ->
            when {
                path == "dashboards" && server.requests.last().first.startsWith("GET") ->
                    json("""{"data":{"dashboards":[{"id":"d1","name":"Main","isCurrent":true}]}}""")
                path == "dashboards" && server.requests.last().first.startsWith("POST") ->
                    json("""{"data":{"id":"d2","name":"New","text":"# New","isCurrent":false}}""")
                path == "dashboards/d1" && server.requests.last().first.startsWith("GET") ->
                    json("""{"data":{"id":"d1","name":"Main","text":"# Main","isCurrent":true}}""")
                path == "dashboards/d2" && server.requests.last().first.startsWith("PUT") ->
                    json("""{"data":{"id":"d2","name":"Renamed","text":"# Updated","isCurrent":true}}""")
                path == "dashboards/d2" && server.requests.last().first.startsWith("DELETE") ->
                    json("""{"data":{"id":"d2","deleted":true}}""")
                path == "dashboard-preview" ->
                    json("""{"data":{"evaluatedAt":"2026-11-24T00:00:00Z","errors":[],"widgets":[{"kind":"stat","row":1,"name":"Volume","value":4200.0}]}}""")
                else -> error(path)
            }
        }

        assertEquals(1, repo.list(forceRefresh = true).size)
        assertEquals("# Main", repo.get("d1", forceRefresh = true)?.text)
        assertEquals(4200.0, repo.preview("d1", "# Main", forceRefresh = true)?.widgets?.first()?.value!!, 0.001)

        val created = repo.create(name = "New", text = "# New", makeCurrent = false)
        assertEquals("d2", created.id)
        val updated = repo.update("d2", name = "Renamed", text = "# Updated", makeCurrent = true)
        assertEquals("Renamed", updated.name)
        assertTrue(repo.delete("d2").deleted)

        server.online = false
        assertEquals(4200.0, repo.preview("d1", "# Main", forceRefresh = false)?.widgets?.first()?.value!!, 0.001)
    }
}
