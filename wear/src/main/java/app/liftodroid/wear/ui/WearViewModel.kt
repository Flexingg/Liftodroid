package app.liftodroid.wear.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.liftodroid.data.ActiveWorkout
import app.liftodroid.data.DrainResult
import app.liftodroid.data.remote.ApiException
import app.liftodroid.data.remote.WorkoutDto
import app.liftodroid.domain.ProgramDay
import app.liftodroid.domain.ProgramDays
import app.liftodroid.domain.Weight
import app.liftodroid.domain.WeightUnit
import app.liftodroid.ui.workout.AddKind
import app.liftodroid.ui.workout.LocalPhase
import app.liftodroid.ui.workout.SetDraft
import app.liftodroid.ui.workout.SetFlow
import app.liftodroid.ui.workout.SetFlowState
import app.liftodroid.ui.workout.SetTarget
import app.liftodroid.wear.container
import app.liftodroid.wear.data.PhoneBridge
import app.liftodroid.wear.data.WearPrefs
import app.liftodroid.wear.data.PinchMode
import app.liftodroid.wear.session.RepPhase
import app.liftodroid.wear.session.FinishedSummary
import app.liftodroid.wear.session.LiveHealth
import app.liftodroid.wear.session.WorkoutController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlin.math.max

/** A value on the set card the crown can change. Tap a value to select it, turn the crown to change it. */
sealed interface Field {
    data object Weight : Field
    data object Reps : Field
    /** Second side of a unilateral set. */
    data object RepsLeft : Field
    data object Rpe : Field
    data class Var(val name: String) : Field
}

data class UpNextUi(
    val loading: Boolean = true,
    val preview: WorkoutDto? = null,
    /** Non-null when the lifter picked a day other than the scheduled one. */
    val chosenDay: ProgramDay? = null,
    val error: String? = null,
    val offline: Boolean = false,
)

/** Everything the workout pages render, derived in one place. */
data class WorkoutUi(
    val active: ActiveWorkout,
    val flow: SetFlowState,
    val targets: List<SetTarget>,
    val order: List<SetTarget>,
    val unit: WeightUnit,
    /** What Done will log for the set on the card (prefilled from the target: "as prescribed" is zero edits). */
    val draft: SetDraft?,
    val focus: Field,
) {
    /** The set the card is about: the one to do, being edited, or held. */
    val target: SetTarget? get() = when (val f = flow) {
        is SetFlowState.Ready -> f.target
        is SetFlowState.Logging -> f.target
        is SetFlowState.Holding -> f.target
        is SetFlowState.Resting -> f.next
        SetFlowState.Complete -> null
    }
    val loggedSets get() = targets.count { it.completed != null }
    val editing get() = (flow as? SetFlowState.Logging)?.editing == true
    /** The fields the card shows for [target], in tap order. */
    fun fields(t: SetTarget): List<Field> = buildList {
        if (t.weight != null || t.askWeight) add(Field.Weight)
        if (!t.isTimed) add(Field.Reps)
        if (t.isUnilateral && !t.isTimed) add(Field.RepsLeft)
        if (t.logRpe) add(Field.Rpe)
        t.promptedVars.forEach { add(Field.Var(it)) }
    }
}

class WearViewModel(app: Application) : AndroidViewModel(app) {
    private val c = app.container
    val controller = c.controller
    /** Companion mode is on and the phone is in reach. */
    val phoneLinked = c.companion.connected

    val prefs: StateFlow<WearPrefs?> = c.settings.prefs.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val active: StateFlow<ActiveWorkout?> = c.workouts.active.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val sync: StateFlow<DrainResult> = c.workouts.syncState
    val health: StateFlow<LiveHealth> = c.tracker.live
    val summary: StateFlow<FinishedSummary?> = controller.summary
    val finishing: StateFlow<Boolean> = controller.finishing
    /** The server's answer to the last finish (null until the outbox has delivered it). */
    val finishedRemote = c.workouts.finished

    private val _upNext = MutableStateFlow(UpNextUi())
    val upNext: StateFlow<UpNextUi> = _upNext
    private val _days = MutableStateFlow<List<ProgramDay>?>(null)
    val days: StateFlow<List<ProgramDay>?> = _days

