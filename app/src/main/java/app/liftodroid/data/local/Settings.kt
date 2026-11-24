package app.liftodroid.data.local

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import app.liftodroid.data.remote.ClientIdentity
import app.liftodroid.data.remote.LiftosaurApi.Companion.LiftoJson
import kotlinx.serialization.encodeToString
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

private val Context.dataStore by preferencesDataStore("liftodroid")

data class UserPrefs(
    val hasApiKey: Boolean,
    val reduceTransparency: Boolean,
    val units: String,
    val showExerciseImages: Boolean = true,
    val rest: app.liftodroid.domain.RestPrefs = app.liftodroid.domain.RestPrefs(),
    val headphone: app.liftodroid.session.HeadphonePrefs = app.liftodroid.session.HeadphonePrefs(),
    val syncHealthConnect: Boolean = true,
    val activeGymProfile: String = "Default Gym",
    val airpodsLocation: String = "ears",
    val phoneLocation: String = "wrist",
    val customGestures: List<app.liftodroid.sensor.gesture.CustomHeadGesture> = emptyList(),
    val garminDeviceAddress: String? = null,
    val garminDeviceName: String? = null,
    /** The earbuds chosen as the head sensor (a paired Bluetooth device), or null to find AirPods by name. */
    val headDeviceAddress: String? = null,
    val headDeviceName: String? = null,
    /** Home Assistant, for the barbell camera: base URL (e.g. http://homeassistant.local:8123) and whether a token is saved. */
    val homeAssistantUrl: String? = null,
    val hasHomeAssistantToken: Boolean = false,
    val barbell: app.liftodroid.domain.barbell.BarbellSettings = app.liftodroid.domain.barbell.BarbellSettings(),
    val barbellEntity: String = DEFAULT_BARBELL_ENTITY,
    val rm1Formula: app.liftodroid.domain.Rm1Formula = app.liftodroid.domain.Rm1Formula.RTS,
) {
    val unitPref: app.liftodroid.domain.UnitPref get() = app.liftodroid.domain.UnitPref.fromKey(units)
}

/** The weight sensor the LiftoDroid Barbell Camera app creates in Home Assistant. */
const val DEFAULT_BARBELL_ENTITY = "sensor.barbell_camera_weight"

class SettingsStore(private val context: Context, private val clientVersion: String) {

    private val ds get() = context.dataStore

    @Volatile private var cachedApiKey: String? = null
    @Volatile private var apiKeyLoaded: Boolean = false
    @Volatile private var cachedHaToken: String? = null
    @Volatile private var haTokenLoaded: Boolean = false

