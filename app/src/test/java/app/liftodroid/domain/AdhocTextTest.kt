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

    private val record = """
        // great session
        2026-10-01T10:00:00Z / program: "GZCLP" / dayName: "A1" / week: 1 / dayInWeek: 1 / duration: 3600s / exercises: {
          Squat, Barbell / 3x5 100kg @8 / warmup: 1x5 60kg / target: 3x5 100kg 180s
          // felt heavy
          Bench Press, Barbell / 3x8 60kg / target: 3x8 60kg 90s
          Bent Over Row, Barbell / 2x10 50kg / target: 2x10 50kg 90s
        }
    """.trimIndent()

    @Test fun `editing keeps everything you didn't touch`() {
        val parsed = Liftohistory.parse(1, record)
        val lines = Liftohistory.exerciseLineIndexes(record)
        assertEquals(listOf(2, 4, 5), lines)
        val ex = parsed.exercises.mapIndexed { k, e ->
            AdhocExercise(e.label, e.warmups.map { AdhocSet(it.reps, it.weight?.toApi(), true) } + e.sets.map { AdhocSet(it.reps, it.weight?.toApi(), false, rpe = it.rpe) }, source = lines[k])
        }
        // Bench: one set corrected to 62.5. Row: removed. Curls: added.
        val bench = ex[1].copy(sets = ex[1].sets.mapIndexed { j, s -> if (j == 2) s.copy(weight = "62.5kg") else s }, dirty = true)
        val w = AdhocWorkout(9, "A1", listOf(ex[0], bench, AdhocExercise("Bicep Curl, Dumbbell", listOf(AdhocSet(12, "12.5kg")))), editOf = 1, original = record)
        assertEquals(
            """
            // great session
            2026-10-01T10:00:00Z / program: "GZCLP" / dayName: "A1" / week: 1 / dayInWeek: 1 / duration: 3600s / exercises: {
              Squat, Barbell / 3x5 100kg @8 / warmup: 1x5 60kg / target: 3x5 100kg 180s
              // felt heavy
              Bench Press, Barbell / 2x8 60kg, 1x8 62.5kg / target: 3x8 60kg 90s
              Bicep Curl, Dumbbell / 1x12 12.5kg
            }
            """.trimIndent(),
            AdhocText.patch(w, WeightUnit.KG),
        )
    }

    @Test fun `a rewritten line keeps RPE, AMRAP and left-side reps`() {
        val text = "2026-10-01T10:00:00Z / exercises: {\n  Squat, Barbell / 2x5 100kg @8, 1x5+ 100kg\n  Lunge, Dumbbell / 1x8|7 20kg\n}"
        val r = Liftohistory.parse(1, text)
        val idx = Liftohistory.exerciseLineIndexes(text)
        val ex = r.exercises.mapIndexed { k, e -> AdhocExercise(e.label, e.sets.map { AdhocSet(it.reps, it.weight?.toApi(), false, it.repsLeft, it.rpe, it.isAmrap, it.holdSec) }, source = idx[k], dirty = true) }
        val out = AdhocText.patch(AdhocWorkout(9, exercises = ex, editOf = 1, original = text), WeightUnit.KG)
        assertEquals("2026-10-01T10:00:00Z / exercises: {\n  Squat, Barbell / 2x5 100kg @8, 1x5+ 100kg\n  Lunge, Dumbbell / 1x8|7 20kg\n}", out)
    }
}
