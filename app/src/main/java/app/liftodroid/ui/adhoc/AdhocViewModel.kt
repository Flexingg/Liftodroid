package app.liftodroid.ui.adhoc

import app.liftodroid.health.HealthSet
import app.liftodroid.health.WorkoutMeta
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.liftodroid.AppContainer
import app.liftodroid.data.remote.EquipmentDto
import app.liftodroid.data.toProfile
import app.liftodroid.domain.AdhocSet
import app.liftodroid.domain.AdhocWorkout
import app.liftodroid.domain.ExerciseCatalog
import app.liftodroid.domain.ExerciseProgress
import app.liftodroid.domain.HistoryRecord
import app.liftodroid.domain.LoadingProfile
import app.liftodroid.domain.LoggedExercise
import app.liftodroid.domain.LoggedSet
import app.liftodroid.domain.PlateCalculator
import app.liftodroid.domain.PrTargets
import app.liftodroid.domain.ProgressAnalytics
import app.liftodroid.domain.RestPrefs
import app.liftodroid.domain.UnitPref
import app.liftodroid.domain.Weight
import app.liftodroid.domain.WeightUnit
import app.liftodroid.domain.historyFor
import app.liftodroid.ui.workout.Summaries
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What's being typed for the next set of the selected exercise. Weight 0 = bodyweight. */
data class AdhocDraft(val reps: Int, val weight: Weight, val warmup: Boolean = false)

data class AdhocUi(
    val workout: AdhocWorkout? = null,
    val unit: WeightUnit = WeightUnit.KG,
    /** Index of the exercise the logger is on; null = none picked yet. */
    val selected: Int? = null,
    val draft: AdhocDraft? = null,
    /** Index (within the selected exercise) of the logged set being corrected; null = logging a new one. */
    val editing: Int? = null,
    /** Your history (null while loading), for prefilling, recents and the record hint. */
    val records: List<HistoryRecord>? = null,
    /** The gym's barbell, for plates on barbell lifts. */
    val barbell: LoadingProfile? = null,
    val rest: RestPrefs = RestPrefs(),
) {
    /** Lifts from your history, most-trained first, as Liftosaur writes them. */
    val recent: List<String> get() = records?.let(ProgressAnalytics::exerciseLabels).orEmpty()

    fun profileFor(name: String): LoadingProfile? = barbell?.takeIf { ExerciseCatalog.isBarbell(name) }

    fun progressFor(name: String): ExerciseProgress? {
        val recs = records ?: return null
        val (n, eq) = split(name)
        return ProgressAnalytics.historyFor(recs, n, eq, unit).progress
    }
}

internal fun split(name: String): Pair<String, String?> = name.split(", ", limit = 2).let { it[0] to it.getOrNull(1) }

class AdhocViewModel(private val app: AppContainer) : ViewModel() {
    private val local = MutableStateFlow(AdhocUi())
    private val unitPref = app.settings.prefs.map { it.unitPref }.distinctUntilChanged()
    private val rest = app.settings.prefs.map { it.rest }.distinctUntilChanged()
    private val equipment = MutableStateFlow<Map<String, EquipmentDto>>(emptyMap())

    val ui: StateFlow<AdhocUi> = combine(local, app.adhoc.current, unitPref, rest, equipment) { l, w, pref, r, eq ->
        val unit = resolveUnit(pref, l.records)
        l.copy(workout = w, unit = unit, barbell = eq["barbell"]?.toProfile(unit), rest = r)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, AdhocUi())

    init {
        viewModelScope.launch {
            val recs = runCatching { app.insights.history() }.getOrDefault(emptyList())
            local.update { it.copy(records = recs) }
        }
        viewModelScope.launch {
            app.equipmentVersion.collect {
                val gyms = runCatching { app.insights.gyms() }.getOrNull() ?: return@collect
                equipment.value = runCatching { app.insights.equipment(gyms.currentGymId) }.getOrDefault(emptyMap())
            }
        }
        // Pick up where you were: the logger opens on the last exercise.
        viewModelScope.launch {
            app.adhoc.current.collect { w ->
                if (w != null && local.value.selected == null && w.exercises.isNotEmpty()) select(w.exercises.lastIndex, w.exercises.last().name, w)
                if (w == null) local.update { it.copy(selected = null, draft = null) }
            }
        }
    }

    private fun resolveUnit(pref: UnitPref, recs: List<HistoryRecord>?): WeightUnit =
        pref.resolve(recs?.let(ProgressAnalytics::dominantUnit))

    fun addExercise(name: String) = viewModelScope.launch {
        val i = app.adhoc.addExercise(name)
        select(i, name, workout = null)
    }

    fun select(index: Int, knownName: String? = null, workout: AdhocWorkout? = ui.value.workout) {
        val name = knownName ?: workout?.exercises?.getOrNull(index)?.name ?: return
        local.update { it.copy(selected = index, editing = null, draft = prefill(name, workout?.exercises?.getOrNull(index)?.sets.orEmpty())) }
    }

    /** The last set you did of it today, else your last session's top set, else the empty bar for 5. */
    private fun prefill(name: String, today: List<AdhocSet>): AdhocDraft {
        val u = ui.value
        val unit = u.unit
        today.lastOrNull { !it.warmup }?.let { s ->
            return AdhocDraft(s.reps, Weight.parse(s.weight)?.let { PlateCalculator.convert(it, unit, u.profileFor(name)) } ?: Weight.zero(unit))
        }
        val (n, eq) = split(name)
        val last = u.records?.let { ProgressAnalytics.historyFor(it, n, eq, unit) }?.lastSession
        val top = last?.sets?.maxByOrNull { it.weight?.to(unit)?.value ?: 0.0 }
        if (top != null) return AdhocDraft(top.reps.coerceAtLeast(1), top.weight?.let { PlateCalculator.convert(it, unit, u.profileFor(name)) } ?: Weight.zero(unit))
        return AdhocDraft(5, u.profileFor(name)?.bar ?: Weight.zero(unit))
    }

