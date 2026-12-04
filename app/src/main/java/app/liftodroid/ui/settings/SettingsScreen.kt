package app.liftodroid.ui.settings

import app.liftodroid.wear.HealthPermissionActivity
import app.liftodroid.wearsync.BuzzOn
import androidx.compose.animation.animateContentSize
import androidx.compose.material.icons.rounded.Check
import androidx.compose.foundation.layout.size

import androidx.compose.animation.animateColorAsState
import app.liftodroid.ui.components.flowPressable
import androidx.compose.material3.Icon
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import app.liftodroid.domain.RestAlert
import app.liftodroid.domain.RestPrefs
import app.liftodroid.domain.RestSource
import app.liftodroid.domain.Rm1Formula
import app.liftodroid.domain.UnitPref
import app.liftodroid.nfc.NfcAction
import app.liftodroid.session.GestureBinding
import app.liftodroid.session.HeadphonePrefs
import app.liftodroid.ui.nfc.NfcTagScreen
import app.liftodroid.ui.sensor.HeadGestureStudioScreen
import app.liftodroid.ui.sensor.SensorTestScreen
import app.liftodroid.ui.sensor.SensorsScreen
import app.liftodroid.ui.sensor.TrainingDataScreen
import app.liftodroid.ui.sensor.trainingSummary
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.platform.testTag
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.liftodroid.AppContainer
import app.liftodroid.BuildConfig
import app.liftodroid.ui.components.FlowButton
import app.liftodroid.ui.components.FlowButtonStyle
import app.liftodroid.ui.components.FlowSegmented
import app.liftodroid.ui.components.flowCard
import app.liftodroid.ui.theme.Flow
import app.liftodroid.ui.theme.FlowRadius
import app.liftodroid.ui.theme.FlowSpace
import app.liftodroid.ui.theme.FlowTargets
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen(app: AppContainer, bottomInset: Dp) {
    val prefs by app.settings.prefs.collectAsStateWithLifecycle(initialValue = null)
    val scope = rememberCoroutineScope()
    val hcContext = androidx.compose.ui.platform.LocalContext.current
    val healthLog by androidx.compose.runtime.remember { app.phoneHealth.log }.collectAsState(emptyList())
    var equipmentOpen by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    var nfcOpen by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    var sensorTestOpen by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    var gestureStudioOpen by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    var trainingDataOpen by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    var barbellOpen by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    val motionModels by app.motion.models.collectAsStateWithLifecycle()

    var syncingTimers by remember { mutableStateOf(false) }
    val companionConnected by app.companion.connected.collectAsStateWithLifecycle()

    SettingsContent(
        companionOn = prefs?.companionMode ?: false,
        companionConnected = companionConnected,
        companionBuzz = prefs?.companionBuzz ?: BuzzOn.WATCH,
        onCompanionOn = { on -> scope.launch { app.settings.setCompanionMode(on) } },
        onCompanionBuzz = { b -> scope.launch { app.settings.setCompanionBuzz(b) } },
        maxHeartRate = prefs?.maxHeartRate ?: 190,
        onMaxHeartRate = { v -> scope.launch { app.settings.setMaxHeartRate(v) } },
        showImages = prefs?.showExerciseImages ?: true,
        reduceTransparency = prefs?.reduceTransparency ?: false,
        unitPref = prefs?.unitPref ?: UnitPref.AUTO,
        onUnitPref = { scope.launch { app.settings.setUnitPref(it) } },
        rm1Formula = prefs?.rm1Formula ?: Rm1Formula.RTS,
        onRm1Formula = { scope.launch { app.settings.setRm1Formula(it) } },
        onShowImages = { scope.launch { app.settings.setShowExerciseImages(it) } },
        onReduceTransparency = { scope.launch { app.settings.setReduceTransparency(it) } },
        onDisconnect = { scope.launch { app.settings.setApiKey(null) } },
        bottomInset = bottomInset,
        rest = prefs?.rest ?: RestPrefs(),
        onRest = { scope.launch { app.settings.setRest(it) } },
        syncingTimers = syncingTimers,
        onSyncTimers = {
            if (!syncingTimers) {
                syncingTimers = true
                scope.launch {
                    try {
                        val synced = app.exerciseData.syncSettingsTimers()
                        if (synced != null) {
                            val current = prefs?.rest ?: RestPrefs()
                            val next = current.copy(
                                defaultSec = synced.workout ?: current.defaultSec,
                                warmupDefaultSec = synced.warmup ?: current.warmupDefaultSec,
                            )
                            app.settings.setRest(next)
                            app.toastMessage.value = "Synced rest timers from Liftosaur"
                        } else {
                            app.toastMessage.value = "Could not sync timers from Liftosaur"
                        }
                    } catch (e: Exception) {
                        app.toastMessage.value = e.message ?: "Failed to sync timers"
                    } finally {
                        syncingTimers = false
                    }
                }
            }
        },
        headphone = prefs?.headphone ?: HeadphonePrefs(),
        onHeadphone = { h ->
            // Switching AirPods motion tracking on needs Bluetooth permission to reach the AirPods: ask right away.
            if (h.airpodsMotionTracking && prefs?.headphone?.airpodsMotionTracking != true) app.bluetoothPermissionRequests.tryEmit(Unit)
            scope.launch { app.settings.setHeadphone(h) }
        },
        syncHealthConnect = prefs?.syncHealthConnect ?: true,
        healthLog = healthLog,
        onHealthPermissions = { runCatching { hcContext.startActivity(android.content.Intent(hcContext, HealthPermissionActivity::class.java)) } },
        onHealthRetry = { app.phoneHealth.retryPendingLater() },
        onSyncHealthConnect = { on ->
            scope.launch { app.settings.setSyncHealthConnect(on) }
            // Turning it on: ask for the Health Connect permissions now, rather than at the end of the next workout.
            if (on) runCatching { hcContext.startActivity(android.content.Intent(hcContext, HealthPermissionActivity::class.java)) }
        },
        onOpenEquipment = { equipmentOpen = true },
        onOpenNfc = { nfcOpen = true },
        onOpenSensorTest = { sensorTestOpen = true },
        onOpenGestureStudio = { gestureStudioOpen = true },
        onOpenTrainingData = { trainingDataOpen = true },
        trainingSummary = trainingSummary(motionModels.values),
        onOpenBarbell = { barbellOpen = true },
        barbellConfigured = prefs?.let { !it.homeAssistantUrl.isNullOrBlank() && it.hasHomeAssistantToken } == true,
        barbellEnabled = prefs?.barbell?.enabled == true,
        onBarbellEnabled = { on -> prefs?.let { p -> scope.launch { app.settings.setBarbell(p.barbell.copy(enabled = on)) } } },
        barbellSummary = prefs?.let { p ->
            when {
                p.homeAssistantUrl.isNullOrBlank() || !p.hasHomeAssistantToken -> "Read the plates with a Home Assistant camera. Not set up."
                !p.barbell.enabled -> "Configured · Off"
                else -> "On · " + (p.barbell.autoApplyConfidence?.let { "applies at ${(it * 100).toInt()}% sure" } ?: "always asks")
            }
        }.orEmpty(),
    )
    if (barbellOpen) {
        BarbellCameraScreen(app = app, onClose = { barbellOpen = false })
    }
    if (trainingDataOpen) {
        TrainingDataScreen(app = app, onClose = { trainingDataOpen = false })
    }
    if (gestureStudioOpen) {
        HeadGestureStudioScreen(app = app, onClose = { gestureStudioOpen = false })
    }
    if (sensorTestOpen) {
        SensorsScreen(app = app, onClose = { sensorTestOpen = false })
    }
    if (equipmentOpen) {
        val vm = androidx.lifecycle.viewmodel.compose.viewModel { EquipmentViewModel(app) }
        val eq by vm.ui.collectAsStateWithLifecycle()
        EquipmentScreen(eq, onSave = vm::save, onClose = { equipmentOpen = false })
    }
    if (nfcOpen) {
        val pendingWrite by app.pendingNfcWrite.collectAsStateWithLifecycle()
        val writeSuccess by app.nfcWriteSuccess.collectAsStateWithLifecycle()
        NfcTagScreen(
            isWritingTag = pendingWrite != null,
            writeSuccess = writeSuccess,
            onStartWriting = { action: NfcAction ->
                app.nfcWriteSuccess.value = false
                app.pendingNfcWrite.value = action
            },
            onCancelWriting = {
                app.pendingNfcWrite.value = null
                app.nfcWriteSuccess.value = false
            },
            onClose = {
                app.pendingNfcWrite.value = null
                app.nfcWriteSuccess.value = false
                nfcOpen = false
            },
        )
    }
}

