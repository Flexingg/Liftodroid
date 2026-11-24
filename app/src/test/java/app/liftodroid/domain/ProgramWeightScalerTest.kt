package app.liftodroid.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProgramWeightScalerTest {

    private val sampleProgram = """
        # Week 1
        ## Push
        // Pause at the bottom
        Bench Press / 2x5 135lb, 1x5+ 150lb / warmup: 1x5 45lb, 1x3 95lb / progress: lp(5lb, 1, 0, 10%, 1, 0)
        Squat, Barbell[1-2] / 3x5 / 200lb / update: custom() {~
          weights += 5lb
        ~}
        Incline Bench Press / 3x8 75% / progress: dp(2.5kg, 8, 12)

        ## Pull
        Bent Over Row, Barbell / 3x8 / 60kg

        # Week 2
        ## Push
        Bench Press / 3x5 / 135lb
    """.trimIndent()

    @Test fun `extractExercises skips warmup, progress, update, and comments`() {
        val summaries = ProgramWeightScaler.extractExercises(sampleProgram)
        assertEquals(listOf("Bench Press", "Squat, Barbell", "Incline Bench Press", "Bent Over Row, Barbell"), summaries.map { it.exerciseName })

        val bench = summaries.first { it.exerciseName == "Bench Press" }
        assertFalse(bench.usesPercentage)
        assertEquals(3, bench.absoluteSlots.size)
        assertEquals(listOf(135.0, 150.0, 135.0), bench.absoluteSlots.map { it.originalWeight.value })
        assertEquals(listOf(1, 1, 2), bench.absoluteSlots.map { it.week })
        assertEquals(listOf("Week 1", "Week 1", "Week 2"), bench.absoluteSlots.map { it.weekName })

        val squat = summaries.first { it.exerciseName == "Squat, Barbell" }
        assertEquals(1, squat.absoluteSlots.size)
        assertEquals(200.0, squat.absoluteSlots.single().originalWeight.value, 1e-9)

        val incline = summaries.first { it.exerciseName == "Incline Bench Press" }
        assertTrue(incline.usesPercentage)
        assertTrue(incline.absoluteSlots.isEmpty())
    }

    @Test fun `planScale matches exercise case-insensitively ignoring equipment suffix and rounds slots`() {
        val slots = ProgramWeightScaler.planScale(
            programText = sampleProgram,
            exerciseName = "bench press, barbell",
            originalWeight = Weight(135.0, WeightUnit.LB),
            completedWeight = Weight(145.0, WeightUnit.LB),
            stepLb = 5.0,
        )
        assertEquals(3, slots.size)
        // Exact match with originalWeight becomes exact completedWeight (145lb)
        assertEquals(145.0, slots[0].scaledWeight.value, 1e-9)
        assertEquals(145.0, slots[2].scaledWeight.value, 1e-9)
        // 150 * (145 / 135) = 161.11 -> rounded to nearest 5lb = 160lb
        assertEquals(160.0, slots[1].scaledWeight.value, 1e-9)
    }

    @Test fun `planScale rounds kg slots using stepKg`() {
        val slots = ProgramWeightScaler.planScale(
            programText = sampleProgram,
            exerciseName = "BENT OVER ROW",
            originalWeight = Weight(50.0, WeightUnit.KG),
            completedWeight = Weight(55.0, WeightUnit.KG),
            stepKg = 2.5,
        )
        assertEquals(1, slots.size)
        // 60 * (55 / 50) = 66kg -> nearest 2.5kg = 65kg
        assertEquals(Weight(65.0, WeightUnit.KG), slots.single().scaledWeight)
    }

    @Test fun `applyEdits replaces exact token ranges on multi-slot lines without corrupting other text`() {
        val slots = ProgramWeightScaler.planScale(
            programText = sampleProgram,
            exerciseName = "Bench Press",
            originalWeight = Weight(135.0, WeightUnit.LB),
            completedWeight = Weight(145.0, WeightUnit.LB),
        )
        val edits = slots.associate { it.id to it.scaledWeight }
        val updated = ProgramWeightScaler.applyEdits(sampleProgram, edits)

        val expected = """
            # Week 1
            ## Push
            // Pause at the bottom
            Bench Press / 2x5 145lb, 1x5+ 160lb / warmup: 1x5 45lb, 1x3 95lb / progress: lp(5lb, 1, 0, 10%, 1, 0)
            Squat, Barbell[1-2] / 3x5 / 200lb / update: custom() {~
              weights += 5lb
            ~}
            Incline Bench Press / 3x8 75% / progress: dp(2.5kg, 8, 12)

            ## Pull
            Bent Over Row, Barbell / 3x8 / 60kg

            # Week 2
            ## Push
            Bench Press / 3x5 / 145lb
        """.trimIndent()
        assertEquals(expected, updated)
    }

    @Test fun `handles programs without week headings, labels, variations, and inline scripts`() {
        val text = """
            ## Full Body
            main: Bench Press | !Bench Press, Dumbbell / 3x8 50lb, 1x8+ 55lb / progress: custom() {~ if (completedReps >= 8) { weights += 5lb } ~}
            // Comment mentioning 100lb should not be parsed
            Overhead Press / 3x5 / 95lb // inline comment 200lb
        """.trimIndent()

        val summaries = ProgramWeightScaler.extractExercises(text)
        assertEquals(listOf("Bench Press, Dumbbell", "Overhead Press"), summaries.map { it.exerciseName })
        assertEquals(listOf(50.0, 55.0), summaries[0].absoluteSlots.map { it.originalWeight.value })
        assertEquals(listOf(1, 1), summaries[0].absoluteSlots.map { it.week })
        assertEquals(listOf(95.0), summaries[1].absoluteSlots.map { it.originalWeight.value })

        val edits = summaries[0].absoluteSlots.associate { it.id to Weight(it.originalWeight.value + 5.0, WeightUnit.LB) }
        val updated = ProgramWeightScaler.applyEdits(text, edits)
        assertTrue(updated.contains("3x8 55lb, 1x8+ 60lb"))
        assertTrue(updated.contains("weights += 5lb"))
        assertTrue(updated.contains("100lb"))
        assertTrue(updated.contains("200lb"))
    }

    @Test fun `supports backslash continuations, askWeight plus suffix, and non-stepped exact completedWeight`() {
        val text = """
            # Week 1
            ## Day 1
            Squat / 3x5 135lb+ / \
              warmup: 1x5 45lb
        """.trimIndent()

        val scaled = ProgramWeightScaler.planScale(
            programText = text,
            exerciseName = "Squat",
            originalWeight = Weight(135.0, WeightUnit.LB),
            completedWeight = Weight(142.5, WeightUnit.LB),
            stepLb = 5.0,
        )
        assertEquals(1, scaled.size)
        assertEquals(142.5, scaled.single().scaledWeight.value, 1e-9)

        val updated = ProgramWeightScaler.applyEdits(text, scaled.associate { it.id to it.scaledWeight })
        assertEquals(
            """
            # Week 1
            ## Day 1
            Squat / 3x5 142.5lb+ / \
              warmup: 1x5 45lb
            """.trimIndent(),
            updated,
        )
    }
}
