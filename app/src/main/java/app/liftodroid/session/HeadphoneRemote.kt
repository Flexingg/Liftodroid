package app.liftodroid.session

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.view.KeyEvent
import app.liftodroid.data.ActiveWorkout
import app.liftodroid.data.WorkoutRepository
import app.liftodroid.data.local.SettingsStore
import app.liftodroid.data.remote.CompletedSet
import app.liftodroid.sensor.hub.MotionSensorManager
import app.liftodroid.ui.workout.SetFlow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Headphone remote action choices.
 */
enum class HeadphoneAction(val key: String, val label: String) {
    LOG_OR_SKIP("log_or_skip", "Log Set / Skip Rest"),
    LOG_SET("log_set", "Log Current Set"),
    START_SET("start_set", "Start Counting Set"),
    STOP_SET("stop_set", "Stop Counting Set"),
    WEIGHT_UP("weight_up", "Weight +"),
    WEIGHT_DOWN("weight_down", "Weight −"),
    REP_UP("rep_up", "Reps +1"),
    REP_DOWN("rep_down", "Reps −1"),
    SKIP_REST("skip_rest", "Skip Rest Timer"),
    ADD_30("add_30", "+30s Rest"),
    SUB_15("sub_15", "−15s Rest"),
    UNDO_LAST_SET("undo_set", "Undo Last Set"),
    NONE("none", "Do Nothing");

    companion object {
        fun fromKey(k: String?) = entries.firstOrNull { it.key == k } ?: LOG_OR_SKIP
    }
}

/**
 * What a head gesture does. Start and stop are chosen separately, and can be the same gesture: then it toggles.
 */
enum class GestureBinding(val key: String, val label: String) {
    NOD("nod", "Nod"),
    SHAKE("shake", "Shake"),
    OFF("off", "Off");

    val gesture: app.liftodroid.sensor.engine.HeadGesture?
        get() = when (this) {
            NOD -> app.liftodroid.sensor.engine.HeadGesture.NOD
            SHAKE -> app.liftodroid.sensor.engine.HeadGesture.SHAKE
            OFF -> null
        }

    companion object {
        fun fromKey(k: String?, default: GestureBinding) = entries.firstOrNull { it.key == k } ?: default
    }
}

/**
 * Preferences for Bluetooth headset & AirPods stem gestures.
 */
data class HeadphonePrefs(
    val enabled: Boolean = true,
    val librepodsSupport: Boolean = true,
    val airpodsMotionTracking: Boolean = false,
    val gesturesEnabled: Boolean = true,
    val autoPopulateDetectedReps: Boolean = true,
    val liftingSingle: HeadphoneAction = HeadphoneAction.LOG_SET,
    val liftingDouble: HeadphoneAction = HeadphoneAction.UNDO_LAST_SET,
    val restingSingle: HeadphoneAction = HeadphoneAction.SKIP_REST,
    val restingDouble: HeadphoneAction = HeadphoneAction.ADD_30,
    val restingTriple: HeadphoneAction = HeadphoneAction.SUB_15,
    val leftStemAction: HeadphoneAction = HeadphoneAction.ADD_30,
    val rightStemAction: HeadphoneAction = HeadphoneAction.LOG_SET,
    val pauseOnEarOut: Boolean = true,
    /**
     * Head gestures that start and stop counting a set. Shake is the default stop because yaw barely moves while
     * lifting; a nod can look like the head tilting through a rep.
     */
    val startGesture: GestureBinding = GestureBinding.NOD,
    val stopGesture: GestureBinding = GestureBinding.SHAKE,
    val gestureStrength: app.liftodroid.sensor.engine.GestureStrength = app.liftodroid.sensor.engine.GestureStrength.DOUBLE,
    val gestureSensitivity: app.liftodroid.sensor.engine.GestureSensitivity = app.liftodroid.sensor.engine.GestureSensitivity.NORMAL,
    val logSetOnStopGestureWhenStopped: Boolean = true,
    val customGestures: List<app.liftodroid.sensor.gesture.CustomHeadGesture> = emptyList(),
    val customStartGestureId: String? = null,
    val customStopGestureId: String? = null,
    /** How big a movement must be to count as a rep. */
    val repSensitivity: app.liftodroid.sensor.engine.RepSensitivity = app.liftodroid.sensor.engine.RepSensitivity.NORMAL,
    /** Let the rep counter learn from the reps you log. */
    val learnFromSets: Boolean = true,
    /** Which sensor takes the start/stop gestures: AirPods (default), the watch, or either. */
    val gestureSensor: app.liftodroid.sensor.model.GestureSensor = app.liftodroid.sensor.model.GestureSensor.HEAD,
    /** Which sensor counts reps: chosen per lift (default), always the AirPods, or always the watch. */
    val countSensor: app.liftodroid.sensor.model.CountSensor = app.liftodroid.sensor.model.CountSensor.AUTO,
)