@Composable
fun SettingsContent(
    showImages: Boolean,
    reduceTransparency: Boolean,
    unitPref: UnitPref,
    onUnitPref: (UnitPref) -> Unit,
    onShowImages: (Boolean) -> Unit,
    onReduceTransparency: (Boolean) -> Unit,
    onDisconnect: () -> Unit,
    bottomInset: Dp,
    rest: RestPrefs = RestPrefs(),
    onRest: (RestPrefs) -> Unit = {},
    headphone: HeadphonePrefs = HeadphonePrefs(),
    onHeadphone: (HeadphonePrefs) -> Unit = {},
    syncHealthConnect: Boolean = true,
    onSyncHealthConnect: (Boolean) -> Unit = {},
    healthLog: List<app.liftodroid.wear.HealthLogEntry> = emptyList(),
    onHealthPermissions: () -> Unit = {},
    onHealthRetry: () -> Unit = {},
    onOpenEquipment: () -> Unit = {},
    onOpenNfc: () -> Unit = {},
    onOpenSensorTest: () -> Unit = {},
    onOpenGestureStudio: () -> Unit = {},
    onOpenTrainingData: () -> Unit = {},
    trainingSummary: String = "",
    onOpenBarbell: () -> Unit = {},
    barbellSummary: String = "",
    barbellConfigured: Boolean = false,
    barbellEnabled: Boolean = false,
    onBarbellEnabled: (Boolean) -> Unit = {},
    rm1Formula: Rm1Formula = Rm1Formula.RTS,
    onRm1Formula: (Rm1Formula) -> Unit = {},
    syncingTimers: Boolean = false,
    onSyncTimers: (() -> Unit)? = null,
    companionOn: Boolean = false,
    companionConnected: Boolean = false,
    companionBuzz: BuzzOn = BuzzOn.WATCH,
    onCompanionOn: (Boolean) -> Unit = {},
    onCompanionBuzz: (BuzzOn) -> Unit = {},
    maxHeartRate: Int = 190,
    onMaxHeartRate: (Int) -> Unit = {},
) {
    val c = Flow.colors
    var confirmDisconnect by remember { mutableStateOf(false) }

    Column(
        Modifier
            .fillMaxSize()
            .background(c.bgBase)
            .verticalScroll(rememberScrollState())
            .statusBarsPadding()
            .padding(horizontal = FlowSpace.screenMargin)
            .padding(bottom = bottomInset + FlowSpace.s24),
        verticalArrangement = Arrangement.spacedBy(FlowSpace.s12),
    ) {
        Spacer(Modifier.height(FlowSpace.s24))
        Text("Settings", style = Flow.type.titleLg, color = c.textPrimary, modifier = Modifier.height(40.dp))

        Section("Weight units")
        Column(Modifier.fillMaxWidth().flowCard(FlowRadius.card).padding(FlowSpace.s16)) {
            UnitSelector(unitPref, onUnitPref)
            Text(
                when (unitPref) {
                    UnitPref.AUTO -> "Follows your Liftosaur program: a program written in pounds shows pounds."
                    UnitPref.KG -> "Everything is shown and logged in kilograms. Targets in pounds are converted to the nearest weight your bar can load."
                    UnitPref.LB -> "Everything is shown and logged in pounds. Targets in kilograms are converted to the nearest weight your bar can load."
                },
                style = Flow.type.caption, color = c.textSecondary, modifier = Modifier.padding(top = FlowSpace.s8),
            )
        }

        Section("Features")


        // Barbell camera: 1-tap switch when configured, tap row to open setup & live check
        Column(Modifier.fillMaxWidth().flowCard(FlowRadius.card)) {
            Row(
                Modifier.fillMaxWidth().flowPressable(onClick = onOpenBarbell).padding(horizontal = FlowSpace.s16, vertical = FlowSpace.s12),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f).padding(end = FlowSpace.s12)) {
                    Text("Barbell camera", style = Flow.type.bodyLg, color = c.textPrimary)
                    Text(barbellSummary.ifBlank { "Read the plates with a Home Assistant camera." }, style = Flow.type.caption, color = c.textSecondary)
                }
                if (barbellConfigured) {
                    Switch(
                        checked = barbellEnabled,
                        onCheckedChange = onBarbellEnabled,
                        thumbContent = if (barbellEnabled) ({ Icon(Icons.Rounded.Check, null, Modifier.size(androidx.compose.material3.SwitchDefaults.IconSize)) }) else null,
                    )
                    Spacer(Modifier.padding(horizontal = 4.dp))
                }
                Icon(Icons.Rounded.ChevronRight, null, tint = c.textTertiary)
            }
        }

        // Motion sensors & rep counting: 1-tap master switch + foldable details
        val motionDesc = when {
            !headphone.airpodsMotionTracking -> "Off · tap to enable AirPods or Garmin rep & gesture tracking"
            !headphone.gesturesEnabled -> "On · Gestures off · Reps: ${headphone.repSensitivity.label}"
            else -> "On · Gestures: ${headphone.startGesture.label}/${headphone.stopGesture.label} · Reps: ${headphone.repSensitivity.label}"
        }
        FoldableCard(
            title = "Motion sensors & rep counting",
            summary = motionDesc,
            trailingSwitch = headphone.airpodsMotionTracking to { onHeadphone(headphone.copy(airpodsMotionTracking = it)) },
        ) {
            NavRow(
                "Sensors",
                "Gestures: ${headphone.gestureSensor.label} · Reps: ${headphone.countSensor.label}. Connect, choose and test your AirPods and watch.",
                onOpenSensorTest,
            )
            SwitchRow("Fill in counted reps", "Put the counted reps into the set when you log it. You can always correct them.", headphone.autoPopulateDetectedReps) {
                onHeadphone(headphone.copy(autoPopulateDetectedReps = it))
            }
            if (headphone.airpodsMotionTracking) {
                FoldableSubGroup(
                    title = "Rep counting",
                    summary = "${headphone.repSensitivity.label} · ${if (headphone.learnFromSets) "Learning on" else "Learning off"}",
                ) {
                    RepCountingSettings(headphone, onHeadphone)
                }
                FoldableSubGroup(
                    title = "Head & wrist gestures",
                    summary = if (headphone.gesturesEnabled) "${headphone.startGesture.label} to start · ${headphone.stopGesture.label} to stop" else "Off (tap Start/Stop on card)",
                    trailingSwitch = headphone.gesturesEnabled to { onHeadphone(headphone.copy(gesturesEnabled = it)) },
                ) {
                    GestureSettings(headphone, onHeadphone)
                }
            }
            NavRow("Training data", trainingSummary.ifBlank { "What the counter has learned about each lift, and how accurate it has been." }, onOpenTrainingData)
            NavRow("Custom gestures", "Record your own head or wrist gestures and choose what they do.", onOpenGestureStudio)
        }

        // Headphone buttons & remote: 1-tap master switch + foldable details
        FoldableCard(
            title = "Headphone buttons & remote",
            summary = if (headphone.enabled) "On · Stem & ear detection" else "Off",
            trailingSwitch = headphone.enabled to { onHeadphone(headphone.copy(enabled = it)) },
        ) {
            SwitchRow("AirPods stem & LibrePods", "Interprets left vs right squeeze and ear detection via LibrePods.", headphone.librepodsSupport) {
                onHeadphone(headphone.copy(librepodsSupport = it))
            }
            SwitchRow("Pause when earbud removed", "Pauses rest or haptic ticks when earbud is pulled out to speak.", headphone.pauseOnEarOut) {
                onHeadphone(headphone.copy(pauseOnEarOut = it))
            }
        }

        // Companion mode: the phone and the LiftoDroid watch app as one.
        FoldableCard(
            title = "Watch companion",
            summary = when {
                !companionOn -> "Off · phone and watch work on their own"
                companionConnected -> "On · watch connected"
                else -> "On · no watch in reach right now"
            },
            trailingSwitch = companionOn to onCompanionOn,
        ) {
            Column(Modifier.fillMaxWidth().padding(horizontal = FlowSpace.s16).padding(bottom = FlowSpace.s16), verticalArrangement = Arrangement.spacedBy(FlowSpace.s8)) {
                Text(
                    "With the LiftoDroid watch app nearby, a workout started on either device shows on both: log a set on " +
                        "one and the other updates at once. The device that started it keeps syncing it to Liftosaur, so " +
                        "nothing is logged twice. Apart, each one keeps working on its own.",
                    style = Flow.type.caption, color = c.textSecondary,
                )
                Text("Rest buzz while together", style = Flow.type.bodyLg, color = c.textPrimary)
                Segmented(BuzzOn.entries.map { it to it.label }, companionBuzz, onCompanionBuzz)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Max heart rate", style = Flow.type.bodyLg, color = c.textPrimary)
                        Text("Sets the zones on the Live screen", style = Flow.type.caption, color = c.textSecondary)
                    }
                    app.liftodroid.ui.components.FlowTonalIconButton(androidx.compose.material.icons.Icons.Rounded.Remove, "Lower max heart rate", { onMaxHeartRate(maxHeartRate - 1) }, size = 40.dp)
                    Text("$maxHeartRate", style = Flow.type.titleMd, color = c.textPrimary, modifier = Modifier.padding(horizontal = FlowSpace.s12))
                    app.liftodroid.ui.components.FlowTonalIconButton(androidx.compose.material.icons.Icons.Rounded.Add, "Raise max heart rate", { onMaxHeartRate(maxHeartRate + 1) }, size = 40.dp)
                }
            }
        }

        Section("Workout & gym")

        // Gym: foldable card for Plates & equipment + NFC Gym Tags
        FoldableCard(
            title = "Gym & NFC tags",
            summary = "Plates, bars, racks, and NFC tags",
        ) {
            NavRow("Plates & equipment", "Bar, plates and racks at your current gym, in the units they're stamped in.", onOpenEquipment)
            NavRow("NFC Gym Tags", "Write tags to log sets, adjust rest, or switch profiles with a tap.", onOpenNfc)
        }

        // 1RM Formula: foldable card
        FoldableCard(
            title = "1RM Formula",
            summary = "${rm1Formula.label} · ${Rm1Formula.previewText(rm1Formula)}",
        ) {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = FlowSpace.s16, vertical = FlowSpace.s8).selectableGroup(),
                verticalArrangement = Arrangement.spacedBy(FlowSpace.s8),
            ) {
                Rm1Formula.entries.forEach { formula ->
                    val selected = formula == rm1Formula
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(androidx.compose.foundation.shape.RoundedCornerShape(FlowRadius.sm))
                            .background(if (selected) c.accent.copy(alpha = 0.14f) else c.surfaceRaised.copy(alpha = 0.5f))
                            .border(1.dp, if (selected) c.accent else c.divider, androidx.compose.foundation.shape.RoundedCornerShape(FlowRadius.sm))
                            .selectable(selected = selected, role = Role.RadioButton, onClick = { onRm1Formula(formula) })
                            .padding(horizontal = FlowSpace.s12, vertical = FlowSpace.s12),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        androidx.compose.material3.RadioButton(
                            selected = selected,
                            onClick = null,
                            colors = androidx.compose.material3.RadioButtonDefaults.colors(
                                selectedColor = c.accent,
                                unselectedColor = c.textTertiary,
                            ),
                        )
                        Column(Modifier.weight(1f).padding(start = FlowSpace.s8)) {
                            Text(formula.label, style = Flow.type.bodyLg, color = c.textPrimary)
                            Text(formula.description, style = Flow.type.caption, color = c.textSecondary)
                            Text(Rm1Formula.previewText(formula), style = Flow.type.caption, color = if (selected) c.accent else c.textTertiary)
                        }
                    }
                }
            }
        }

        // Rest timer: foldable card
        val restDesc = "${if (rest.source == RestSource.PROGRAM) "Program's rest" else "Always mine"} · %d:%02d (warm-up ${rest.warmupDefaultSec}s) · ${rest.alert.name.lowercase().replaceFirstChar { it.uppercase() }}".format(rest.defaultSec / 60, rest.defaultSec % 60)
        FoldableCard(
            title = "Rest timer",
            summary = restDesc,
        ) {
            Column(Modifier.padding(FlowSpace.s16), verticalArrangement = Arrangement.spacedBy(FlowSpace.s8)) {
                Segmented(listOf(RestSource.PROGRAM to "Program's rest", RestSource.CUSTOM to "Always mine"), rest.source) { onRest(rest.copy(source = it)) }
                Text(
                    if (rest.source == RestSource.PROGRAM) "Uses the rest Liftosaur sets for each exercise. Sets without one use this length:"
                    else "Every set rests this long, whatever the program says:",
                    style = Flow.type.caption, color = c.textSecondary,
                )
                RestLengthPicker(rest.defaultSec) { onRest(rest.copy(defaultSec = it)) }
                Spacer(Modifier.height(FlowSpace.s4))
                Text("Warm-up default rest", style = Flow.type.bodyLg, color = c.textPrimary)
                WarmupRestLengthPicker(rest.warmupDefaultSec) { onRest(rest.copy(warmupDefaultSec = it)) }
                if (onSyncTimers != null) {
                    Spacer(Modifier.height(FlowSpace.s4))
                    FlowButton(
                        text = if (syncingTimers) "Syncing timers…" else "Sync timers from Liftosaur",
                        onClick = onSyncTimers,
                        modifier = Modifier.fillMaxWidth(),
                        style = FlowButtonStyle.Tonal,
                        height = FlowTargets.min,
                        enabled = !syncingTimers,
                    )
                }
            }
            SwitchRow("Start rest automatically", "Begin the countdown when you log a set. Off: tap the timer on the set card.", rest.autoStart) { onRest(rest.copy(autoStart = it)) }
            Column(Modifier.padding(horizontal = FlowSpace.s16, vertical = FlowSpace.s8), verticalArrangement = Arrangement.spacedBy(FlowSpace.s8)) {
                Text("When rest is over", style = Flow.type.bodyLg, color = c.textPrimary)
                Segmented(listOf(RestAlert.SOUND to "Sound", RestAlert.VIBRATE to "Vibrate", RestAlert.SILENT to "Silent"), rest.alert) { onRest(rest.copy(alert = it)) }
            }
            SwitchRow("Countdown ticks", "Three short vibrations at 3, 2, 1 seconds left.", rest.countdownTicks && rest.alert != RestAlert.SILENT) {
                onRest(rest.copy(countdownTicks = it))
            }
        }

        // Display & integrations: foldable card
        val displayParts = listOfNotNull(
            if (showImages) "Images on" else "Images off",
            if (reduceTransparency) "Solid glass" else null,
            if (syncHealthConnect) "Health Connect on" else "Health Connect off",
        )
        FoldableCard(
            title = "Display & integrations",
            summary = displayParts.joinToString(" · "),
        ) {
            SwitchRow("Exercise images", "Show a picture next to each exercise in your workout and its history.", showImages, onShowImages)
            SwitchRow("Reduce transparency", "Solid backgrounds instead of frosted glass. Try this if the app feels slow or hard to read.", reduceTransparency, onReduceTransparency)
            SwitchRow(
                "Health Connect",
                "Save every workout, from your phone or watch: each set's weight, reps and RPE, heart rate, calories, steps, and each rep's bar power.",
                syncHealthConnect,
                onSyncHealthConnect,
            )
            if (syncHealthConnect) HealthStatus(healthLog, onHealthPermissions, onHealthRetry)
        }

        // Account & about: foldable card
        FoldableCard(
            title = "Account & about",
            summary = "LiftoDroid ${BuildConfig.VERSION_NAME} · Connected to Liftosaur",
        ) {
            Column(Modifier.fillMaxWidth().padding(FlowSpace.s16)) {
                Text("Connected with your API key", style = Flow.type.bodyLg, color = c.textPrimary)
                Text(
                    "Sets you've logged but not yet synced stay on this phone and upload after you reconnect.",
                    style = Flow.type.caption, color = c.textSecondary, modifier = Modifier.padding(top = 4.dp),
                )
                Spacer(Modifier.height(FlowSpace.s12))
                FlowButton("Disconnect", { confirmDisconnect = true }, Modifier.fillMaxWidth(), style = FlowButtonStyle.Tonal, height = FlowTargets.min + 8.dp, color = c.danger)
                Spacer(Modifier.height(FlowSpace.s12))
                Text("LiftoDroid ${BuildConfig.VERSION_NAME}", style = Flow.type.bodyLg, color = c.textPrimary)
                Text("A gym-floor companion for Liftosaur. Programs are built in Liftosaur; progression runs on its servers.", style = Flow.type.caption, color = c.textSecondary, modifier = Modifier.padding(top = 4.dp))
            }
        }
    }

    if (confirmDisconnect) {
        AlertDialog(
            onDismissRequest = { confirmDisconnect = false },
            title = { Text("Disconnect from Liftosaur?") },
            text = { Text("You'll need to enter your API key again. Anything not yet synced stays on this phone.") },
            confirmButton = { TextButton({ confirmDisconnect = false; onDisconnect() }) { Text("Disconnect", color = c.danger) } },
            dismissButton = { TextButton({ confirmDisconnect = false }) { Text("Cancel") } },
            containerColor = c.glassThick, shape = FlowRadius.dialog,
        )
    }
}

