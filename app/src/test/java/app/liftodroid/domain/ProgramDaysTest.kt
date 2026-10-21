package app.liftodroid.domain

import org.junit.Assert.assertEquals
import org.junit.Test

class ProgramDaysTest {
    @Test fun `weeks and days come from the headings`() {
        val days = ProgramDays.parse(
            """
            # Week 1
            ## Push
            Bench Press / 3x5 / 135lb
            ### a note heading that is not a day
            ## Pull
            Row / 3x8
            # Deload
            ## Push
            Bench Press / 3x5 / 95lb
            """.trimIndent(),
        )
        assertEquals(
            listOf(ProgramDay(1, "Week 1", 1, 1, "Push"), ProgramDay(1, "Week 1", 2, 2, "Pull"), ProgramDay(2, "Deload", 1, 3, "Push")),
            days,
        )
    }

    @Test fun `a program without week headings is one week`() {
        val days = ProgramDays.parse("## Day 1\nSquat / 3x5\n## Day 2\nDeadlift / 1x5")
        assertEquals(listOf(1, 1), days.map { it.week })
        assertEquals(listOf(1, 2), days.map { it.dayInWeek })
    }

    @Test fun `empty text has no days`() {
        assertEquals(emptyList<ProgramDay>(), ProgramDays.parse(""))
    }
}
