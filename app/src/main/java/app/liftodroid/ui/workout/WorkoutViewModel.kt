package app.liftodroid.ui.workout

import app.liftodroid.health.HealthMerge
import app.liftodroid.health.WorkoutMeta
import app.liftodroid.report.SetTrace
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.liftodroid.AppContainer
import app.liftodroid.data.ActiveWorkout
import app.liftodroid.data.DrainResult
import app.liftodroid.data.ExtraWarmup
import app.liftodroid.data.remote.EquipmentDto
import app.liftodroid.data.remote.ExerciseDataDto
import app.liftodroid.data.remote.ProgramUpdate
import app.liftodroid.data.remote.WarmupDefaultSetDto
import app.liftodroid.data.toProfile
import app.liftodroid.domain.ExerciseHistory
import app.liftodroid.domain.ExerciseProgress
import app.liftodroid.domain.HistoryRecord
import app.liftodroid.domain.LoadingProfile
import app.liftodroid.domain.LoggedSet
import app.liftodroid.domain.PlateCalculator
import app.liftodroid.domain.ProgramWeightScaler
import app.liftodroid.domain.ProgramWeightSlot
import app.liftodroid.domain.ProgressAnalytics
import app.liftodroid.domain.RestPrefs
import app.liftodroid.domain.Rm1Formula
import app.liftodroid.domain.UnitPref
import app.liftodroid.domain.Weight
import app.liftodroid.domain.WeightUnit
import app.liftodroid.domain.historyFor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import app.liftodroid.data.BarbellUi
import app.liftodroid.domain.barbell.BarbellDecision
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.math.abs

data class WeightDeviation(
    val entryId: String,
    val exerciseName: String,
    val originalWeight: Weight,
    val completedWeight: Weight,
)

data class ProgramWeightUpdateState(
    val deviation: WeightDeviation,
    val programText: String,
    val slots: List<ProgramWeightSlot>,
    val loading: Boolean = false,
    val saving: Boolean = false,
    val error: String? = null,
)

data class WorkoutUi(
    val active: ActiveWorkout?,
    val flow: SetFlowState?,
    val targets: List<SetTarget>,
    /** Loading profiles for [unit], by equipment id. */
    val profiles: Map<String, LoadingProfile>,
    val sync: DrainResult,
    /** The unit weights are shown and logged in: the Settings choice, or the workout's own unit on Auto. */
    val unit: WeightUnit = WeightUnit.KG,
    /** Warm-ups added on this phone (not sent as sets; recorded in the notes on finish). */
    val extraWarmups: List<ExtraWarmup> = emptyList(),
    val rest: RestPrefs = RestPrefs(),
    /** Each exercise's past records, by entry position, for the PR targets. Empty until history loads. */
    val prProgress: Map<Int, ExerciseProgress> = emptyMap(),
    val rm1Formula: Rm1Formula = Rm1Formula.RTS,
    val exerciseData: Map<String, ExerciseDataDto> = emptyMap(),
    val weightDeviations: Map<String, WeightDeviation> = emptyMap(),
)

/** The exercise whose history is being looked at. */
data class ExerciseRef(val name: String, val equipment: String?, val imageUrl: String?)

/** [history] is null while the records are still loading. */
data class HistorySheetState(val ref: ExerciseRef, val history: ExerciseHistory?)

class WorkoutViewModel(val app: AppContainer) : ViewModel() {

    private val repo = app.workouts
    private val phase = MutableStateFlow<LocalPhase>(LocalPhase.Idle)
    private val focus = MutableStateFlow<String?>(null)
    private val lastWasPr = MutableStateFlow(false)
    /** Raw gym equipment. Turned into a LoadingProfile per unit at the point of use, so a lb workout gets the lb bar. */
    private val equipment = MutableStateFlow<Map<String, EquipmentDto>>(emptyMap())
    private var history: Map<String, ExerciseProgress> = emptyMap()