    val prefs: Flow<UserPrefs> = ds.data.map {
        val customGestures = runCatching {
            val raw = it[CUSTOM_GESTURES_JSON]
            if (raw.isNullOrBlank()) emptyList() else LiftoJson.decodeFromString<List<app.liftodroid.sensor.gesture.CustomHeadGesture>>(raw)
        }.getOrNull().orEmpty()
        UserPrefs(
            hasApiKey = it[API_KEY] != null,
            reduceTransparency = it[REDUCE_TRANSPARENCY] ?: false,
            units = it[UNITS] ?: "auto",
            showExerciseImages = it[SHOW_IMAGES] ?: true,
            rest = app.liftodroid.domain.RestPrefs(
                source = app.liftodroid.domain.RestSource.entries.firstOrNull { s -> s.key == it[REST_SOURCE] } ?: app.liftodroid.domain.RestSource.PROGRAM,
                defaultSec = it[REST_DEFAULT] ?: 120,
                warmupDefaultSec = it[REST_WARMUP_DEFAULT] ?: 90,
                autoStart = it[REST_AUTOSTART] ?: true,
                alert = app.liftodroid.domain.RestAlert.entries.firstOrNull { a -> a.key == it[REST_ALERT] } ?: app.liftodroid.domain.RestAlert.SOUND,
                countdownTicks = it[REST_TICKS] ?: true,
            ),
            headphone = app.liftodroid.session.HeadphonePrefs(
                enabled = it[HEADPHONE_ENABLED] ?: true,
                librepodsSupport = it[HEADPHONE_LIBREPODS] ?: true,
                airpodsMotionTracking = it[HEADPHONE_MOTION_TRACKING] ?: false,
                gesturesEnabled = it[GESTURES_ENABLED] ?: true,
                autoPopulateDetectedReps = it[HEADPHONE_AUTO_REPS] ?: true,
                liftingSingle = app.liftodroid.session.HeadphoneAction.fromKey(it[HEADPHONE_LIFTING_SINGLE]),
                liftingDouble = it[HEADPHONE_LIFTING_DOUBLE]?.let { k -> app.liftodroid.session.HeadphoneAction.fromKey(k) } ?: app.liftodroid.session.HeadphoneAction.UNDO_LAST_SET,
                restingSingle = it[HEADPHONE_RESTING_SINGLE]?.let { k -> app.liftodroid.session.HeadphoneAction.fromKey(k) } ?: app.liftodroid.session.HeadphoneAction.SKIP_REST,
                restingDouble = it[HEADPHONE_RESTING_DOUBLE]?.let { k -> app.liftodroid.session.HeadphoneAction.fromKey(k) } ?: app.liftodroid.session.HeadphoneAction.ADD_30,
                restingTriple = it[HEADPHONE_RESTING_TRIPLE]?.let { k -> app.liftodroid.session.HeadphoneAction.fromKey(k) } ?: app.liftodroid.session.HeadphoneAction.SUB_15,
                leftStemAction = it[HEADPHONE_LEFT_STEM]?.let { k -> app.liftodroid.session.HeadphoneAction.fromKey(k) } ?: app.liftodroid.session.HeadphoneAction.ADD_30,
                rightStemAction = it[HEADPHONE_RIGHT_STEM]?.let { k -> app.liftodroid.session.HeadphoneAction.fromKey(k) } ?: app.liftodroid.session.HeadphoneAction.LOG_SET,
                pauseOnEarOut = it[HEADPHONE_EAR_OUT] ?: true,
                startGesture = app.liftodroid.session.GestureBinding.fromKey(it[GESTURE_START], app.liftodroid.session.GestureBinding.NOD),
                stopGesture = app.liftodroid.session.GestureBinding.fromKey(it[GESTURE_STOP], app.liftodroid.session.GestureBinding.SHAKE),
                gestureStrength = app.liftodroid.sensor.engine.GestureStrength.fromKey(it[GESTURE_STRENGTH]),
                gestureSensitivity = app.liftodroid.sensor.engine.GestureSensitivity.fromKey(it[GESTURE_SENSITIVITY]),
                logSetOnStopGestureWhenStopped = it[GESTURE_LOG_ON_STOP] ?: true,
                customGestures = customGestures,
                customStartGestureId = it[GESTURE_CUSTOM_START_ID],
                customStopGestureId = it[GESTURE_CUSTOM_STOP_ID],
                repSensitivity = app.liftodroid.sensor.engine.RepSensitivity.fromKey(it[REP_SENSITIVITY]),
                learnFromSets = it[REP_LEARN] ?: true,
                gestureSensor = app.liftodroid.sensor.model.GestureSensor.fromKey(it[GESTURE_SENSOR]),
                countSensor = app.liftodroid.sensor.model.CountSensor.fromKey(it[COUNT_SENSOR]),
            ),
            syncHealthConnect = it[SYNC_HEALTH_CONNECT] ?: true,
            activeGymProfile = it[ACTIVE_GYM_PROFILE] ?: "Default Gym",
            airpodsLocation = it[AIRPODS_LOCATION] ?: "ears",
            phoneLocation = it[PHONE_LOCATION] ?: "wrist",
            customGestures = customGestures,
            garminDeviceAddress = it[GARMIN_DEVICE_ADDRESS],
            garminDeviceName = it[GARMIN_DEVICE_NAME],
            headDeviceAddress = it[HEAD_DEVICE_ADDRESS],
            headDeviceName = it[HEAD_DEVICE_NAME],
            homeAssistantUrl = it[HA_URL],
            hasHomeAssistantToken = it[HA_TOKEN] != null,
            barbell = app.liftodroid.domain.barbell.BarbellSettings(
                enabled = it[BARBELL_ENABLED] ?: false,
                autoApplyConfidence = when (val v = it[BARBELL_AUTO]) { null -> 0.8; "off" -> null; else -> v.toDoubleOrNull() ?: 0.8 },
                ttlSec = it[BARBELL_TTL] ?: 180,
            ),
            barbellEntity = it[BARBELL_ENTITY] ?: DEFAULT_BARBELL_ENTITY,
            rm1Formula = app.liftodroid.domain.Rm1Formula.fromKey(it[RM1_FORMULA]),
        )
    }

