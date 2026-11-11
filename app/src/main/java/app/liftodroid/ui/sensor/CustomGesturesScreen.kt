package app.liftodroid.ui.sensor

import android.os.SystemClock
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Face
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.liftodroid.AppContainer
import app.liftodroid.sensor.gesture.CustomGestureDetector
import app.liftodroid.sensor.gesture.CustomHeadGesture
import app.liftodroid.sensor.engine.MotionPose
import app.liftodroid.sensor.model.HeadMotionSample
import app.liftodroid.sensor.model.SensorSourceType
import app.liftodroid.session.HeadphoneAction
import app.liftodroid.sensor.garmin.GarminConnectionState
import app.liftodroid.ui.components.FlowButton
import app.liftodroid.ui.components.FlowButtonStyle
import app.liftodroid.ui.components.FlowSegmented
import app.liftodroid.ui.components.flowCard
import app.liftodroid.ui.theme.Flow
import app.liftodroid.ui.theme.FlowRadius
import app.liftodroid.ui.theme.FlowSpace
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch
import java.util.UUID

@Composable
fun CustomGesturesScreen(
    app: AppContainer,
    onClose: () -> Unit,
) {
    val c = Flow.colors
    val scope = rememberCoroutineScope()
    val prefs by app.settings.prefs.collectAsStateWithLifecycle(initialValue = null)
    val customGestures = prefs?.customGestures ?: emptyList()

    var showRecorderDialog by remember { mutableStateOf(false) }
    /** The gesture another recording is being added to, if any. */
    var addExampleTo by remember { mutableStateOf<CustomHeadGesture?>(null) }

    // Live testing detector
    val liveDetector = remember { CustomGestureDetector() }
    val garminStateEarly by app.motion.garminDriver.connectionState.collectAsStateWithLifecycle()
    var recordingSource by remember {
        mutableStateOf(if (garminStateEarly is GarminConnectionState.Connected) SensorSourceType.BLUETOOTH_LE else SensorSourceType.AIRPODS)
    }
    LaunchedEffect(customGestures, recordingSource) {
        liveDetector.gestures = customGestures.filter { it.recognisedOn(recordingSource) }
    }
    val livePose = remember(recordingSource) { MotionPose(recordingSource) }
    var liveMatchAt by remember { mutableStateOf(0L) }

    var liveTestedGesture by remember { mutableStateOf<CustomHeadGesture?>(null) }
    var liveTestActive by remember { mutableStateOf(false) }
    var testJob by remember { mutableStateOf<Job?>(null) }


    DisposableEffect(Unit) {
        app.tracker.holdOff.value = true
        onDispose {
            app.tracker.holdOff.value = false
            testJob?.cancel()
        }
    }

    fun toggleLiveTest() {
        if (liveTestActive) {
            testJob?.cancel()
            testJob = null
            liveTestActive = false
        } else {
            liveTestActive = true
            liveTestedGesture = null
            liveDetector.reset()
            livePose.recenter()
            testJob = scope.launch {
                app.motion.testMotionStream(recordingSource)
                    .catch { liveTestActive = false }
                    .collect { sample ->
                        livePose.feed(sample)
                        val matched = liveDetector.process(sample)
                        if (matched != null) {
                            liveTestedGesture = matched
                            liveMatchAt = System.currentTimeMillis()
                            app.haptics.setLogged()
                        }
                    }
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(c.bgBase)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        // Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = FlowSpace.s16, vertical = FlowSpace.s8),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onClose) {
                Icon(
                    Icons.AutoMirrored.Rounded.ArrowBack,
                    contentDescription = "Back",
                    tint = c.textPrimary
                )
            }
            Spacer(modifier = Modifier.width(FlowSpace.s4))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    "Custom gestures",
                    style = Flow.type.headline,
                    color = c.textPrimary
                )
                Text(
                    "Record a movement with your head, wrist or phone, and choose what it does",
                    style = Flow.type.caption,
                    color = c.textSecondary
                )
            }
        }

        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = FlowSpace.s16),
            verticalArrangement = Arrangement.spacedBy(FlowSpace.s16)
        ) {
            item {
                FlowSegmented(
                    options = listOf(
                        SensorSourceType.AIRPODS to "Head",
                        SensorSourceType.BLUETOOTH_LE to "Wrist",
                        SensorSourceType.PHONE_IMU to "Phone",
                    ),
                    selected = recordingSource,
                    onSelect = {
                        if (liveTestActive) toggleLiveTest()
                        recordingSource = it
                    }
                )
            }

            item {
                // Info banner
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .flowCard(FlowRadius.card)
                        .padding(FlowSpace.s16)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(FlowSpace.s4)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.Face, contentDescription = null, tint = c.accent, modifier = Modifier.size(20.dp))
                            Spacer(Modifier.width(FlowSpace.s4))
                            Text(sourceTitle(recordingSource), style = Flow.type.body, color = c.accent)
                        }
                        Text(
                            sourceHelp(recordingSource),
                            style = Flow.type.caption,
                            color = c.textSecondary
                        )
                    }
                }
            }

            item {
                // Live test bar
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .flowCard(FlowRadius.card)
                        .padding(FlowSpace.s16)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Live Test Mode", style = Flow.type.body, color = c.textPrimary)
                            Text(
                                if (liveTestedGesture != null) "Triggered: ${liveTestedGesture!!.name} (${liveTestedGesture!!.action.label})"
                                else if (liveTestActive) "Perform any saved gesture now..."
                                else "Watch your ${sourceNoun(recordingSource)} move in 3D and try your gestures",
                                style = Flow.type.caption,
                                color = if (liveTestedGesture != null) Color(0xFF4CAF50) else c.textSecondary
                            )
                        }
                        FlowButton(
                            text = if (liveTestActive) "Stop" else "Test",
                            onClick = { toggleLiveTest() },
                            icon = if (liveTestActive) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                            style = if (liveTestActive) FlowButtonStyle.Danger else FlowButtonStyle.Tonal,
                            height = 40.dp
                        )
                    }
                    if (liveTestActive) {
                        var now by remember { mutableStateOf(System.currentTimeMillis()) }
                        LaunchedEffect(liveMatchAt) { while (true) { now = System.currentTimeMillis(); delay(200) } }
                        val fresh = liveTestedGesture != null && now - liveMatchAt < 1600
                        Spacer(Modifier.height(FlowSpace.s12))
                        MotionView3D(
                            livePose,
                            Modifier.fillMaxWidth().height(230.dp),
                            badge = if (fresh) "${liveTestedGesture!!.name} recognised" else null,
                        )
                        TextButton(onClick = { livePose.recenter() }) { Text("Recenter", color = c.accent) }
                    }
                }
            }

            if (customGestures.isEmpty()) {
                item {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = FlowSpace.s32),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(
                                Icons.Rounded.Face,
                                contentDescription = null,
                                tint = c.textSecondary.copy(alpha = 0.4f),
                                modifier = Modifier.size(48.dp)
                            )
                            Spacer(Modifier.height(FlowSpace.s8))
                            Text("No custom gestures yet", style = Flow.type.body, color = c.textSecondary)
                            Text("Tap '+ Record Gesture' below to create your first one", style = Flow.type.caption, color = c.textSecondary.copy(alpha = 0.7f))
                        }
                    }
                }
            } else {
                items(customGestures, key = { it.id }) { gesture ->
                    val h = prefs?.headphone
                    CustomGestureItem(
                        gesture = gesture,
                        binding = listOfNotNull(
                            if (h?.customStartGestureId == gesture.id) "Starts counting" else null,
                            if (h?.customStopGestureId == gesture.id) "Stops counting" else null,
                        ).joinToString(" & ").ifEmpty { null },
                        onToggle = { enabled ->
                            val updated = customGestures.map {
                                if (it.id == gesture.id) it.copy(isEnabled = enabled) else it
                            }
                            scope.launch { app.settings.setCustomGestures(updated) }
                        },
                        onActionChanged = { newAction ->
                            val updated = customGestures.map {
                                if (it.id == gesture.id) it.copy(actionKey = newAction.key) else it
                            }
                            scope.launch { app.settings.setCustomGestures(updated) }
                        },
                        onThresholdChanged = { newThresh ->
                            val updated = customGestures.map {
                                if (it.id == gesture.id) it.copy(threshold = newThresh) else it
                            }
                            scope.launch { app.settings.setCustomGestures(updated) }
                        },
                        onDelete = {
                            val updated = customGestures.filter { it.id != gesture.id }
                            scope.launch { app.settings.setCustomGestures(updated) }
                        },
                        onAddExample = { addExampleTo = gesture },
                        onForgetExamples = {
                            val updated = customGestures.map { if (it.id == gesture.id) it.copy(examples = emptyList()) else it }
                            scope.launch { app.settings.setCustomGestures(updated) }
                        },
                    )
                }
            }

            item { Spacer(modifier = Modifier.height(FlowSpace.s16)) }
        }

        // Bottom CTA
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(FlowSpace.s16)
        ) {
            FlowButton(
                text = "+ Record New Gesture",
                onClick = { showRecorderDialog = true },
                icon = Icons.Rounded.Add,
                style = FlowButtonStyle.Primary,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }

    addExampleTo?.let { target ->
        GestureRecorderDialog(
            app = app,
            source = recordingSource,
            addTo = target,
            onDismiss = { addExampleTo = null },
            onSave = { updatedGesture ->
                val updated = customGestures.map { if (it.id == updatedGesture.id) updatedGesture else it }
                scope.launch { app.settings.setCustomGestures(updated) }
                addExampleTo = null
            }
        )
    }

    if (showRecorderDialog) {
        GestureRecorderDialog(
            app = app,
            source = recordingSource,
            onDismiss = { showRecorderDialog = false },
            onSave = { newGesture ->
                val updated = customGestures + newGesture
                scope.launch { app.settings.setCustomGestures(updated) }
                showRecorderDialog = false
            }
        )
    }
}

