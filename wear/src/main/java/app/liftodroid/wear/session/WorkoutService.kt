package app.liftodroid.wear.session

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import androidx.wear.ongoing.OngoingActivity
import androidx.wear.ongoing.Status
import app.liftodroid.data.ActiveWorkout
import app.liftodroid.ui.workout.SetFlow
import app.liftodroid.wear.MainActivity
import app.liftodroid.wear.R
import app.liftodroid.wear.container
import app.liftodroid.wear.data.WearPrefs
import app.liftodroid.wear.ui.targetLine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Runs for exactly as long as a workout is live on the watch:
 *  - keeps the Health Services exercise (heart rate, calories) attached, including after the app is killed,
 *  - buzzes 3-2-1 and "rest over" at the end of every rest with the screen off (a partial wake lock covers just the
 *    countdown), and lights the screen on the next set,
 *  - shows an Ongoing Activity: the workout chip on the watch face and in Recents, with a live rest countdown,
 *    that brings you straight back.
 */
class WorkoutService : LifecycleService() {
    private var restJob: Job? = null
    private var restFor = 0L
    private var started = false

    override fun onCreate() {
        super.onCreate()
        ensureChannel(this)
        startInForeground(build(null, null))
        val c = container
        lifecycleScope.launch {
            // Off the main thread: building the notification walks the whole workout, and the UI needs those frames.
            combine(c.workouts.active, c.settings.prefs) { a, p -> a to p }
                .distinctUntilChanged()
                .flowOn(Dispatchers.Default)
                .collect { (a, p) -> withContext(Dispatchers.Default) { onState(a, p) } }
        }
    }

    private suspend fun onState(a: ActiveWorkout?, p: WearPrefs) {
        val c = container
        if (a == null || a.finishing) {
            // The controller ends Health Services as part of finishing; we just leave.
            restJob?.cancel()
            app.liftodroid.wear.surface.WearSurfaces.refresh(applicationContext)
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }
        if (!started) {
            started = true
            if (p.healthTracking && !c.tracker.live.value.tracking) c.tracker.start(a.workout.startTime, p.batterySaver)
        }
        notifyIfChanged(a, p)
        if (a.restEndsAtMs != restFor) {
            restFor = a.restEndsAtMs
            restJob?.cancel()
            if (a.restEndsAtMs > System.currentTimeMillis()) restJob = lifecycleScope.launch {
                // Companion mode: only the device(s) chosen on the phone buzz while the two are together.
                countdown(a.restEndsAtMs, p.restHaptics && container.companion.shouldBuzzHere(), wake = !p.batterySaver)
            }
        }
    }

    private var lastShown: Any? = null

    /** Re-post the notification / Ongoing Activity only when what it shows changed, not on every write. */
    private fun notifyIfChanged(a: ActiveWorkout, p: WearPrefs) {
        val next = SetFlow.executionOrder(SetFlow.targets(a.workout, a.pendingRewriteSetIds, p.unitPref.resolve(SetFlow.observedUnit(a.workout))))
            .firstOrNull { it.completed == null }
        val key = listOf(a.workout.dayName, next?.setId, next?.let(::targetLine), a.restEndsAtMs.takeIf { it > System.currentTimeMillis() })
        if (key == lastShown) return
        lastShown = key
        getSystemService(NotificationManager::class.java).notify(NOTIF_ID, build(a, p))
        app.liftodroid.wear.surface.WearSurfaces.refresh(applicationContext)
    }

