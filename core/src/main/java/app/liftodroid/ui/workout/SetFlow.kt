package app.liftodroid.ui.workout

import app.liftodroid.data.remote.CompletedSet
import app.liftodroid.data.remote.EntryDto
import app.liftodroid.data.remote.SetDto
import app.liftodroid.data.remote.WorkoutDto
import app.liftodroid.data.remote.supersetKey
import app.liftodroid.domain.LoadingProfile
import app.liftodroid.domain.PlateCalculator
import app.liftodroid.domain.PlateCount
import app.liftodroid.domain.Weight
import app.liftodroid.domain.WeightUnit
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

/** One prescribed set, flattened with everything the card needs to render and validate it. */
data class SetTarget(
    val entryId: String,
    val exerciseName: String,
    val exerciseKey: String,
    val equipment: String?,
    val setId: String,
    val number: Int,
    val count: Int,
    val isWarmup: Boolean,
    val reps: Int?,
    val minReps: Int?,
    val isAmrap: Boolean,
    val weight: Weight?,
    val originalWeight: String?,
    val plates: List<PlateCount>,
    val targetRpe: Double?,
    val logRpe: Boolean,
    val askWeight: Boolean,
    val isUnilateral: Boolean,
    val restSec: Int?,
    val holdSec: Int?,
    val promptedVars: List<String>,
    val completed: CompletedSet?,
    /** An update script may still rewrite this target once queued writes reach the server. */
    val rewritePending: Boolean,
    val imageUrl: String? = null,
    /** Position of the entry in the workout. entryId is not unique, so cards group by this, never by entryId. */
    val entryIndex: Int = 0,
    /** Entries sharing a key are a superset; null = a normal, standalone exercise. */
    val supersetKey: String? = null,
    /** "A", "B"… in order of appearance, for display. */
    val supersetLabel: String? = null,
) {
    val isTimed get() = holdSec != null
    /** Sets the API won't accept without lifter input. Mirrors the `missing_set_input` table. */
    val needsInput get() = isAmrap || askWeight || logRpe || promptedVars.isNotEmpty() || (isTimed && isUnilateral)
    val repsLabel get() = when {
        reps == null -> ""
        minReps != null && minReps != reps -> "$minReps–$reps"
        else -> "$reps"
    } + if (isAmrap) "+" else ""
}

/** What the lifter is entering right now. Prefilled from the target, so "as prescribed" is zero taps. */
data class SetDraft(
    val reps: Int,
    val repsLeft: Int?,
    val weight: Weight?,
    val rpe: Double?,
    val holdSec: Int?,
    val holdLeftSec: Int?,
    val userVars: Map<String, Double>,
) {
    /** Use the weight the barbell camera saw on the bar, if it has one for this set. */
    fun withDetectedWeight(w: Weight?): SetDraft = if (w != null && w.value > 0) copy(weight = w) else this

    /** Use the reps the AirPods counted, if there are any. */
    fun withDetectedReps(n: Int?): SetDraft = if (n != null && n > 0) copy(reps = n) else this

    fun toCompleted() = CompletedSet(
        reps = reps,
        repsLeft = repsLeft,
        weight = weight?.toApi(),
        rpe = rpe,
        setTimer = holdSec,
        setTimerLeft = holdLeftSec,
        userVars = userVars.takeIf { it.isNotEmpty() }?.let { m -> JsonObject(m.mapValues { JsonPrimitive(it.value) }) },
    )

    companion object {
        fun from(t: SetTarget) = SetDraft(
            reps = t.completed?.reps ?: t.reps ?: 0,
            repsLeft = if (t.isUnilateral) (t.completed?.repsLeft ?: t.reps ?: 0) else null,
            weight = Weight.parse(t.completed?.weight) ?: t.weight,
            rpe = t.completed?.rpe ?: t.targetRpe?.takeIf { t.logRpe },
            holdSec = t.completed?.setTimer ?: t.holdSec,
            holdLeftSec = if (t.isTimed && t.isUnilateral) (t.completed?.setTimerLeft ?: t.holdSec) else null,
            userVars = t.promptedVars.associateWith { 0.0 },
        )
    }
}

/** Ephemeral, UI-only phase. Everything durable (completions, rest deadline) lives in Room. */
sealed interface LocalPhase {
    data object Idle : LocalPhase
    data class Logging(val setId: String, val draft: SetDraft) : LocalPhase
    data class Holding(val setId: String, val startedAtMs: Long, val leftSideDoneSec: Int? = null) : LocalPhase
    /** Logging a set the program didn't prescribe, for the exercise at [entryIndex]. */
    data class Adding(val entryIndex: Int, val kind: AddKind, val draft: SetDraft) : LocalPhase
}

