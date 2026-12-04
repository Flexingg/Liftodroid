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
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.flow.map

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
    val controller = app.liftodroid.wear.session.WorkoutController(context, workouts, timeline, tracker, exporter, settings)
    /** Companion mode, phase C: wrist motion for the phone's rep counter, while it asks. */
    val wrist by lazy { app.liftodroid.wear.session.WristStreamer(context, appScope, companion, tracker) }
    val telemetry by lazy { app.liftodroid.wear.session.TelemetryStreamer(context, appScope, companion, tracker, reps, workouts) }
    /** Companion mode: the live link to the LiftoDroid phone app (no-op unless it's on in the phone's Settings). */
    val companion = app.liftodroid.wearsync.CompanionLink(
        context, workouts, appScope,
        role = app.liftodroid.wearsync.CompanionPaths.ROLE_WATCH,
        enabled = settings.prefs.map { it.companion },
        buzz = settings.prefs.map { it.buzz },
    )
}

class LiftoWearApp : Application() {
    lateinit var container: WearContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = WearContainer(this)
        val c = container
        c.companion.start()
        // Read the phone's settings on every start, not just the first: an update to this app can arrive after the
        // phone changed something (companion mode on, say), and that change won't be sent again.
        c.appScope.launch {
            app.liftodroid.wear.data.PhoneBridge.pullConfig(this@LiftoWearApp)
            app.liftodroid.wear.data.PhoneBridge.requestConfig(this@LiftoWearApp)
        }
        // Companion mode, phase D: hand the phone this workout's heart rate and sets for its session report.
        c.controller.onDigest = { d ->
            if (c.companion.enabledNow.value) c.appScope.launch {
                runCatching {
                    val req = com.google.android.gms.wearable.PutDataRequest.create(app.liftodroid.report.SessionDigest.PATH_PREFIX + d.workoutStart)
                        .setData(d.encode()).setUrgent()
                    com.google.android.gms.wearable.Wearable.getDataClient(this@LiftoWearApp).putDataItem(req).await()
                }
            }
        }
        // Companion mode: share what the wrist counter learns with the phone, so both count a lift alike.
        c.reps.onLearned = { m ->
            val wristOnly = app.liftodroid.wearsync.MotionModelSync.wristOnly(m)
            if (wristOnly != null && c.companion.enabledNow.value) c.appScope.launch {
                app.liftodroid.wearsync.WristPaths.sendTo(this@LiftoWearApp, app.liftodroid.wearsync.WearPaths.PHONE_CAPABILITY,
                    app.liftodroid.wearsync.WristPaths.MODEL, app.liftodroid.wearsync.WristPaths.encodeModel(wristOnly))
            }
        }
        c.appScope.launch {
            // The phone finished (or discarded) the workout this watch was mirroring: close out heart rate & summary.
            c.companion.remoteEnded.collect { (was, finished) -> c.controller.onRemoteEnded(was, finished) }
        }
        c.appScope.launch {
            // A workout started on the phone: offer to track it here (heart rate, reps), since the app may be closed.
            c.companion.remoteStarted.collect { s ->
                app.liftodroid.wear.surface.CompanionNotice.show(this@LiftoWearApp, s.workout?.dayName)
                // Measure heart rate for it right away (the service starts Health Services), so the phone's
                // Health Connect record has it even if the watch app is never opened. If Android won't let a
                // background start happen, opening the app (or the notification) does it.
                c.controller.ensureService()
            }
        }
    }
}

val Context.container: WearContainer get() = (applicationContext as LiftoWearApp).container