/** The tracker's settings, from the headphone preferences. */
fun HeadphonePrefs.toTrackerConfig() = app.liftodroid.sensor.hub.TrackerConfig(
    enabled = airpodsMotionTracking,
    gesturesEnabled = gesturesEnabled,
    start = startGesture.gesture,
    stop = stopGesture.gesture,
    strength = gestureStrength,
    sensitivity = gestureSensitivity,
    autoReps = autoPopulateDetectedReps,
    logOnStopWhenStopped = logSetOnStopGestureWhenStopped,
    customGestures = customGestures,
    customStartGestureId = customStartGestureId,
    customStopGestureId = customStopGestureId,
    customStartGestureName = customGestures.firstOrNull { it.id == customStartGestureId }?.name,
    customStopGestureName = customGestures.firstOrNull { it.id == customStopGestureId }?.name,
    repSensitivity = repSensitivity,
    learn = learnFromSets,
    gestureSensor = gestureSensor,
    countSensor = countSensor,
)

/**
 * Manages Bluetooth headphone button mapping via MediaSession (for standard AVRCP keycodes)
 * and intercepts LibrePods broadcast intents (for AirPods 3/4/5/Pro stem squeezes & ear detection).
 */
class HeadphoneRemote(
    private val context: Context,
    private val repo: WorkoutRepository,
    private val settings: SettingsStore,
    private val haptics: Haptics,
    private val scope: CoroutineScope,
    private val motion: MotionSensorManager? = null,
    private val tracker: app.liftodroid.sensor.hub.SetTracker? = null,
) {
    private var mediaSession: MediaSession? = null
    private var librepodsReceiver: BroadcastReceiver? = null
    private var lastClickTimeMs: Long = 0L

    fun start() {
        setupMediaSession()
        setupLibrePodsReceiver()
    }

    fun stop() {
        mediaSession?.run {
            isActive = false
            release()
        }
        mediaSession = null

        librepodsReceiver?.let {
            runCatching { context.unregisterReceiver(it) }
        }
        librepodsReceiver = null
    }

    private fun setupMediaSession() {
        val session = MediaSession(context, "LiftoDroidWorkoutRemote")
        session.setFlags(
            MediaSession.FLAG_HANDLES_MEDIA_BUTTONS or MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS
        )

        val playbackState = PlaybackState.Builder()
            .setState(PlaybackState.STATE_PLAYING, PlaybackState.PLAYBACK_POSITION_UNKNOWN, 1.0f)
            .setActions(
                PlaybackState.ACTION_PLAY or
                    PlaybackState.ACTION_PAUSE or
                    PlaybackState.ACTION_PLAY_PAUSE or
                    PlaybackState.ACTION_SKIP_TO_NEXT or
                    PlaybackState.ACTION_SKIP_TO_PREVIOUS
            )
            .build()
        session.setPlaybackState(playbackState)

        session.setCallback(object : MediaSession.Callback() {
            override fun onMediaButtonEvent(mediaButtonIntent: Intent): Boolean {
                val event = if (Build.VERSION.SDK_INT >= 33) {
                    mediaButtonIntent.getParcelableExtra(Intent.EXTRA_KEY_EVENT, KeyEvent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    mediaButtonIntent.getParcelableExtra(Intent.EXTRA_KEY_EVENT)
                } ?: return super.onMediaButtonEvent(mediaButtonIntent)

                if (event.action != KeyEvent.ACTION_UP) return true

                val now = System.currentTimeMillis()
                if (now - lastClickTimeMs < 120) return true // Debounce double-reports
                lastClickTimeMs = now

                handleKeyEvent(event.keyCode)
                return true
            }

            override fun onPlay() {
                dispatchPrimary(1)
            }

            override fun onPause() {
                dispatchPrimary(1)
            }

            override fun onSkipToNext() {
                dispatchPrimary(2)
            }

            override fun onSkipToPrevious() {
                dispatchPrimary(3)
            }
        })

        session.isActive = true
        mediaSession = session
    }

    private fun setupLibrePodsReceiver() {
        val filter = IntentFilter().apply {
            addAction(ACTION_LIBREPODS_STEM_CLICK)
            addAction(ACTION_LIBREPODS_STEM_EVENT)
            addAction(ACTION_LIBREPODS_EAR_DETECTION)
        }

        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                intent ?: return
                scope.launch {
                    val prefs = settings.prefs.first().headphone
                    if (!prefs.enabled || !prefs.librepodsSupport) return@launch

                    when (intent.action) {
                        ACTION_LIBREPODS_STEM_CLICK, ACTION_LIBREPODS_STEM_EVENT -> {
                            val side = intent.getStringExtra("button")
                                ?: intent.getStringExtra("side")
                                ?: "both"
                            val clickCount = intent.getIntExtra("click_count", intent.getIntExtra("clicks", 1))
                            val isLong = intent.getBooleanExtra("is_long_press", false)
                            handleLibrePodsClick(side, clickCount, isLong, prefs)
                        }
                        ACTION_LIBREPODS_EAR_DETECTION -> {
                            val anyInEar = intent.getBooleanExtra("any_in_ear", intent.getBooleanExtra("left_in_ear", false) || intent.getBooleanExtra("right_in_ear", false))
                            if (!anyInEar && prefs.pauseOnEarOut) {
                                haptics.countdownTick(1)
                            }
                        }
                    }
                }
            }
        }

        if (Build.VERSION.SDK_INT >= 33) {
            context.registerReceiver(receiver, filter, Context.RECEIVER_EXPORTED)
        } else {
            context.registerReceiver(receiver, filter)
        }
        librepodsReceiver = receiver
    }

    private fun handleKeyEvent(keyCode: Int) {
        when (keyCode) {
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
            KeyEvent.KEYCODE_HEADSETHOOK,
            KeyEvent.KEYCODE_MEDIA_PLAY,
            KeyEvent.KEYCODE_MEDIA_PAUSE -> dispatchPrimary(1)
            KeyEvent.KEYCODE_MEDIA_NEXT -> dispatchPrimary(2)
            KeyEvent.KEYCODE_MEDIA_PREVIOUS -> dispatchPrimary(3)
        }
    }

    private fun dispatchPrimary(clickCount: Int) {
        scope.launch {
            val prefs = settings.prefs.first().headphone
            if (!prefs.enabled) return@launch

            val active = repo.active.first() ?: return@launch
            val resting = active.restEndsAtMs > System.currentTimeMillis()

            val action = when (clickCount) {
                1 -> if (resting) prefs.restingSingle else prefs.liftingSingle
                2 -> if (resting) prefs.restingDouble else prefs.liftingDouble
                3 -> if (resting) prefs.restingTriple else HeadphoneAction.UNDO_LAST_SET
                else -> HeadphoneAction.NONE
            }
            executeAction(action, active)
        }
    }

    private suspend fun handleLibrePodsClick(
        side: String,
        clickCount: Int,
        isLong: Boolean,
        prefs: HeadphonePrefs,
    ) {
        val active = repo.active.first() ?: return
        val resting = active.restEndsAtMs > System.currentTimeMillis()

        val action = when {
            isLong -> if (resting) HeadphoneAction.SKIP_REST else HeadphoneAction.LOG_SET
            side.equals("left", ignoreCase = true) -> when (clickCount) {
                1 -> prefs.leftStemAction
                2 -> HeadphoneAction.ADD_30
                3 -> HeadphoneAction.SUB_15
                else -> HeadphoneAction.NONE
            }
            side.equals("right", ignoreCase = true) -> when (clickCount) {
                1 -> prefs.rightStemAction
                2 -> HeadphoneAction.UNDO_LAST_SET
                else -> HeadphoneAction.NONE
            }
            else -> when (clickCount) {
                1 -> if (resting) prefs.restingSingle else prefs.liftingSingle
                2 -> if (resting) prefs.restingDouble else prefs.liftingDouble
                3 -> if (resting) prefs.restingTriple else HeadphoneAction.UNDO_LAST_SET
                else -> HeadphoneAction.NONE
            }
        }
        executeAction(action, active)
    }

    suspend fun executeAction(action: HeadphoneAction, active: ActiveWorkout? = null) {
        val curActive = active ?: repo.active.first() ?: return
        val resting = curActive.restEndsAtMs > System.currentTimeMillis()

        when (action) {
            HeadphoneAction.LOG_OR_SKIP -> {
                if (resting) {
                    repo.skipRest()
                    haptics.restOver()
                } else {
                    completeCurrentSet(curActive)
                }
            }
            HeadphoneAction.LOG_SET -> completeCurrentSet(curActive)
            HeadphoneAction.START_SET -> {
                tracker?.startCounting()
                haptics.countStarted()
            }
            HeadphoneAction.STOP_SET -> {
                tracker?.stopCounting()
                haptics.countStopped()
            }
            HeadphoneAction.WEIGHT_UP -> {
                val delta = if (settings.prefs.first().units == "lbs") 5.0 else 2.5
                repo.adjustNextSetWeight(delta)
                haptics.countdownTick(1)
            }
            HeadphoneAction.WEIGHT_DOWN -> {
                val delta = if (settings.prefs.first().units == "lbs") -5.0 else -2.5
                repo.adjustNextSetWeight(delta)
                haptics.countdownTick(1)
            }
            HeadphoneAction.REP_UP -> {
                repo.adjustNextSetReps(1)
                haptics.repCounted()
            }
            HeadphoneAction.REP_DOWN -> {
                repo.adjustNextSetReps(-1)
                haptics.repCounted()
            }
            HeadphoneAction.SKIP_REST -> {
                repo.skipRest()
                haptics.restOver()
            }
            HeadphoneAction.ADD_30 -> {
                repo.adjustRest(30)
                haptics.countdownTick(2)
            }
            HeadphoneAction.SUB_15 -> {
                repo.adjustRest(-15)
                haptics.countdownTick(1)
            }
            HeadphoneAction.UNDO_LAST_SET -> undoLastSet(curActive)
            HeadphoneAction.NONE -> Unit
        }
    }

    private suspend fun completeCurrentSet(active: ActiveWorkout) {
        val targets = SetFlow.targets(active.workout)
        val order = SetFlow.executionOrder(targets)
        val next = order.firstOrNull { it.completed == null } ?: return

        val prefs = settings.prefs.first()
        // Reps the head sensor counted (if it's on and the lifter wants them), else what the program prescribes.
        val detectedReps = tracker?.takeReps() ?: next.reps ?: 1

        val completed = CompletedSet(
            reps = detectedReps,
            weight = next.originalWeight ?: next.weight?.toApi(),
            rpe = null,
        )
        val restSec = prefs.rest.autoRestFor(next.restSec)
        repo.logSet(next.setId, next.entryId, completed, restSec)
        // Logged without anyone looking at the count: the tracker gets ready for the next set but learns nothing.
        tracker?.afterLogged(detectedReps, reviewed = false)
        haptics.setLogged()
    }

    private suspend fun undoLastSet(active: ActiveWorkout) {
        val targets = SetFlow.targets(active.workout)
        val order = SetFlow.executionOrder(targets)
        val last = order.lastOrNull { it.completed != null } ?: return

        repo.uncomplete(last.setId, last.entryId)
        haptics.reject()
    }

    companion object {
        const val ACTION_LIBREPODS_STEM_CLICK = "app.librepods.ACTION_STEM_CLICK"
        const val ACTION_LIBREPODS_STEM_EVENT = "app.librepods.STEM_EVENT"
        const val ACTION_LIBREPODS_EAR_DETECTION = "app.librepods.ACTION_EAR_DETECTION"
    }
}
