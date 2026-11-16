package app.liftodroid.quest

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.liftodroid.LiftoDroidApp
import app.liftodroid.MainActivity
import app.liftodroid.R
import app.liftodroid.domain.quest.QuestEngine
import app.liftodroid.domain.quest.QuestState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.TimeUnit

/**
 * Grease-the-groove reminders. About once an hour, between 8:00 and 21:59, if the current part of the day has no set
 * yet, one notification suggests an easy set of your focus skill. "Did N" logs it straight from the notification;
 * you don't have to open the app. At most one reminder per window, none within an hour of your last set, none while a
 * workout is running.
 */
object QuestNudges {
    const val CHANNEL = "quest"
    const val EXTRA_OPEN_QUEST = "open_quest"
    private const val NOTIF_ID = 31
    private const val UNIQUE = "pushup-quest-nudge"

    fun schedule(context: Context) {
        val req = PeriodicWorkRequestBuilder<QuestNudgeWorker>(1, TimeUnit.HOURS).build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(UNIQUE, ExistingPeriodicWorkPolicy.KEEP, req)
    }

    fun ensureChannel(context: Context) {
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, "Pushup Quest reminders", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "A nudge to do an easy set when a part of the day has none yet"
            },
        )
    }

    /** Should a reminder go out now? Pure, so it can be tested. Returns the window key to remember, or null. */
    fun due(state: QuestState, lastSetAt: Long?, lastNudge: String?, now: Long, zone: ZoneId): String? {
        val time = Instant.ofEpochMilli(now).atZone(zone)
        if (time.hour !in 8..21) return null
        val window = QuestEngine.windowOf(now, zone)
        if (window in state.today.windows) return null
        if (lastSetAt != null && now - lastSetAt < 60 * 60_000L) return null
        val key = "${time.toLocalDate()}/${window.name}"
        return key.takeIf { it != lastNudge }
    }

    internal fun openApp(context: Context): PendingIntent = PendingIntent.getActivity(
        context, 0,
        Intent(context, MainActivity::class.java).putExtra(EXTRA_OPEN_QUEST, true).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    fun show(context: Context, title: String, text: String, node: String?, reps: Int) {
        ensureChannel(context)
        val b = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_liftodroid)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(openApp(context))
            .setAutoCancel(true)
        if (node != null) {
            val log = PendingIntent.getBroadcast(
                context, 1,
                Intent(context, QuestLogReceiver::class.java).putExtra("node", node).putExtra("reps", reps),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            b.addAction(0, "Did $reps", log)
        } else {
            b.setTimeoutAfter(8_000)
        }
        runCatching { NotificationManagerCompat.from(context).notify(NOTIF_ID, b.build()) } // no permission: silently skip
    }
}

class QuestNudgeWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = (applicationContext as LiftoDroidApp).container
        if (app.settings.prefs.first().hasApiKey.not()) return Result.success()
        if (app.workouts.active.first() != null) return Result.success()
        val save = app.quest.current()
        if (!save.reminders) return Result.success()
        val zone = ZoneId.systemDefault()
        val now = System.currentTimeMillis()
        val state = QuestEngine.replay(save.sets, zone, now)
        val key = QuestNudges.due(state, save.sets.filterNot { it.imported }.maxOfOrNull { it.at }, save.lastNudge, now, zone) ?: return Result.success()
        val node = save.focus?.let { state.nodes[it] }?.takeIf { it.unlocked } ?: state.frontier.first()
        val reps = QuestEngine.suggestedReps(node)
        val window = QuestEngine.windowOf(now, zone)
        val streak = if (state.streak > 0 && state.today.sets.isEmpty()) " Keep your ${state.streak}-day streak going." else ""
        QuestNudges.show(
            applicationContext,
            "${window.label} window is open",
            "Drop and do $reps ${node.node.name.lowercase()}s. First set this window earns +50% XP.$streak",
            node.node.id, reps,
        )
        app.quest.markNudged(key)
        return Result.success()
    }
}

/** "Did N" on a reminder: log the set without opening the app, then say what it earned. */
class QuestLogReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val node = intent.getStringExtra("node") ?: return
        val reps = intent.getIntExtra("reps", 0).takeIf { it > 0 } ?: return
        val pending = goAsync()
        val app = (context.applicationContext as LiftoDroidApp).container
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val at = app.quest.log(node, reps)
                val state = QuestEngine.replay(app.quest.current().sets, ZoneId.systemDefault(), System.currentTimeMillis())
                val earned = state.setXp[at] ?: 0
                val extra = state.eventsFor(at).joinToString(" · ") { it.title }.let { if (it.isEmpty()) "" else " · $it" }
                QuestNudges.show(context, "+$earned XP", "Logged $reps. Level ${state.level} ${state.title}$extra", null, 0)
                runCatching { app.syncQuest() }
            } finally {
                pending.finish()
            }
        }
    }
}
