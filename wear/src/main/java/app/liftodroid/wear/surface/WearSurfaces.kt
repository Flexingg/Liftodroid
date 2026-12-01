package app.liftodroid.wear.surface

import android.content.ComponentName
import android.content.Context
import androidx.wear.tiles.TileService
import androidx.wear.watchface.complications.datasource.ComplicationDataSourceUpdateRequester
import app.liftodroid.data.ActiveWorkout
import app.liftodroid.data.remote.WorkoutDto
import app.liftodroid.ui.workout.SetFlow
import app.liftodroid.ui.workout.SetTarget
import app.liftodroid.wear.container
import kotlinx.coroutines.flow.first

/** What the tile and the complication show, read from the same Room state the app runs on. */
sealed interface SurfaceState {
    data object NoKey : SurfaceState
    data class Idle(val next: WorkoutDto?) : SurfaceState
    data class Lifting(val workout: WorkoutDto, val next: SetTarget?, val done: Int, val total: Int) : SurfaceState
    data class Resting(val workout: WorkoutDto, val endsAtMs: Long, val next: SetTarget?) : SurfaceState
}

object WearSurfaces {
    suspend fun state(context: Context): SurfaceState {
        val c = context.container
        if (c.settings.apiKey() == null) return SurfaceState.NoKey
        val a: ActiveWorkout? = c.workouts.active.first()?.takeIf { !it.finishing }
        if (a == null) return SurfaceState.Idle(c.workouts.cachedNext())
        val unit = c.settings.prefs.first().unitPref.resolve(SetFlow.observedUnit(a.workout))
        val targets = SetFlow.targets(a.workout, a.pendingRewriteSetIds, unit)
        val next = SetFlow.executionOrder(targets).firstOrNull { it.completed == null }
        return if (a.restEndsAtMs > System.currentTimeMillis()) SurfaceState.Resting(a.workout, a.restEndsAtMs, next)
        else SurfaceState.Lifting(a.workout, next, targets.count { it.completed != null }, targets.size)
    }

    /** Ask Wear OS to redraw the tile and complication (cheap; the system rate-limits it). */
    fun refresh(context: Context) {
        runCatching { TileService.getUpdater(context).requestUpdate(LiftoTileService::class.java) }
        runCatching {
            ComplicationDataSourceUpdateRequester.create(context, ComponentName(context, LiftoComplicationService::class.java)).requestUpdateAll()
        }
    }
}