    suspend fun apiKey(): String? {
        if (apiKeyLoaded) return cachedApiKey
        val dec = ds.data.first()[API_KEY]?.let(KeyCipher::decrypt)
        cachedApiKey = dec
        apiKeyLoaded = true
        return dec
    }

    suspend fun setApiKey(key: String?) {
        val trimmed = key?.trim()?.takeIf { it.isNotBlank() }
        ds.edit {
            if (trimmed == null) it.remove(API_KEY) else it[API_KEY] = KeyCipher.encrypt(trimmed)
        }
        cachedApiKey = trimmed
        apiKeyLoaded = true
    }

    suspend fun setReduceTransparency(on: Boolean) = ds.edit { it[REDUCE_TRANSPARENCY] = on }
    suspend fun setRm1Formula(formula: app.liftodroid.domain.Rm1Formula) = ds.edit { it[RM1_FORMULA] = formula.key }
    suspend fun setRest(r: app.liftodroid.domain.RestPrefs) = ds.edit {
        it[REST_SOURCE] = r.source.key
        it[REST_DEFAULT] = r.defaultSec
        it[REST_WARMUP_DEFAULT] = r.warmupDefaultSec
        it[REST_AUTOSTART] = r.autoStart
        it[REST_ALERT] = r.alert.key
        it[REST_TICKS] = r.countdownTicks
    }

    suspend fun setHeadphone(h: app.liftodroid.session.HeadphonePrefs) = ds.edit {
        it[HEADPHONE_ENABLED] = h.enabled
        it[HEADPHONE_LIBREPODS] = h.librepodsSupport
        it[HEADPHONE_MOTION_TRACKING] = h.airpodsMotionTracking
        it[GESTURES_ENABLED] = h.gesturesEnabled
        it[HEADPHONE_AUTO_REPS] = h.autoPopulateDetectedReps
        it[HEADPHONE_LIFTING_SINGLE] = h.liftingSingle.key
        it[HEADPHONE_LIFTING_DOUBLE] = h.liftingDouble.key
        it[HEADPHONE_RESTING_SINGLE] = h.restingSingle.key
        it[HEADPHONE_RESTING_DOUBLE] = h.restingDouble.key
        it[HEADPHONE_RESTING_TRIPLE] = h.restingTriple.key
        it[HEADPHONE_LEFT_STEM] = h.leftStemAction.key
        it[HEADPHONE_RIGHT_STEM] = h.rightStemAction.key
        it[HEADPHONE_EAR_OUT] = h.pauseOnEarOut
        it[GESTURE_START] = h.startGesture.key
        it[GESTURE_STOP] = h.stopGesture.key
        it[GESTURE_STRENGTH] = h.gestureStrength.key
        it[GESTURE_SENSITIVITY] = h.gestureSensitivity.key
        it[GESTURE_LOG_ON_STOP] = h.logSetOnStopGestureWhenStopped
        if (h.customStartGestureId == null) it.remove(GESTURE_CUSTOM_START_ID) else it[GESTURE_CUSTOM_START_ID] = h.customStartGestureId
        if (h.customStopGestureId == null) it.remove(GESTURE_CUSTOM_STOP_ID) else it[GESTURE_CUSTOM_STOP_ID] = h.customStopGestureId
        it[REP_SENSITIVITY] = h.repSensitivity.key
        it[REP_LEARN] = h.learnFromSets
        it[GESTURE_SENSOR] = h.gestureSensor.key
        it[COUNT_SENSOR] = h.countSensor.key
    }

