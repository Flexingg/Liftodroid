package app.liftodroid.wear

import android.app.Application
import android.content.Context
import app.liftodroid.data.WorkoutRepository
import app.liftodroid.data.local.LiftoDatabase
import app.liftodroid.data.remote.LiftosaurApi
import app.liftodroid.health.HealthConnectWriter
import app.liftodroid.wear.data.WearSettings
import app.liftodroid.wear.data.WearSyncScheduler
import app.liftodroid.wear.health.HealthExporter
import app.liftodroid.wear.session.ExerciseTracker
import app.liftodroid.wear.session.RestAlarm
import app.liftodroid.wear.session.SetTimeline
import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Dispatchers

/**
 * Manual DI for the watch. The workout engine is the phone's own (from :core): the same Room outbox, the same
 * Liftosaur API client, the same merge rules, so a workout on the watch behaves exactly like one on the phone, and
 * the watch needs no phone at all: it talks to liftosaur.com over LTE / Wi-Fi.
 */
class WearContainer(context: Context) {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val settings = WearSettings(context, BuildConfig.VERSION_NAME)
    private val db = LiftoDatabase.create(context)
    val cache = db.cacheDao()
    val api = LiftosaurApi(
        engine = OkHttp.create(),
        baseUrl = BuildConfig.API_BASE_URL,
        apiKey = settings::apiKey,
        identity = settings::identity,
    )
    private val scheduler = WearSyncScheduler(context, appScope) { workouts }
    val workouts: WorkoutRepository = WorkoutRepository(api, db.workoutDao(), db.cacheDao(), scheduler)
    val timeline = SetTimeline(db.cacheDao())
    val tracker = ExerciseTracker(context, db.cacheDao(), appScope)
    val healthConnect = HealthConnectWriter(context)
    val exporter = HealthExporter(context, healthConnect, db.cacheDao())
    val restAlarm = RestAlarm(context)
    val history = app.liftodroid.wear.data.HistoryRepo(api, db.cacheDao())
    val reps = app.liftodroid.wear.session.WristRepTracker(context, db.cacheDao(), appScope)
}

class LiftoWearApp : Application() {
    lateinit var container: WearContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = WearContainer(this)
    }
}

val Context.container: WearContainer get() = (applicationContext as LiftoWearApp).container