/** What a gesture has been taught, in a line: how many recordings it has and how often it has been recognised. */
internal fun gestureTrainingText(g: CustomHeadGesture): String {
    val n = 1 + g.examples.size
    val recordings = if (n == 1) "1 recording" else "$n recordings"
    val used = when (g.matches) {
        0 -> "not used yet"
        1 -> "recognised once"
        else -> "recognised ${g.matches} times"
    }
    return "$recordings · $used"
}

@Composable
private fun CustomGestureItem(
    gesture: CustomHeadGesture,
    /** "Starts counting" etc. when Settings binds this gesture to start or stop a set. */
    binding: String? = null,
    onToggle: (Boolean) -> Unit,
    onActionChanged: (HeadphoneAction) -> Unit,
    onThresholdChanged: (Float) -> Unit,
    onDelete: () -> Unit,
    onAddExample: () -> Unit = {},
    onForgetExamples: () -> Unit = {},
) {
    val c = Flow.colors
    var menuExpanded by remember { mutableStateOf(false) }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .flowCard(FlowRadius.card)
            .padding(FlowSpace.s16)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(FlowSpace.s8)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    Switch(
                        checked = gesture.isEnabled,
                        onCheckedChange = onToggle
                    )
                    Spacer(Modifier.width(FlowSpace.s8))
                    Column {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                app.liftodroid.ui.settings.gestureSensorIcon(gesture.sensor), null,
                                tint = sensorColor(gesture.sensor ?: SensorSourceType.AIRPODS), modifier = Modifier.size(15.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(gesture.name, style = Flow.type.body, color = c.textPrimary)
                        }
                        Text(gestureTrainingText(gesture), style = Flow.type.caption, color = c.textSecondary)
                    }
                }

                IconButton(onClick = onDelete) {
                    Icon(Icons.Rounded.Delete, contentDescription = "Delete", tint = Color(0xFFEF5350))
                }
            }

            // Action Picker Pill
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(if (binding != null) "Action: $binding (set in Settings)" else "Action:", style = Flow.type.caption, color = c.textSecondary)
                if (binding == null) Box {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(FlowRadius.sm))
                            .background(c.accent.copy(alpha = 0.15f))
                            .clickable { menuExpanded = true }
                            .padding(horizontal = FlowSpace.s8, vertical = 6.dp)
                    ) {
                        Text(
                            gesture.action.label,
                            style = Flow.type.caption,
                            fontWeight = FontWeight.SemiBold,
                            color = c.accent
                        )
                    }

                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false },
                        modifier = Modifier.background(c.surfaceRaised)
                    ) {
                        val actions = listOf(
                            HeadphoneAction.LOG_SET,
                            HeadphoneAction.START_SET,
                            HeadphoneAction.STOP_SET,
                            HeadphoneAction.WEIGHT_UP,
                            HeadphoneAction.WEIGHT_DOWN,
                            HeadphoneAction.REP_UP,
                            HeadphoneAction.REP_DOWN,
                            HeadphoneAction.SKIP_REST,
                            HeadphoneAction.ADD_30,
                            HeadphoneAction.SUB_15,
                            HeadphoneAction.UNDO_LAST_SET
                        )
                        actions.forEach { action ->
                            DropdownMenuItem(
                                text = { Text(action.label, color = c.textPrimary) },
                                onClick = {
                                    onActionChanged(action)
                                    menuExpanded = false
                                }
                            )
                        }
                    }
                }
            }

            // Sensitivity slider
            Column {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Sensitivity Threshold", style = Flow.type.caption, color = c.textSecondary)
                    Text("%.2f".format(gesture.threshold), style = Flow.type.caption, color = c.textPrimary)
                }
                Slider(
                    value = gesture.threshold,
                    onValueChange = onThresholdChanged,
                    valueRange = CustomHeadGesture.MIN_THRESHOLD..CustomHeadGesture.MAX_THRESHOLD
                )
                Text(
                    "Lower is stricter. Adding a recording sets this for you from how much your own recordings differ.",
                    style = Flow.type.caption, color = c.textTertiary
                )
            }

            // Training: more recordings of the same gesture make it easier to recognise and harder to trigger by accident.
            Row(horizontalArrangement = Arrangement.spacedBy(FlowSpace.s8), verticalAlignment = Alignment.CenterVertically) {
                FlowButton(
                    text = if (gesture.examples.size >= CustomHeadGesture.MAX_EXAMPLES) "Replace oldest recording" else "Record it again",
                    onClick = onAddExample,
                    icon = Icons.Rounded.Add,
                    style = FlowButtonStyle.Tonal,
                    height = 40.dp
                )
                if (gesture.examples.isNotEmpty()) {
                    TextButton(onClick = onForgetExamples) { Text("Keep only the first", color = c.textSecondary) }
                }
            }
        }
    }
}

