package app.liftodroid.wear.data

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import app.liftodroid.data.local.KeyCipher
import app.liftodroid.data.remote.ClientIdentity
import app.liftodroid.domain.RestPrefs
import app.liftodroid.domain.UnitPref
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.util.UUID

private val Context.wearStore by preferencesDataStore("liftodroid_wear")

data class WearPrefs(
    val hasApiKey: Boolean = false,
    /** Where the key came from: "phone" (Data Layer) or "watch" (typed). */
    val keySource: String? = null,
    val unitPref: UnitPref = UnitPref.AUTO,
    /** Start the rest countdown as soon as a set is logged. */
    val autoRest: Boolean = true,
    /** 3-2-1 ticks and a long buzz when rest ends. */
    val restHaptics: Boolean = true,
    /** Record heart rate & calories with Health Services and save the session to Health Connect. */
    val healthTracking: Boolean = true,
    /** Keep the screen on while a set is ready (off = normal timeout; the rest buzz still fires). */
    val keepScreenOn: Boolean = false,
    /** Count reps and measure bar speed with the watch's motion sensors during each set. */
    val repCounting: Boolean = true,
    /**
     * Battery saver: heart rate in 5-second batches, motion sensors at 25 Hz batched (counts lag ~1 s), no per-rep
     * buzz, slower on-screen countdowns, and the screen isn't turned on when rest ends (you still feel the buzz).
     */
    val batterySaver: Boolean = false,
    /** What the double pinch does during a set. */
    val pinchMode: PinchMode = PinchMode.NEXT,
    /** Start/stop mode: seconds between the start pinch and counting (time to grip the bar). 0–15. */
    val startDelaySec: Int = 3,
    /** Start/stop mode: seconds of motion dropped before the stop pinch (re-racking, the pinch itself). 0–15. */
    val stopTrimSec: Int = 2,
    /** Companion mode (set in the phone app, synced here). */
    val companion: Boolean = false,
    /** Which device buzzes for rest while the phone and watch are together (phone setting). */
    val buzz: app.liftodroid.wearsync.BuzzOn = app.liftodroid.wearsync.BuzzOn.WATCH,
) {
    val rest: RestPrefs get() = RestPrefs(autoStart = autoRest, countdownTicks = restHaptics)
}

/**
 * What the double pinch does during a set.
 * [NEXT]: log the set / skip rest (sensors count automatically while a set is on the card).
 * [START_STOP]: start counting, stop counting, then log the set: a whole set without touching the watch.
 */
enum class PinchMode(val key: String) {
    NEXT("next"), START_STOP("start_stop");
    companion object { fun fromKey(k: String?) = entries.firstOrNull { it.key == k } ?: NEXT }
}

/** The watch's settings. The API key is AES-GCM encrypted with a Keystore key, like on the phone. */
class WearSettings(private val context: Context, private val clientVersion: String) {
    private val ds = context.wearStore
    @Volatile private var cachedKey: String? = null
    @Volatile private var keyLoaded = false

    val prefs: Flow<WearPrefs> = ds.data.map { p ->
        WearPrefs(
            hasApiKey = p[API_KEY] != null,
            keySource = p[KEY_SOURCE],
            unitPref = UnitPref.fromKey(p[UNITS]),
            autoRest = p[AUTO_REST] ?: true,
            restHaptics = p[REST_HAPTICS] ?: true,
            healthTracking = p[HEALTH] ?: true,
            keepScreenOn = p[SCREEN_ON] ?: false,
            repCounting = p[REP_COUNTING] ?: true,
            batterySaver = p[SAVER] ?: false,
            pinchMode = PinchMode.fromKey(p[PINCH_MODE]),
            startDelaySec = (p[START_DELAY] ?: 3).coerceIn(0, 15),
            stopTrimSec = (p[STOP_TRIM] ?: 2).coerceIn(0, 15),
            companion = p[COMPANION] ?: false,
            buzz = app.liftodroid.wearsync.BuzzOn.fromKey(p[BUZZ]),
        )
    }

    suspend fun apiKey(): String? {
        if (keyLoaded) return cachedKey
        cachedKey = ds.data.first()[API_KEY]?.let(KeyCipher::decrypt)
        keyLoaded = true
        return cachedKey
    }

    suspend fun setApiKey(key: String?, source: String) {
        val k = key?.trim()?.takeIf { it.isNotEmpty() }
        ds.edit {
            if (k == null) { it.remove(API_KEY); it.remove(KEY_SOURCE) } else { it[API_KEY] = KeyCipher.encrypt(k); it[KEY_SOURCE] = source }
        }
        cachedKey = k
        keyLoaded = true
    }

    suspend fun identity(): ClientIdentity {
        val id = ds.data.first()[DEVICE_ID] ?: UUID.randomUUID().toString().also { new -> ds.edit { it[DEVICE_ID] = new } }
        return ClientIdentity(deviceId = id, client = "LiftoDroid-Wear/$clientVersion")
    }

    suspend fun setUnitPref(p: UnitPref) = set(UNITS, p.key)
    suspend fun setAutoRest(on: Boolean) = set(AUTO_REST, on)
    suspend fun setRestHaptics(on: Boolean) = set(REST_HAPTICS, on)
    suspend fun setHealthTracking(on: Boolean) = set(HEALTH, on)
    suspend fun setKeepScreenOn(on: Boolean) = set(SCREEN_ON, on)
    suspend fun setRepCounting(on: Boolean) = set(REP_COUNTING, on)
    suspend fun setBatterySaver(on: Boolean) = set(SAVER, on)
    suspend fun setPinchMode(m: PinchMode) = set(PINCH_MODE, m.key)
    suspend fun setCompanion(on: Boolean, buzz: app.liftodroid.wearsync.BuzzOn) { ds.edit { it[COMPANION] = on; it[BUZZ] = buzz.key } }
    suspend fun setStartDelay(sec: Int) = set(START_DELAY, sec.coerceIn(0, 15))
    suspend fun setStopTrim(sec: Int) = set(STOP_TRIM, sec.coerceIn(0, 15))

    private suspend fun <T> set(key: Preferences.Key<T>, v: T) { ds.edit { it[key] = v } }

    private companion object {
        val API_KEY = stringPreferencesKey("api_key")
        val KEY_SOURCE = stringPreferencesKey("key_source")
        val DEVICE_ID = stringPreferencesKey("device_id")
        val UNITS = stringPreferencesKey("units")
        val AUTO_REST = booleanPreferencesKey("auto_rest")
        val REST_HAPTICS = booleanPreferencesKey("rest_haptics")
        val HEALTH = booleanPreferencesKey("health_tracking")
        val SCREEN_ON = booleanPreferencesKey("keep_screen_on")
        val REP_COUNTING = booleanPreferencesKey("rep_counting")
        val SAVER = booleanPreferencesKey("battery_saver")
        val PINCH_MODE = stringPreferencesKey("pinch_mode")
        val COMPANION = booleanPreferencesKey("companion")
        val BUZZ = stringPreferencesKey("companion_buzz")
        val START_DELAY = androidx.datastore.preferences.core.intPreferencesKey("start_delay_sec")
        val STOP_TRIM = androidx.datastore.preferences.core.intPreferencesKey("stop_trim_sec")
    }
}
