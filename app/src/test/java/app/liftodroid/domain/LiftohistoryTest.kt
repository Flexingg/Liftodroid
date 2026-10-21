package app.liftodroid.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class LiftohistoryTest {

    private val sample = """
        // felt strong
        2026-02-28T10:45:30Z / program: "5/3/1 For Beginners" / dayName: "Push Day" / week: 1 / dayInWeek: 5 / duration: 1235s / exercises: {
          // exercise note
          Bench Press, Barbell / 3x8 185lb @7, 1x6 185lb @9 / warmup: 1x10 95lb, 1x5 135lb / target: 3x8-12 185lb @8 90s
          OHP / 3x10 95lb / target: 3x10 95lb 60s
          Pull Ups / 3x8|7 0lb / target: 3x10 0lb 60s
          Wall Sit / 2x1 0kg 60s, 1x1 0kg 52s / target: 3x1 0kg 60s|45s
          Squat, Barbell / 1x5+ 225lb / target: 1x5+ 225lb 180s
        }
    """.trimIndent()

    @Test fun `parses header and completed sets, ignores targets`() {
        val r = Liftohistory.parse(7, sample)
        assertEquals(Instant.parse("2026-02-28T10:45:30Z"), r.date)
        assertEquals("5/3/1 For Beginners", r.program)
        assertEquals("Push Day", r.dayName)
        assertEquals(1235L, r.durationSec)
        assertEquals("felt strong", r.note)

        val bench = r.exercises.first()
        assertEquals("Bench Press", bench.name)
        assertEquals("Barbell", bench.equipment)
        assertEquals(4, bench.sets.size)
        assertEquals(9.0, bench.sets.last().rpe!!, 0.0)
        assertEquals(2, bench.warmups.size)

        val pullUps = r.exercises[2]
        assertEquals(7, pullUps.sets.first().repsLeft)

        val wallSit = r.exercises[3]
        assertEquals(listOf(60, 60, 52), wallSit.sets.map { it.holdSec })

        assertTrue(r.exercises[4].sets.single().isAmrap)
    }

    @Test fun `e1rm trend and rep PRs across records`() {
        val a = Liftohistory.parse(1, "2026-01-01T10:00:00Z / exercises: {\n  Squat, Barbell / 3x5 100kg\n}")
        val b = Liftohistory.parse(2, "2026-01-08T10:00:00Z / exercises: {\n  Squat, Barbell / 3x5 105kg, 1x1 120kg\n}")
        val p = ProgressAnalytics.forExercise(listOf(b, a), "Squat, Barbell", WeightUnit.KG)
        assertEquals(2, p.e1rm.size)
        assertEquals(116.67, p.e1rm[0].value, 0.01) // 100 × (1 + 5/30)
        assertEquals(122.5, p.e1rm[1].value, 0.01)  // 105×5 beats the 120 single
        assertEquals(120.0, p.repPrs[1]!!.value, 0.0)
        assertEquals(105.0, p.repPrs[5]!!.value, 0.0)
        assertTrue(ProgressAnalytics.isE1rmPr(p, LoggedSet(reps = 5, weight = Weight(110.0, WeightUnit.KG))))
    }
}

class LiftohistoryLenientTest {
    private fun parse(text: String) = Liftohistory.parse(1, text)

    @Test fun `no program, millisecond date, CRLF`() {
        val r = parse("2026-02-28T10:45:30.000Z / dayName: \"Pull\" / exercises: {\r\n  Row, Barbell / 3x8 135lb\r\n}\r\n")
        assertEquals("Pull", r.dayName)
        assertEquals(Instant.parse("2026-02-28T10:45:30Z"), r.date)
        assertEquals(3, r.exercises.single().sets.size)
    }

    @Test fun `offset date and keys in any order`() {
        val r = parse("2026-02-28T10:45:30+02:00 / duration: 90s / week: 2 / dayName: \"A\" / program: \"X\" / exercises: {\n  Squat / 1x5 100kg\n}")
        assertEquals(Instant.parse("2026-02-28T08:45:30Z"), r.date)
        assertEquals(90L, r.durationSec)
        assertEquals("X", r.program)
    }

    @Test fun `no exercises wrapper`() {
        val r = parse("2026-02-28T10:00:00Z / program: \"P\"\nSquat, Barbell / 3x5 100kg\nBench Press, Barbell / 3x8 60kg")
        assertEquals(listOf("Squat", "Bench Press"), r.exercises.map { it.name })
    }

