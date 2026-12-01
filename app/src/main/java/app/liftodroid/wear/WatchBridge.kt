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

    fun start(scope: CoroutineScope) {
        scope.launch {
            // Any settings change (a new key, units) republishes; the Data Layer only syncs items whose contents changed.
            settings.prefs.collect { publish() }
        }
    }

    suspend fun publish() {
        val key = settings.apiKey() ?: return
        runCatching {
            val units = settings.prefs.first().unitPref.key
            val req = PutDataMapRequest.create(WearPaths.CONFIG).apply {
                dataMap.putString(WearPaths.KEY_API_KEY, key)
                dataMap.putString(WearPaths.KEY_UNITS, units)
            }.asPutDataRequest().setUrgent()
            Wearable.getDataClient(context).putDataItem(req).await()
        }
    }
}
