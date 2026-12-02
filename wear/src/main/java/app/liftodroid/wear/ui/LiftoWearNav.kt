package app.liftodroid.wear.ui

import android.Manifest
import android.app.Activity
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.wear.compose.material3.AppScaffold
import androidx.wear.compose.material3.CircularProgressIndicator
import androidx.wear.compose.navigation.SwipeDismissableNavHost
import androidx.wear.compose.navigation.composable
import androidx.wear.compose.navigation.rememberSwipeDismissableNavController
import androidx.wear.input.RemoteInputIntentHelper
import app.liftodroid.wear.BuildConfig

private object Routes {
    const val ROOT = "root"
    const val DAYS = "days"
    const val SETTINGS = "settings"
    const val EXERCISE = "exercise/{idx}"
    const val FINISH = "finish"
    const val DISCARD = "discard"
    const val HISTORY = "history/{idx}"
    const val START_DELAY = "start_delay"
    const val STOP_TRIM = "stop_trim"
}

private const val KEY_INPUT = "api_key"
private const val NOTE_INPUT = "note"

/**
 * One root that always shows the right thing (setup → up next → workout → summary), plus short side trips that
 * swipe away. A live workout is never more than one swipe-right from anywhere.
 */
@Composable
fun LiftoWearNav(vm: WearViewModel, ambient: Boolean) {
    val nav = rememberSwipeDismissableNavController()
    val prefs by vm.prefs.collectAsStateWithLifecycle()
    val active by vm.active.collectAsStateWithLifecycle()
    val workout by vm.workout.collectAsStateWithLifecycle()
    val upNext by vm.upNext.collectAsStateWithLifecycle()
    val days by vm.days.collectAsStateWithLifecycle()
    val sync by vm.sync.collectAsStateWithLifecycle()
    // Not read here: a heart-rate reading must only redraw the chips that show it, not the whole tree.
    val healthState = vm.health.collectAsStateWithLifecycle()
    val summary by vm.summary.collectAsStateWithLifecycle()
    val finishing by vm.finishing.collectAsStateWithLifecycle()
    val finishedRemote by vm.finishedRemote.collectAsStateWithLifecycle()
    val keyCheck by vm.keyCheck.collectAsStateWithLifecycle()
    val phoneLinked by vm.phoneLinked.collectAsStateWithLifecycle()
    val note by vm.notes.collectAsStateWithLifecycle()
    val repsState = vm.reps.collectAsStateWithLifecycle()
    val historyRecords by vm.historyRecords.collectAsStateWithLifecycle()
    val noteLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode != Activity.RESULT_OK) return@rememberLauncherForActivityResult
        r.data?.let { android.app.RemoteInput.getResultsFromIntent(it) }?.getCharSequence(NOTE_INPUT)?.toString()?.let(vm::setNotes)
    }
    fun askNote() {
        // The system input picker: dictate, type, or pick a reply.
        val intent = RemoteInputIntentHelper.createActionRemoteInputIntent()
        RemoteInputIntentHelper.putRemoteInputsExtra(intent, listOf(android.app.RemoteInput.Builder(NOTE_INPUT).setLabel("Workout note").build()))
        runCatching { noteLauncher.launch(intent) }
    }
    var jumpToSet by remember { mutableIntStateOf(0) }

    val keyLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode != Activity.RESULT_OK) return@rememberLauncherForActivityResult
        val key = r.data?.let { android.app.RemoteInput.getResultsFromIntent(it) }?.getCharSequence(KEY_INPUT)?.toString()
        if (!key.isNullOrBlank()) vm.submitKey(key)
    }
    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        // Start either way: without them there's no heart rate, but the workout itself works.
        vm.start { jumpToSet++ }
    }

    LaunchedEffect(prefs?.hasApiKey) { if (prefs?.hasApiKey == true) vm.refreshUpNext() }

    fun startWorkout() {
        val wanted = buildList {
            add(if (Build.VERSION.SDK_INT >= 36) "android.permission.health.READ_HEART_RATE" else Manifest.permission.BODY_SENSORS)
            add(Manifest.permission.ACTIVITY_RECOGNITION)
            add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (prefs?.healthTracking == false) vm.start { jumpToSet++ } else permissions.launch(wanted.toTypedArray())
    }

    LiftoWearTheme {
        androidx.compose.runtime.CompositionLocalProvider(
            LocalBatterySaver provides (prefs?.batterySaver == true),
            LocalStartStopPinch provides (prefs?.pinchMode == app.liftodroid.wear.data.PinchMode.START_STOP && prefs?.repCounting == true),
        ) {
        AppScaffold {
            SwipeDismissableNavHost(navController = nav, startDestination = Routes.ROOT) {
                composable(Routes.ROOT) {
                    val p = prefs
                    val w = workout
                    val s = summary
                    // A finished workout waiting to sync isn't "live": the outbox delivers it in the background.
                    val live = active?.takeIf { !it.finishing }
                    when {
                        p == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(32.dp)) }
                        !p.hasApiKey -> SetupScreen(keyCheck) {
                            val intent = RemoteInputIntentHelper.createActionRemoteInputIntent()
                            RemoteInputIntentHelper.putRemoteInputsExtra(
                                intent,
                                listOf(android.app.RemoteInput.Builder(KEY_INPUT).setLabel("lftsk_…").build()),
                            )
                            runCatching { keyLauncher.launch(intent) }
                        }
                        s != null -> SummaryScreen(s, liftosaurSaved = finishedRemote?.startTime == s.startTime, onDone = vm::dismissSummary)
                        live != null && w != null -> WorkoutPager(
                            ui = w,
                            health = { healthState.value },
                            sync = sync,
                            ambient = ambient,
                            jumpToSet = jumpToSet,
                            actions = SetPageActions(
                                onSelect = vm::selectField,
                                onCrown = vm::adjust,
                                onDone = { vm.logCurrent() },
                                onStopHold = { vm.stopHold() },
                                onSkipRest = { vm.skipRest() },
                                onAdjustRest = { vm.adjustRest(it) },
                                onFinish = { nav.navigate(Routes.FINISH) },
                                onHistory = { t -> nav.navigate("history/${t.entryIndex}") },
                                onPinch = { vm.primaryAction { nav.navigate(Routes.FINISH) } },
                                lastTime = { t -> historyRecords?.let { lastTimeLine(vm.historyFor(t, w.unit)) } },
                            ),
                            onOpenExercise = { nav.navigate("exercise/$it") },
                            onFinish = { nav.navigate(Routes.FINISH) },
                            onDiscard = { nav.navigate(Routes.DISCARD) },
                            onSettings = { nav.navigate(Routes.SETTINGS) },
                            onRetrySync = vm::retrySync,
                            onPrimary = { vm.primaryAction { nav.navigate(Routes.FINISH) } },
                            reps = { repsState.value },
                        )
                        live != null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(32.dp)) }
                        else -> UpNextScreen(
                            state = upNext,
                            unitPref = p.unitPref,
                            onStart = ::startWorkout,
                            onChangeDay = { vm.loadDays(); nav.navigate(Routes.DAYS) },
                            onSettings = { nav.navigate(Routes.SETTINGS) },
                            onRefresh = { vm.refreshUpNext() },
                            phoneLinked = phoneLinked,
                        )
                    }
                }
                composable(Routes.DAYS) {
                    DayPickerScreen(days) { d -> vm.chooseDay(d); nav.popBackStack() }
                }
                composable(Routes.SETTINGS) {
                    prefs?.let { p ->
                        SettingsScreen(
                            p, vm::setUnits, vm::setAutoRest, vm::setRestHaptics, vm::setHealthTracking,
                            onSignOut = { vm.signOut(); nav.popBackStack(Routes.ROOT, inclusive = false) },
                            version = BuildConfig.VERSION_NAME,
                            onRepCounting = vm::setRepCounting,
                            onBatterySaver = vm::setBatterySaver,
                            onPinchMode = vm::setPinchMode,
                            onStartDelay = { nav.navigate(Routes.START_DELAY) },
                            onStopTrim = { nav.navigate(Routes.STOP_TRIM) },
                        )
                    }
                }
                composable(Routes.EXERCISE) { entry ->
                    val idx = entry.arguments?.getString("idx")?.toIntOrNull() ?: 0
                    workout?.let { w ->
                        ExerciseScreen(
                            ui = w, entryIndex = idx,
                            onPick = { t -> vm.openSet(t); jumpToSet++; nav.popBackStack() },
                            onUndo = { t -> vm.undo(t) },
                            onAdd = { warm -> vm.addSet(idx, warm); jumpToSet++; nav.popBackStack() },
                            onHistory = { nav.navigate("history/$idx") },
                        )
                    }
                }
                composable(Routes.HISTORY) { entry ->
                    val idx = entry.arguments?.getString("idx")?.toIntOrNull() ?: 0
                    workout?.let { w ->
                        w.targets.firstOrNull { it.entryIndex == idx }?.let { t ->
                            ExerciseHistoryScreen(t.exerciseName, historyRecords?.let { vm.historyFor(t, w.unit) }, loading = historyRecords == null)
                        }
                    }
                }
                composable(Routes.START_DELAY) {
                    prefs?.let { p ->
                        SecondsScreen(
                            "Start delay", "After the start pinch, counting waits this long, so getting to the bar isn't counted.",
                            p.startDelaySec, vm::setStartDelay,
                        ) { nav.popBackStack() }
                    }
                }
                composable(Routes.STOP_TRIM) {
                    prefs?.let { p ->
                        SecondsScreen(
                            "Trim at stop", "When you pinch to stop, the last seconds (re-racking, the pinch) are dropped.",
                            p.stopTrimSec, vm::setStopTrim,
                        ) { nav.popBackStack() }
                    }
                }
                composable(Routes.FINISH) {
                    FinishConfirmScreen(workout, finishing, note = note, onAddNote = ::askNote) {
                        vm.finish()
                        nav.popBackStack(Routes.ROOT, inclusive = false)
                    }
                }
                composable(Routes.DISCARD) {
                    DiscardConfirmScreen {
                        vm.discard()
                        nav.popBackStack(Routes.ROOT, inclusive = false)
                    }
                }
            }
        }
        }
    }
}
