package app.liftodroid.ui.settings

import androidx.compose.animation.animateColorAsState
import app.liftodroid.ui.components.flowPressable
import androidx.compose.material3.Icon
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import app.liftodroid.sensor.gesture.CustomHeadGesture
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material.icons.rounded.Watch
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
import app.liftodroid.domain.UnitPref
import app.liftodroid.nfc.NfcAction
import app.liftodroid.session.GestureBinding
import app.liftodroid.session.HeadphonePrefs
import app.liftodroid.ui.nfc.NfcTagScreen
import app.liftodroid.ui.sensor.CustomGesturesScreen
import app.liftodroid.ui.sensor.SensorTestScreen
import app.liftodroid.ui.sensor.TrainingDataScreen
import app.liftodroid.ui.sensor.trainingSummary
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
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
    var equipmentOpen by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    var nfcOpen by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    var sensorTestOpen by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    var gestureStudioOpen by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    var trainingDataOpen by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    val motionModels by app.motion.models.collectAsStateWithLifecycle()

    SettingsContent(
        showImages = prefs?.showExerciseImages ?: true,
        reduceTransparency = prefs?.reduceTransparency ?: false,
        unitPref = prefs?.unitPref ?: UnitPref.AUTO,
        onUnitPref = { scope.launch { app.settings.setUnitPref(it) } },
        onShowImages = { scope.launch { app.settings.setShowExerciseImages(it) } },
        onReduceTransparency = { scope.launch { app.settings.setReduceTransparency(it) } },
        onDisconnect = { scope.launch { app.settings.setApiKey(null) } },
        bottomInset = bottomInset,
        rest = prefs?.rest ?: RestPrefs(),
        onRest = { scope.launch { app.settings.setRest(it) } },
        headphone = prefs?.headphone ?: HeadphonePrefs(),
        onHeadphone = { h ->
            // Switching AirPods motion tracking on needs Bluetooth permission to reach the AirPods: ask right away.
            if (h.airpodsMotionTracking && prefs?.headphone?.airpodsMotionTracking != true) app.bluetoothPermissionRequests.tryEmit(Unit)
            scope.launch { app.settings.setHeadphone(h) }
        },
        syncHealthConnect = prefs?.syncHealthConnect ?: true,
        onSyncHealthConnect = { scope.launch { app.settings.setSyncHealthConnect(it) } },
        onOpenEquipment = { equipmentOpen = true },
        onOpenNfc = { nfcOpen = true },
        onOpenSensorTest = { sensorTestOpen = true },
        onOpenGestureStudio = { gestureStudioOpen = true },
        onOpenTrainingData = { trainingDataOpen = true },
        trainingSummary = trainingSummary(motionModels.values),
    )
    if (trainingDataOpen) {
        TrainingDataScreen(app = app, onClose = { trainingDataOpen = false })
    }
    if (gestureStudioOpen) {
        CustomGesturesScreen(app = app, onClose = { gestureStudioOpen = false })
    }
    if (sensorTestOpen) {
        SensorTestScreen(app = app, onClose = { sensorTestOpen = false })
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
    onOpenEquipment: () -> Unit = {},
    onOpenNfc: () -> Unit = {},
    onOpenSensorTest: () -> Unit = {},
    onOpenGestureStudio: () -> Unit = {},
    onOpenTrainingData: () -> Unit = {},
    trainingSummary: String = "",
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

        Section("Gym")
        Column(Modifier.fillMaxWidth().flowCard(FlowRadius.card), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Row(
                Modifier.fillMaxWidth().flowPressable(onClick = onOpenEquipment).padding(FlowSpace.s16),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Plates & equipment", style = Flow.type.bodyLg, color = c.textPrimary)
                    Text("Bar, plates and racks at your current gym, in the units they're stamped in.", style = Flow.type.caption, color = c.textSecondary)
                }
                Icon(Icons.Rounded.ChevronRight, null, tint = c.textTertiary)
            }
            Row(
                Modifier.fillMaxWidth().flowPressable(onClick = onOpenNfc).padding(FlowSpace.s16),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("NFC Gym Tags", style = Flow.type.bodyLg, color = c.textPrimary)
                    Text("Write tags to log sets, adjust rest, or switch profiles with a tap.", style = Flow.type.caption, color = c.textSecondary)
                }
                Icon(Icons.Rounded.ChevronRight, null, tint = c.textTertiary)
            }
        }

        Section("Motion sensors & rep counting")
        Column(Modifier.fillMaxWidth().flowCard(FlowRadius.card), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            SwitchRow("Count reps with motion sensors", "AirPods on your head and a Garmin watch on your wrist count reps, time each one and take start and stop gestures.", headphone.airpodsMotionTracking) {
                onHeadphone(headphone.copy(airpodsMotionTracking = it))
            }
            SwitchRow("Fill in counted reps", "Put the counted reps into the set when you log it. You can always correct them.", headphone.autoPopulateDetectedReps) {
                onHeadphone(headphone.copy(autoPopulateDetectedReps = it))
            }
            if (headphone.airpodsMotionTracking) {
                RepCountingSettings(headphone, onHeadphone)
                GestureSettings(headphone, onHeadphone, onRecord = onOpenGestureStudio)
            }
            NavRow("Training data", trainingSummary.ifBlank { "What the counter has learned about each lift, and how accurate it has been." }, onOpenTrainingData)
            NavRow("Sensors & live signal", "Connect your watch, see what each sensor sends, and try the rep counter.", onOpenSensorTest)
            NavRow("Custom gestures", "Record your own gestures with your head, wrist or phone, and choose what each does.", onOpenGestureStudio)
        }

        Section("Headphone & AirPods Remote")
        Column(Modifier.fillMaxWidth().flowCard(FlowRadius.card)) {
            SwitchRow("Headphone buttons", "Single click to log set / skip rest; double/triple clicks to adjust rest or undo.", headphone.enabled) {
                onHeadphone(headphone.copy(enabled = it))
            }
            SwitchRow("AirPods stem & LibrePods", "Interprets left vs right squeeze and ear detection via LibrePods.", headphone.librepodsSupport) {
                onHeadphone(headphone.copy(librepodsSupport = it))
            }
            SwitchRow("Pause when earbud removed", "Pauses rest or haptic ticks when earbud is pulled out to speak.", headphone.pauseOnEarOut) {
                onHeadphone(headphone.copy(pauseOnEarOut = it))
            }
        }

        Section("Integrations")
        Column(Modifier.fillMaxWidth().flowCard(FlowRadius.card)) {
            SwitchRow(
                "Health Connect",
                "Export strength training sessions, estimated calories burned, and duration.",
                syncHealthConnect,
                onSyncHealthConnect,
            )
        }

        Section("Rest timer")
        Column(Modifier.fillMaxWidth().flowCard(FlowRadius.card)) {
            Column(Modifier.padding(FlowSpace.s16), verticalArrangement = Arrangement.spacedBy(FlowSpace.s8)) {
                Segmented(listOf(RestSource.PROGRAM to "Program's rest", RestSource.CUSTOM to "Always mine"), rest.source) { onRest(rest.copy(source = it)) }
                Text(
                    if (rest.source == RestSource.PROGRAM) "Uses the rest Liftosaur sets for each exercise. Sets without one use this length:"
                    else "Every set rests this long, whatever the program says:",
                    style = Flow.type.caption, color = c.textSecondary,
                )
                RestLengthPicker(rest.defaultSec) { onRest(rest.copy(defaultSec = it)) }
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

        Section("Display")
        Column(Modifier.fillMaxWidth().flowCard(FlowRadius.card)) {
            SwitchRow("Exercise images", "Show a picture next to each exercise in your workout and its history.", showImages, onShowImages)
            SwitchRow("Reduce transparency", "Solid backgrounds instead of frosted glass. Try this if the app feels slow or hard to read.", reduceTransparency, onReduceTransparency)
        }

        Section("Liftosaur account")
        Column(Modifier.fillMaxWidth().flowCard(FlowRadius.card).padding(FlowSpace.s16)) {
            Text("Connected with your API key", style = Flow.type.bodyLg, color = c.textPrimary)
            Text(
                "Sets you've logged but not yet synced stay on this phone and upload after you reconnect.",
                style = Flow.type.caption, color = c.textSecondary, modifier = Modifier.padding(top = 4.dp),
            )
            Spacer(Modifier.height(FlowSpace.s12))
            FlowButton("Disconnect", { confirmDisconnect = true }, Modifier.fillMaxWidth(), style = FlowButtonStyle.Tonal, height = FlowTargets.min + 8.dp, color = c.danger)
        }

        Section("About")
        Column(Modifier.fillMaxWidth().flowCard(FlowRadius.card).padding(FlowSpace.s16)) {
            Text("LiftoDroid ${BuildConfig.VERSION_NAME}", style = Flow.type.bodyLg, color = c.textPrimary)
            Text("A gym-floor companion for Liftosaur. Programs are built in Liftosaur; progression runs on its servers.", style = Flow.type.caption, color = c.textSecondary, modifier = Modifier.padding(top = 4.dp))
            Text(
                "3D head: \"Infinite, 3D Head Scan\" by Lee Perry-Smith (Infinite-Realities, based on a work at triplegangers.com), CC BY 3.0.",
                style = Flow.type.caption, color = c.textTertiary, modifier = Modifier.padding(top = 8.dp),
            )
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
    Text(title.uppercase(), style = Flow.type.caption, color = Flow.colors.textSecondary, modifier = Modifier.padding(top = FlowSpace.s8, start = 4.dp))
}

/**
 * Head and body gestures that start and stop counting a set. Each can be Nod, Shake, any custom recorded gesture,
 * or Off. "Twice" (default) needs the movement repeated, which is much harder to do by accident.
 */
/** One thing that can start or stop counting: a built-in head gesture, a custom gesture, or nothing. */
sealed interface GestureChoice {
    data class BuiltIn(val binding: GestureBinding) : GestureChoice
    data class Custom(val gesture: CustomHeadGesture) : GestureChoice
}

/** What currently starts counting. A custom gesture that has since been deleted reads as Off. */
internal fun startChoice(h: HeadphonePrefs): GestureChoice =
    h.customStartGestureId?.let { id -> h.customGestures.firstOrNull { it.id == id }?.let(GestureChoice::Custom) }
        ?: GestureChoice.BuiltIn(if (h.customStartGestureId != null) GestureBinding.OFF else h.startGesture)

/** What currently stops counting. */
internal fun stopChoice(h: HeadphonePrefs): GestureChoice =
    h.customStopGestureId?.let { id -> h.customGestures.firstOrNull { it.id == id }?.let(GestureChoice::Custom) }
        ?: GestureChoice.BuiltIn(if (h.customStopGestureId != null) GestureBinding.OFF else h.stopGesture)

internal fun HeadphonePrefs.withStart(c: GestureChoice): HeadphonePrefs = when (c) {
    is GestureChoice.BuiltIn -> copy(startGesture = c.binding, customStartGestureId = null)
    is GestureChoice.Custom -> copy(startGesture = GestureBinding.OFF, customStartGestureId = c.gesture.id)
}

internal fun HeadphonePrefs.withStop(c: GestureChoice): HeadphonePrefs = when (c) {
    is GestureChoice.BuiltIn -> copy(stopGesture = c.binding, customStopGestureId = null)
    is GestureChoice.Custom -> copy(stopGesture = GestureBinding.OFF, customStopGestureId = c.gesture.id)
}

private fun GestureChoice.usesNodOrShake() = this is GestureChoice.BuiltIn && binding != GestureBinding.OFF

/**
 * What starts and stops counting a set. Each is any one of: Off, a nod, a shake, or any custom gesture you have
 * recorded (with your head, wrist or phone). Picking the same one for both makes it toggle. Nod and shake have their
 * own settings, shown only while one of them is in use.
 */
@Composable
private fun GestureSettings(h: HeadphonePrefs, onHeadphone: (HeadphonePrefs) -> Unit, onRecord: () -> Unit) {
    val c = Flow.colors
    val start = startChoice(h)
    val stop = stopChoice(h)
    Column(Modifier.padding(horizontal = FlowSpace.s16, vertical = FlowSpace.s8), verticalArrangement = Arrangement.spacedBy(FlowSpace.s8)) {
        Text("Start counting with", style = Flow.type.bodyLg, color = c.textPrimary)
        GestureChoiceRow(h.customGestures, start, onSelect = { onHeadphone(h.withStart(it)) }, onRecord = onRecord)

        Text("Stop counting with", style = Flow.type.bodyLg, color = c.textPrimary, modifier = Modifier.padding(top = FlowSpace.s4))
        GestureChoiceRow(h.customGestures, stop, onSelect = { onHeadphone(h.withStop(it)) }, onRecord = onRecord)

        if (start.usesNodOrShake() || stop.usesNodOrShake()) {
            Text("Nod & shake: how many", style = Flow.type.bodyLg, color = c.textPrimary, modifier = Modifier.padding(top = FlowSpace.s4))
            Segmented(app.liftodroid.sensor.engine.GestureStrength.entries.map { it to it.label }, h.gestureStrength) { onHeadphone(h.copy(gestureStrength = it)) }
            Text("Nod & shake: sensitivity", style = Flow.type.bodyLg, color = c.textPrimary)
            Segmented(app.liftodroid.sensor.engine.GestureSensitivity.entries.map { it to it.label }, h.gestureSensitivity) { onHeadphone(h.copy(gestureSensitivity = it)) }
        }
        SwitchRow(
            title = "Repeat stop gesture to log & rest",
            description = "After counting ends, repeating your stop gesture logs the set and starts your rest timer.",
            checked = h.logSetOnStopGestureWhenStopped,
            onChange = { onHeadphone(h.copy(logSetOnStopGestureWhenStopped = it)) },
        )
        gestureHint(h)?.let { Text(it, style = Flow.type.caption, color = c.textSecondary) }
        Text(
            "Watch any gesture move in 3D under Sensors & live signal.",
            style = Flow.type.caption, color = c.textTertiary,
        )
    }
}

/** The sensor a gesture is done with, as an icon. */
internal fun gestureSensorIcon(s: app.liftodroid.sensor.model.SensorSourceType?): androidx.compose.ui.graphics.vector.ImageVector = when (s) {
    app.liftodroid.sensor.model.SensorSourceType.BLUETOOTH_LE -> Icons.Rounded.Watch
    app.liftodroid.sensor.model.SensorSourceType.PHONE_IMU -> Icons.Rounded.Smartphone
    else -> Icons.Rounded.Headphones
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun GestureChoiceRow(
    customs: List<CustomHeadGesture>,
    selected: GestureChoice,
    onSelect: (GestureChoice) -> Unit,
    onRecord: () -> Unit,
) {
    val c = Flow.colors
    androidx.compose.foundation.layout.FlowRow(
        horizontalArrangement = Arrangement.spacedBy(FlowSpace.s8),
        verticalArrangement = Arrangement.spacedBy(FlowSpace.s8),
    ) {
        @Composable
        fun chip(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector?, on: Boolean, enabled: Boolean = true, description: String, onClick: () -> Unit) {
            Row(
                Modifier
                    .clip(FlowRadius.pill)
                    .background(if (on) c.accent else c.surfaceRaised)
                    .border(1.dp, if (on) c.accent else c.divider, FlowRadius.pill)
                    .toggleable(value = on, role = Role.RadioButton, onValueChange = { onClick() })
                    .heightIn(min = 40.dp)
                    .padding(horizontal = 14.dp, vertical = 8.dp)
                    .semantics(mergeDescendants = true) { contentDescription = description },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (icon != null) {
                    Icon(icon, null, tint = if (on) c.onAccent else c.textSecondary, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(6.dp))
                }
                Text(label, style = Flow.type.label, color = if (on) c.onAccent else if (enabled) c.textPrimary else c.textTertiary)
            }
        }
        val headphones = Icons.Rounded.Headphones
        for (b in listOf(GestureBinding.OFF, GestureBinding.NOD, GestureBinding.SHAKE)) {
            val on = selected == GestureChoice.BuiltIn(b)
            chip(
                b.label, if (b == GestureBinding.OFF) null else headphones, on,
                description = if (b == GestureBinding.OFF) "Off" else "${b.label}, with AirPods",
            ) { onSelect(GestureChoice.BuiltIn(b)) }
        }
        for (g in customs) {
            val on = selected is GestureChoice.Custom && selected.gesture.id == g.id
            chip(
                g.name, gestureSensorIcon(g.sensor), on, enabled = g.isEnabled,
                description = g.name + ", custom gesture" + if (!g.isEnabled) ", switched off" else "",
            ) { onSelect(GestureChoice.Custom(g)) }
        }
        Row(
            Modifier
                .clip(FlowRadius.pill)
                .border(1.dp, c.accent.copy(alpha = 0.5f), FlowRadius.pill)
                .clickable(onClickLabel = "Record a custom gesture", onClick = onRecord)
                .heightIn(min = 40.dp)
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Rounded.Add, null, tint = c.accent, modifier = Modifier.size(15.dp))
            Spacer(Modifier.width(4.dp))
            Text("Record", style = Flow.type.label, color = c.accent)
        }
    }
}

/** What's worth knowing about the current choice, if anything. */
internal fun gestureHint(h: HeadphonePrefs): String? {
    val start = startChoice(h)
    val stop = stopChoice(h)
    fun off(x: GestureChoice) = x == GestureChoice.BuiltIn(GestureBinding.OFF)
    fun disabled(x: GestureChoice) = x is GestureChoice.Custom && !x.gesture.isEnabled
    return listOfNotNull(
        if (!off(start) && start == stop || (start is GestureChoice.Custom && stop is GestureChoice.Custom && start.gesture.id == stop.gesture.id))
            "The same gesture starts and stops a set: each one toggles." else null,
        if (stop == GestureChoice.BuiltIn(GestureBinding.NOD)) "A nod can look like your head tilting through a rep, especially on squats and deadlifts. Shake is the safer way to stop." else null,
        if (disabled(start) || disabled(stop)) "A gesture you picked is switched off in Custom gestures, so it won't do anything until you switch it back on." else null,
        if (listOf(start, stop).any { it is GestureChoice.Custom && it.gesture.sensor == app.liftodroid.sensor.model.SensorSourceType.PHONE_IMU })
            "Phone gestures work while you hold the phone; the phone is only listened to while one is switched on." else null,
        if (off(start) || off(stop)) "With a gesture off, tap Start or Stop on the set card instead." else null,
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
