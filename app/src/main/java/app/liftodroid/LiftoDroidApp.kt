package app.liftodroid

import android.app.Application
import android.content.Context
import app.liftodroid.data.InsightsRepository
import app.liftodroid.data.WorkoutRepository
import app.liftodroid.data.local.LiftoDatabase
import app.liftodroid.data.local.SettingsStore
import app.liftodroid.data.remote.LiftosaurApi
import app.liftodroid.session.Haptics
import app.liftodroid.sync.WorkManagerSyncScheduler
import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/** Manual DI: one graph, built once. Small enough that a framework would cost more than it saves. */
class AppContainer(context: Context) {
    val settings = SettingsStore(context, BuildConfig.VERSION_NAME)
    private val db = LiftoDatabase.create(context)
    val api = LiftosaurApi(
        engine = OkHttp.create(),
        baseUrl = BuildConfig.API_BASE_URL,
        apiKey = settings::apiKey,
        identity = settings::identity,
    )
    private val scheduler = WorkManagerSyncScheduler(context)
    val workouts = WorkoutRepository(api, db.workoutDao(), db.cacheDao(), scheduler)
    val adhoc = app.liftodroid.data.AdhocRepository(api, db.cacheDao(), scheduler)
    val insights = InsightsRepository(api, db.cacheDao())
    val quest = app.liftodroid.data.QuestRepository(api, db.cacheDao(), scheduler)
    val exerciseData = app.liftodroid.data.ExerciseDataRepository(api, db.cacheDao())
    val friends = app.liftodroid.data.FriendsRepository(api, db.cacheDao())
    val dashboards = app.liftodroid.data.DashboardsRepository(api, db.cacheDao())

    /** Home Assistant (only for the barbell camera; nothing calls it unless it's set up in Settings). */
    val homeAssistant = app.liftodroid.data.remote.HomeAssistantClient(
        OkHttp.create(),
        baseUrl = { settings.prefs.first().homeAssistantUrl },
        token = settings::homeAssistantToken,
    )
    val barbell = app.liftodroid.data.BarbellCamera(
        homeAssistant,
        kotlinx.coroutines.flow.flow { settings.prefs.collect { emit(it.barbell.copy(enabled = it.barbell.enabled && it.hasHomeAssistantToken) to it.barbellEntity) } },
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO),
    )

    /** Writes the quest's changed days to Liftosaur, in the unit the rest of your history uses. */
    suspend fun syncQuest(): Boolean {
        val pref = settings.prefs.first().unitPref
        val recs = runCatching { insights.history() }.getOrNull()
        return quest.sync(pref.resolve(recs?.let(app.liftodroid.domain.ProgressAnalytics::dominantUnit)))
    }
    val haptics = Haptics(context)
    val nfc = app.liftodroid.nfc.NfcManager(context)
    val healthConnect = app.liftodroid.health.HealthConnectManager(context)
    /** Keeps the LiftoDroid watch app supplied with the API key and units (no-op without a watch). */
    val watchBridge = app.liftodroid.wear.WatchBridge(context, settings)
    /** Companion mode, phase B: heart rate and bar speed streamed from the watch for the Live screen. */
    val telemetry by lazy { app.liftodroid.wear.LiveTelemetry(context, workouts, kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)) }
    /** "Show on another screen": the Live view served to browsers on the local network. */
    val liveCast by lazy { app.liftodroid.live.LiveCastServer(context, workouts, telemetry, settings) }
    /** Companion mode: the live link to the LiftoDroid watch app (no-op unless it's on in Settings). */
    val companion = app.liftodroid.wearsync.CompanionLink(
        context, workouts, kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default),
        role = app.liftodroid.wearsync.CompanionPaths.ROLE_PHONE,
        enabled = settings.prefs.map { it.companionMode },
        buzz = settings.prefs.map { it.companionBuzz },
    )
    val toastMessage = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    val motion = app.liftodroid.sensor.hub.MotionSensorManager(
        context,
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default),
        settings = settings,
        toastMessage = toastMessage,
    )
    /** Companion mode, phase D: what the post-workout session report is built from. */
    val sessions = app.liftodroid.wear.SessionStore(db.cacheDao())
    /** Every workout to Health Connect, merged across phone and watch. */
    val phoneHealth = app.liftodroid.wear.PhoneHealth(context, db.cacheDao(), sessions, settings)
    /** Companion mode, phase C: the LiftoDroid watch as the rep counter's wrist sensor. */
    val watchWrist = app.liftodroid.wear.WatchWrist(context, companion, kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default))
        .also { motion.watchWrist = it }
    /** Live head-sensor tracking of the set on screen (gestures, rep count, velocity). Run by the workout service. */
    val tracker = app.liftodroid.sensor.hub.SetTracker(
        motion.asSource {
            android.os.Build.VERSION.SDK_INT < 31 ||
                androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.BLUETOOTH_CONNECT) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED
        },
    )
    /** Asks MainActivity to show the Bluetooth permission prompt (the tracker needs it to reach the AirPods). */
    val bluetoothPermissionRequests = kotlinx.coroutines.flow.MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    /** The summary of the workout just finished; the shell shows it until dismissed. */
    val summary = kotlinx.coroutines.flow.MutableStateFlow<app.liftodroid.ui.workout.WorkoutSummary?>(null)
    /** Bumped when the gym's equipment is edited, so open workouts reload their plates. */
    val equipmentVersion = kotlinx.coroutines.flow.MutableStateFlow(0)
    /** The splash is playing over the app (cold start). */
    val splash = kotlinx.coroutines.flow.MutableStateFlow(false)
    /** Non-null while the user is arming an NFC tag to be written. */
    val pendingNfcWrite = kotlinx.coroutines.flow.MutableStateFlow<app.liftodroid.nfc.NfcAction?>(null)
    val nfcWriteSuccess = kotlinx.coroutines.flow.MutableStateFlow(false)
}

class LiftoDroidApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        val io = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)
        container.watchBridge.start(io)
        container.companion.start()
        app.liftodroid.wear.CompanionNotices.start(this, container, io)
        // Health Connect: anything that couldn't be written last time gets another go.
        container.phoneHealth.retryPendingLater()
        // v2.6.0 scheduled hourly grease-the-groove reminders; they're gone, so stop the job and drop their channel.
        // (WorkManager starts through androidx.startup; Robolectric tests skip that, hence runCatching.)
        runCatching {
            androidx.work.WorkManager.getInstance(this).cancelUniqueWork("pushup-quest-nudge")
            getSystemService(android.app.NotificationManager::class.java).deleteNotificationChannel("quest")
        }
    }
}
