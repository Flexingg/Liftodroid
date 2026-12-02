package app.liftodroid.wear

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import app.liftodroid.AppContainer
import app.liftodroid.MainActivity
import app.liftodroid.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Companion mode on the phone: a nudge when a workout starts on the watch ("follow it here"), and the watch kept
 * supplied with history whenever the two connect.
 */
object CompanionNotices {
    private const val CHANNEL = "companion"
    private const val NOTIF_ID = 41

    fun start(context: Context, c: AppContainer, scope: CoroutineScope) {
        scope.launch {
            c.companion.remoteStarted.collect { s ->
                val nm = context.getSystemService(NotificationManager::class.java)
                if (nm.getNotificationChannel(CHANNEL) == null) nm.createNotificationChannel(NotificationChannel(CHANNEL, "Watch workouts", NotificationManager.IMPORTANCE_DEFAULT))
                val open = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
                val n = NotificationCompat.Builder(context, CHANNEL)
                    .setSmallIcon(R.drawable.ic_stat_liftodroid)
                    .setContentTitle("Workout live on your watch")
                    .setContentText("${s.workout?.dayName ?: "Your workout"} · tap to follow it here")
                    .setContentIntent(open)
                    .setAutoCancel(true)
                    .setTimeoutAfter(30 * 60_000L)
                    .build()
                runCatching { nm.notify(NOTIF_ID, n) }
            }
        }
        scope.launch {
            c.companion.remoteEnded.collect { context.getSystemService(NotificationManager::class.java).cancel(NOTIF_ID) }
        }
        // Whenever the watch comes into reach with companion mode on: hand it the history this phone already has.
        scope.launch {
            c.companion.connected.filter { it }.collect {
                c.watchBridge.publishHistory(c.insights.cachedHistoryRecords())
            }
        }
    }
}
