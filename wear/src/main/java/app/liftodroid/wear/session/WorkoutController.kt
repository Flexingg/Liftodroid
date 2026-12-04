package app.liftodroid.wear.session

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import app.liftodroid.data.ActiveWorkout
import app.liftodroid.data.WorkoutRepository
import app.liftodroid.data.remote.CompletedSet
import app.liftodroid.data.remote.WorkoutDto
import app.liftodroid.domain.Weight
import app.liftodroid.domain.WeightUnit
import app.liftodroid.health.HealthWorkout
import app.liftodroid.ui.workout.SetFlow
import app.liftodroid.ui.workout.SetTarget
import app.liftodroid.wear.data.WearSettings
import app.liftodroid.wear.health.HealthExportStatus
import app.liftodroid.wear.health.HealthExporter
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first

/** What the summary screen shows once a workout is finished. */
data class FinishedSummary(
    val startTime: Long,
    val endTime: Long,
    val dayName: String?,
    val programName: String?,
    val sets: Int,
    val reps: Int,
    val volume: Weight?,
    val avgHr: Int?,
    val maxHr: Int?,
    val kcal: Int?,
    val health: HealthExportStatus,
) {
    val durationMs get() = endTime - startTime
}

/**
 * The workout's lifecycle in one place, shared by the UI and the foreground service:
 * start → log sets (timeline for Health Connect) → finish (Liftosaur outbox + Health Services end + export).
 */
class WorkoutController(
    private val context: Context,
    private val repo: WorkoutRepository,
    private val timeline: SetTimeline,
    private val tracker: ExerciseTracker,
    private val exporter: HealthExporter,
    private val settings: WearSettings,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val _summary = MutableStateFlow<FinishedSummary?>(null)
    val summary: StateFlow<FinishedSummary?> = _summary
    private val _finishing = MutableStateFlow(false)
    val finishing: StateFlow<Boolean> = _finishing

    suspend fun start(preview: WorkoutDto) {
        _summary.value = null
        closedOut = null
        val live = repo.start(preview)
        ensureService()
        val p = settings.prefs.first()
        if (p.healthTracking) tracker.start(live.startTime, p.batterySaver)
    }

    fun ensureService() {
        runCatching { ContextCompat.startForegroundService(context, Intent(context, WorkoutService::class.java)) }
    }

    suspend fun log(active: ActiveWorkout, target: SetTarget, completed: CompletedSet, restSec: Int?, measured: SetSpan? = null, speeds: List<Float> = emptyList(), repEnds: List<Long> = emptyList()) {
        if (target.setId == SetFlow.NEW_SET_ID) {
            val id = repo.appendSet(target.entryId, completed, restSec)
            timeline.record(active.workout.startTime, target.copy(setId = id), completed, measured = measured, speeds = speeds, repEnds = repEnds)
        } else {
            repo.logSet(target.setId, target.entryId, completed, restSec.takeIf { target.completed == null })
            timeline.record(active.workout.startTime, target, completed, measured = measured, speeds = speeds, repEnds = repEnds)
        }
    }

    /** Companion mode, phase D: called with the heart rate and the sets logged here when a workout ends. */
    @Volatile var onDigest: ((app.liftodroid.report.SessionDigest) -> Unit)? = null

    suspend fun undo(active: ActiveWorkout, target: SetTarget) {
        repo.uncomplete(target.setId, target.entryId)
        timeline.remove(active.workout.startTime, target.setId)
    }

    /** Start time of the last workout closed out here, so a phone-side "ended" doesn't close it twice. */
    @Volatile private var closedOut: Long? = null

    /**
     * Companion mode: the phone ended the workout this watch mirrored. Finished: save the heart-rate session and show
     * the summary, as if it had been finished here. Discarded: throw the heart rate away.
     */
    suspend fun onRemoteEnded(was: ActiveWorkout, finished: app.liftodroid.data.remote.FinishedWorkoutDto?) {
        if (closedOut == was.workout.startTime) return
        if (finished == null && !was.finishing) { closedOut = was.workout.startTime; tracker.discard(); return }
        val unit = settings.prefs.first().unitPref.resolve(SetFlow.observedUnit(was.workout))
        finish(was, unit, notes = null, alreadyFinished = true)
    }

    suspend fun finish(active: ActiveWorkout, unit: WeightUnit, notes: String? = null, alreadyFinished: Boolean = false) {
        if (_finishing.value || closedOut == active.workout.startTime) return
        _finishing.value = true
        closedOut = active.workout.startTime
        try {
            val w = active.workout
            val end = now()
            if (!alreadyFinished) repo.finish(notes = listOfNotNull(notes?.trim()?.takeIf { it.isNotEmpty() }, "Logged on Wear OS").joinToString("\n"))
            val totals = tracker.end()
            onDigest?.invoke(app.liftodroid.report.SessionDigest(w.startTime, app.liftodroid.report.SessionDigest.thin(totals.samples), timeline.traces(w.startTime)))
            val healthOn = settings.prefs.first().healthTracking
            val done = SetFlow.targets(w, unit = unit).filter { it.completed != null }
            val volume = done.filterNot { it.isWarmup }.mapNotNull { t ->
                val weight = Weight.parse(t.completed?.weight) ?: t.weight ?: return@mapNotNull null
                weight.to(unit).value * ((t.completed?.reps ?: 0) + (t.completed?.repsLeft ?: 0))
            }.sum()
            val title = listOfNotNull(w.dayName, w.programName).joinToString(" · ").ifEmpty { "Strength training" }
            val health = if (!healthOn) HealthExportStatus.OFF else {
                exporter.rememberLast(w.startTime)
                exporter.export(
                    HealthWorkout(
                        startTime = w.startTime,
                        endTime = end,
                        title = title,
                        notes = listOfNotNull(notes?.trim()?.takeIf { it.isNotEmpty() }, "LiftoDroid · Liftosaur").joinToString("\n"),
                        // Every completed set (also those logged on the phone), timed where this watch timed it.
                        sets = app.liftodroid.health.HealthMerge.fillTimes(done.mapNotNull(app.liftodroid.health.HealthMerge::fromTarget), timeline.sets(w.startTime), w.startTime, end),
                        heartRate = totals.samples,
                        totalKcal = totals.kcal,
                        avgHr = totals.avg,
                        maxHr = totals.max,
                        steps = totals.steps,
                        version = System.currentTimeMillis(),
                    ),
                )
            }
            _summary.value = FinishedSummary(
                startTime = w.startTime, endTime = end, dayName = w.dayName, programName = w.programName,
                sets = done.size, reps = done.sumOf { (it.completed?.reps ?: 0) + (it.completed?.repsLeft ?: 0) },
                volume = Weight(volume, unit).takeIf { volume > 0 },
                avgHr = totals.avg, maxHr = totals.max, kcal = totals.kcal?.toInt(), health = health,
            )
        } finally {
            _finishing.value = false
        }
    }

    suspend fun discard() {
        repo.discard()
        tracker.discard()
    }

    fun dismissSummary() { _summary.value = null }
}