@Composable
private fun FoldableCard(
    title: String,
    summary: String,
    defaultExpanded: Boolean = false,
    trailingSwitch: Pair<Boolean, (Boolean) -> Unit>? = null,
    content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit,
) {
    val c = Flow.colors
    var expanded by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(defaultExpanded) }
    val ms = androidx.compose.material3.MaterialTheme.colorScheme
    // Open cards take the secondary container color, so what you're editing stands out.
    val bg by androidx.compose.animation.animateColorAsState(if (expanded) ms.secondaryContainer else ms.surfaceContainer, Flow.motion.gentle(), label = "fold")
    Column(Modifier.fillMaxWidth().clip(FlowRadius.card).background(bg).animateContentSize(Flow.motion.morph())) {
        Row(
            Modifier
                .fillMaxWidth()
                .flowPressable(onClick = { expanded = !expanded })
                .padding(horizontal = FlowSpace.s16, vertical = FlowSpace.s12),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f).padding(end = FlowSpace.s12)) {
                Text(title, style = Flow.type.bodyLg, color = c.textPrimary)
                Text(summary, style = Flow.type.caption, color = c.textSecondary)
            }
            if (trailingSwitch != null) {
                Switch(
                    checked = trailingSwitch.first,
                    onCheckedChange = trailingSwitch.second,
                    thumbContent = if (trailingSwitch.first) ({ Icon(Icons.Rounded.Check, null, Modifier.size(androidx.compose.material3.SwitchDefaults.IconSize)) }) else null,
                )
                Spacer(Modifier.padding(horizontal = 4.dp))
            }
            Icon(
                if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                contentDescription = if (expanded) "Collapse $title" else "Expand $title",
                tint = c.textTertiary,
            )
        }
        androidx.compose.animation.AnimatedVisibility(visible = expanded) {
            Column(Modifier.fillMaxWidth(), content = content)
        }
    }
}

