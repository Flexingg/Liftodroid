package app.liftodroid.wear.data

import android.content.Context
import app.liftodroid.domain.UnitPref
import app.liftodroid.wear.container
import app.liftodroid.wearsync.WearPaths
import com.google.android.gms.wearable.DataEvent
import com.google.android.gms.wearable.DataEventBuffer
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.WearableListenerService
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await

/** Receives the API key and settings the phone app publishes, so the watch is set up without typing a key. */
class PhoneConfigListenerService : WearableListenerService() {
    override fun onDataChanged(events: DataEventBuffer) {
        events.filter { it.type == DataEvent.TYPE_CHANGED && it.dataItem.uri.path == WearPaths.CONFIG }.forEach { e ->
            val map = DataMapItem.fromDataItem(e.dataItem).dataMap
            runBlocking { PhoneBridge.applyConfig(this@PhoneConfigListenerService, map.getString(WearPaths.KEY_API_KEY), map.getString(WearPaths.KEY_UNITS)) }
        }
    }
}

object PhoneBridge {
    suspend fun applyConfig(context: Context, apiKey: String?, units: String?) {
        val s = context.container.settings
        if (!apiKey.isNullOrBlank() && apiKey != s.apiKey()) s.setApiKey(apiKey, source = "phone")
        units?.let { s.setUnitPref(UnitPref.fromKey(it)) }
    }

    /** On first launch: read whatever config the phone already published (it may predate this install). */
    suspend fun pullConfig(context: Context): Boolean = runCatching {
        val items = Wearable.getDataClient(context).dataItems.await()
        try {
            val item = items.firstOrNull { it.uri.path == WearPaths.CONFIG } ?: return@runCatching false
            val map = DataMapItem.fromDataItem(item).dataMap
            applyConfig(context, map.getString(WearPaths.KEY_API_KEY), map.getString(WearPaths.KEY_UNITS))
            true
        } finally {
            items.release()
        }
    }.getOrDefault(false)

    /** Asks a connected phone running LiftoDroid to publish its config (it answers with a DataItem). */
    suspend fun requestConfig(context: Context): Boolean = runCatching {
        val nodes = Wearable.getCapabilityClient(context)
            .getCapability(WearPaths.PHONE_CAPABILITY, com.google.android.gms.wearable.CapabilityClient.FILTER_REACHABLE).await().nodes
        nodes.forEach { Wearable.getMessageClient(context).sendMessage(it.id, WearPaths.REQUEST_CONFIG, ByteArray(0)).await() }
        nodes.isNotEmpty()
    }.getOrDefault(false)
}