enum class AddKind { SET, WARMUP }

sealed interface SetFlowState {
    /** AnimatedContent key: changes only when the card should morph, not on every stepper tap. */
    val phaseKey: String

    data class Ready(val target: SetTarget, val detectedReps: Int? = null) : SetFlowState {
        override val phaseKey get() = "ready:${target.setId}"
    }

    data class Logging(val target: SetTarget, val draft: SetDraft, val adding: AddKind? = null, val detectedReps: Int? = null) : SetFlowState {
        override val phaseKey get() = "logging:${target.setId}:$adding"
        /** Changing a set that's already logged: saving updates it in place and doesn't start a rest. */
        val editing: Boolean get() = adding == null && target.completed != null
    }

    data class Holding(val target: SetTarget, val startedAtMs: Long, val leftSideDoneSec: Int?) : SetFlowState {
        override val phaseKey get() = "holding:${target.setId}:${leftSideDoneSec != null}"
    }

    data class Resting(val endsAtMs: Long, val totalSec: Int, val next: SetTarget?, val isPr: Boolean) : SetFlowState {
        override val phaseKey get() = "resting"
    }

    data object Complete : SetFlowState {
        override val phaseKey get() = "complete"
    }
}

object SetFlow {

    /** The unit the workout's own weights are written in: what "Auto" means. */
    fun observedUnit(workout: WorkoutDto): WeightUnit? =
        workout.entries.asSequence().flatMap { it.warmupSets.asSequence() + it.sets.asSequence() }
            .mapNotNull { Weight.parse(it.weight)?.unit }.firstOrNull()

    /**
     * [unit] = the unit to show and log in. Targets written in another unit are converted and snapped to what the
     * gym's bar can load ([profileFor] gives that equipment's plates, already in [unit]).
     */
    fun targets(
        workout: WorkoutDto,
        rewritePending: Set<String> = emptySet(),
        unit: WeightUnit? = null,
        profileFor: (String?) -> LoadingProfile? = { null },
    ): List<SetTarget> {
        // Letter supersets in order of first appearance: A, B, C…
        val letters = workout.entries.mapNotNull { it.supersetKey }.distinct().withIndex().associate { (i, k) -> k to ('A' + i).toString() }
        return workout.entries.flatMapIndexed { idx, e ->
            val warm = e.warmupSets.mapIndexed { i, s -> s.toTarget(e, idx, i + 1, e.warmupSets.size, rewritePending, unit, profileFor) }
            val work = e.sets.mapIndexed { i, s -> s.toTarget(e, idx, i + 1, e.sets.size, rewritePending, unit, profileFor) }
            (warm + work).map { it.copy(supersetKey = e.supersetKey, supersetLabel = e.supersetKey?.let(letters::get)) }
        }
    }

    /** Id of the not-yet-existing set being added; the real id is generated when it's saved. */
    const val NEW_SET_ID = "new-set"

    /** The set being added, shaped like the exercise's last set (or last warm-up) and numbered after it. */
    fun addTarget(all: List<SetTarget>, entryIndex: Int, kind: AddKind): SetTarget? {
        val sets = all.filter { it.entryIndex == entryIndex }
        val warm = sets.filter { it.isWarmup }
        val work = sets.filterNot { it.isWarmup }
        val template = (if (kind == AddKind.WARMUP) warm.lastOrNull() else null) ?: work.lastOrNull() ?: sets.lastOrNull() ?: return null
        val n = (if (kind == AddKind.WARMUP) warm.size else work.size) + 1
        return template.copy(
            setId = NEW_SET_ID, number = n, count = n, isWarmup = kind == AddKind.WARMUP,
            completed = null, isAmrap = false, logRpe = false, askWeight = false, promptedVars = emptyList(), rewritePending = false,
        )
    }

    /**
     * The order sets are actually done in. Standalone exercises: all their sets, in order. A superset: each member's
     * warm-ups first, then work sets alternating round by round (A1, B1, A2, B2…), so the next set is always the
     * other exercise. Rest times are left as Liftosaur sends them; it already applies its superset timer per set.
     */
    fun executionOrder(all: List<SetTarget>): List<SetTarget> {
        val byEntry = all.groupBy { it.entryIndex }
        val out = ArrayList<SetTarget>(all.size)
        val placed = HashSet<Int>()
        for ((idx, sets) in byEntry) {
            if (idx in placed) continue
            val key = sets.first().supersetKey
            if (key == null) {
                out += sets
                placed += idx
                continue
            }
            val members = byEntry.filterValues { it.first().supersetKey == key }
            placed += members.keys
            members.values.forEach { m -> out += m.filter { it.isWarmup } }
            val work = members.values.map { m -> m.filterNot { it.isWarmup } }
            for (round in 0 until (work.maxOfOrNull { it.size } ?: 0)) work.forEach { w -> w.getOrNull(round)?.let(out::add) }
        }
        return out
    }

