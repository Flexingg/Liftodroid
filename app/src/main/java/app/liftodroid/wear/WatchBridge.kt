package app.liftodroid.wear

import android.content.Context
import app.liftodroid.data.local.SettingsStore
import app.liftodroid.wearsync.WearPaths
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

/**
 * Hands the LiftoDroid watch app what it needs to run on its own: the Liftosaur API key and the units setting.
 * Published as a Data Layer item, which Google Play services keeps in sync with every paired watch running the
 * app (same package and signing key), including watches set up after this ran. The Data Layer is encrypted and
 * scoped to this app's signature. Nothing happens if there's no watch.
 */
class WatchBridge(private val context: Context, private val settings: SettingsStore) {

    /**
     * Companion mode: hand the watch your recent Liftosaur history (raw records, as an Asset), so its "last time"
     * and bests work without spending LTE.
     */
    suspend fun publishHistory(records: List<app.liftodroid.data.remote.HistoryRecordDto>) {
        if (records.isEmpty() || !settings.prefs.first().companionMode) return
        runCatching {
            val bytes = kotlinx.serialization.json.Json.encodeToString(
                kotlinx.serialization.builtins.ListSerializer(app.liftodroid.data.remote.HistoryRecordDto.serializer()), records.take(400),
            ).toByteArray()
            val req = PutDataMapRequest.create(app.liftodroid.wearsync.CompanionPaths.HISTORY).apply {
                dataMap.putAsset(app.liftodroid.wearsync.CompanionPaths.KEY_RECORDS, com.google.android.gms.wearable.Asset.createFromBytes(bytes))
                dataMap.putLong("at", System.currentTimeMillis())
            }.asPutDataRequest()
            Wearable.getDataClient(context).putDataItem(req).await()
        }
    }

    fun start(scope: CoroutineScope) {
        scope.launch {
            // Any settings change (a new key, units) republishes; the Data Layer only syncs items whose contents changed.
            settings.prefs.collect { publish() }
        }
    }

    suspend fun publish() {
        val key = settings.apiKey() ?: return
        runCatching {
            val p = settings.prefs.first()
            val units = p.unitPref.key
            val req = PutDataMapRequest.create(WearPaths.CONFIG).apply {
                dataMap.putString(WearPaths.KEY_API_KEY, key)
                dataMap.putString(WearPaths.KEY_UNITS, units)
                dataMap.putBoolean(app.liftodroid.wearsync.CompanionPaths.KEY_COMPANION, p.companionMode)
                dataMap.putString(app.liftodroid.wearsync.CompanionPaths.KEY_BUZZ, p.companionBuzz.key)
                dataMap.putBoolean(app.liftodroid.wearsync.CompanionPaths.KEY_AUTO_REST, p.rest.autoStart)
            }.asPutDataRequest().setUrgent()
            Wearable.getDataClient(context).putDataItem(req).await()
        }
    }
}