@Composable
private fun GestureRecorderDialog(
    app: AppContainer,
    source: SensorSourceType,
    onDismiss: () -> Unit,
    onSave: (CustomHeadGesture) -> Unit,
    /** Set to record one more example of an existing gesture instead of a new one. */
    addTo: CustomHeadGesture? = null,
) {
    val c = Flow.colors
    val scope = rememberCoroutineScope()

    var step by remember { mutableStateOf("PREP") } // PREP, COUNTDOWN, RECORDING, REVIEW
    var countdown by remember { mutableIntStateOf(3) }
    var gestureName by remember { mutableStateOf("") }
    var selectedAction by remember { mutableStateOf(HeadphoneAction.LOG_SET) }
    var actionMenuOpen by remember { mutableStateOf(false) }

    val capturedSamples = remember { mutableStateListOf<HeadMotionSample>() }
    var recordJob by remember { mutableStateOf<Job?>(null) }

    // The sensor, live in 3D, from the countdown on: you see it respond before you start.
    val livePose = remember(source) { MotionPose(source) }

    fun startRecordingCountdown() {
        step = "COUNTDOWN"
        countdown = 3
        capturedSamples.clear()
        livePose.recenter()

        recordJob = scope.launch {
            var recordStartMs = Long.MAX_VALUE
            val stream = launch {
                app.motion.testMotionStream(source)
                    .catch { }
                    .collect { sample ->
                        livePose.feed(sample)
                        if (System.currentTimeMillis() < recordStartMs) return@collect
                        capturedSamples.add(sample)
                        // Capture 2.2 seconds of motion (stillness is automatically trimmed)
                        if (System.currentTimeMillis() - recordStartMs > 2200L) {
                            app.haptics.countStopped()
                            if (gestureName.isBlank()) gestureName = "${sourceNoun(source).replaceFirstChar(Char::uppercase)} gesture #${(1..99).random()}"
                            step = "REVIEW"
                            recordJob?.cancel()
                        }
                    }
            }
            for (i in 3 downTo 1) {
                countdown = i
                app.haptics.countdownTick(1)
                delay(1000)
            }
            step = "RECORDING"
            app.haptics.countStarted()
            recordStartMs = System.currentTimeMillis()
            stream.join()
        }
    }

    AlertDialog(
        onDismissRequest = {
            recordJob?.cancel()
            onDismiss()
        },
        containerColor = c.surfaceRaised,
        title = {
            Text(
                when (step) {
                    "PREP" -> if (addTo != null) "Record \"${addTo.name}\" again" else "Record a ${sourceNoun(source)} gesture"
                    "COUNTDOWN" -> "Get ready…"
                    "RECORDING" -> "Move your ${sourceNoun(source)} now"
                    else -> if (addTo != null) "Add this recording?" else "Review & Bind Action"
                },
                style = Flow.type.headline,
                color = c.textPrimary
            )
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(FlowSpace.s16)
            ) {
                when (step) {
                    "PREP" -> {
                        Text(
                            sourcePrep(source),
                            style = Flow.type.body,
                            color = c.textSecondary
                        )
                    }
                    "COUNTDOWN" -> {
                        MotionView3D(livePose, Modifier.fillMaxWidth().height(200.dp), badge = "$countdown", badgeColor = c.accent)
                    }
                    "RECORDING" -> {
                        MotionView3D(livePose, Modifier.fillMaxWidth().height(200.dp), badge = "Recording", badgeColor = c.danger)
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                    "REVIEW" -> {
                        if (addTo != null) {
                            Text(
                                "This is added to the ${1 + addTo.examples.size} you already have. The gesture is recognised when a movement matches any of them, and its sensitivity is set from how much they differ.",
                                style = Flow.type.body,
                                color = c.textSecondary
                            )
                        } else {
                            OutlinedTextField(
                                value = gestureName,
                                onValueChange = { gestureName = it },
                                label = { Text("Gesture Name") },
                                modifier = Modifier.fillMaxWidth()
                            )

                            // Action selector
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("Bound Action:", style = Flow.type.caption, color = c.textSecondary)
                                Box {
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(FlowRadius.sm))
                                            .background(c.accent.copy(alpha = 0.15f))
                                            .clickable { actionMenuOpen = true }
                                            .padding(horizontal = FlowSpace.s8, vertical = 6.dp)
                                    ) {
                                        Text(
                                            selectedAction.label,
                                            style = Flow.type.caption,
                                            fontWeight = FontWeight.SemiBold,
                                            color = c.accent
                                        )
                                    }

                                    DropdownMenu(
                                        expanded = actionMenuOpen,
                                        onDismissRequest = { actionMenuOpen = false }
                                    ) {
                                        val actions = listOf(
                                            HeadphoneAction.LOG_SET,
                                            HeadphoneAction.START_SET,
                                            HeadphoneAction.STOP_SET,
                                            HeadphoneAction.WEIGHT_UP,
                                            HeadphoneAction.WEIGHT_DOWN,
                                            HeadphoneAction.REP_UP,
                                            HeadphoneAction.REP_DOWN,
                                            HeadphoneAction.SKIP_REST,
                                            HeadphoneAction.ADD_30,
                                            HeadphoneAction.SUB_15
                                        )
                                        actions.forEach { act ->
                                            DropdownMenuItem(
                                                text = { Text(act.label) },
                                                onClick = {
                                                    selectedAction = act
                                                    actionMenuOpen = false
                                                }
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        // The recording, played back in 3D on a loop, trimmed as it will be matched.
                        val template = remember(capturedSamples.size) {
                            if (capturedSamples.isNotEmpty()) CustomHeadGesture.extractTemplate(capturedSamples) else null
                        }
                        MotionReplay3D(capturedSamples.toList(), source, Modifier.fillMaxWidth().height(200.dp))
                        if (template != null) {
                            Text(
                                "The movement itself: ${template.durationMs} ms (the still parts are trimmed off)",
                                style = Flow.type.caption,
                                color = c.textSecondary
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            when (step) {
                "PREP" -> {
                    FlowButton(
                        text = "Start Recording",
                        onClick = { startRecordingCountdown() },
                        style = FlowButtonStyle.Primary
                    )
                }
                "REVIEW" -> {
                    FlowButton(
                        text = if (addTo != null) "Add recording" else "Save Gesture",
                        onClick = {
                            if (addTo != null) {
                                onSave(addTo.withExample(capturedSamples))
                            } else {
                                val fallback = "${sourceNoun(source).replaceFirstChar(Char::uppercase)} gesture"
                                onSave(CustomHeadGesture.record(gestureName.ifBlank { fallback }, selectedAction.key, capturedSamples))
                            }
                        },
                        style = FlowButtonStyle.Primary
                    )
                }
            }
        },
        dismissButton = {
            TextButton(onClick = {
                recordJob?.cancel()
                onDismiss()
            }) {
                Text("Cancel", color = c.textSecondary)
            }
        }
    )
}

// ----------------------------------------------------------------------------------------------- wording

internal fun sourceNoun(s: SensorSourceType): String = when (s) {
    SensorSourceType.AIRPODS -> "head"
    SensorSourceType.BLUETOOTH_LE -> "wrist"
    SensorSourceType.PHONE_IMU -> "phone"
}

private fun sourceTitle(s: SensorSourceType): String = when (s) {
    SensorSourceType.AIRPODS -> "Head gestures, with AirPods"
    SensorSourceType.BLUETOOTH_LE -> "Wrist gestures, with a Garmin watch"
    SensorSourceType.PHONE_IMU -> "Phone gestures, with the phone in your hand"
}

private fun sourceHelp(s: SensorSourceType): String = when (s) {
    SensorSourceType.AIRPODS -> "A look to one side and back, a chin tuck, a head tilt: anything you wouldn't do mid-rep. It is only looked for on your AirPods."
    SensorSourceType.BLUETOOTH_LE -> "A wrist flick, a twist, a tap on the bar: wear the watch as you do in the gym. It is only looked for on the watch."
    SensorSourceType.PHONE_IMU -> "A flick, a twist or a tilt of the phone in your hand. During a workout the phone is listened to only while a phone gesture is switched on."
}

private fun sourcePrep(s: SensorSourceType): String = when (s) {
    SensorSourceType.AIRPODS -> "Put your AirPods in and stand as you do between sets. After a 3-second countdown, make the movement once, then hold still."
    SensorSourceType.BLUETOOTH_LE -> "Wear the watch on your wrist. After a 3-second countdown, make the movement once (a flick, a twist, a raise), then hold still."
    SensorSourceType.PHONE_IMU -> "Hold the phone as you would in the gym. After a 3-second countdown, make the movement once, then hold still."
}

/** [samples] played back in 3D on a loop, at the speed they were recorded. */
@Composable
internal fun MotionReplay3D(samples: List<HeadMotionSample>, source: SensorSourceType, modifier: Modifier = Modifier) {
    val pose = remember(samples, source) { MotionPose(source) }
    LaunchedEffect(samples) {
        if (samples.size < 2) return@LaunchedEffect
        while (true) {
            pose.recenter()
            pose.feed(samples.first())
            for (i in 1 until samples.size) {
                delay((samples[i].timestampMs - samples[i - 1].timestampMs).coerceIn(1L, 200L))
                pose.feed(samples[i])
            }
            delay(700)
        }
    }
    MotionView3D(pose, modifier, badge = "Replay")
}
