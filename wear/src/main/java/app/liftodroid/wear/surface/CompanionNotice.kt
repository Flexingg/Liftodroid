package app.liftodroid.wear.surface

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import app.liftodroid.wear.MainActivity
import app.liftodroid.wear.R

/** Companion mode: a workout started on the phone. Tapping opens it here (heart rate, rep counting, the pinch). */
object CompanionNotice {
    private const val CHANNEL = "companion"
    private const val ID = 42

    fun show(context: Context, dayName: String?) {
        val nm = context.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) nm.createNotificationChannel(NotificationChannel(CHANNEL, "Phone workouts", NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE)
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_liftodroid)
            .setContentTitle("Workout on your phone")
            .setContentText("${dayName ?: "Your workout"} · tap to track it here")
            .setContentIntent(open)
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_WORKOUT)
            .build()
        runCatching { nm.notify(ID, n) }
    }
}
