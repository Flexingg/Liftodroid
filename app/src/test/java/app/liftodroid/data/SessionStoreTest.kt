package app.liftodroid.data

import app.liftodroid.report.SessionDigest
import app.liftodroid.report.SetTrace
import app.liftodroid.wear.SessionStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class SessionStoreTest {
    private val store = SessionStore(FakeCacheDao(), now = { 0L })

    @Test fun phoneSetsAndWatchDigestComeBackTogether() = runBlocking {
        val a = SetTrace("a", "Squat", "100kg", 5, false, 1_000, 31_000, listOf(0.6f, 0.5f), "phone")
        store.recordPhoneSet(7L, a)
        // Editing the set later keeps its time and speeds, takes the new numbers.
        store.recordPhoneSet(7L, a.copy(reps = 6, start = 90_000, end = 99_000, speeds = emptyList()))
        store.saveDigest(SessionDigest(7L, sets = listOf(a.copy(setId = "b", source = "watch"))))
        val (phone, watch) = store.observe(7L).first()
        assertEquals(listOf(a.copy(reps = 6)), phone)
        assertEquals("b", watch!!.sets.single().setId)
        assertEquals(31_000L, store.lastPhoneEnd(7L))
        assertEquals(emptyList<SetTrace>(), store.phoneSets(8L))
    }
}
