package app.liftodroid.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneOffset

class RecordsTest {
    private fun rec(id: Long, date: String, body: String) = Liftohistory.parse(id, "${date}T10:00:00Z / exercises: {\n$body\n}")

    private val history = listOf(
        rec(1, "2026-01-01", "  Squat, Barbell / 3x5 100kg"),            // baseline: not a record
        rec(2, "2026-01-08", "  Squat, Barbell / 3x5 105kg"),            // e1RM PR + 5-rep PR
        rec(3, "2026-01-15", "  Squat, Barbell / 3x5 100kg\n  Bench Press / 3x8 60kg"), // nothing beaten; bench baseline
        rec(4, "2026-01-22", "  Squat, Barbell / 1x3 115kg\n  Bench Press / 3x8 62.5kg"), // squat e1RM PR (3 reps is new: no rep PR); bench PRs
    )

    @Test fun `the timeline lists only records beaten, newest first`() {
        val t = Records.timeline(history, WeightUnit.KG)
        assertEquals(listOf("2026-01-22", "2026-01-22", "2026-01-22", "2026-01-08", "2026-01-08"), t.map { it.date.toString().take(10) })
        val squat8 = t.filter { it.date.toString().startsWith("2026-01-08") }
        assertEquals(setOf(RecordKind.E1RM, RecordKind.REPS), squat8.map { it.kind }.toSet())
        assertEquals(100.0, squat8.single { it.kind == RecordKind.REPS }.previous.value, 0.0)
        // A first-ever exercise (Bench on the 15th) sets a baseline only.
        assertTrue(t.none { it.exercise == "Bench Press" && it.date.toString().startsWith("2026-01-15") })
    }

    @Test fun `current bests and sessions per exercise`() {
        val bests = Records.currentBests(history, WeightUnit.KG)
        assertEquals("Squat", bests.first().name)
        assertEquals(4, bests.first().sessions)
        assertEquals(126.5, bests.first().bestE1rm.value, 0.01) // the 115 kg triple: 115 × (1 + 3/30)
    }

    @Test fun `days and week streak`() {
        val days = Records.byDay(history, ZoneOffset.UTC).keys
        assertEquals(4, days.size)
        // Weeks of Jan 1, 8, 15, 22 (Mondays: Dec 29, Jan 5, 12, 19): a 4-week streak seen from Jan 24…
        assertEquals(4, Records.weekStreak(days, LocalDate.parse("2026-01-24"), DayOfWeek.MONDAY))
        // …still 4 early the next week (that week isn't over), and broken once a whole week is missed.
        assertEquals(4, Records.weekStreak(days, LocalDate.parse("2026-01-27"), DayOfWeek.MONDAY))
        assertEquals(0, Records.weekStreak(days, LocalDate.parse("2026-02-10"), DayOfWeek.MONDAY))
    }
}