    suspend fun setSyncHealthConnect(sync: Boolean) = ds.edit { it[SYNC_HEALTH_CONNECT] = sync }
    suspend fun setActiveGymProfile(profile: String) = ds.edit { it[ACTIVE_GYM_PROFILE] = profile }
    suspend fun setAirpodsLocation(location: String) = ds.edit { it[AIRPODS_LOCATION] = location }
    suspend fun setPhoneLocation(location: String) = ds.edit { it[PHONE_LOCATION] = location }

    suspend fun setShowExerciseImages(on: Boolean) = ds.edit { it[SHOW_IMAGES] = on }
    suspend fun setUnitPref(pref: app.liftodroid.domain.UnitPref) = ds.edit { it[UNITS] = pref.key }

    suspend fun setCustomGestures(gestures: List<app.liftodroid.sensor.gesture.CustomHeadGesture>) = ds.edit {
        it[CUSTOM_GESTURES_JSON] = LiftoJson.encodeToString(gestures)
    }

    /** Replace one custom gesture (by id), leaving the rest as they are. Does nothing if it has been deleted. */
    suspend fun updateCustomGesture(gesture: app.liftodroid.sensor.gesture.CustomHeadGesture) = ds.edit {
        val current = runCatching { LiftoJson.decodeFromString<List<app.liftodroid.sensor.gesture.CustomHeadGesture>>(it[CUSTOM_GESTURES_JSON] ?: "") }.getOrNull().orEmpty()
        if (current.any { g -> g.id == gesture.id }) {
            it[CUSTOM_GESTURES_JSON] = LiftoJson.encodeToString(current.map { g -> if (g.id == gesture.id) gesture else g })
        }
    }

    /**
     * What the rep counter has learned about each exercise. Its own flow, so the rest of the settings don't decode
     * it on every change.
     */
    val motionModels: Flow<Map<String, app.liftodroid.sensor.engine.ExerciseMotionModel>> =
        ds.data.map { it[MOTION_MODELS_JSON] }.distinctUntilChanged().map(::decodeModels)

    /** Read, change and write the learned models in one step, so two writers can't lose each other's update. */
    suspend fun editMotionModels(
        change: (Map<String, app.liftodroid.sensor.engine.ExerciseMotionModel>) -> Map<String, app.liftodroid.sensor.engine.ExerciseMotionModel>,
    ) = ds.edit {
        it[MOTION_MODELS_JSON] = LiftoJson.encodeToString(change(decodeModels(it[MOTION_MODELS_JSON])))
    }

    private fun decodeModels(json: String?): Map<String, app.liftodroid.sensor.engine.ExerciseMotionModel> =
        if (json.isNullOrBlank()) emptyMap()
        else runCatching { LiftoJson.decodeFromString<Map<String, app.liftodroid.sensor.engine.ExerciseMotionModel>>(json) }.getOrNull().orEmpty()

    /** Home Assistant's long-lived access token, decrypted & cached in memory. Never logged, never in prefs flows. */
    suspend fun homeAssistantToken(): String? {
        if (haTokenLoaded) return cachedHaToken
        val dec = ds.data.first()[HA_TOKEN]?.let(KeyCipher::decrypt)
        cachedHaToken = dec
        haTokenLoaded = true
        return dec
    }

