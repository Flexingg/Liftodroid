package app.liftodroid.ui

import app.liftodroid.data.ExtraWarmup
import app.liftodroid.data.remote.CompletedSet
import app.liftodroid.data.remote.EntryDto
import app.liftodroid.data.remote.SetDto
import app.liftodroid.data.remote.WorkoutDto
import app.liftodroid.domain.Liftohistory
import app.liftodroid.domain.WeightUnit
import app.liftodroid.ui.workout.PrEvent
import app.liftodroid.ui.workout.SetFlow
import app.liftodroid.ui.workout.Summaries
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SummaryTest {
    private fun set(id: String, reps: Int, w: String, done: Boolean = true) =
        SetDto(setId = id, index = 0, reps = reps, weight = w, completed = if (done) CompletedSet(reps = reps, weight = w) else null)

    private val workout = WorkoutDto(
        startTime = 0, dayName = "A1",
        entries = listOf(
            EntryDto("squat", "squat", "barbell", "Squat", sets = listOf(set("a", 5, "110kg"), set("b", 5, "110kg"), set("c", 5, "110kg", done = false))),
            EntryDto("bench", "bench", "barbell", "Bench Press", sets = listOf(set("d", 8, "60kg"))),
            EntryDto("row", "row", "barbell", "Row", sets = listOf(set("e", 8, "50kg", done = false))),
        ),
    )

    // Squat history: best 5 × 100 kg. Bench has never been done before.
    private val history = listOf(Liftohistory.parse(1, "2026-01-01T10:00:00Z / exercises: {\n  Squat, Barbell / 3x5 100kg\n}"))

    @Test fun `totals count only what was logged`() {
        val s = Summaries.build(SetFlow.targets(workout), emptyList(), history, WeightUnit.KG, "A1", "P", 0, 3_600_000, null)
        assertEquals(listOf("Squat", "Bench Press"), s.exercises.map { it.name }) // Row had nothing logged
        assertEquals(3, s.totalSets)
        assertEquals(18, s.totalReps)
        assertEquals(110.0 * 10 + 60.0 * 8, s.volume, 0.001)
        assertEquals(60L, s.durationMin)
    }

    @Test fun `records are measured against earlier history, and a first-ever lift is not a record`() {
        val s = Summaries.build(SetFlow.targets(workout), emptyList(), history, WeightUnit.KG, "A1", "P", 0, 1, null)
        assertTrue(s.prs.all { it.exercise == "Squat" })
        val e1rm = s.prs.single { it.kind == PrEvent.Kind.E1RM }
        assertEquals(128.33, e1rm.value.value, 0.01) // 110 × (1 + 5/30)
        val reps = s.prs.single { it.kind == PrEvent.Kind.REPS }
        assertEquals(5, reps.reps)
        assertEquals(100.0, reps.previous!!.value, 0.0)
    }

    @Test fun `extra warm-ups appear under their exercise but don't count as work`() {
        val s = Summaries.build(SetFlow.targets(workout), listOf(ExtraWarmup(0, "Squat", 5, "60kg")), history, WeightUnit.KG, null, null, 0, 1, null)
        assertEquals(1, s.exercises.first().warmups.size)
        assertEquals(3, s.totalSets)
    }
}
