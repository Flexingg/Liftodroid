package app.liftodroid.ui.workout

import app.liftodroid.data.remote.CompletedSet
import app.liftodroid.data.remote.EntryDto
import app.liftodroid.data.remote.SetDto
import app.liftodroid.data.remote.WorkoutDto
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
}

sealed interface SetFlowState {
    /** AnimatedContent key: changes only when the card should morph, not on every stepper tap. */
    val phaseKey: String

    data class Ready(val target: SetTarget) : SetFlowState {
        override val phaseKey get() = "ready:${target.setId}"
    }

    data class Logging(val target: SetTarget, val draft: SetDraft) : SetFlowState {
        override val phaseKey get() = "logging:${target.setId}"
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
    ): List<SetTarget> =
        workout.entries.flatMapIndexed { idx, e ->
            val warm = e.warmupSets.mapIndexed { i, s -> s.toTarget(e, idx, i + 1, e.warmupSets.size, rewritePending, unit, profileFor) }
            val work = e.sets.mapIndexed { i, s -> s.toTarget(e, idx, i + 1, e.sets.size, rewritePending, unit, profileFor) }
            warm + work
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
            LocalPhase.Idle -> Unit
        }
        val next = focusSetId?.let(byId::get)?.takeIf { it.completed == null } ?: all.firstOrNull { it.completed == null }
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
            else -> this.plates.orEmpty().mapNotNull { p -> Weight.parse(p.weight)?.let { PlateCount(it, p.num) } }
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
