package app.liftodroid.wear.health

import android.content.Context
import android.os.Build
import app.liftodroid.data.local.CacheDao
import app.liftodroid.data.local.CacheEntity
import app.liftodroid.health.HealthConnectWriter
import app.liftodroid.health.HealthWorkout
import app.liftodroid.health.HealthWriteResult
import app.liftodroid.wearsync.WearPaths
import com.google.android.gms.wearable.Asset
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import kotlinx.coroutines.tasks.await

enum class HealthExportStatus(val label: String) {
    /** Written to Health Connect on the watch itself. */
    SAVED("Saved to Health Connect"),
    /** Handed to the Data Layer; the phone writes it when it's reachable (even later, over the cloud). */
    SENT_TO_PHONE("Sent to phone for Health Connect"),
    /** Couldn't be handed off yet; retried with the next sync. */
    PENDING("Health sync pending"),
    OFF("Health tracking off"),
}

/**
 * Gets a finished workout into Health Connect. Wear OS watches mostly don't run Health Connect themselves, so the
 * usual path is the phone: the workout goes into a Data Layer item (heart-rate samples as an Asset, since a long
 * session outgrows the 100 KB item limit) that Google Play services delivers whenever the phone is reachable,
 * directly or through the cloud while the watch is on LTE. The phone app writes it and deletes the item.
 */
class HealthExporter(
    private val context: Context,
    private val writer: HealthConnectWriter,
    private val cache: CacheDao,
) {
    suspend fun export(w: HealthWorkout): HealthExportStatus {
        val workout = w.copy(deviceModel = Build.MODEL, deviceManufacturer = Build.MANUFACTURER, recordedOn = "watch")
        cache.put(CacheEntity(pendingKey(w.startTime), workout.encode(), System.currentTimeMillis()))
        val status = attempt(workout)
        if (status != HealthExportStatus.PENDING) cache.put(CacheEntity(pendingKey(w.startTime), "", System.currentTimeMillis()))
        cache.put(CacheEntity(statusKey(w.startTime), status.name, System.currentTimeMillis()))
        return status
    }

    suspend fun status(startTime: Long): HealthExportStatus? =
        cache.get(statusKey(startTime))?.json?.let { runCatching { HealthExportStatus.valueOf(it) }.getOrNull() }

    /** Called by the sync worker: anything that couldn't be handed off before gets another go. */
    suspend fun retryPending() {
        val last = cache.get(LAST_KEY)?.json?.toLongOrNull() ?: return
        val json = cache.get(pendingKey(last))?.json?.takeIf { it.isNotBlank() } ?: return
        runCatching { export(HealthWorkout.decode(json)) }
    }

    suspend fun rememberLast(startTime: Long) = cache.put(CacheEntity(LAST_KEY, startTime.toString(), System.currentTimeMillis()))

    private suspend fun attempt(w: HealthWorkout): HealthExportStatus {
        val savedHere = writer.isAvailable() && writer.write(w) is HealthWriteResult.Saved
        // Hand it to the phone as well, even when saved here: the phone merges in the sets logged on it and writes
        // the fuller copy over this one (same record ids, newer version).
        val sent = runCatching {
            val req = PutDataMapRequest.create(WearPaths.HEALTH_PREFIX + w.startTime).apply {
                dataMap.putAsset(WearPaths.KEY_WORKOUT, Asset.createFromBytes(w.encode().toByteArray()))
                dataMap.putLong("sent_at", System.currentTimeMillis())
            }.asPutDataRequest().setUrgent()
            Wearable.getDataClient(context).putDataItem(req).await()
            true
        }.getOrDefault(false)
        return when {
            savedHere -> HealthExportStatus.SAVED
            sent -> HealthExportStatus.SENT_TO_PHONE
            else -> HealthExportStatus.PENDING
        }
    }

    private companion object {
        const val LAST_KEY = "wear_health_last"
        fun pendingKey(s: Long) = "wear_health_pending_$s"
        fun statusKey(s: Long) = "wear_health_status_$s"
    }
}
