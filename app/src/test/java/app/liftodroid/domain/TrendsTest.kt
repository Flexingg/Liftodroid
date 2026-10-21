package app.liftodroid.domain

import app.liftodroid.ui.insights.aimFor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

class TrendsTest {
    private fun rec(id: Long, date: String, body: String) = Liftohistory.parse(id, "${date}T10:00:00Z / exercises: {\n$body\n}")

    private val history = listOf(
        rec(1, "2026-01-05", "  Squat, Barbell / 3x5 100kg / warmup: 1x5 60kg\n  Bench Press / 3x8 60kg"), // Mon wk 1
        rec(2, "2026-01-07", "  Squat, Barbell / 3x5 102.5kg"),                                       // Wed wk 1
        rec(3, "2026-01-19", "  Squat, Barbell / 1x3 115kg\n  Squat, Barbell / 1x8 80kg"),            // wk 3
    )

    @Test fun `weekly totals count work sets only and keep empty weeks`() {
        val weeks = Trends.weekly(history, WeightUnit.KG, LocalDate.parse("2026-01-21"), weeks = 3, zone = ZoneOffset.UTC, firstDay = DayOfWeek.MONDAY)
        assertEquals(listOf("2026-01-05", "2026-01-12", "2026-01-19"), weeks.map { it.weekStart.toString() })
        assertEquals(listOf(2, 0, 1), weeks.map { it.workouts })
        // 1500 + 1440 (bench) + 1537.5; the 60 kg warm-up is excluded.
        assertEquals(1500.0 + 1440.0 + 1537.5, weeks[0].tonnage, 0.01)
        assertEquals(345.0 + 640.0, weeks[2].tonnage, 0.01)
    }

    @Test fun `lift share compares the last four weeks with the four before`() {
        val share = Trends.liftShare(history, WeightUnit.KG, Instant.parse("2026-02-10T00:00:00Z"))
        val squat = share.single { it.label == "Squat, Barbell" }
        assertEquals(985.0, squat.recent, 0.01)              // only the 19 Jan session is in the last 28 days
        assertEquals(3037.5, squat.previous, 0.01)
        assertTrue(squat.change!! < 0)
        assertTrue(share.none { it.label == "Bench Press" }) // nothing recent: not listed
    }

    @Test fun `the rep table finds bests, dates and soft spots`() {
        val rows = Trends.repTable(history, "Squat, Barbell", WeightUnit.KG)
        assertEquals(12, rows.size)
        // Best e1RM: 115 × 1.1 = 126.5, so a 5RM "should" be 126.5 / (1 + 5/30) = 108.4.
        val three = rows[2]
        assertEquals(115.0, three.best!!.value, 0.0)
        assertFalse(three.isSoftSpot)                     // the 3RM *is* the e1RM
        assertEquals(117.5, aimFor(three, 2.5)!!, 0.0)    // one step over
        val five = rows[4]
        assertEquals(102.5, five.best!!.value, 0.0)
        assertEquals(Instant.parse("2026-01-07T10:00:00Z"), five.at)
        assertTrue(five.isSoftSpot)                       // 102.5 is more than 5 % under 108.4
        assertEquals(107.5, aimFor(five, 2.5)!!, 0.0)     // the prediction, rounded down to a step
        assertTrue(rows[7].isSoftSpot)                    // 80 × 8 vs a predicted 99.9
        assertNull(rows[1].best)                          // 2 reps never done: not a soft spot…
        assertFalse(rows[1].isSoftSpot)
        assertEquals(117.5, aimFor(rows[1], 2.5)!!, 0.0)  // …but there's still something to aim for (118.6 ↓)
    }
}
