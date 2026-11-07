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
    val haptics = Haptics(context)
    val nfc = app.liftodroid.nfc.NfcManager(context)
    val healthConnect = app.liftodroid.health.HealthConnectManager(context)
    val motion = app.liftodroid.sensor.hub.MotionSensorManager(context, kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default))
    /** The summary of the workout just finished; the shell shows it until dismissed. */
    val summary = kotlinx.coroutines.flow.MutableStateFlow<app.liftodroid.ui.workout.WorkoutSummary?>(null)
    /** Bumped when the gym's equipment is edited, so open workouts reload their plates. */
    val equipmentVersion = kotlinx.coroutines.flow.MutableStateFlow(0)
    /** The splash is playing over the app (cold start). */
    val splash = kotlinx.coroutines.flow.MutableStateFlow(false)
    /** Non-null while the user is arming an NFC tag to be written. */
    val pendingNfcWrite = kotlinx.coroutines.flow.MutableStateFlow<app.liftodroid.nfc.NfcAction?>(null)
    val nfcWriteSuccess = kotlinx.coroutines.flow.MutableStateFlow(false)
    val toastMessage = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
}

class LiftoDroidApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}
