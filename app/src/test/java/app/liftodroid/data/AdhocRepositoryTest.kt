package app.liftodroid.data

import app.liftodroid.domain.AdhocSet
import app.liftodroid.domain.WeightUnit
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AdhocRepositoryTest {
    private val server = FakeServer()
    private var clock = 1_761_069_600_000L // 2025-10-21T18:00:00Z
    private var scheduled = 0
    private val repo = AdhocRepository(server.api(), FakeCacheDao(), scheduler = { scheduled++ }, now = { clock })
    private val posts get() = server.requests.filter { it.first == "POST history" }

    private suspend fun logSomething() {
        repo.start()
        val i = repo.addExercise("Squat, Barbell")
        repo.logSet(i, AdhocSet(5, "100kg"), restSec = 120)
        clock += 30 * 60_000
    }

    @Test fun `a quick workout is kept on the phone and saved once, on finish`() = runTest {
        server.handler = { _, _ ->
            if (server.requests.last().first == "GET history") json("""{"data":{"records":[],"hasMore":false}}""")
            else json("""{"data":{"id":5,"text":"x"}}""", HttpStatusCode.Created)
        }
        logSomething()
        assertTrue(server.requests.isEmpty()) // nothing leaves the phone while lifting
        assertEquals(120, repo.current.first()!!.restTotalSec)
        assertNotNull(repo.finish("good", WeightUnit.KG))
        assertNull(repo.current.first())
        assertEquals(1, posts.size)
        assertTrue(posts.single().second.contains("2025-10-21T18:00:00Z / dayName: \\\"Quick workout\\\" / duration: 1800s"))
        assertTrue(posts.single().second.contains("Squat, Barbell / 1x5 100kg"))
        assertTrue(repo.pending.first().isEmpty())
        assertEquals(1, scheduled)
    }

    @Test fun `offline, it waits in the queue and goes once back online`() = runTest {
        server.handler = { path, _ ->
            if (server.requests.last().first == "GET history") json("""{"data":{"records":[],"hasMore":false}}""")
            else json("""{"data":{"id":5,"text":"x"}}""")
        }
        logSomething()
        server.online = false
        repo.finish(null, WeightUnit.KG)
        assertEquals(1, repo.pending.first().size)
        assertFalse(repo.drain())
        server.online = true
        assertTrue(repo.drain())
        assertEquals(1, posts.size)
        assertTrue(repo.pending.first().isEmpty())
    }

    @Test fun `a retry after a lost response doesn't save it twice`() = runTest {
        // Liftosaur already has a record starting at the same second (the first POST went through).
        server.handler = { _, _ -> json("""{"data":{"records":[{"id":1761069600000,"text":"2025-10-21T18:00:00Z / dayName: \"Quick workout\" / exercises: {\n}"}],"hasMore":false}}""") }
        logSomething()
        repo.finish(null, WeightUnit.KG)
        assertTrue(posts.isEmpty())
        assertTrue(repo.pending.first().isEmpty())
    }

    @Test fun `a refused workout is parked with the reason, not retried`() = runTest {
        server.handler = { _, _ ->
            if (server.requests.last().first == "GET history") json("""{"data":{"records":[],"hasMore":false}}""")
            else json("""{"error":{"code":"invalid_text","message":"Unknown exercise 'Squatz'"}}""", HttpStatusCode.BadRequest)
        }
        logSomething()
        repo.finish(null, WeightUnit.KG)
        val p = repo.pending.first().single()
        assertTrue(p.error!!.contains("Unknown exercise"))
        repo.drain()
        assertEquals(1, posts.size) // not sent again
        repo.dismiss(p.startTime)
        assertTrue(repo.pending.first().isEmpty())
    }

    @Test fun `finishing with nothing logged just discards`() = runTest {
        repo.start()
        repo.addExercise("Squat, Barbell")
        assertNull(repo.finish(null, WeightUnit.KG))
        assertTrue(server.requests.isEmpty())
        assertNull(repo.current.first())
    }

    @Test fun `a logged set can be corrected without restarting rest`() = runTest {
        repo.start()
        val i = repo.addExercise("Squat, Barbell")
        repo.logSet(i, AdhocSet(5, "100kg"), restSec = 0)
        repo.updateSet(i, 0, AdhocSet(6, "102.5kg"))
        val w = repo.current.first()!!
        assertEquals(AdhocSet(6, "102.5kg"), w.exercises[0].sets.single())
        assertEquals(0L, w.restEndsAt)
    }

    @Test fun `editing a past workout replaces the record`() = runTest {
        server.handler = { _, _ -> json("""{"data":{"id":42,"text":"x"}}""") }
        val raw = "2026-10-01T10:00:00Z / dayName: \"A1\" / exercises: {\n  Squat, Barbell / 3x5 100kg / target: 3x5 100kg 180s\n}"
        assertTrue(repo.startEdit(app.liftodroid.domain.Liftohistory.parse(42, raw)))
        assertFalse(repo.startEdit(app.liftodroid.domain.Liftohistory.parse(43, raw))) // one at a time
        val w = repo.current.first()!!
        assertEquals(42L, w.editOf)
        assertEquals(3, w.exercises.single().sets.size)
        repo.updateSet(0, 2, AdhocSet(6, "100kg"))
        assertNotNull(repo.finish(null, WeightUnit.KG))
        val put = server.requests.single()
        assertEquals("PUT history/42", put.first)
        assertTrue(put.second.contains("Squat, Barbell / 2x5 100kg, 1x6 100kg / target: 3x5 100kg 180s"))
        assertEquals(1, repo.saved.value)
        assertTrue(repo.pending.first().isEmpty())
    }
}