    private suspend fun countdown(endsAt: Long, haptics: Boolean, wake: Boolean) {
        val pm = getSystemService(PowerManager::class.java)
        val lock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "liftodroid:rest")
        lock.acquire((endsAt - System.currentTimeMillis()).coerceAtLeast(0) + 5_000)
        try {
            for (s in 3 downTo 1) {
                val at = endsAt - s * 1000L
                val wait = at - System.currentTimeMillis()
                if (wait > 0) delay(wait)
                if (haptics && System.currentTimeMillis() < endsAt) container.restAlarm.tick()
            }
            val wait = endsAt - System.currentTimeMillis()
            if (wait > 0) delay(wait)
            if (haptics) container.restAlarm.restOver()
            if (wake) wakeScreen(pm)
            // The rest deadline passed: refresh the chip so it says what's next instead of a frozen timer.
            container.workouts.active.first()?.let { a -> notifyIfChanged(a, container.settings.prefs.first()) }
        } finally {
            if (lock.isHeld) lock.release()
        }
    }

    /** Turn the screen on so the next set is in front of you when you look. */
    @Suppress("DEPRECATION")
    private fun wakeScreen(pm: PowerManager) = runCatching {
        pm.newWakeLock(PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP, "liftodroid:next").acquire(3_000)
    }

    private fun build(a: ActiveWorkout?, p: WearPrefs?): android.app.Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val resting = a != null && a.restEndsAtMs > System.currentTimeMillis()
        val next = a?.let { w ->
            val unit = p?.unitPref?.resolve(SetFlow.observedUnit(w.workout))
            SetFlow.executionOrder(SetFlow.targets(w.workout, w.pendingRewriteSetIds, unit)).firstOrNull { it.completed == null }
        }
        val title = a?.workout?.dayName ?: getString(R.string.app_name)
        val text = when {
            a == null -> "Starting workout…"
            resting -> "Rest · next ${next?.exerciseName ?: "set"}"
            next != null -> "${next.exerciseName} · ${targetLine(next)}"
            else -> "All sets done · tap to finish"
        }
        val builder = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_liftodroid)
            .setContentTitle(title)
            .setContentText(text)
            .setCategory(NotificationCompat.CATEGORY_WORKOUT)
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(open)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)

        val status = Status.Builder().apply {
            if (a != null && resting) {
                // Ongoing Activity timers run on the elapsed-realtime clock.
                val zero = SystemClock.elapsedRealtime() + (a.restEndsAtMs - System.currentTimeMillis())
                addTemplate("Rest #t#").addPart("t", Status.TimerPart(zero))
            } else if (a != null) {
                val zero = SystemClock.elapsedRealtime() - (System.currentTimeMillis() - a.workout.startTime)
                addTemplate("#name# · #t#")
                    .addPart("name", Status.TextPart(next?.exerciseName ?: "Finish"))
                    .addPart("t", Status.StopwatchPart(zero))
            } else {
                addTemplate("Workout")
            }
        }.build()
        OngoingActivity.Builder(applicationContext, NOTIF_ID, builder)
            .setStaticIcon(R.drawable.ic_stat_liftodroid)
            .setTouchIntent(open)
            .setCategory(NotificationCompat.CATEGORY_WORKOUT)
            .setStatus(status)
            .build()
            .apply(applicationContext)
        return builder.build()
    }

    private fun startInForeground(n: android.app.Notification) {
        val health = listOf(Manifest.permission.ACTIVITY_RECOGNITION, Manifest.permission.BODY_SENSORS, "android.permission.health.READ_HEART_RATE")
            .any { ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED }
        val type = if (health) ServiceInfo.FOREGROUND_SERVICE_TYPE_HEALTH else ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        runCatching { startForeground(NOTIF_ID, n, type) }
            .onFailure { runCatching { startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) } }
    }

    companion object {
        const val CHANNEL = "workout"
        const val NOTIF_ID = 7

        fun ensureChannel(context: Context) {
            val nm = context.getSystemService(NotificationManager::class.java)
            if (nm.getNotificationChannel(CHANNEL) == null) {
                nm.createNotificationChannel(NotificationChannel(CHANNEL, context.getString(R.string.channel_workout), NotificationManager.IMPORTANCE_LOW))
            }
        }

        @Suppress("unused")
        private val sdk = Build.VERSION.SDK_INT
    }
}