    /** [token] null keeps the saved one; blank removes it. */
    suspend fun setHomeAssistant(url: String?, token: String?) {
        val trimmedToken = token?.trim()
        ds.edit {
            val u = url?.trim()?.trimEnd('/')
            if (u.isNullOrBlank()) it.remove(HA_URL) else it[HA_URL] = u
            when {
                trimmedToken == null -> Unit
                trimmedToken.isBlank() -> it.remove(HA_TOKEN)
                else -> it[HA_TOKEN] = KeyCipher.encrypt(trimmedToken)
            }
        }
        if (trimmedToken != null) {
            cachedHaToken = trimmedToken.takeIf { it.isNotBlank() }
            haTokenLoaded = true
        }
    }

    suspend fun setBarbell(b: app.liftodroid.domain.barbell.BarbellSettings, entity: String? = null) = ds.edit {
        it[BARBELL_ENABLED] = b.enabled
        it[BARBELL_AUTO] = b.autoApplyConfidence?.toString() ?: "off"
        it[BARBELL_TTL] = b.ttlSec
        if (!entity.isNullOrBlank()) it[BARBELL_ENTITY] = entity.trim()
    }

    suspend fun setHeadDevice(address: String?, name: String?) = ds.edit {
        if (address == null) it.remove(HEAD_DEVICE_ADDRESS) else it[HEAD_DEVICE_ADDRESS] = address
        if (name == null) it.remove(HEAD_DEVICE_NAME) else it[HEAD_DEVICE_NAME] = name
    }

    suspend fun setGarminDevice(address: String?, name: String?) = ds.edit {
        if (address == null) it.remove(GARMIN_DEVICE_ADDRESS) else it[GARMIN_DEVICE_ADDRESS] = address
        if (name == null) it.remove(GARMIN_DEVICE_NAME) else it[GARMIN_DEVICE_NAME] = name
    }

    /** Stable for the life of the installation; the API uses it to attribute writes. */
    suspend fun identity(): ClientIdentity {
        val existing = ds.data.first()[DEVICE_ID]
        val id = existing ?: UUID.randomUUID().toString().also { fresh -> ds.edit { it[DEVICE_ID] = fresh } }
        return ClientIdentity(deviceId = id, client = "LiftoDroid/$clientVersion")
    }

