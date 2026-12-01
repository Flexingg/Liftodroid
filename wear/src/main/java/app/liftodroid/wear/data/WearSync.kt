package app.liftodroid.wear.data

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.liftodroid.data.DrainResult
import app.liftodroid.data.SyncScheduler
import app.liftodroid.data.WorkoutRepository
import app.liftodroid.wear.container
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

/**
 * Two ways a logged set leaves the watch:
 *  1. Right away, in-process (the app or the workout service is alive, which it is for the whole workout).
 *  2. A WorkManager job with a CONNECTED constraint as the safety net: it survives process death and runs the
 *     moment LTE / Wi-Fi comes back after a dead zone (basement gyms, lifts in a garage).
 * The drain is mutex-guarded and every request is replay-safe, so both firing is harmless.
 */
class WearSyncScheduler(
    private val context: Context,
    private val scope: CoroutineScope,
    private val repo: () -> WorkoutRepository,
) : SyncScheduler {
    override fun schedule() {
        scope.launch {
            val r = runCatching { repo().drain() }.getOrNull()
            if (r != DrainResult.Done) enqueue()
        }
    }

    private fun enqueue() {
        val req = OneTimeWorkRequestBuilder<WearOutboxWorker>()
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.SECONDS)
            .build()
        runCatching { WorkManager.getInstance(context).enqueueUniqueWork("liftodroid-wear-outbox", ExistingWorkPolicy.APPEND_OR_REPLACE, req) }
    }
}

class WearOutboxWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val c = applicationContext.container
        c.exporter.retryPending()
        return when (c.workouts.drain()) {
            DrainResult.Done -> Result.success()
            DrainResult.Retry -> Result.retry()
            DrainResult.AuthRequired, is DrainResult.Conflict, is DrainResult.Blocked -> Result.success()
        }
    }
}
