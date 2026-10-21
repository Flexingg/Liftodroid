package app.liftodroid.domain

import org.junit.Assert.assertEquals
import org.junit.Test

class AdhocTextTest {
    private val start = 1_761_069_600_123L // 2025-10-21T18:00:00.123Z

    @Test fun `builds Liftohistory with grouped sets, warm-ups and no program`() {
        val w = AdhocWorkout(
            start, "Arms \"day\"",
            listOf(
                AdhocExercise("Bicep Curl, Dumbbell", listOf(AdhocSet(10, "12.5kg", warmup = true), AdhocSet(8, "15kg"), AdhocSet(8, "15kg"), AdhocSet(6, "17.5kg"))),
                AdhocExercise("Chin Up", listOf(AdhocSet(8, null), AdhocSet(7, "0kg"))),
                AdhocExercise("Hammer Curl"), // nothing logged: left out
            ),
        )
        val text = AdhocText.build(w, start + 45 * 60_000, "felt good\n\nshort on time", WeightUnit.KG)
        assertEquals(
            """
            // felt good
            // short on time
            2025-10-21T18:00:00Z / dayName: "Arms 'day'" / duration: 2700s / exercises: {
              Bicep Curl, Dumbbell / 2x8 15kg, 1x6 17.5kg / warmup: 1x10 12.5kg
              Chin Up / 1x8 0kg, 1x7 0kg
            }
            """.trimIndent(),
            text,
        )
    }

    @Test fun `what we write reads back the same`() {
        val w = AdhocWorkout(start, exercises = listOf(AdhocExercise("Squat, Barbell", listOf(AdhocSet(5, "60kg", true), AdhocSet(5, "100kg"), AdhocSet(5, "100kg")))))
        val r = Liftohistory.parse(start, AdhocText.build(w, start + 600_000, null, WeightUnit.KG))
        assertEquals("Quick workout", r.dayName)
        assertEquals(null, r.program)
        val squat = r.exercises.single()
        assertEquals("Squat, Barbell", squat.label)
        assertEquals(listOf(100.0, 100.0), squat.sets.map { it.weight!!.value })
        assertEquals(60.0, squat.warmups.single().weight!!.value, 0.0)
    }

    @Test fun `only warm-ups still makes a valid line`() {
        val w = AdhocWorkout(start, exercises = listOf(AdhocExercise("Plank", listOf(AdhocSet(1, null, true)))))
        assertEquals(true, AdhocText.build(w, start, null, WeightUnit.LB).contains("  Plank / 1x1 0lb\n"))
    }
}