    private companion object {
        val API_KEY = stringPreferencesKey("api_key_enc")
        val DEVICE_ID = stringPreferencesKey("device_id")
        val REDUCE_TRANSPARENCY = booleanPreferencesKey("reduce_transparency")
        val UNITS = stringPreferencesKey("units")
        val SHOW_IMAGES = booleanPreferencesKey("show_exercise_images")
        val REST_SOURCE = stringPreferencesKey("rest_source")
        val REST_DEFAULT = androidx.datastore.preferences.core.intPreferencesKey("rest_default_sec")
        val REST_WARMUP_DEFAULT = androidx.datastore.preferences.core.intPreferencesKey("rest_warmup_default_sec")
        val REST_AUTOSTART = booleanPreferencesKey("rest_autostart")
        val REST_ALERT = stringPreferencesKey("rest_alert")
        val REST_TICKS = booleanPreferencesKey("rest_ticks")
        val RM1_FORMULA = stringPreferencesKey("rm1_formula")
        val HEADPHONE_ENABLED = booleanPreferencesKey("headphone_enabled")
        val HEADPHONE_LIBREPODS = booleanPreferencesKey("headphone_librepods")
        val HEADPHONE_MOTION_TRACKING = booleanPreferencesKey("headphone_motion_tracking")
        val GESTURES_ENABLED = booleanPreferencesKey("gestures_enabled")
        val GESTURE_START = stringPreferencesKey("gesture_start")
        val GESTURE_STOP = stringPreferencesKey("gesture_stop")
        val GESTURE_CUSTOM_START_ID = stringPreferencesKey("gesture_custom_start_id")
        val GESTURE_CUSTOM_STOP_ID = stringPreferencesKey("gesture_custom_stop_id")
        val GESTURE_STRENGTH = stringPreferencesKey("gesture_strength")
        val GESTURE_SENSITIVITY = stringPreferencesKey("gesture_sensitivity")
        val GESTURE_LOG_ON_STOP = booleanPreferencesKey("gesture_log_on_stop")
        val CUSTOM_GESTURES_JSON = stringPreferencesKey("custom_gestures_json")
        val MOTION_MODELS_JSON = stringPreferencesKey("motion_models_json")
        val REP_SENSITIVITY = stringPreferencesKey("rep_sensitivity")
        val REP_LEARN = booleanPreferencesKey("rep_learn")
        val GARMIN_DEVICE_ADDRESS = stringPreferencesKey("garmin_device_address")
        val GARMIN_DEVICE_NAME = stringPreferencesKey("garmin_device_name")
        val HEAD_DEVICE_ADDRESS = stringPreferencesKey("head_device_address")
        val HA_URL = stringPreferencesKey("ha_url")
        val HA_TOKEN = stringPreferencesKey("ha_token_enc")
        val BARBELL_ENABLED = booleanPreferencesKey("barbell_enabled")
        val BARBELL_AUTO = stringPreferencesKey("barbell_auto_apply")
        val BARBELL_TTL = androidx.datastore.preferences.core.intPreferencesKey("barbell_ttl_sec")
        val BARBELL_ENTITY = stringPreferencesKey("barbell_entity")
        val HEAD_DEVICE_NAME = stringPreferencesKey("head_device_name")
        val GESTURE_SENSOR = stringPreferencesKey("gesture_sensor")
        val COUNT_SENSOR = stringPreferencesKey("count_sensor")
        val HEADPHONE_AUTO_REPS = booleanPreferencesKey("headphone_auto_reps")
        val HEADPHONE_LIFTING_SINGLE = stringPreferencesKey("headphone_lifting_single")
        val HEADPHONE_LIFTING_DOUBLE = stringPreferencesKey("headphone_lifting_double")
        val HEADPHONE_RESTING_SINGLE = stringPreferencesKey("headphone_resting_single")
        val HEADPHONE_RESTING_DOUBLE = stringPreferencesKey("headphone_resting_double")
        val HEADPHONE_RESTING_TRIPLE = stringPreferencesKey("headphone_resting_triple")
        val HEADPHONE_LEFT_STEM = stringPreferencesKey("headphone_left_stem")
        val HEADPHONE_RIGHT_STEM = stringPreferencesKey("headphone_right_stem")
        val HEADPHONE_EAR_OUT = booleanPreferencesKey("headphone_ear_out")
        val SYNC_HEALTH_CONNECT = booleanPreferencesKey("sync_health_connect")
        val ACTIVE_GYM_PROFILE = stringPreferencesKey("active_gym_profile")
        val AIRPODS_LOCATION = stringPreferencesKey("sensor_airpods_location")
        val PHONE_LOCATION = stringPreferencesKey("sensor_phone_location")
    }
}

/** AES-GCM with a non-exportable Android Keystore key, so the premium API key never sits in plaintext. */
private object KeyCipher {
    private const val ALIAS = "liftodroid_api_key"
    private const val TRANSFORM = "AES/GCM/NoPadding"
    @Volatile private var cachedKey: SecretKey? = null

    private fun key(): SecretKey {
        cachedKey?.let { return it }
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val k = (ks.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.secretKey
            ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
                init(
                    KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                        .build(),
                )
            }.generateKey()
        cachedKey = k
        return k
    }

    @Synchronized
    fun encrypt(plain: String): String {
        val c = Cipher.getInstance(TRANSFORM).apply { init(Cipher.ENCRYPT_MODE, key()) }
        val out = c.iv + c.doFinal(plain.toByteArray())
        return Base64.encodeToString(out, Base64.NO_WRAP)
    }

    @Synchronized
    fun decrypt(enc: String): String? = runCatching {
        val bytes = Base64.decode(enc, Base64.NO_WRAP)
        val c = Cipher.getInstance(TRANSFORM)
        c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, 12))
        String(c.doFinal(bytes, 12, bytes.size - 12))
    }.getOrNull()
}
