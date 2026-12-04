package app.liftodroid.data

import app.liftodroid.data.remote.CompletedSet
import app.liftodroid.data.remote.FinishedWorkoutDto
import app.liftodroid.data.remote.LiftosaurApi.Companion.LiftoJson
import app.liftodroid.wearsync.CompanionCommand
import app.liftodroid.wearsync.LiveState
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Companion mode: two repositories (watch = owner, phone = follower) wired back to back the way the Data Layer
 * wires them. Every tap reaches the owner's outbox exactly once; the follower never queues anything while the owner
 * is reachable; and when it isn't, the follower takes the workout over.
 */
class CompanionMirrorTest {
    private val server = FakeServer().apply { online = false }
    private var clock = 1_738_274_512_000L
    private val ownerDao = FakeWorkoutDao()
    private val ownerCache = FakeCacheDao()
    private val owner = WorkoutRepository(server.api(), ownerDao, ownerCache, scheduler = {}, now = { clock })
    private val followerDao = FakeWorkoutDao()
    private val follower = WorkoutRepository(server.api(), followerDao, FakeCacheDao(), scheduler = {}, now = { clock })
    private var reachable = true
    private val sent = mutableListOf<CompanionCommand>()

    private val preview = LiftoJson.decodeFromString<app.liftodroid.data.remote.Envelope<app.liftodroid.data.remote.WorkoutPayload>>(
        """{"data":{"workout":{"programId":"p1","programName":"GZCLP","dayName":"A1","dayData":{"day":1,"week":1,"dayInWeek":1},"startTime":0,
        "entries":[{"entryId":"squat","exerciseId":"squat","equipment":"barbell","name":"Squat","sets":[
        {"setId":"aaaaaa","index":0,"reps":5,"weight":"100kg","timer":180},{"setId":"bbbbbb","index":1,"reps":5,"weight":"100kg","timer":180}]}]}}}""",
    ).data.workout!!
    private val done = CompletedSet(reps = 5, weight = "100kg")

    private suspend fun syncToFollower() {
        val a = owner.active.first()
        if (a == null) follower.endMirror(null, owner.finished.value) else follower.adoptMirror(
            LiveState("watch", true, a.workout, a.restEndsAtMs, a.restTotalSec, a.finishing),
        )
    }

    private fun wire() {
        follower.remote = RemoteDriver { cmd -> if (!reachable) false else { sent += cmd; owner.applyRemote(cmd); true } }
    }

    @Test fun `taps on the follower are carried out once, by the owner`() = runTest {
        wire()
        owner.start(preview)
        syncToFollower()
        assertTrue(follower.active.first()!!.mirrored)

        follower.logSet("aaaaaa", "squat", done, restSec = 180)
        // Shown on the follower at once, queued only on the owner.
        assertEquals(1, follower.active.first()!!.workout.entries[0].sets.count { it.completed != null })
        assertTrue(followerDao.pending().isEmpty())
        assertEquals(listOf("START", "SET"), ownerDao.pending().map { it.kind.name })

        follower.adjustRest(30)
        follower.skipRest()
        syncToFollower()
        assertEquals(0L, owner.active.first()!!.restEndsAtMs)

        // The owner's own taps reach the follower through the published state.
        owner.logSet("bbbbbb", "squat", done, restSec = 180)
        syncToFollower()
        assertEquals(2, follower.active.first()!!.workout.entries[0].sets.count { it.completed != null })
        assertTrue(followerDao.pending().isEmpty())

        follower.finish("felt strong")
        assertTrue(owner.active.first()!!.finishing)
        assertEquals("FINISH", ownerDao.pending().last().kind.name)
        assertTrue(sent.any { it is CompanionCommand.Finish })
    }