@Composable
private fun FoldableSubGroup(
    title: String,
    summary: String,
    defaultExpanded: Boolean = false,
    trailingSwitch: Pair<Boolean, (Boolean) -> Unit>? = null,
    content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit,
) {
    val c = Flow.colors
    var expanded by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(defaultExpanded) }
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = FlowSpace.s8, vertical = 4.dp)
            .clip(FlowRadius.card)
            .background(c.surfaceRaised.copy(alpha = 0.55f)),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .flowPressable(onClick = { expanded = !expanded })
                .padding(horizontal = FlowSpace.s12, vertical = FlowSpace.s8),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f).padding(end = FlowSpace.s8)) {
                Text(title, style = Flow.type.bodyLg, color = c.textPrimary)
                Text(summary, style = Flow.type.caption, color = c.textSecondary)
            }
            if (trailingSwitch != null) {
                Switch(
                    checked = trailingSwitch.first,
                    onCheckedChange = trailingSwitch.second,
                    thumbContent = if (trailingSwitch.first) ({ Icon(Icons.Rounded.Check, null, Modifier.size(androidx.compose.material3.SwitchDefaults.IconSize)) }) else null,
                )
                Spacer(Modifier.padding(horizontal = 4.dp))
            }
            Icon(
                if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                contentDescription = if (expanded) "Collapse $title" else "Expand $title",
                tint = c.textTertiary,
            )
        }
        androidx.compose.animation.AnimatedVisibility(visible = expanded) {
            Column(Modifier.fillMaxWidth(), content = content)
        }
    }
}

