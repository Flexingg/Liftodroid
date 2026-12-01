package app.liftodroid.wear.session

import app.liftodroid.data.local.CacheDao
import app.liftodroid.data.local.CacheEntity
import app.liftodroid.data.remote.CompletedSet
import app.liftodroid.data.remote.EntryDto
import app.liftodroid.data.remote.SetDto
import app.liftodroid.data.remote.WorkoutDto
import app.liftodroid.ui.workout.SetFlow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class SetTimelineTest {
    private class MemCache : CacheDao {
        val rows = MutableStateFlow<Map<String, CacheEntity>>(emptyMap())
        override suspend fun get(key: String) = rows.value[key]
        override fun observe(key: String): Flow<CacheEntity?> = rows.map { it[key] }
        override suspend fun put(e: CacheEntity) { rows.value = rows.value + (e.key to e) }
    }

    private val start = 1_000_000L
    private val w = WorkoutDto(
        startTime = start,
        entries = listOf(EntryDto("e1", "squat", "barbell", "Squat", sets = listOf(SetDto("aa", 0, reps = 5, weight = "100kg"), SetDto("ab", 1, reps = 5, weight = "100kg")))),
    )
    private val targets = SetFlow.targets(w)

    @Test
    fun `a set starts no earlier than the previous one ended and lasts about 4s a rep`() = runTest {
        val tl = SetTimeline(MemCache())
        tl.record(start, targets[0], CompletedSet(5, weight = "100kg"), at = start + 120_000)
        tl.record(start, targets[1], CompletedSet(5, weight = "100kg"), at = start + 125_000) // logged 5 s later
        val sets = tl.sets(start)
        assertEquals(start + 120_000 - 28_000, sets[0].start) // 5 reps × 4 s + 8 s
        assertEquals(start + 120_000, sets[1].start) // clipped to the previous set's end
        assertEquals("squat", sets[0].exerciseId)
    }

    @Test
    fun `editing a logged set keeps its times, undo removes it`() = runTest {
        val tl = SetTimeline(MemCache())
        tl.record(start, targets[0], CompletedSet(5, weight = "100kg"), at = start + 120_000)
        tl.record(start, targets[0], CompletedSet(6, weight = "102.5kg"), at = start + 900_000)
        val s = tl.sets(start).single()
        assertEquals(start + 120_000, s.end)
        assertEquals(6, s.reps)
        tl.remove(start, "aa")
        assertEquals(0, tl.sets(start).size)
    }

    @Test
    fun `remapped set ids keep their times`() = runTest {
        val tl = SetTimeline(MemCache())
        tl.record(start, targets[0], CompletedSet(5), at = start + 60_000)
        tl.remap(start, mapOf("aa" to "zz"))
        tl.record(start, targets[0].copy(setId = "zz"), CompletedSet(4), at = start + 99_000)
        assertEquals(start + 60_000, tl.sets(start).single().end)
    }
}