    /** Reopen a logged set to correct it. */
    fun editSet(exercise: Int, set: Int) {
        val s = ui.value.workout?.exercises?.getOrNull(exercise)?.sets?.getOrNull(set) ?: return
        val unit = ui.value.unit
        local.update {
            it.copy(selected = exercise, editing = set, draft = AdhocDraft(s.reps, Weight.parse(s.weight) ?: Weight.zero(unit), s.warmup))
        }
    }

    fun cancelEdit() {
        val i = ui.value.selected ?: return
        select(i)
    }

    fun reps(delta: Int) = editDraft { it.copy(reps = (it.reps + delta).coerceIn(1, 100)) }
    fun setReps(v: Int) = editDraft { it.copy(reps = v.coerceIn(1, 100)) }
    fun toggleWarmup() = editDraft { it.copy(warmup = !it.warmup) }
    fun setWeight(v: Double) = editDraft { it.copy(weight = Weight(v.coerceAtLeast(0.0), it.weight.unit)) }

    fun weightStep(up: Boolean) = editDraft { d ->
        val name = ui.value.workout?.exercises?.getOrNull(ui.value.selected ?: -1)?.name.orEmpty()
        val rounding = if (d.weight.unit == WeightUnit.KG) 2.5 else 5.0
        d.copy(weight = PlateCalculator.step(d.weight, ui.value.profileFor(name), rounding, up))
    }

    private fun editDraft(block: (AdhocDraft) -> AdhocDraft) = local.update { s -> s.draft?.let { s.copy(draft = block(it)) } ?: s }

    fun logSet() = viewModelScope.launch {
        val u = ui.value
        val i = u.selected ?: return@launch
        val d = u.draft ?: return@launch
        val name = u.workout?.exercises?.getOrNull(i)?.name ?: return@launch
        u.editing?.let { j ->
            app.adhoc.updateSet(i, j, AdhocSet(d.reps, d.weight.toApi(), d.warmup))
            app.haptics.setLogged()
            select(i)
            return@launch
        }
        val isRecord = !d.warmup && u.progressFor(name)?.let { PrTargets.isPr(it, d.weight, d.reps) } == true
        app.adhoc.logSet(i, AdhocSet(d.reps, d.weight.toApi(), d.warmup), if (d.warmup) 0 else u.rest.defaultSec)
        if (isRecord) app.haptics.personalRecord() else app.haptics.setLogged()
        // After a warm-up you usually go heavier; keep the numbers so a +step is one tap away.
        local.update { it.copy(draft = d.copy(warmup = false)) }
    }

    fun removeSet(exercise: Int, set: Int) = viewModelScope.launch { app.adhoc.removeSet(exercise, set) }

    fun removeExercise(index: Int) = viewModelScope.launch {
        app.adhoc.removeExercise(index)
        local.update { it.copy(selected = null, draft = null) }
    }

    fun skipRest() = viewModelScope.launch { app.adhoc.skipRest() }
    fun rename(name: String) = viewModelScope.launch { app.adhoc.rename(name) }
    fun discard() = viewModelScope.launch { app.adhoc.discard() }

    fun finish(notes: String?) = viewModelScope.launch {
        val u = ui.value
        val w = u.workout ?: return@launch
        val end = System.currentTimeMillis()
        val logged = w.exercises.map { e ->
            val (n, eq) = split(e.name)
            fun List<AdhocSet>.toLogged() = map { LoggedSet(it.reps, it.repsLeft, Weight.parse(it.weight), it.rpe, it.amrap, it.holdSec) }
            LoggedExercise(n, eq, e.sets.filterNot { it.warmup }.toLogged(), e.sets.filter { it.warmup }.toLogged())
        }
        // An edited workout is compared with everything except itself; its own date and length stay as they were.
        val others = u.records.orEmpty().filter { it.id != w.editOf }
        val start = w.recordDate ?: w.startTime
        val summary = Summaries.fromLogged(logged, others, u.unit, w.name, start, if (w.isEdit) start else end, notes?.takeIf { it.isNotBlank() }, edited = w.isEdit)
        val saved = app.adhoc.finish(notes?.takeIf { it.isNotBlank() }, u.unit)
        if (saved != null) app.summary.value = summary
        // Health Connect: a new quick workout (not an edit of an old one), its sets spread over its time.
        if (saved != null && !w.isEdit) {
            val sets = w.exercises.flatMapIndexed { ei, e ->
                val (n, eq) = split(e.name)
                e.sets.mapIndexed { si, st ->
                    HealthSet(exercise = n, exerciseId = n, equipment = eq, start = 0, end = 0, reps = st.reps + (st.repsLeft ?: 0),
                        weight = st.weight, isWarmup = st.warmup, holdSec = st.holdSec, rpe = st.rpe, isAmrap = st.amrap, setId = "adhoc-$ei-$si")
                }
            }
            app.phoneHealth.saveMeta(WorkoutMeta(w.startTime, end, w.name,
                listOfNotNull(notes?.trim()?.takeIf { it.isNotEmpty() }, "LiftoDroid quick workout").joinToString("\n"), sets))
            app.phoneHealth.syncLater(w.startTime)
        }
    }
}