@Composable
private fun <T> Segmented(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) = FlowSegmented(options, selected, onSelect)

@Composable
private fun UnitSelector(selected: UnitPref, onSelect: (UnitPref) -> Unit) =
    Segmented(listOf(UnitPref.AUTO to "Auto", UnitPref.KG to "Kilograms", UnitPref.LB to "Pounds"), selected, onSelect)

/** Rest length choices as pills: 1:00 … 5:00. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun RestLengthPicker(selected: Int, onSelect: (Int) -> Unit) {
    val c = Flow.colors
    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(FlowSpace.s8), verticalArrangement = Arrangement.spacedBy(FlowSpace.s8)) {
        RestPrefs.CHOICES.forEach { sec ->
            val on = sec == selected
            Box(
                Modifier
                    .height(FlowTargets.min)
                    .clip(FlowRadius.pill)
                    .background(if (on) c.accent else c.accent.copy(alpha = 0.10f))
                    .selectable(selected = on, role = Role.RadioButton, onClick = { onSelect(sec) })
                    .padding(horizontal = 18.dp),
                contentAlignment = Alignment.Center,
            ) { Text("%d:%02d".format(sec / 60, sec % 60), style = Flow.type.label, color = if (on) c.onAccent else c.textPrimary) }
        }
    }
}

private val WARMUP_REST_CHOICES = listOf(30, 60, 90, 120, 150)

/** Warm-up rest length choices as pills: 30s … 150s. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun WarmupRestLengthPicker(selected: Int, onSelect: (Int) -> Unit) {
    val c = Flow.colors
    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(FlowSpace.s8), verticalArrangement = Arrangement.spacedBy(FlowSpace.s8)) {
        WARMUP_REST_CHOICES.forEach { sec ->
            val on = sec == selected
            Box(
                Modifier
                    .height(FlowTargets.min)
                    .clip(FlowRadius.pill)
                    .background(if (on) c.accent else c.accent.copy(alpha = 0.10f))
                    .selectable(selected = on, role = Role.RadioButton, onClick = { onSelect(sec) })
                    .padding(horizontal = 16.dp),
                contentAlignment = Alignment.Center,
            ) { Text("${sec}s", style = Flow.type.label, color = if (on) c.onAccent else c.textPrimary) }
        }
    }
}

@Composable
private fun NavRow(title: String, description: String, onClick: () -> Unit) {
    val c = Flow.colors
    Row(
        Modifier.fillMaxWidth().flowPressable(onClick = onClick).padding(FlowSpace.s16),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = Flow.type.bodyLg, color = c.textPrimary)
            Text(description, style = Flow.type.caption, color = c.textSecondary)
        }
        Icon(Icons.Rounded.ChevronRight, null, tint = c.textTertiary)
    }
}

/** How big a movement must be to count, and whether the counter keeps learning from the sets you log. */
@Composable
private fun RepCountingSettings(h: HeadphonePrefs, onHeadphone: (HeadphonePrefs) -> Unit) {
    val c = Flow.colors
    Column(Modifier.fillMaxWidth().padding(horizontal = FlowSpace.s16, vertical = FlowSpace.s12), verticalArrangement = Arrangement.spacedBy(FlowSpace.s8)) {
        Text("Rep sensitivity", style = Flow.type.bodyLg, color = c.textPrimary)
        Segmented(app.liftodroid.sensor.engine.RepSensitivity.entries.map { it to it.label }, h.repSensitivity) { onHeadphone(h.copy(repSensitivity = it)) }
        Text(
            when (h.repSensitivity) {
                app.liftodroid.sensor.engine.RepSensitivity.STRICT -> "Only full-size reps count. Pick this if walking the bar out or re-gripping gets counted."
                app.liftodroid.sensor.engine.RepSensitivity.NORMAL -> "A rep counts when it is about half the size of your usual rep on that lift."
                app.liftodroid.sensor.engine.RepSensitivity.LENIENT -> "Shorter and slower reps count too. Pick this if grinders or partials get missed."
            },
            style = Flow.type.caption, color = c.textSecondary,
        )
    }
    SwitchRow("Learn from the sets I log", "Each logged set teaches the counter which sensor to listen to on that lift and what your reps look like. Off: it keeps what it knows and stops adapting.", h.learnFromSets) {
        onHeadphone(h.copy(learnFromSets = it))
    }
}