    private val phase = MutableStateFlow<LocalPhase>(LocalPhase.Idle)
    private val focusSetId = MutableStateFlow<String?>(null)
    private val drafts = MutableStateFlow<Map<String, SetDraft>>(emptyMap())
    private val focusField = MutableStateFlow<Field?>(null)

    /** Live rep count and bar speed for the set on the card. */
    val reps: StateFlow<app.liftodroid.wear.session.RepUi> = c.reps.ui
    /** Set ids whose reps were changed by hand: the counted reps no longer overwrite them. */
    private val repsEdited = MutableStateFlow<Set<String>>(emptySet())
    /** Workout notes, typed or dictated, sent with the finish. */
    val notes = MutableStateFlow("")
    val historyRecords = c.history.records

    /** Validating a typed API key. */
    val keyCheck = MutableStateFlow<String?>(null)

    init {
        viewModelScope.launch {
            if (c.settings.apiKey() == null) {
                PhoneBridge.pullConfig(app)
                if (c.settings.apiKey() == null) PhoneBridge.requestConfig(app)
            }
        }
        viewModelScope.launch {
            // Keep the foreground service alive for any live workout (including one adopted from the phone).
            active.collect { a ->
                if (a != null && !a.finishing) controller.ensureService()
                if (a == null) { phase.value = LocalPhase.Idle; focusSetId.value = null; drafts.value = emptyMap() }
            }
        }
    }

    private val counted = c.reps.ui.map { it.setId to it.count }.distinctUntilChanged()
    private val inputs = combine(phase, focusSetId, drafts, focusField, combine(counted, repsEdited) { a, b -> a to b }) { p, f, d, ff, cr ->
        Inputs(p, f, d, ff, cr.first, cr.second)
    }
    private data class Inputs(
        val phase: LocalPhase, val focusSetId: String?, val drafts: Map<String, SetDraft>, val field: Field?,
        val counted: Pair<String?, Int>, val edited: Set<String>,
    )

    /**
     * Emits once now and once more the moment the current rest runs out, so the card flips from rest to the next set
     * without anything ticking. (Countdowns tick inside the few composables that draw them, nowhere else.)
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val restBoundary = active.map { it?.restEndsAtMs ?: 0L }.distinctUntilChanged().flatMapLatest { endsAt ->
        flow {
            emit(Unit)
            val wait = endsAt - System.currentTimeMillis()
            if (wait > 0) { delay(wait + 50); emit(Unit) }
        }
    }

    /** Recomputed only when the workout, the card's inputs, settings or the rest state change; never on a timer. */
    val workout: StateFlow<WorkoutUi?> = combine(active, inputs, prefs, restBoundary) { a, i, p, _ ->
        if (a == null || p == null) return@combine null
        val now = System.currentTimeMillis()
        val unit = p.unitPref.resolve(SetFlow.observedUnit(a.workout))
        val targets = SetFlow.targets(a.workout, a.pendingRewriteSetIds, unit)
        val flow = SetFlow.resolve(a.workout, a.pendingRewriteSetIds, a.restEndsAtMs, a.restTotalSec, i.phase, i.focusSetId, false, now, unit)
        val target = when (flow) {
            is SetFlowState.Ready -> flow.target
            is SetFlowState.Logging -> flow.target
            is SetFlowState.Holding -> flow.target
            else -> null
        }
        val draft = target?.let { t ->
            val base = (flow as? SetFlowState.Logging)?.draft ?: i.drafts[t.setId] ?: SetDraft.from(t)
            // Reps the wrist counted fill the card, until you change them yourself.
            if (flow is SetFlowState.Ready && i.counted.first == t.setId && t.setId !in i.edited) base.withDetectedReps(i.counted.second) else base
        }
        val ui = WorkoutUi(a, flow, targets, SetFlow.executionOrder(targets), unit, draft, Field.Reps)
        val fields = target?.let(ui::fields).orEmpty()
        ui.copy(focus = i.field?.takeIf { it in fields } ?: fields.firstOrNull { it == Field.Reps } ?: fields.firstOrNull() ?: Field.Reps)
    }
        .distinctUntilChanged()
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** The double pinch from anywhere in the workout: whatever the set card's main action is right now. */
    fun primaryAction(onFinish: () -> Unit) {
        val p = prefs.value
        val ui = workout.value
        val ready = (ui?.flow as? SetFlowState.Ready)?.target
        if (p?.pinchMode == PinchMode.START_STOP && p.repCounting && ready != null && !ready.isTimed) {
            startStopPinch(ready, p)
            return
        }
        when (ui?.flow) {
            is SetFlowState.Ready, is SetFlowState.Logging -> logCurrent()
            is SetFlowState.Holding -> stopHold()
            is SetFlowState.Resting -> skipRest()
            SetFlowState.Complete -> onFinish()
            null -> Unit
        }
    }

