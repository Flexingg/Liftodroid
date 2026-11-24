package app.liftodroid.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RestPrefsTest {
    @Test fun `program rest is used when there is one, explicit 0s is honored, default when null`() {
        val p = RestPrefs(source = RestSource.PROGRAM, defaultSec = 90, warmupDefaultSec = 60)
        assertEquals(180, p.restFor(180))
        assertEquals(90, p.restFor(null))
        assertEquals(0, p.restFor(0))
        assertEquals(90, p.restFor(-1))
        assertEquals(60, p.restFor(null, isWarmup = true))
        assertEquals(45, p.restFor(45, isWarmup = true))
    }

    @Test fun `always mine ignores the program and uses warmupDefaultSec for warmups`() {
        val p = RestPrefs(source = RestSource.CUSTOM, defaultSec = 150, warmupDefaultSec = 75)
        assertEquals(150, p.restFor(180))
        assertEquals(75, p.restFor(180, isWarmup = true))
    }

    @Test fun `auto-start off or 0s rest returns null`() {
        assertNull(RestPrefs(autoStart = false).autoRestFor(180))
        assertEquals(180, RestPrefs(autoStart = true).autoRestFor(180))
        assertNull(RestPrefs(autoStart = true).autoRestFor(0))
        assertEquals(90, RestPrefs(autoStart = true).autoRestFor(null, isWarmup = true))
    }
}