    @Test fun `the owner finishing ends the mirror`() = runTest {
        wire()
        owner.start(preview)
        syncToFollower()
        val ended = follower.endMirror(owner.active.first()!!.workout.startTime, FinishedWorkoutDto(id = 1, startTime = owner.active.first()!!.workout.startTime))
        assertEquals("A1", ended!!.workout.dayName)
        assertNull(follower.active.first())
        assertEquals(1L, follower.finished.value!!.id)
    }

    @Test fun `an unreachable owner hands the workout over`() = runTest {
        wire()
        owner.start(preview)
        syncToFollower()
        reachable = false
        follower.logSet("aaaaaa", "squat", done, restSec = 180)
        val a = follower.active.first()!!
        assertFalse(a.mirrored)
        assertEquals(1, a.workout.entries[0].sets.count { it.completed != null })
        assertEquals(listOf("SET"), followerDao.pending().map { it.kind.name })
    }

    @Test fun `a follower never overwrites its own workout`() = runTest {
        follower.start(preview)
        val mine = follower.active.first()!!.workout.startTime
        clock += 5_000
        owner.start(preview)
        syncToFollower()
        assertEquals(mine, follower.active.first()!!.workout.startTime)
        assertFalse(follower.active.first()!!.mirrored)
    }

    @Test fun `the same workout picked up from Liftosaur turns into a live mirror`() = runTest {
        wire()
        owner.start(preview)
        // The phone opened and synced the workout from Liftosaur: a local copy with the same start time, nothing queued.
        follower.adoptRemote(owner.active.first()!!.workout)
        assertFalse(follower.active.first()!!.mirrored)
        owner.logSet("aaaaaa", "squat", done, restSec = 180)
        syncToFollower()
        val a = follower.active.first()!!
        assertTrue(a.mirrored)
        assertEquals(1, a.workout.entries[0].sets.count { it.completed != null })
        assertTrue(a.restEndsAtMs > 0)
        // And from now on the follower's taps go to the owner.
        follower.logSet("bbbbbb", "squat", done, restSec = 180)
        assertTrue(followerDao.pending().isEmpty())
        assertTrue(sent.any { it is CompanionCommand.LogSet })
    }

    @Test fun `the watch never yields its own workout to the phone`() = runTest {
        // Both hold the same workout (both synced it from Liftosaur); each publishes. Only the phone may follow.
        owner.start(preview)
        follower.adoptRemote(owner.active.first()!!.workout)
        val ownerAsWatch = owner // the owner side plays the watch here; it receives the phone's state:
        ownerAsWatch.adoptMirror(LiveState("phone", true, follower.active.first()!!.workout, 0, 0, false))
        assertFalse(ownerAsWatch.active.first()!!.mirrored)
        follower.adoptMirror(LiveState("watch", true, owner.active.first()!!.workout, 0, 0, false))
        assertTrue(follower.active.first()!!.mirrored)
    }

    @Test fun `two followers stuck on each other unstick at the first tap`() = runTest {
        wire()
        owner.start(preview)
        syncToFollower()
        // The v2.18.0 deadlock: the owner ended up following the follower as well, so nobody owned the workout.
        val start = owner.active.first()!!.workout.startTime
        ownerCache.put(app.liftodroid.data.local.CacheEntity("companion_mirror", start.toString(), 0))
        assertTrue(owner.active.first()!!.mirrored)
        follower.logSet("aaaaaa", "squat", done, restSec = 180)
        // The side that receives the tap takes the workout over and carries it out.
        assertFalse(owner.active.first()!!.mirrored)
        assertEquals(1, owner.active.first()!!.workout.entries[0].sets.count { it.completed != null })
        follower.finish("done")
        assertTrue(owner.active.first()!!.finishing)
        assertEquals("FINISH", ownerDao.pending().last().kind.name)
    }

    @Test fun `discarding while following also discards on Liftosaur`() = runTest {
        wire()
        owner.start(preview)
        syncToFollower()
        reachable = true
        follower.discard()
        assertNull(follower.active.first())
        assertEquals(listOf("DISCARD"), followerDao.pending().map { it.kind.name })
    }
}