    // ------------------------------------------------------------------ up next

    fun refreshUpNext() = viewModelScope.launch {
        if (c.settings.apiKey() == null) return@launch
        launch { c.history.refresh() }
        _upNext.update { it.copy(loading = true, error = null) }
        c.workouts.reconcileWithServer()
        val chosen = _upNext.value.chosenDay
        try {
            val preview = if (chosen != null) c.api.next(null, chosen.week, chosen.dayInWeek) else c.workouts.next()
            _upNext.update { it.copy(loading = false, preview = preview, offline = false) }
            app.liftodroid.wear.surface.WearSurfaces.refresh(getApplication())
        } catch (e: ApiException.Http) {
            _upNext.update { it.copy(loading = false, error = if (e.isAuth) "Key rejected. Premium needed?" else e.code) }
        } catch (e: ApiException.Offline) {
            _upNext.update { it.copy(loading = false, preview = it.preview ?: c.workouts.cachedNext(), offline = true) }
        }
    }

    fun loadDays() = viewModelScope.launch {
        _days.value = runCatching { ProgramDays.parse(c.api.program().text) }.getOrNull() ?: emptyList()
    }

    fun chooseDay(day: ProgramDay?) {
        _upNext.update { it.copy(chosenDay = day, preview = null) }
        refreshUpNext()
    }

    fun start(onStarted: () -> Unit) = viewModelScope.launch {
        val preview = _upNext.value.preview ?: c.workouts.cachedNext() ?: return@launch
        controller.start(preview)
        launch { c.history.refresh() }
        _upNext.update { it.copy(chosenDay = null) }
        onStarted()
    }

    // ------------------------------------------------------------------ set card

    fun selectField(f: Field) { focusField.value = f }

    /** One crown detent (or a stepper tap) on the selected value. */
    fun adjust(delta: Int) {
        val ui = workout.value ?: return
        val t = ui.target ?: return
        val d = ui.draft ?: return
        val next = when (val f = ui.focus) {
            Field.Weight -> {
                val w = d.weight ?: Weight.zero(ui.unit)
                val step = if (w.unit == WeightUnit.KG) 2.5 else 5.0
                d.copy(weight = Weight(max(0.0, w.value + delta * step), w.unit))
            }
            Field.Reps -> d.copy(reps = (d.reps + delta).coerceIn(0, 999)).also { repsEdited.update { e -> e + t.setId } }
            Field.RepsLeft -> d.copy(repsLeft = ((d.repsLeft ?: d.reps) + delta).coerceIn(0, 999))
            Field.Rpe -> d.copy(rpe = ((d.rpe ?: t.targetRpe ?: 8.0) + delta * 0.5).coerceIn(1.0, 10.0))
            is Field.Var -> d.copy(userVars = d.userVars + (f.name to ((d.userVars[f.name] ?: 0.0) + delta)))
        }
        val p = phase.value
        if (p is LocalPhase.Logging && p.setId == t.setId) phase.value = p.copy(draft = next)
        else if (p is LocalPhase.Adding) phase.value = p.copy(draft = next)
        else drafts.update { it + (t.setId to next) }
    }