    /**
     * The single source of truth for what the bottom card shows.
     * Priority: an explicit in-progress interaction (logging / holding) > rest countdown > next set.
     */
    fun resolve(
        workout: WorkoutDto,
        rewritePending: Set<String>,
        restEndsAtMs: Long,
        restTotalSec: Int,
        phase: LocalPhase,
        focusSetId: String?,
        lastWasPr: Boolean,
        now: Long,
        unit: WeightUnit? = null,
        profileFor: (String?) -> LoadingProfile? = { null },
    ): SetFlowState {
        val all = targets(workout, rewritePending, unit, profileFor)
        val byId = all.associateBy { it.setId }
        when (phase) {
            is LocalPhase.Logging -> byId[phase.setId]?.let { return SetFlowState.Logging(it, phase.draft) }
            is LocalPhase.Holding -> byId[phase.setId]?.let { return SetFlowState.Holding(it, phase.startedAtMs, phase.leftSideDoneSec) }
            is LocalPhase.Adding -> addTarget(all, phase.entryIndex, phase.kind)?.let { return SetFlowState.Logging(it, phase.draft, phase.kind) }
            LocalPhase.Idle -> Unit
        }
        val next = focusSetId?.let(byId::get)?.takeIf { it.completed == null } ?: executionOrder(all).firstOrNull { it.completed == null }
        if (restEndsAtMs > now) return SetFlowState.Resting(restEndsAtMs, restTotalSec, next, lastWasPr)
        return next?.let { SetFlowState.Ready(it) } ?: SetFlowState.Complete
    }

    private fun SetDto.toTarget(
        e: EntryDto, entryIndex: Int, number: Int, count: Int, rewrite: Set<String>, unit: WeightUnit?, profileFor: (String?) -> LoadingProfile?,
    ): SetTarget {
        val original = Weight.parse(weight)
        val profile = profileFor(e.equipment)
        val shown = if (unit != null && original != null) PlateCalculator.convert(original, unit, profile) else original
        val converted = shown != null && original != null && shown.unit != original.unit
        val plates = when {
            // Server plates are in the server's unit; once converted, recompute them for the unit we show.
            converted && profile != null -> PlateCalculator.breakdown(shown!!, profile).perSide
            converted -> emptyList()
            // Liftosaur counts plates across both sides ("num": 4 = two each side); everything here shows one side.
            else -> {
                val sides = (profile?.multiplier ?: 2).coerceAtLeast(1)
                this.plates.orEmpty().mapNotNull { p -> Weight.parse(p.weight)?.let { PlateCount(it, (p.num / sides).coerceAtLeast(1)) } }
            }
        }
        return toTargetInternal(e, entryIndex, number, count, rewrite, shown, plates)
    }

    private fun SetDto.toTargetInternal(
        e: EntryDto, entryIndex: Int, number: Int, count: Int, rewrite: Set<String>, shownWeight: Weight?, shownPlates: List<PlateCount>,
    ) = SetTarget(
        entryId = e.entryId,
        exerciseName = e.name,
        exerciseKey = listOfNotNull(e.exerciseId, e.equipment).joinToString("_"),
        equipment = e.equipment,
        setId = setId,
        number = number,
        count = count,
        isWarmup = isWarmup,
        reps = reps,
        minReps = minReps,
        isAmrap = isAmrap,
        weight = shownWeight,
        originalWeight = originalWeight,
        plates = shownPlates,
        targetRpe = rpe,
        logRpe = logRpe,
        askWeight = askWeight,
        isUnilateral = isUnilateral,
        restSec = timer,
        holdSec = setTimer,
        promptedVars = e.promptedVars.mapNotNull { v ->
            (v as? JsonPrimitive)?.contentOrNull ?: (v as? JsonObject)?.get("name")?.jsonPrimitive?.contentOrNull
        },
        completed = completed,
        rewritePending = setId in rewrite,
        imageUrl = e.imageUrl,
        entryIndex = entryIndex,
    )
}