@Composable
private fun Section(title: String) {
    Text(title, style = Flow.type.label, color = androidx.compose.material3.MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = FlowSpace.s12, start = 8.dp))
}

/**
 * Head and body gestures that start and stop counting a set. Each can be Nod, Shake, any custom recorded gesture,
 * or Off. "Twice" (default) needs the movement repeated, which is much harder to do by accident.
 */
@Composable
private fun GestureSettings(h: HeadphonePrefs, onHeadphone: (HeadphonePrefs) -> Unit) {
    val c = Flow.colors
    val bindings = GestureBinding.entries.map { it to it.label }
    Column(Modifier.padding(horizontal = FlowSpace.s16, vertical = FlowSpace.s8), verticalArrangement = Arrangement.spacedBy(FlowSpace.s8)) {
        Text("Start counting with", style = Flow.type.bodyLg, color = c.textPrimary)
        Segmented(bindings, if (h.customStartGestureId != null) GestureBinding.OFF else h.startGesture) {
            onHeadphone(h.copy(startGesture = it, customStartGestureId = null))
        }
        if (h.customGestures.isNotEmpty()) {
            CustomGesturePills(
                gestures = h.customGestures,
                selectedId = h.customStartGestureId,
                onSelect = { gestureId ->
                    onHeadphone(h.copy(startGesture = GestureBinding.OFF, customStartGestureId = gestureId))
                }
            )
        }

        Text("Stop counting with", style = Flow.type.bodyLg, color = c.textPrimary)
        Segmented(bindings, if (h.customStopGestureId != null) GestureBinding.OFF else h.stopGesture) {
            onHeadphone(h.copy(stopGesture = it, customStopGestureId = null))
        }
        if (h.customGestures.isNotEmpty()) {
            CustomGesturePills(
                gestures = h.customGestures,
                selectedId = h.customStopGestureId,
                onSelect = { gestureId ->
                    onHeadphone(h.copy(stopGesture = GestureBinding.OFF, customStopGestureId = gestureId))
                }
            )
        }

        Text("How many", style = Flow.type.bodyLg, color = c.textPrimary)
        Segmented(app.liftodroid.sensor.engine.GestureStrength.entries.map { it to it.label }, h.gestureStrength) { onHeadphone(h.copy(gestureStrength = it)) }
        Text("Sensitivity", style = Flow.type.bodyLg, color = c.textPrimary)
        Segmented(app.liftodroid.sensor.engine.GestureSensitivity.entries.map { it to it.label }, h.gestureSensitivity) { onHeadphone(h.copy(gestureSensitivity = it)) }
        SwitchRow(
            title = "Repeat stop gesture to log & rest",
            description = "After counting ends, repeating your stop gesture automatically logs the set and starts your rest timer.",
            checked = h.logSetOnStopGestureWhenStopped,
            onChange = { onHeadphone(h.copy(logSetOnStopGestureWhenStopped = it)) },
        )
        gestureHint(h)?.let { Text(it, style = Flow.type.caption, color = c.textSecondary) }
        Text(
            "Twice is much harder to trigger by accident. Try your gestures live in Sensor Testing.",
            style = Flow.type.caption, color = c.textTertiary,
        )
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun CustomGesturePills(
    gestures: List<app.liftodroid.sensor.gesture.CustomHeadGesture>,
    selectedId: String?,
    onSelect: (String) -> Unit,
) {
    val c = Flow.colors
    androidx.compose.foundation.layout.FlowRow(
        horizontalArrangement = Arrangement.spacedBy(FlowSpace.s8),
        verticalArrangement = Arrangement.spacedBy(FlowSpace.s8),
    ) {
        gestures.forEach { g ->
            val on = g.id == selectedId
            val icon = if (g.accelXSpan > 0.4f || g.rollSpan > 15f) "⚡" else "🎧"
            Box(
                Modifier
                    .clip(FlowRadius.pill)
                    .background(if (on) c.accent else c.surfaceRaised)
                    .border(1.dp, if (on) c.accent else c.divider, FlowRadius.pill)
                    .clickable { onSelect(g.id) }
                    .padding(horizontal = 14.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    "$icon ${g.name}",
                    style = Flow.type.caption,
                    color = if (on) c.onAccent else c.textPrimary,
                )
            }
        }
    }
}

/** What's worth knowing about the current choice, if anything. */
internal fun gestureHint(h: HeadphonePrefs): String? {
    if (h.customStartGestureId != null || h.customStopGestureId != null) {
        val startName = h.customGestures.firstOrNull { it.id == h.customStartGestureId }?.name
        val stopName = h.customGestures.firstOrNull { it.id == h.customStopGestureId }?.name
        val parts = mutableListOf<String>()
        if (startName != null) parts.add("Custom gesture '$startName' will start your sets.")
        if (stopName != null) parts.add("Custom gesture '$stopName' will stop your sets.")
        return parts.joinToString(" ")
    }
    return listOfNotNull(
        if (h.startGesture != GestureBinding.OFF && h.startGesture == h.stopGesture) "The same gesture starts and stops a set: each one toggles." else null,
        if (h.stopGesture == GestureBinding.NOD) "A nod can look like your head tilting through a rep, especially on squats and deadlifts. Shake is the safer way to stop." else null,
        if (h.startGesture == GestureBinding.OFF || h.stopGesture == GestureBinding.OFF) "With a gesture off, tap Start or Stop on the set card instead." else null,
    ).joinToString(" ").ifEmpty { null }
}

/** The whole row toggles, not just the switch: a big target for a thumb. */
@Composable
private fun SwitchRow(title: String, description: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    val c = Flow.colors
    Row(
        Modifier
            .fillMaxWidth()
            .toggleable(value = checked, role = Role.Switch, onValueChange = onChange)
            .padding(horizontal = FlowSpace.s16, vertical = FlowSpace.s12),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = FlowSpace.s12)) {
            Text(title, style = Flow.type.bodyLg, color = c.textPrimary)
            Text(description, style = Flow.type.caption, color = c.textSecondary)
        }
        Switch(
            checked = checked, onCheckedChange = null,
            colors = SwitchDefaults.colors(checkedTrackColor = c.accent, checkedThumbColor = c.onAccent),
        )
    }
}