    /** Done / Log / Update: log the card's set exactly as shown. */
    fun logCurrent() = viewModelScope.launch {
        val ui = workout.value ?: return@launch
        // Only a card showing a set can log one (a stale tap or pinch during the rest morph must not log the next set).
        if (ui.flow !is SetFlowState.Ready && ui.flow !is SetFlowState.Logging) return@launch
        val t = ui.target ?: return@launch
        val p = prefs.value ?: return@launch
        if (ui.flow is SetFlowState.Ready && t.isTimed) {
            phase.value = LocalPhase.Holding(t.setId, System.currentTimeMillis())
            return@launch
        }
        val draft = ui.draft ?: SetDraft.from(t)
        val rest = p.rest.autoRestFor(t.restSec, t.isWarmup)
        c.reps.end()
        val measured = c.reps.result(t.setId)?.second
        val mine = c.reps.ui.value.setId == t.setId
        val speeds = if (mine) c.reps.ui.value.speeds else emptyList()
        val repEnds = if (mine) c.reps.repMarks().map { it.endMs } else emptyList()
        controller.log(ui.active, t, draft.toCompleted(), rest, measured, speeds, repEnds)
        // Whatever was logged is what the counter learns from (a corrected count is the best lesson).
        if (ui.flow is SetFlowState.Ready) c.reps.learn(t.setId, draft.reps)
        c.restAlarm.confirm()
        resetCard(t.setId)
    }

    /** Timed sets: stop the hold. A unilateral hold does the right side, then the left. */
    fun stopHold() = viewModelScope.launch {
        val ui = workout.value ?: return@launch
        val h = phase.value as? LocalPhase.Holding ?: return@launch
        val t = ui.target ?: return@launch
        val held = ((System.currentTimeMillis() - h.startedAtMs) / 1000).toInt()
        if (t.isUnilateral && h.leftSideDoneSec == null) {
            phase.value = LocalPhase.Holding(t.setId, System.currentTimeMillis(), leftSideDoneSec = held)
            c.restAlarm.confirm()
            return@launch
        }
        val draft = (drafts.value[t.setId] ?: SetDraft.from(t)).copy(
            holdSec = h.leftSideDoneSec ?: held,
            holdLeftSec = if (h.leftSideDoneSec != null) held else null,
        )
        val rest = prefs.value?.rest?.autoRestFor(t.restSec, t.isWarmup)
        controller.log(ui.active, t, draft.toCompleted(), rest)
        c.restAlarm.confirm()
        resetCard(t.setId)
    }

    fun cancelHold() { phase.value = LocalPhase.Idle }

    /** Start/stop mode: pinch 1 arms counting (after the start delay), pinch 2 stops it (trimmed), pinch 3 logs. */
    private fun startStopPinch(t: SetTarget, p: WearPrefs) {
        val r = c.reps.ui.value
        val mine = r.setId == t.setId
        when {
            !mine || (!r.tracking && r.phase != RepPhase.STOPPED) -> {
                c.reps.begin(t.exerciseName, t.setId, p.batterySaver, startDelayMs = p.startDelaySec * 1000L, manual = true)
                c.restAlarm.confirm()
            }
            r.tracking -> {
                c.reps.stop(trimMs = p.stopTrimSec * 1000L)
                c.restAlarm.restOver()
            }
            else -> logCurrent()
        }
    }

    private fun resetCard(setId: String) {
        phase.value = LocalPhase.Idle
        focusSetId.value = null
        focusField.value = null
        drafts.update { it - setId }
    }

    /** From the exercise list: work on this set next, or reopen a logged one to fix it. */
    fun openSet(t: SetTarget) {
        focusField.value = null
        if (t.completed != null) {
            phase.value = LocalPhase.Logging(t.setId, SetDraft.from(t))
            focusSetId.value = null
        } else {
            phase.value = LocalPhase.Idle
            focusSetId.value = t.setId
            viewModelScope.launch { c.workouts.skipRest() }
        }
    }

    fun cancelEdit() { phase.value = LocalPhase.Idle; focusField.value = null }

    fun undo(t: SetTarget) = viewModelScope.launch {
        val a = active.value ?: return@launch
        controller.undo(a, t)
    }

    fun addSet(entryIndex: Int, warmup: Boolean = false) {
        val ui = workout.value ?: return
        val kind = if (warmup) AddKind.WARMUP else AddKind.SET
        val t = SetFlow.addTarget(ui.targets, entryIndex, kind) ?: return
        focusField.value = null
        phase.value = LocalPhase.Adding(entryIndex, kind, SetDraft.from(t))
        viewModelScope.launch { c.workouts.skipRest() }
    }