    @Test fun `exercise notes attach to the next exercise`() {
        val r = parse("2026-02-28T10:00:00Z / exercises: {\n  // knee felt off\n  Squat / 3x5 100kg\n  Bench Press / 3x5 60kg\n}")
        assertEquals("knee felt off", r.exercises[0].note)
        assertEquals(null, r.exercises[1].note)
    }

    @Test fun `unreadable text keeps raw instead of throwing`() {
        val r = parse("something totally unexpected\nmore text")
        assertTrue(r.exercises.isEmpty())
        assertTrue(r.raw.contains("unexpected"))
        assertEquals("something totally unexpected", r.rawTitle)
    }

    @Test fun `empty text`() {
        val r = parse("")
        assertTrue(r.exercises.isEmpty())
    }
}

class ExerciseHistoryTest {
    private val a = Liftohistory.parse(1, "2026-01-01T10:00:00Z / dayName: \"A\" / exercises: {\n  Squat, Barbell / 3x5 100kg\n  Bench Press, Barbell / 3x5 60kg\n}")
    private val b = Liftohistory.parse(2, "2026-01-08T10:00:00Z / dayName: \"B\" / exercises: {\n  Squat, Barbell / 3x5 105kg, 1x8 90kg\n  Squat, Hack / 3x10 80kg\n}")

    @Test fun `matches regardless of case and finds the right sessions newest first`() {
        val h = ProgressAnalytics.historyFor(listOf(a, b), "Squat", "barbell", WeightUnit.KG)
        assertEquals(2, h.sessions.size)
        assertEquals("B", h.sessions.first().dayName)
        assertEquals(4, h.sessions.first().sets.size) // the Hack squat is a different exercise
        assertEquals(105.0, h.progress.repPrs[5]!!.value, 0.0)
        assertEquals(2, h.progress.e1rm.size)
    }

    @Test fun `no equipment given matches any variant`() {
        assertEquals(7, ProgressAnalytics.historyFor(listOf(b), "Squat", null, WeightUnit.KG).sessions.first().sets.size)
    }

    @Test fun `unknown exercise is empty not an error`() {
        assertTrue(ProgressAnalytics.historyFor(listOf(a, b), "Deadlift", "barbell", WeightUnit.KG).isEmpty)
    }

    @Test fun `describe groups identical sets`() {
        val sets = Liftohistory.parse(3, "2026-01-01T10:00:00Z / exercises: {\n  Squat / 3x5 100kg, 1x8+ 90kg @9\n}").exercises.single().sets
        assertEquals("3×5 @ 100 kg, 8+ @ 90 kg RPE 9", sets.describe())
    }
}

class HistoryDateAndUnitTest {
    @Test fun `no readable date falls back to the record id (start time in ms)`() {
        val r = Liftohistory.parse(1_772_359_200_000L, "program: \"X\" / exercises: {\n  Squat / 3x5 100lb\n}")
        assertEquals(Instant.ofEpochMilli(1_772_359_200_000L), r.date)
    }

    @Test fun `a readable date wins over the id`() {
        val r = Liftohistory.parse(1_772_359_200_000L, "2026-01-01T10:00:00Z / exercises: {\n  Squat / 3x5 100lb\n}")
        assertEquals(Instant.parse("2026-01-01T10:00:00Z"), r.date)
    }

    @Test fun `tiny ids like the docs example are not mistaken for dates`() {
        assertEquals(null, Liftohistory.parse(1, "program: \"X\" / exercises: {\n  Squat / 3x5 100lb\n}").date)
    }

    @Test fun `e1rm and charts keep working for records whose date came from the id`() {
        val a = Liftohistory.parse(1_772_000_000_000L, "program: \"X\" / exercises: {\n  Squat, Barbell / 3x5 225lb\n}")
        val b = Liftohistory.parse(1_772_600_000_000L, "program: \"X\" / exercises: {\n  Squat, Barbell / 3x5 235lb\n}")
        val p = ProgressAnalytics.forExercise(listOf(b, a), "Squat, Barbell", WeightUnit.LB)
        assertEquals(2, p.e1rm.size)
        assertEquals(WeightUnit.LB, ProgressAnalytics.dominantUnit(listOf(a, b)))
    }
}
