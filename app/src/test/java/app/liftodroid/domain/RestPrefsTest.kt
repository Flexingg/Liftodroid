package app.liftodroid.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RestPrefsTest {
    @Test fun `program rest is used when there is one, the default when there isn't`() {
        val p = RestPrefs(source = RestSource.PROGRAM, defaultSec = 90)
        assertEquals(180, p.restFor(180))
        assertEquals(90, p.restFor(null))
        assertEquals(90, p.restFor(0))
    }

    @Test fun `always mine ignores the program`() {
        assertEquals(150, RestPrefs(source = RestSource.CUSTOM, defaultSec = 150).restFor(180))
    }

    @Test fun `auto-start off means logging a set starts no rest`() {
        assertNull(RestPrefs(autoStart = false).autoRestFor(180))
        assertEquals(180, RestPrefs(autoStart = true).autoRestFor(180))
    }
}