    fun skipRest() = viewModelScope.launch { c.workouts.skipRest() }
    fun adjustRest(sec: Int) = viewModelScope.launch { c.workouts.adjustRest(sec) }

    // ------------------------------------------------------------------ finish

    fun finish() = viewModelScope.launch {
        val ui = workout.value ?: return@launch
        controller.finish(ui.active, ui.unit, notes.value)
        notes.value = ""
        c.restAlarm.celebrate()
    }

    fun discard() = viewModelScope.launch { controller.discard() }
    fun dismissSummary() { controller.dismissSummary(); refreshUpNext() }
    fun retrySync() = c.workouts.requestSync()

    // ------------------------------------------------------------------ setup & settings

    fun submitKey(key: String) = viewModelScope.launch {
        keyCheck.value = "Checking…"
        c.settings.setApiKey(key, source = "watch")
        keyCheck.value = try {
            c.api.settings()
            null.also { refreshUpNext() }
        } catch (e: ApiException.Http) {
            c.settings.setApiKey(null, source = "watch")
            if (e.isAuth) "That key was rejected" else "Liftosaur said ${e.code}"
        } catch (e: ApiException.Offline) {
            null.also { refreshUpNext() } // keep it; it'll be used when online
        }
    }

    fun signOut() = viewModelScope.launch { c.settings.setApiKey(null, "watch") }
    fun setUnits(p: app.liftodroid.domain.UnitPref) = viewModelScope.launch { c.settings.setUnitPref(p) }
    fun setAutoRest(on: Boolean) = viewModelScope.launch { c.settings.setAutoRest(on) }
    fun setRestHaptics(on: Boolean) = viewModelScope.launch { c.settings.setRestHaptics(on) }
    fun setHealthTracking(on: Boolean) = viewModelScope.launch { c.settings.setHealthTracking(on) }
    fun setKeepScreenOn(on: Boolean) = viewModelScope.launch { c.settings.setKeepScreenOn(on) }
    fun setRepCounting(on: Boolean) = viewModelScope.launch { c.settings.setRepCounting(on) }
    fun setBatterySaver(on: Boolean) = viewModelScope.launch { c.settings.setBatterySaver(on) }
    fun setPinchMode(m: PinchMode) = viewModelScope.launch { c.settings.setPinchMode(m) }
    fun setStartDelay(sec: Int) = viewModelScope.launch { c.settings.setStartDelay(sec) }
    fun setStopTrim(sec: Int) = viewModelScope.launch { c.settings.setStopTrim(sec) }
    fun setNotes(text: String) { notes.value = text }

    /** Your history on a lift (newest first), in the unit the workout shows. Null until history has loaded. */
    fun historyFor(t: SetTarget, unit: WeightUnit) = c.history.historyFor(t.exerciseName, t.equipment, unit)

    suspend fun hasKey() = c.settings.apiKey() != null
    suspend fun firstPrefs() = c.settings.prefs.first()

    // Last on purpose: it reads [workout], which must be initialized first.
    init {
        c.reps.onRep = { if (prefs.value?.batterySaver != true) c.restAlarm.tick() }
        c.reps.onCountingStarted = { c.restAlarm.go() }
        viewModelScope.launch {
            // Sensors run only while a (non-timed) set is on the card: never during rest, editing or after the workout.
            combine(workout, prefs) { ui, p ->
                val t = (ui?.flow as? SetFlowState.Ready)?.target?.takeIf { !it.isTimed && p?.repCounting == true }
                val manual = p?.pinchMode == PinchMode.START_STOP
                t?.let { Quad(it.exerciseName, it.setId, p?.batterySaver == true, manual) }
            }.distinctUntilChanged().collect { want ->
                when {
                    want == null -> c.reps.end()
                    // Start/stop mode: the pinch starts the sensors; only stop them if the card moved to another set.
                    want.manual -> if (c.reps.ui.value.setId != want.setId) c.reps.end()
                    else -> c.reps.begin(want.exercise, want.setId, want.saver)
                }
            }
        }
    }


    private data class Quad(val exercise: String, val setId: String, val saver: Boolean, val manual: Boolean)
}
