package app.liftodroid.wear.session

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.liftodroid.data.local.CacheDao
import app.liftodroid.data.local.CacheEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class WristRepTrackerTest {
    private class MemCache : CacheDao {
        val rows = MutableStateFlow<Map<String, CacheEntity>>(emptyMap())
        override suspend fun get(key: String) = rows.value[key]
        override fun observe(key: String): Flow<CacheEntity?> = rows.map { it[key] }
        override suspend fun put(e: CacheEntity) { rows.value = rows.value + (e.key to e) }
    }

    /**
     * [reps] curls/presses: the wrist travels [amp] metres down and back up every [periodMs], at 50 Hz, after a
     * second standing still, with sensor noise. Returns the last sample time.
     */
    private fun WristRepTracker.lift(reps: Int, amp: Double = 0.30, periodMs: Long = 2800, slowdown: Double = 0.0, seed: Int = 1, upFirst: Boolean = false): Long {
        val sign = if (upFirst) -1.0 else 1.0
        val rnd = Random(seed)
        var t = 1_000_000L
        val dt = 20L
        repeat(50) { feed(t, dt, 1f + (rnd.nextFloat() - 0.5f) * 0.01f, 10f, 0f); t += dt }
        for (r in 0 until reps) {
            val p = (periodMs * (1 + slowdown * r)).toLong()
            var s = 0L
            while (s < p) {
                // Position y = sign * amp/2 * (cos(phase) - 1): from the top, down (or up) and back. Acceleration is its
                // second derivative.
                val phase = 2 * PI * s / p
                val omega = 2 * PI / (p / 1000.0)
                val accMs2 = -sign * amp / 2 * omega * omega * kotlin.math.cos(phase)
                val g = 1f + (accMs2 / 9.80665).toFloat() + (rnd.nextFloat() - 0.5f) * 0.02f
                val pitch = 10f + 40f * sin(phase / 2).toFloat()
                feed(t, dt, g, pitch, 0f)
                s += dt; t += dt
            }
        }
        repeat(75) { feed(t, dt, 1f + (rnd.nextFloat() - 0.5f) * 0.01f, 10f, 0f); t += dt }
        return t
    }

    private fun tracker() = WristRepTracker(ApplicationProvider.getApplicationContext(), MemCache(), CoroutineScope(Dispatchers.Unconfined))

    @Test
    fun `counts five reps and measures a speed for each`() {
        val tr = tracker()
        tr.reset("Bench Press", "s1")
        tr.lift(5)
        val ui = tr.ui.value
        assertEquals(5, ui.count)
        assertEquals(5, ui.speeds.size)
        assertTrue("speeds ${ui.speeds}", ui.speeds.all { it > 0.05f })
        val (n, span) = tr.result("s1")!!
        assertEquals(5, n)
        assertTrue(span!!.endMs > span.startMs)
    }

    @Test
    fun `counts a press that goes up first`() {
        val tr = tracker()
        tr.reset("Overhead Press", "s5")
        tr.lift(5, upFirst = true)
        assertEquals(5, tr.ui.value.count)
    }

    @Test
    fun `a set that slows down shows velocity loss`() {
        val tr = tracker()
        tr.reset("Bench Press", "s2")
        tr.lift(6, slowdown = 0.25)
        val ui = tr.ui.value
        assertTrue("count ${ui.count}", ui.count in 5..6)
        assertTrue("loss ${ui.lossPct} speeds ${ui.speeds}", (ui.lossPct ?: 0) >= 20)
    }

    @Test
    fun `standing still counts nothing`() {
        val tr = tracker()
        tr.reset("Squat", "s3")
        var t = 1_000_000L
        val rnd = Random(3)
        repeat(1500) { tr.feed(t, 20, 1f + (rnd.nextFloat() - 0.5f) * 0.02f, 10f + rnd.nextFloat(), 0f); t += 20 }
        assertEquals(0, tr.ui.value.count)
    }

    @Test
    fun `learns from the logged count`() {
        val cache = MemCache()
        val tr = WristRepTracker(ApplicationProvider.getApplicationContext(), cache, CoroutineScope(Dispatchers.Unconfined))
        tr.reset("Curl", "s4")
        tr.lift(5)
        tr.learn("s4", 5)
        assertTrue(cache.rows.value.keys.any { it.startsWith("wear_motion_curl") })
    }

    @Test
    fun `start delay - reps while getting set are not counted`() {
        val tr = tracker()
        // Samples start at t = 1,000,000; one still second, then a rep every 2.8 s. Counting starts after rep 2.
        tr.reset("Bench Press", "s6", countFrom = 1_000_000L + 1_000 + 2 * 2_800 + 200, manual = true)
        assertEquals(RepPhase.ARMING, tr.ui.value.phase)
        tr.lift(5)
        assertEquals(RepPhase.COUNTING, tr.ui.value.phase)
        assertEquals(3, tr.ui.value.count)
    }

    @Test
    fun `stop trim - the last seconds are dropped`() {
        val tr = tracker()
        tr.reset("Bench Press", "s7", manual = true)
        val end = tr.lift(5)
        // 1.5 s standing still after the set, plus most of the last rep: cut 0.7 s into rep 5.
        tr.stop(trimMs = 1_500 + 2_800 - 700, at = end)
        assertEquals(RepPhase.STOPPED, tr.ui.value.phase)
        assertEquals(4, tr.ui.value.count)
        assertEquals(4, tr.result("s7")!!.first)
    }
}
