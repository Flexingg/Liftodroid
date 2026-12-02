package app.liftodroid.wear

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import app.liftodroid.LiftoDroidApp
import app.liftodroid.R
import app.liftodroid.health.HealthConnectWriter
import app.liftodroid.health.HealthWorkout
import app.liftodroid.health.HealthWriteResult
import app.liftodroid.wearsync.WearPaths
import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.DataItem
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.WearableListenerService
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await

/**
 * The phone's half of the watch link:
 *  - the watch asks for its config (first launch) → publish the API key and units,
 *  - the watch finished a workout and couldn't write Health Connect itself → write it here, then delete the item.
 * If Health Connect needs permission, the item stays (Google Play services keeps it) and a notification asks for
 * it; granting it writes every waiting workout.
 */
class WatchListenerService : WearableListenerService() {

    override fun onMessageReceived(event: MessageEvent) {
        val c = (application as LiftoDroidApp).container
        when (event.path) {
            WearPaths.REQUEST_CONFIG -> runBlocking { c.watchBridge.publish() }
            app.liftodroid.wearsync.CompanionPaths.CMD -> runBlocking { c.companion.onMessage(event.path, event.data) }
            app.liftodroid.wearsync.WristPaths.MODEL -> app.liftodroid.wearsync.WristPaths.decodeModel(event.data)?.let(c.motion::applyShared)
            app.liftodroid.wearsync.TelemetryPaths.FRAME -> app.liftodroid.wearsync.LiveFrame.decode(event.data)?.let(c.telemetry::onFrame)
        }
    }

    override fun onDataChanged(events: DataEventBuffer) {
        val c = (application as LiftoDroidApp).container
        events.filter { it.type == DataEvent.TYPE_CHANGED && it.dataItem.uri.path?.startsWith(app.liftodroid.wearsync.CompanionPaths.LIVE_PREFIX) == true }
            .map { it.dataItem.freeze() }
            .forEach { runBlocking { c.companion.onDataItem(it) } }
        events.filter { it.type == DataEvent.TYPE_CHANGED && it.dataItem.uri.path?.startsWith(app.liftodroid.report.SessionDigest.PATH_PREFIX) == true }
            .mapNotNull { it.dataItem.data?.let(app.liftodroid.report.SessionDigest::decode) }
            .forEach { runBlocking { c.sessions.saveDigest(it) } }
        val items = events.filter { it.type == DataEvent.TYPE_CHANGED && it.dataItem.uri.path?.startsWith(WearPaths.HEALTH_PREFIX) == true }
            .map { it.dataItem.freeze() }
        if (items.isEmpty()) return
        runBlocking { items.forEach { WatchHealthSync.write(this@WatchListenerService, it) } }
    }
}

object WatchHealthSync {
    private const val CHANNEL = "watch_health"
    private const val NOTIF_ID = 31

    /** Writes one watch workout. Returns true when it's done with (written, or Health Connect sync turned off). */
    suspend fun write(context: Context, item: DataItem): Boolean {
        val app = context.applicationContext as LiftoDroidApp
        val asset = DataMapItem.fromDataItem(item).dataMap.getAsset(WearPaths.KEY_WORKOUT) ?: return false
        val json = runCatching {
            Wearable.getDataClient(context).getFdForAsset(asset).await().inputStream.use { it.readBytes().decodeToString() }
        }.getOrNull() ?: return false
        val workout = runCatching { HealthWorkout.decode(json) }.getOrNull() ?: return delete(context, item)
        if (!app.container.settings.prefs.first().syncHealthConnect) return delete(context, item)
        return when (HealthConnectWriter(context).write(workout)) {
            is HealthWriteResult.Saved -> delete(context, item)
            HealthWriteResult.NeedsPermission -> { askPermission(context, workout.title); false }
            HealthWriteResult.Unavailable, is HealthWriteResult.Failed -> false
        }
    }

    /** After permission is granted: write everything the watch left waiting. */
    suspend fun writeAllWaiting(context: Context): Int {
        val buffer = Wearable.getDataClient(context).dataItems.await()
        val waiting = try {
            buffer.filter { it.uri.path?.startsWith(WearPaths.HEALTH_PREFIX) == true }.map { it.freeze() }
        } finally {
            buffer.release()
        }
        return waiting.count { write(context, it) }
    }

    private suspend fun delete(context: Context, item: DataItem): Boolean {
        runCatching { Wearable.getDataClient(context).deleteDataItems(item.uri).await() }
        return true
    }

    private fun askPermission(context: Context, title: String) {
        val nm = context.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Watch workouts", NotificationManager.IMPORTANCE_DEFAULT))
        }
        val open = PendingIntent.getActivity(
            context, 0, Intent(context, HealthPermissionActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_liftodroid)
            .setContentTitle("Save watch workouts to Health Connect")
            .setContentText("\"$title\" is waiting. Tap to allow LiftoDroid to write it.")
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        runCatching { nm.notify(NOTIF_ID, n) }
    }
}