/** What the last workouts' Health Connect saves did: what went in, or what Health Connect said, and a way to fix it. */
@Composable
internal fun HealthStatus(log: List<app.liftodroid.wear.HealthLogEntry>, onPermissions: () -> Unit, onRetry: () -> Unit) {
    val c = Flow.colors
    Column(Modifier.fillMaxWidth().padding(horizontal = FlowSpace.s16).padding(bottom = FlowSpace.s12), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (log.isEmpty()) {
            Text("Nothing saved yet. Your next workout goes in when you finish it.", style = Flow.type.caption, color = c.textSecondary)
        }
        val fmt = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT)
        log.take(3).forEach { e ->
            val (label, color) = when (e.outcome) {
                "saved" -> "Saved" to c.success
                "permission" -> "Waiting for permission" to c.warning
                "unavailable" -> "Waiting for Health Connect" to c.warning
                else -> "Not saved" to c.danger
            }
            Column(Modifier.testTag("health_log_entry")) {
                Text("$label · ${e.title}", style = Flow.type.label, color = color)
                val parts = listOfNotNull(
                    "${e.sets} sets",
                    e.heartRate.takeIf { it > 0 }?.let { "$it heart-rate readings" },
                    e.kcal?.let { "$it kcal" },
                    e.steps?.let { "$it steps" },
                    e.powerReps.takeIf { it > 0 }?.let { "power for $it reps" },
                )
                Text(parts.joinToString(" · ") + " · " + fmt.format(java.util.Date(e.at)), style = Flow.type.caption, color = c.textSecondary)
                e.message?.let { Text(it, style = Flow.type.caption, color = c.danger) }
            }
        }
        val first = log.firstOrNull()
        if (first != null && first.outcome != "saved") {
            Row(horizontalArrangement = Arrangement.spacedBy(FlowSpace.s8)) {
                if (first.outcome == "permission") app.liftodroid.ui.components.FlowButton("Allow", onPermissions, height = 40.dp)
                app.liftodroid.ui.components.FlowButton("Try again", onRetry, style = app.liftodroid.ui.components.FlowButtonStyle.Tonal, height = 40.dp)
            }
        }
    }
}
