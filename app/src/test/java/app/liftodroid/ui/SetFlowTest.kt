package app.liftodroid.ui

import app.liftodroid.data.remote.CompletedSet
import app.liftodroid.data.remote.EntryDto
import app.liftodroid.data.remote.SetDto
import app.liftodroid.data.remote.WorkoutDto
import app.liftodroid.ui.workout.LocalPhase
import app.liftodroid.ui.workout.SetDraft
import app.liftodroid.ui.workout.SetFlow
import app.liftodroid.ui.workout.SetFlowState
import app.liftodroid.ui.workout.AddKind
import app.liftodroid.data.remote.supersetKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SetFlowTest {
    private fun set(id: String, done: Boolean = false, amrap: Boolean = false) =
        SetDto(setId = id, index = 0, reps = 5, weight = "100kg", isAmrap = amrap, timer = 120, completed = if (done) CompletedSet(reps = 5) else null)

    private val w = WorkoutDto(startTime = 1, entries = listOf(EntryDto("squat", "squat", "barbell", "Squat", sets = listOf(set("a", done = true), set("b"), set("c", amrap = true)))))

    @Test fun `ready shows first incomplete set`() {
        val s = SetFlow.resolve(w, emptySet(), 0, 0, LocalPhase.Idle, null, false, now = 100)
        assertEquals("b", (s as SetFlowState.Ready).target.setId)
    }

    @Test fun `rest wins over ready and previews the next set`() {
        val s = SetFlow.resolve(w, emptySet(), restEndsAtMs = 500, restTotalSec = 120, LocalPhase.Idle, null, false, now = 100)
        assertEquals("b", (s as SetFlowState.Resting).next?.setId)
    }

    @Test fun `logging wins over rest so a lifter can fix a set mid-rest`() {
        val t = SetFlow.targets(w).first { it.setId == "c" }
        val s = SetFlow.resolve(w, emptySet(), 500, 120, LocalPhase.Logging("c", SetDraft.from(t)), null, false, 100)
        assertTrue(s is SetFlowState.Logging)
        assertTrue((s as SetFlowState.Logging).target.needsInput) // AMRAP must collect reps
    }

    @Test fun `all done is complete`() {
        val all = w.copy(entries = listOf(w.entries[0].copy(sets = w.entries[0].sets.map { it.copy(completed = CompletedSet(reps = 5)) })))
        assertEquals(SetFlowState.Complete, SetFlow.resolve(all, emptySet(), 0, 0, LocalPhase.Idle, null, false, 100))
    }

    @Test fun `phase key is stable across draft edits so steppers do not re-trigger the morph`() {
        val t = SetFlow.targets(w).first { it.setId == "b" }
        val a = SetFlowState.Logging(t, SetDraft.from(t))
        val b = SetFlowState.Logging(t, SetDraft.from(t).copy(reps = 9))
        assertEquals(a.phaseKey, b.phaseKey)
    }

    private fun lbWorkout(weight: String) = WorkoutDto(
        startTime = 1,
        entries = listOf(EntryDto("squat", "squat", "barbell", "Squat", sets = listOf(SetDto(setId = "a", index = 0, reps = 5, weight = weight, timer = 120)))),
    )

    private val kgBar = app.liftodroid.domain.LoadingProfile(
        app.liftodroid.domain.Weight(20.0, app.liftodroid.domain.WeightUnit.KG), 2,
        listOf(25.0, 20.0, 10.0, 5.0, 2.5, 1.25).map { app.liftodroid.domain.PlateCount(app.liftodroid.domain.Weight(it, app.liftodroid.domain.WeightUnit.KG), 8) },
    )

    @Test fun `auto unit comes from the workout itself`() {
        assertEquals(app.liftodroid.domain.WeightUnit.LB, SetFlow.observedUnit(lbWorkout("135lb")))
        assertEquals(app.liftodroid.domain.WeightUnit.KG, SetFlow.observedUnit(lbWorkout("60kg")))
    }

    @Test fun `a pounds workout shown in pounds is untouched`() {
        val t = SetFlow.targets(lbWorkout("135lb"), unit = app.liftodroid.domain.WeightUnit.LB).single()
        assertEquals(135.0, t.weight!!.value, 0.0)
        assertEquals(app.liftodroid.domain.WeightUnit.LB, t.weight!!.unit)
    }

    @Test fun `forcing kilograms converts the target to a loadable kg weight with matching plates`() {
        val t = SetFlow.targets(lbWorkout("135lb"), unit = app.liftodroid.domain.WeightUnit.KG, profileFor = { kgBar }).single()
        assertEquals(app.liftodroid.domain.WeightUnit.KG, t.weight!!.unit)
        assertEquals(60.0, t.weight!!.value, 0.0)
        assertEquals(listOf(20.0), t.plates.map { it.weight.value }) // 60 kg = 20 bar + 20 kg a side
    }

    private fun ss(entryId: String, name: String, key: String?, n: Int, done: Int = 0, warmups: Int = 0) = EntryDto(
        entryId, entryId, "barbell", name,
        superset = key?.let { kotlinx.serialization.json.JsonPrimitive(it) },
        warmupSets = (1..warmups).map { SetDto(setId = "${entryId}w$it", index = it, isWarmup = true, reps = 5, weight = "40kg") },
        sets = (1..n).map { SetDto(setId = "$entryId$it", index = it, reps = 5, weight = "100kg", completed = if (it <= done) CompletedSet(reps = 5) else null) },
    )

    private fun nextId(w: WorkoutDto) = (SetFlow.resolve(w, emptySet(), 0, 0, LocalPhase.Idle, null, false, 0) as SetFlowState.Ready).target.setId

    @Test fun `a superset alternates between its exercises`() {
        val w = WorkoutDto(startTime = 1, entries = listOf(ss("a", "Bench", "x", 3), ss("b", "Row", "x", 3), ss("c", "Curl", null, 2)))
        assertEquals(listOf("a1", "b1", "a2", "b2", "a3", "b3", "c1", "c2"), SetFlow.executionOrder(SetFlow.targets(w)).map { it.setId })
        assertEquals("a1", nextId(w))
        // After A1 is logged the next set is B1, not A2.
        val afterA1 = w.copy(entries = listOf(ss("a", "Bench", "x", 3, done = 1), ss("b", "Row", "x", 3), ss("c", "Curl", null, 2)))
        assertEquals("b1", nextId(afterA1))
    }

    @Test fun `uneven supersets and warm-ups`() {
        val w = WorkoutDto(startTime = 1, entries = listOf(ss("a", "Bench", "x", 3, warmups = 2), ss("b", "Row", "x", 1)))
        assertEquals(listOf("aw1", "aw2", "a1", "b1", "a2", "a3"), SetFlow.executionOrder(SetFlow.targets(w)).map { it.setId })
    }

    @Test fun `supersets get letters and standalone exercises don't`() {
        val w = WorkoutDto(startTime = 1, entries = listOf(ss("a", "Bench", "x", 1), ss("b", "Row", "x", 1), ss("c", "Squat", null, 1), ss("d", "Curl", "7", 1), ss("e", "Ext", "7", 1)))
        assertEquals(listOf("A", "A", null, "B", "B"), SetFlow.targets(w).map { it.supersetLabel })
    }

    @Test fun `superset field is read whatever its JSON shape`() {
        val json = app.liftodroid.data.remote.LiftosaurApi.LiftoJson
        fun key(raw: String) = json.decodeFromString(EntryDto.serializer(), """{"entryId":"a","exerciseId":"a","name":"A","superset":$raw}""").supersetKey
        assertEquals(null, key("null"))
        assertEquals("ss1", key("\"ss1\""))
        assertEquals("3", key("3"))
        assertEquals("Upper", key("""{"name":"Upper","id":4}"""))
    }

    @Test fun `an added set is numbered after the last set and copies it`() {
        val w = WorkoutDto(startTime = 1, entries = listOf(ss("a", "Bench", null, 3, warmups = 2)))
        val all = SetFlow.targets(w)
        val extra = SetFlow.addTarget(all, 0, AddKind.SET)!!
        assertEquals(4, extra.number)
        assertEquals(false, extra.isWarmup)
        assertEquals(100.0, extra.weight!!.value, 0.0)
        val warm = SetFlow.addTarget(all, 0, AddKind.WARMUP)!!
        assertEquals(3, warm.number)
        assertEquals(true, warm.isWarmup)
        // While adding, the card shows the new set in logging mode.
        val state = SetFlow.resolve(w, emptySet(), 0, 0, LocalPhase.Adding(0, AddKind.SET, SetDraft.from(extra)), null, false, 0)
        assertEquals(AddKind.SET, (state as SetFlowState.Logging).adding)
    }
}
