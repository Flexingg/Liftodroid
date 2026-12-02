package app.liftodroid.wear.data

import kotlinx.coroutines.launch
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
            runBlocking { PhoneBridge.applyConfig(this@PhoneConfigListenerService, map.getString(WearPaths.KEY_API_KEY), map.getString(WearPaths.KEY_UNITS), map) }
        }
        val c = applicationContext.container
        events.filter { it.type == DataEvent.TYPE_CHANGED }.map { it.dataItem.freeze() }.forEach { item ->
            when {
                item.uri.path?.startsWith(app.liftodroid.wearsync.CompanionPaths.LIVE_PREFIX) == true -> runBlocking { c.companion.onDataItem(item) }
                item.uri.path == app.liftodroid.wearsync.CompanionPaths.HISTORY -> runBlocking { c.history.fromPhone(this@PhoneConfigListenerService, item) }
            }
        }
    }

    override fun onMessageReceived(event: com.google.android.gms.wearable.MessageEvent) {
        val c = applicationContext.container
        when (event.path) {
            app.liftodroid.wearsync.CompanionPaths.CMD -> runBlocking { c.companion.onMessage(event.path, event.data) }
            // The phone only asks with companion mode on there, so asking is enough. If this watch still has it off,
            // its copy of the phone's settings is stale: read them again.
            app.liftodroid.wearsync.TelemetryPaths.SUBSCRIBE -> { c.telemetry.onSubscribe(event.sourceNodeId); refreshIfOff() }
            app.liftodroid.wearsync.WristPaths.SUBSCRIBE -> { c.wrist.onSubscribe(event.sourceNodeId); refreshIfOff() }
            app.liftodroid.wearsync.WristPaths.MODEL -> app.liftodroid.wearsync.WristPaths.decodeModel(event.data)?.let(c.reps::applyShared)
        }
    }
}

private fun WearableListenerService.refreshIfOff() {
    val c = applicationContext.container
    if (!c.companion.enabledNow.value) c.appScope.launch { PhoneBridge.pullConfig(applicationContext) }
}

object PhoneBridge {
    suspend fun applyConfig(context: Context, apiKey: String?, units: String?, map: com.google.android.gms.wearable.DataMap? = null) {
        val s = context.container.settings
        if (!apiKey.isNullOrBlank() && apiKey != s.apiKey()) s.setApiKey(apiKey, source = "phone")
        units?.let { s.setUnitPref(UnitPref.fromKey(it)) }
        if (map != null && map.containsKey(app.liftodroid.wearsync.CompanionPaths.KEY_COMPANION)) {
            val on = map.getBoolean(app.liftodroid.wearsync.CompanionPaths.KEY_COMPANION)
            s.setCompanion(on, app.liftodroid.wearsync.BuzzOn.fromKey(map.getString(app.liftodroid.wearsync.CompanionPaths.KEY_BUZZ)))
            // Together, the rest timer starts (or not) the way it does on the phone.
            if (on && map.containsKey(app.liftodroid.wearsync.CompanionPaths.KEY_AUTO_REST)) s.setAutoRest(map.getBoolean(app.liftodroid.wearsync.CompanionPaths.KEY_AUTO_REST))
        }
    }

    /** Read whatever config the phone already published (it may predate this install, or this version of it). */
    suspend fun pullConfig(context: Context): Boolean = runCatching {
        val items = Wearable.getDataClient(context).dataItems.await()
        try {
            val item = items.firstOrNull { it.uri.path == WearPaths.CONFIG } ?: return@runCatching false
            val map = DataMapItem.fromDataItem(item).dataMap
            applyConfig(context, map.getString(WearPaths.KEY_API_KEY), map.getString(WearPaths.KEY_UNITS), map)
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