    private val records = MutableStateFlow<List<HistoryRecord>?>(null)
    private val historyRef = MutableStateFlow<ExerciseRef?>(null)
    private val exerciseDataMap = MutableStateFlow<Map<String, ExerciseDataDto>>(emptyMap())
    private val unitPref: StateFlow<UnitPref> = app.settings.prefs.map { it.unitPref }.distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, UnitPref.AUTO)
    private val restPrefs: StateFlow<RestPrefs> = app.settings.prefs.map { it.rest }.distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, RestPrefs())
    private val rm1Formula: StateFlow<Rm1Formula> = app.settings.prefs.map { it.rm1Formula }.distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, Rm1Formula.RTS)

    val programWeightSheet = MutableStateFlow<ProgramWeightUpdateState?>(null)

    /** Non-null while the exercise-history sheet is open. */
    val historySheet: StateFlow<HistorySheetState?> = combine(historyRef, records, unitPref, rm1Formula) { ref, recs, pref, formula ->
        ref?.let {
            HistorySheetState(
                it,
                recs?.let { r ->
                    ProgressAnalytics.historyFor(r, it.name, it.equipment, pref.resolve(ProgressAnalytics.dominantUnit(r)), formula)
                },
            )
        }
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun openHistory(ref: ExerciseRef) { historyRef.value = ref }
    fun closeHistory() { historyRef.value = null }

    fun exerciseDataFor(ref: ExerciseRef): ExerciseDataDto? {
        val map = exerciseDataMap.value
        if (map.isEmpty()) return null
        val name = ref.name.trim()
        val equip = ref.equipment?.trim()?.takeIf { it.isNotEmpty() }
        val candidates = buildList {
            if (equip != null) {
                add("${name}_${equip}")
                add("${name.lowercase()}_${equip.lowercase()}")
                add("${name.lowercase().replace(' ', '_')}_${equip.lowercase()}")
            }
            add(name)
            add(name.lowercase())
        }
        return candidates.firstNotNullOfOrNull { k -> map.values.firstOrNull { it.key.equals(k, ignoreCase = true) } }
            ?: map.values.firstOrNull {
                it.exerciseName?.equals(name, ignoreCase = true) == true &&
                    (equip == null || it.key.contains(equip, ignoreCase = true))
            }
            ?: map.values.firstOrNull { it.exerciseName?.equals(name, ignoreCase = true) == true }
    }

    fun exerciseKeyFor(ref: ExerciseRef): String {
        exerciseDataFor(ref)?.let { return it.key }
        val targetMatch = ui.value.targets.firstOrNull {
            it.exerciseName.equals(ref.name, ignoreCase = true) &&
                (ref.equipment == null || it.equipment.equals(ref.equipment, ignoreCase = true))
        }
        if (targetMatch != null && targetMatch.exerciseKey.isNotBlank()) return targetMatch.exerciseKey
        val cleanName = ref.name.trim().lowercase().replace(Regex("""\s+"""), "_")
        val cleanEquip = ref.equipment?.trim()?.lowercase()?.replace(Regex("""\s+"""), "_")
        return if (!cleanEquip.isNullOrEmpty()) "${cleanName}_${cleanEquip}" else cleanName
    }

    fun saveExerciseRm1(key: String, rm1: String?) = viewModelScope.launch {
        runCatching { app.exerciseData.updateRm1(key, rm1) }
            .onSuccess { updated ->
                exerciseDataMap.update { it + (updated.key to updated) }
                app.toastMessage.value = if (rm1 == null) "Cleared 1RM" else "Saved 1RM"
            }
            .onFailure { e ->
                app.toastMessage.value = e.message ?: "Failed to save 1RM"
            }
    }

    fun saveExerciseWarmups(key: String, warmups: List<WarmupDefaultSetDto>?) = viewModelScope.launch {
        runCatching { app.exerciseData.updateWarmups(key, warmups) }
            .onSuccess { updated ->
                exerciseDataMap.update { it + (updated.key to updated) }
                app.toastMessage.value = "Saved warm-up defaults"
            }
            .onFailure { e ->
                app.toastMessage.value = e.message ?: "Failed to save warm-up defaults"
            }
    }

    // Re-resolve once a second so Rest → Ready happens on time even with nothing else changing.
    private val tick = flow { while (true) { emit(System.currentTimeMillis()); delay(1000) } }

    private class Env(val lastWasPr: Boolean, val equipment: Map<String, EquipmentDto>, val sync: DrainResult, val now: Long, val pref: UnitPref)

    private val env = combine(lastWasPr, equipment, repo.syncState, tick, unitPref, ::Env)

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val warmups = repo.active.map { it?.workout?.startTime }.distinctUntilChanged()
        .flatMapLatest { st -> st?.let(repo::extraWarmups) ?: flowOf(emptyList()) }

    private val baseUi = combine(repo.active, phase, focus, env, warmups) { active, ph, f, env, extras ->
        val workout = active?.workout
        val unit = env.pref.resolve(workout?.let(SetFlow::observedUnit))
        val profiles = env.equipment.mapNotNull { (k, v) -> v.toProfile(unit)?.let { k to it } }.toMap()
        val profileFor: (String?) -> LoadingProfile? = { key -> key?.let(profiles::get) }
        val flow = active?.takeUnless { it.finishing }?.let {
            SetFlow.resolve(it.workout, it.pendingRewriteSetIds, it.restEndsAtMs, it.restTotalSec, ph, f, env.lastWasPr, env.now, unit, profileFor)
        }
        val targets = active?.let { SetFlow.targets(it.workout, it.pendingRewriteSetIds, unit, profileFor) }.orEmpty()
        val deviations = computeWeightDeviations(targets)
        WorkoutUi(
            active = active,
            flow = flow,
            targets = targets,
            profiles = profiles,
            sync = env.sync,
            unit = unit,
            extraWarmups = extras,
            rest = restPrefs.value,
            rm1Formula = rm1Formula.value,
            exerciseData = exerciseDataMap.value,
            weightDeviations = deviations,
        )
    }.flowOn(Dispatchers.Default)

    /** Recomputed only when the exercises, the history, the unit, or the 1RM formula change, not on every tick. */
    private val prProgress = combine(
        repo.active.map { a -> a?.workout?.entries?.mapIndexed { i, e -> Triple(i, e.name, e.equipment) } }.distinctUntilChanged(),
        records, unitPref, rm1Formula,
    ) { entries, recs, pref, formula ->
        val r = recs ?: return@combine emptyMap()
        val list = entries ?: return@combine emptyMap()
        val unit = pref.resolve(ProgressAnalytics.dominantUnit(r))
        list.associate { (i, name, eq) -> i to ProgressAnalytics.historyFor(r, name, eq, unit, formula).progress }
    }.flowOn(Dispatchers.Default)

    val ui: StateFlow<WorkoutUi> = combine(baseUi, prProgress, rm1Formula, exerciseDataMap) { u, p, formula, exData ->
        u.copy(prProgress = p, rm1Formula = formula, exerciseData = exData)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), WorkoutUi(null, null, emptyList(), emptyMap(), DrainResult.Done))

    /** What the barbell camera sees for the set on the card. */
    val barbell = app.barbell.ui

    fun barbellUse() = app.barbell.choose(BarbellUi.Choice.USE_CAMERA)
    fun barbellKeep() = app.barbell.choose(BarbellUi.Choice.KEEP_PLANNED)
    fun barbellReadNow() { app.barbell.readNow() }

    override fun onCleared() {
        app.barbell.setContext(null, null, null, null, isBarbell = false)
        super.onCleared()
    }

    init {
        // The barbell camera watches the bar for the set on the card, and during rest for the set that's next
        // (that's when plates get changed). Only straight-bar lifts; other lifts switch it off.
        viewModelScope.launch {
            ui.map { u ->
                val t = when (val f = u.flow) {
                    is SetFlowState.Ready -> f.target
                    is SetFlowState.Resting -> f.next
                    is SetFlowState.Logging -> f.target.takeIf { f.adding == null && !f.editing }
                    else -> null
                }
                t?.let { Triple(it, it.equipment?.let { e -> u.profiles[e] }, it.equipment == "barbell" && !it.isTimed) }
            }.distinctUntilChanged().collect { x ->
                if (x == null) app.barbell.setContext(null, null, null, null, isBarbell = false)
                else app.barbell.setContext(x.first.setId, x.first.exerciseName, x.first.weight, x.second, x.third)
            }
        }
        // A weight the camera applied by itself: a light tap, so the lifter knows without looking.
        viewModelScope.launch {
            var lastAuto: String? = null
            app.barbell.ui.collect { b ->
                val key = (b.decision as? BarbellDecision.AutoApply)?.let { "${b.setId}:${it.weight}" }
                if (key != null && key != lastAuto) app.haptics.countStarted()
                lastAuto = key
            }
        }
        // A write the server refused (e.g. missing_set_input) gets parked; tell the lifter's hand too.
        viewModelScope.launch {
            var seen = -1
            repo.failedWrites.collect { failed ->
                if (seen >= 0 && failed.size > seen) app.haptics.reject()
                seen = failed.size
            }
        }
        // Again whenever the gym's equipment is edited in Settings.
        viewModelScope.launch {
            app.equipmentVersion.collect {
                val gyms = runCatching { app.insights.gyms() }.getOrNull() ?: return@collect
                equipment.value = runCatching { app.insights.equipment(gyms.currentGymId) }.getOrDefault(emptyMap())
            }
        }
        viewModelScope.launch {
            records.value = runCatching { app.insights.history() }.getOrDefault(emptyList())
        }
        viewModelScope.launch {
            val all = runCatching { app.exerciseData.all() }.getOrDefault(emptyList())
            exerciseDataMap.value = all.associateBy { it.key }
        }
        // Tell the tracker which set the lifter is on, so a start gesture only counts at a set that hasn't started.
        viewModelScope.launch {
            ui.map { u ->
                when (val f = u.flow) {
                    is SetFlowState.Ready -> TrackerContext(f.target.setId, f.target.exerciseName, armed = !f.target.isTimed)
                    is SetFlowState.Logging -> TrackerContext(f.target.setId, f.target.exerciseName, armed = false)
                    else -> TrackerContext(null, null, armed = false)
                }
            }.distinctUntilChanged().collect { app.tracker.setContext(it.setId, it.exercise, it.armed) }
        }
        // Personal-record detection compares against past e1RMs in the unit being shown.
        viewModelScope.launch {
            combine(records, unitPref, rm1Formula) { recs, pref, formula -> Triple(recs, pref, formula) }
                .collect { (recs, pref, formula) ->
                    val r = recs ?: return@collect
                    val u = pref.resolve(ProgressAnalytics.dominantUnit(r))
                    history = ProgressAnalytics.exerciseLabels(r).associateWith { ProgressAnalytics.forExercise(r, it, u, formula) }
                }
        }
    }

    /** The AirPods set tracker (gestures, rep count, speed) for the set on screen. */
    val tracker: StateFlow<app.liftodroid.sensor.hub.TrackerUi> = app.tracker.ui
    fun trackerStart() = app.tracker.startCounting()
    fun trackerStop() = app.tracker.stopCounting()
    fun trackerRestart() = app.tracker.restart()
    fun trackerRetry() = app.tracker.retryNow()
    fun trackerAllowBluetooth() { app.bluetoothPermissionRequests.tryEmit(Unit) }
    fun trackerToggleSensor() = app.tracker.toggleSensor()

    private data class TrackerContext(val setId: String?, val exercise: String?, val armed: Boolean)

    fun focus(setId: String) {
        phase.value = LocalPhase.Idle
        focus.value = setId
    }

    /** Reopen a logged set with what was logged, to correct it. */
    fun editSet(setId: String) {
        val t = ui.value.targets.firstOrNull { it.setId == setId && it.completed != null } ?: return
        focus.value = null
        phase.value = LocalPhase.Logging(t.setId, SetDraft.from(t))
    }

    fun openUpdateProgramWeight(deviation: WeightDeviation) {
        val programId = ui.value.active?.workout?.programId
        programWeightSheet.value = ProgramWeightUpdateState(
            deviation = deviation,
            programText = "",
            slots = emptyList(),
            loading = true,
        )
        viewModelScope.launch {
            val program = runCatching { app.insights.program(programId, forceRefresh = true) }.getOrNull()
                ?: runCatching { app.insights.program(programId, forceRefresh = false) }.getOrNull()
            if (program == null) {
                programWeightSheet.update {
                    it?.copy(loading = false, error = "Couldn't load the current program. Check your connection and try again.")
                }
                return@launch
            }
            val slots = ProgramWeightScaler.planScale(
                programText = program.text,
                exerciseName = deviation.exerciseName,
                originalWeight = deviation.originalWeight,
                completedWeight = deviation.completedWeight,
            )
            programWeightSheet.value = ProgramWeightUpdateState(
                deviation = deviation,
                programText = program.text,
                slots = slots,
                loading = false,
            )
        }
    }

    fun closeUpdateProgramWeight() {
        programWeightSheet.value = null
    }

    fun applyProgramWeightUpdates(edits: Map<String, Weight>) {
        val current = programWeightSheet.value ?: return
        if (edits.isEmpty()) {
            programWeightSheet.value = null
            return
        }
        programWeightSheet.update { it?.copy(saving = true, error = null) }
        viewModelScope.launch {
            try {
                val updatedText = ProgramWeightScaler.applyEdits(current.programText, edits)
                val saved = app.api.updateProgram("current", ProgramUpdate(updatedText))
                app.insights.cacheProgram(saved, ui.value.active?.workout?.programId)
                runCatching { app.workouts.next() }
                programWeightSheet.value = null
                app.toastMessage.value = "Updated ${current.deviation.exerciseName} in program"
            } catch (e: Exception) {
                programWeightSheet.update {
                    it?.copy(saving = false, error = e.message ?: "Failed to update program")
                }
            }
        }
    }

    fun onEvent(e: SetFlowEvent) {
        val state = ui.value.flow
        when (e) {
            // Reps the AirPods counted replace the prescribed ones; logging ends any count still running.
            // ... and the weight the barbell camera saw on the bar replaces the planned one, when it's sure or confirmed.
            SetFlowEvent.LogAsPrescribed -> (state as? SetFlowState.Ready)?.target?.let {
                save(it, SetDraft.from(it).withDetectedReps(app.tracker.takeReps()).withDetectedWeight(app.barbell.weightFor(it.setId)))
            }
            SetFlowEvent.OpenLogging -> (state as? SetFlowState.Ready)?.target?.let {
                phase.value = LocalPhase.Logging(it.setId, SetDraft.from(it).withDetectedReps(app.tracker.takeReps()).withDetectedWeight(app.barbell.weightFor(it.setId)))
            }
            SetFlowEvent.CancelLogging -> phase.value = LocalPhase.Idle
            is SetFlowEvent.Reps -> editDraft { d ->
                if (e.left) d.copy(repsLeft = ((d.repsLeft ?: 0) + e.delta).coerceAtLeast(0))
                else d.copy(reps = (d.reps + e.delta).coerceAtLeast(0))
            }
            is SetFlowEvent.WeightStep -> {
                val t = (state as? SetFlowState.Logging)?.target ?: return
                editDraft { d ->
                    val w = d.weight ?: return@editDraft d
                    val rounding = if (w.unit == WeightUnit.KG) 2.5 else 5.0
                    d.copy(weight = PlateCalculator.step(w, t.equipment?.let { ui.value.profiles[it] }, rounding, e.up))
                }
            }
            is SetFlowEvent.SetReps -> editDraft { d ->
                if (e.left) d.copy(repsLeft = e.value.coerceAtLeast(0)) else d.copy(reps = e.value.coerceAtLeast(0))
            }
            is SetFlowEvent.SetWeight -> editDraft { d -> d.copy(weight = d.weight?.let { Weight(e.value.coerceAtLeast(0.0), it.unit) }) }
            is SetFlowEvent.SetUserVar -> editDraft { d -> d.copy(userVars = d.userVars + (e.name to e.value)) }
            is SetFlowEvent.Rpe -> editDraft { it.copy(rpe = e.value) }
            is SetFlowEvent.UserVar -> editDraft { d -> d.copy(userVars = d.userVars + (e.name to (d.userVars[e.name] ?: 0.0) + e.delta)) }
            SetFlowEvent.Save -> (state as? SetFlowState.Logging)?.let { if (it.adding != null) saveAdded(it) else save(it.target, it.draft) }
            SetFlowEvent.StartHold -> (state as? SetFlowState.Ready)?.target?.let {
                phase.value = LocalPhase.Holding(it.setId, System.currentTimeMillis())
            }
            SetFlowEvent.StopHold -> (state as? SetFlowState.Holding)?.let { h ->
                val held = ((System.currentTimeMillis() - h.startedAtMs) / 1000).toInt()
                if (h.target.isUnilateral && h.leftSideDoneSec == null) {
                    // Right side recorded; run the clock again for the left.
                    phase.value = LocalPhase.Holding(h.target.setId, System.currentTimeMillis(), leftSideDoneSec = held)
                } else {
                    val base = SetDraft.from(h.target)
                    val draft = if (h.target.isUnilateral) base.copy(holdSec = h.leftSideDoneSec, holdLeftSec = held) else base.copy(holdSec = held)
                    if (h.target.needsInput && !h.target.isUnilateral) phase.value = LocalPhase.Logging(h.target.setId, draft)
                    else save(h.target, draft)
                }
            }
            is SetFlowEvent.NudgeRest -> viewModelScope.launch { repo.adjustRest(e.deltaSec) }
            SetFlowEvent.SkipRest -> viewModelScope.launch { repo.skipRest() }
            SetFlowEvent.StartRest -> (state as? SetFlowState.Ready)?.target?.let { t ->
                viewModelScope.launch { repo.startRest(restPrefs.value.restFor(t.restSec, isWarmup = t.isWarmup)) }
            }
            SetFlowEvent.Finish -> finish(null)
            SetFlowEvent.RequestFinish -> Unit // the screen asks for confirmation, then calls finish(notes)
            SetFlowEvent.OpenHistory -> when (state) {
                is SetFlowState.Ready -> state.target
                is SetFlowState.Logging -> state.target
                is SetFlowState.Holding -> state.target
                is SetFlowState.Resting -> state.next
                SetFlowState.Complete, null -> null
            }?.let { openHistory(ExerciseRef(it.exerciseName, it.equipment, it.imageUrl)) }
        }
    }

    private fun editDraft(f: (SetDraft) -> SetDraft) = phase.update { p ->
        when (p) {
            is LocalPhase.Logging -> p.copy(draft = f(p.draft))
            is LocalPhase.Adding -> p.copy(draft = f(p.draft))
            else -> p
        }
    }

    /**
     * "+ Set" / "+ Warm-up" on an exercise: open the logging card for a new set, prefilled from what you just did.
     * A warm-up with no earlier warm-up to copy starts at half the working weight for 5.
     */
    fun startAdding(entryIndex: Int, kind: AddKind) {
        val targets = ui.value.targets
        val t = SetFlow.addTarget(targets, entryIndex, kind) ?: return
        val copiedFromWarmup = kind == AddKind.WARMUP && targets.any { it.entryIndex == entryIndex && it.isWarmup }
        val last = targets.lastOrNull { it.entryIndex == entryIndex && it.isWarmup == copiedFromWarmup && it.completed != null }
        var draft = SetDraft.from(last ?: t).copy(rpe = null, userVars = emptyMap())
        if (kind == AddKind.WARMUP && !copiedFromWarmup) {
            val step = if (ui.value.unit == WeightUnit.KG) 2.5 else 5.0
            draft = draft.copy(reps = 5, weight = draft.weight?.let { Weight(kotlin.math.floor(it.value / 2 / step) * step, it.unit) })
        }
        focus.value = null
        phase.value = LocalPhase.Adding(entryIndex, kind, draft)
    }

    private fun saveAdded(state: SetFlowState.Logging) {
        val t = state.target
        val d = state.draft
        phase.value = LocalPhase.Idle
        when (state.adding) {
            AddKind.WARMUP -> {
                app.haptics.setLogged()
                viewModelScope.launch { repo.addExtraWarmup(ExtraWarmup(t.entryIndex, t.exerciseName, d.reps, d.weight?.toApi())) }
            }
            AddKind.SET, null -> {
                val pr = ProgressAnalytics.isE1rmPr(
                    history[labelFor(t)],
                    LoggedSet(reps = d.reps, repsLeft = d.repsLeft, weight = d.weight, rpe = d.rpe),
                    rm1Formula.value,
                )
                lastWasPr.value = pr
                if (pr) app.haptics.personalRecord() else app.haptics.setLogged()
                // Appended through the API: the server copies the exercise's last set and records what you did.
                viewModelScope.launch {
                    repo.appendSet(t.entryId, d.toCompleted(), restSec = restPrefs.value.autoRestFor(t.restSec, isWarmup = t.isWarmup))
                }
            }
        }
    }

    private fun save(t: SetTarget, d: SetDraft) {
        if (t.completed != null) {
            // An edit: same set, new values. No rest, no record fanfare; the summary and records recompute anyway.
            app.haptics.setLogged()
            phase.value = LocalPhase.Idle
            viewModelScope.launch { repo.logSet(t.setId, t.entryId, d.toCompleted(), restSec = null) }
            // Correcting the set the rep counter just learned from redoes that lesson with the right number.
            app.tracker.correctLogged(t.setId, d.reps)
            app.tracker.afterLogged(d.reps)
            return
        }
        app.barbell.onSetLogged()
        val logged = LoggedSet(reps = d.reps, repsLeft = d.repsLeft, weight = d.weight, rpe = d.rpe, isAmrap = t.isAmrap)
        val pr = !t.isWarmup && ProgressAnalytics.isE1rmPr(history[labelFor(t)], logged, rm1Formula.value)
        lastWasPr.value = pr
        if (pr) app.haptics.personalRecord() else app.haptics.setLogged()
        phase.value = LocalPhase.Idle
        focus.value = null
        viewModelScope.launch {
            // Fire-and-forget into Room: the UI is already in Rest from the optimistic snapshot.
            repo.logSet(t.setId, t.entryId, d.toCompleted(), restSec = restPrefs.value.autoRestFor(t.restSec, isWarmup = t.isWarmup))
        }
        recordForReport(t, d)
        app.tracker.afterLogged(d.reps) // teach the rep counter what you actually did, then get ready for the next set
    }

    /** For the post-workout session report: when this set happened and how fast each rep moved (if the counter ran). */
    private fun recordForReport(t: SetTarget, d: SetDraft) {
        val start = ui.value.active?.workout?.startTime ?: return
        val tr = app.tracker.ui.value
        val speeds = tr.marks.filter { it.hasSpeed }.map { it.mean }
        val now = System.currentTimeMillis()
        val counted = tr.countingSinceMs.takeIf { it in (now - 10 * 60_000)..now }
        viewModelScope.launch {
            val setStart = counted ?: maxOf(app.sessions.lastPhoneEnd(start) ?: start, now - (d.reps.coerceIn(1, 50) * 4_000L + 8_000))
            app.sessions.recordPhoneSet(start, SetTrace(
                setId = t.setId, exercise = t.exerciseName, weight = d.toCompleted().weight,
                reps = d.reps, isWarmup = t.isWarmup, start = setStart, end = now, speeds = speeds, source = "phone",
                exerciseId = t.exerciseKey.substringBefore('_'), equipment = t.equipment, rpe = d.rpe, isAmrap = t.isAmrap,
                holdSec = d.holdSec, repEnds = tr.marks.filter { it.hasSpeed }.map { it.tMs },
            ))
        }
    }

    /** History labels are "Name, Equipment" with the equipment's display name; fall back to bare name. */
    private fun labelFor(t: SetTarget): String =
        history.keys.firstOrNull { it.equals(t.exerciseName, ignoreCase = true) || it.startsWith("${t.exerciseName},", ignoreCase = true) }
            ?: t.exerciseName

    /** Finish now. The summary is built here, on the device, from what was logged, so it shows even offline. */
    fun finish(notes: String?) = viewModelScope.launch {
        val u = ui.value
        val a = u.active ?: return@launch
        val summary = Summaries.build(
            u.targets, u.extraWarmups, records.value.orEmpty(), u.unit,
            a.workout.dayName, a.workout.programName, a.workout.startTime, System.currentTimeMillis(), notes,
        )
        repo.finish(notes)
        app.summary.value = summary
        // Health Connect: written now with what the phone has, rewritten when the watch's heart rate arrives.
        val title = listOfNotNull(a.workout.dayName, a.workout.programName).joinToString(" · ").ifEmpty { "Strength training" }
        app.phoneHealth.saveMeta(WorkoutMeta(a.workout.startTime, summary.endTime, title,
            listOfNotNull(notes?.trim()?.takeIf { it.isNotEmpty() }, "LiftoDroid · Liftosaur").joinToString("\n"),
            sets = u.targets.mapNotNull(HealthMerge::fromTarget)))
        app.phoneHealth.syncLater(a.workout.startTime)
    }
    fun undo(setId: String, entryId: String) = viewModelScope.launch { repo.uncomplete(setId, entryId) }
    fun discard() = viewModelScope.launch { repo.discard() }
    fun keepRemote() = viewModelScope.launch { (ui.value.sync as? DrainResult.Conflict)?.remote?.let { repo.adoptRemote(it) } }
    fun replaceRemote() = viewModelScope.launch { (ui.value.sync as? DrainResult.Conflict)?.remote?.let { repo.discardRemoteAndRetry(it) } }

    companion object {
        fun computeWeightDeviations(targets: List<SetTarget>): Map<String, WeightDeviation> {
            val out = linkedMapOf<String, WeightDeviation>()
            for (entrySets in targets.groupBy { it.entryId }.values) {
                val lastCompletedWork = entrySets.lastOrNull { !it.isWarmup && it.completed != null } ?: continue
                if (lastCompletedWork.askWeight) continue
                val origRaw = lastCompletedWork.originalWeight?.trim()
                if (origRaw != null && origRaw.contains('%')) continue
                val origWeight = origRaw?.let { Weight.parse(it) } ?: lastCompletedWork.weight ?: continue
                if (origWeight.value <= 0.0) continue
                val completedWeight = Weight.parse(lastCompletedWork.completed?.weight) ?: continue
                if (completedWeight.value <= 0.0) continue
                val completedInOrigUnit = completedWeight.to(origWeight.unit)
                if (abs(completedInOrigUnit.value - origWeight.value) > 0.01) {
                    out[lastCompletedWork.entryId] = WeightDeviation(
                        entryId = lastCompletedWork.entryId,
                        exerciseName = lastCompletedWork.exerciseName,
                        originalWeight = origWeight,
                        completedWeight = completedWeight,
                    )
                }
            }
            return out
        }
    }

    private data class Quad<A, B, C, D>(val a: A, val b: B, val c: C, val d: D)
}
