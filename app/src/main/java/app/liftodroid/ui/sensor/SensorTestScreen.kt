package app.liftodroid.ui.sensor

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.DirectionsRun
import androidx.compose.material.icons.rounded.FitnessCenter
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Watch
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import app.liftodroid.sensor.garmin.DiscoveredGarminDevice
import app.liftodroid.sensor.garmin.GarminBleScanner
import app.liftodroid.sensor.garmin.GarminConnectionState
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.core.content.ContextCompat
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.liftodroid.AppContainer
import app.liftodroid.sensor.engine.GestureEvent
import app.liftodroid.sensor.engine.HeadGestureDetector
import app.liftodroid.sensor.engine.MotionAxis
import app.liftodroid.sensor.engine.MotionPose
import app.liftodroid.sensor.gesture.CustomGestureDetector
import app.liftodroid.sensor.engine.RepSensitivity
import app.liftodroid.sensor.engine.SignalProbe
import app.liftodroid.sensor.engine.VelocityPoint
import app.liftodroid.sensor.model.BodyLocation
import app.liftodroid.sensor.model.ExerciseSensorRule
import app.liftodroid.sensor.model.HeadMotionSample
import app.liftodroid.sensor.model.SensorSourceType
import app.liftodroid.ui.components.FlowButton
import app.liftodroid.ui.components.FlowButtonStyle
import app.liftodroid.ui.components.FlowSegmented
import app.liftodroid.ui.components.flowCard
import app.liftodroid.ui.theme.Flow
import app.liftodroid.ui.theme.FlowRadius
import app.liftodroid.ui.theme.FlowSpace
import app.liftodroid.ui.theme.FlowTargets
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.sqrt

@Composable
fun SensorTestScreen(
    app: AppContainer,
    onClose: () -> Unit,
) {
    val c = Flow.colors
    val scope = rememberCoroutineScope()
    val motionManager = app.motion

    var gestureStudioOpen by remember { mutableStateOf(false) }
    var garminScanJob by remember { mutableStateOf<Job?>(null) }

    // Only one app connection to the AirPods can be open: the workout's live tracker steps aside while this screen is.
    androidx.compose.runtime.DisposableEffect(Unit) {
        app.tracker.holdOff.value = true
        onDispose {
            app.tracker.holdOff.value = false
            garminScanJob?.cancel()
        }
    }

    if (gestureStudioOpen) {
        CustomGesturesScreen(app = app, onClose = { gestureStudioOpen = false })
        return
    }

    // Head-gesture test: the same detector the workout uses, with the lifter's own settings.
    val headphone by app.settings.prefs.collectAsStateWithLifecycle(initialValue = null)
    val gestureDetector = remember { HeadGestureDetector() }
    androidx.compose.runtime.LaunchedEffect(headphone?.headphone?.gestureStrength, headphone?.headphone?.gestureSensitivity) {
        headphone?.headphone?.let {
            gestureDetector.strength = it.gestureStrength
            gestureDetector.sensitivity = it.gestureSensitivity
        }
    }
    // What a recognised gesture was called, and when: flashed over the 3D view.
    var recognised by remember { mutableStateOf<String?>(null) }
    var recognisedAt by remember { mutableStateOf(0L) }
    val customDetector = remember { CustomGestureDetector() }

    // Active diagnostic source
    var selectedSource by remember { mutableStateOf(SensorSourceType.AIRPODS) }
    var livePose by remember { mutableStateOf(MotionPose(SensorSourceType.AIRPODS)) }
    var isStreaming by remember { mutableStateOf(false) }

    // Body location assignment state
    val airpodsLoc by motionManager.airpodsLocation.collectAsStateWithLifecycle()
    val phoneLoc by motionManager.phoneLocation.collectAsStateWithLifecycle()
    val airpodsDiag by motionManager.airpodsDiagnostics.collectAsStateWithLifecycle()
    val airpodsPkts by motionManager.airpodsPacketCount.collectAsStateWithLifecycle()

    val garminConnState by motionManager.garminDriver.connectionState.collectAsStateWithLifecycle()
    val garminHr by motionManager.liveHeartRate.collectAsStateWithLifecycle()
    var discoveredGarminDevices by remember { mutableStateOf<List<DiscoveredGarminDevice>>(emptyList()) }
    var isScanningGarmin by remember { mutableStateOf(false) }

    // Live sensor values
    var latestSample by remember { mutableStateOf<HeadMotionSample?>(null) }
    var peakVertAccel by remember { mutableFloatStateOf(0f) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    // The same three signals, and the same rep counting, the workout tracker uses on this sensor.
    val probe = remember { SignalProbe() }
    var traces by remember { mutableStateOf<Map<MotionAxis, List<VelocityPoint>>>(emptyMap()) }
    var testReps by remember { mutableStateOf<Map<MotionAxis, Int>>(emptyMap()) }
    val repStrictness = headphone?.headphone?.repSensitivity?.strictness ?: 1f

    // Stream job management
    var streamJob by remember { mutableStateOf<Job?>(null) }

    fun startStream() {
        streamJob?.cancel()
        errorMessage = null
        probe.reset()
        testReps = emptyMap()
        traces = emptyMap()
        peakVertAccel = 0f
        isStreaming = true
        val pose = MotionPose(selectedSource).also { livePose = it }
        customDetector.gestures = headphone?.customGestures.orEmpty().filter { it.isEnabled && it.recognisedOn(selectedSource) }
        customDetector.reset()
        gestureDetector.reset()

        streamJob = scope.launch {
            motionManager.testMotionStream(selectedSource)
                .catch { e ->
                    errorMessage = e.message ?: "Sensor connection error"
                    isStreaming = false
                }
                .collect { sample ->
                    latestSample = sample
                    pose.feed(sample)
                    val built = if (selectedSource == SensorSourceType.AIRPODS) gestureDetector.process(sample)?.gesture?.label else null
                    val custom = customDetector.process(sample)?.name
                    (custom ?: built)?.let { recognised = it; recognisedAt = System.currentTimeMillis() }
                    val vertAbs = abs(sample.verticalAccel)
                    if (vertAbs > peakVertAccel) peakVertAccel = vertAbs

                    probe.feed(sample)
                    traces = MotionAxis.entries.associateWith(probe::trace)
                    testReps = MotionAxis.entries.associateWith { probe.reps(it, repStrictness) }
                }
        }
    }

    fun stopStream() {
        streamJob?.cancel()
        streamJob = null
        isStreaming = false
    }

    val context = LocalContext.current

    fun startGarminScan() {
        garminScanJob?.cancel()
        isScanningGarmin = true
        val bluetoothManager = context.getSystemService(android.content.Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val adapter = bluetoothManager?.adapter
        garminScanJob = scope.launch {
            GarminBleScanner.scan(adapter)
                .catch { isScanningGarmin = false }
                .collect { list ->
                    discoveredGarminDevices = list
                }
        }
    }

    fun stopGarminScan() {
        garminScanJob?.cancel()
        garminScanJob = null
        isScanningGarmin = false
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            startStream()
        } else {
            errorMessage = "Bluetooth permission is required to connect to AirPods."
            isStreaming = false
        }
    }

    fun onToggleStream() {
        if (isStreaming) {
            stopStream()
        } else {
            if (selectedSource == SensorSourceType.AIRPODS && Build.VERSION.SDK_INT >= 31) {
                val hasPerm = ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.BLUETOOTH_CONNECT
                ) == PackageManager.PERMISSION_GRANTED
                if (!hasPerm) {
                    permissionLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT)
                    return
                }
            }
            startStream()
        }
    }

    DisposableEffect(selectedSource) {
        onDispose {
            streamJob?.cancel()
        }
    }

    val currentLocation = if (selectedSource == SensorSourceType.AIRPODS) airpodsLoc else phoneLoc

    Column(
        Modifier
            .fillMaxSize()
            .background(c.bgBase)
            .statusBarsPadding()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = FlowSpace.screenMargin)
            .padding(bottom = FlowSpace.s24),
        verticalArrangement = Arrangement.spacedBy(FlowSpace.s12),
    ) {
        // Top Bar
        Row(
            Modifier
                .fillMaxWidth()
                .padding(vertical = FlowSpace.s8),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = { stopStream(); onClose() }) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back", tint = c.textPrimary)
            }
            Column(Modifier.weight(1f)) {
                Text("Sensors & live signal", style = Flow.type.titleLg, color = c.textPrimary)
                Text("Connect a sensor, see what it sends, and try the rep counter", style = Flow.type.caption, color = c.textSecondary)
            }
        }

        // Sensor Hardware Source Selector
        SectionHeader("Sensor")
        Column(Modifier.fillMaxWidth().flowCard(FlowRadius.card).padding(FlowSpace.s16), verticalArrangement = Arrangement.spacedBy(FlowSpace.s12)) {
            FlowSegmented(
                options = listOf(
                    SensorSourceType.AIRPODS to "AirPods",
                    SensorSourceType.PHONE_IMU to "Phone IMU",
                    SensorSourceType.BLUETOOTH_LE to "Garmin BLE",
                ),
                selected = selectedSource,
                onSelect = {
                    stopStream()
                    selectedSource = it
                    if (it == SensorSourceType.BLUETOOTH_LE) {
                        motionManager.phoneLocation.value = BodyLocation.WRIST
                        scope.launch { app.settings.setPhoneLocation(BodyLocation.WRIST.id) }
                    }
                },
            )
            Text(
                when (selectedSource) {
                    SensorSourceType.AIRPODS -> "Reads orientation registers and vertical acceleration from connected AirPods via Bluetooth Classic L2CAP."
                    SensorSourceType.PHONE_IMU -> "Reads internal hardware accelerometer and orientation sensors. Great for testing movement without earbuds."
                    SensorSourceType.BLUETOOTH_LE -> "Connects directly to Garmin Venu 2 over Bluetooth Low Energy to stream wrist accelerometer and live heart rate."
                },
                style = Flow.type.caption, color = c.textSecondary,
            )

            // Custom gestures shortcut
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(FlowRadius.sm))
                    .background(c.accent.copy(alpha = 0.12f))
                    .clickable { gestureStudioOpen = true }
                    .padding(horizontal = FlowSpace.s12, vertical = FlowSpace.s8),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.AutoAwesome, contentDescription = null, tint = c.accent, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(FlowSpace.s8))
                    Text("Custom gestures", style = Flow.type.body, color = c.accent)
                }
                Text("Open", style = Flow.type.caption, color = c.accent)
            }
        }

        // Garmin BLE Watch Connection card (shown when Garmin is selected)
        if (selectedSource == SensorSourceType.BLUETOOTH_LE) {
            SectionHeader("Garmin Watch Connection")
            Column(Modifier.fillMaxWidth().flowCard(FlowRadius.card).padding(FlowSpace.s16), verticalArrangement = Arrangement.spacedBy(FlowSpace.s12)) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            when (val st = garminConnState) {
                                is GarminConnectionState.Connected -> st.deviceName
                                GarminConnectionState.Connecting -> "Connecting to watch..."
                                GarminConnectionState.Handshake -> "Negotiating GFDI protocol..."
                                is GarminConnectionState.Error -> "Connection error"
                                GarminConnectionState.Disconnected -> "Garmin Watch (BLE)"
                            },
                            style = Flow.type.bodyLg,
                            color = c.textPrimary
                        )
                        Text(
                            when (val st = garminConnState) {
                                is GarminConnectionState.Connected -> "Model: ${st.model ?: "Garmin"} · Firmware: ${st.firmware ?: "Active"}"
                                is GarminConnectionState.Error -> st.message
                                else -> "Compatible with Garmin Venu 2, Fenix, Forerunner, and Vivo series"
                            },
                            style = Flow.type.caption,
                            color = if (garminConnState is GarminConnectionState.Connected) c.accent else c.textTertiary
                        )
                    }

                    if (garminConnState is GarminConnectionState.Connected) {
                        FlowButton(
                            text = "Disconnect",
                            onClick = { motionManager.garminDriver.disconnect() },
                            style = FlowButtonStyle.Tonal,
                            height = FlowTargets.min
                        )
                    } else {
                        FlowButton(
                            text = if (isScanningGarmin) "Stop" else "Scan",
                            icon = Icons.Rounded.Bluetooth,
                            onClick = {
                                if (isScanningGarmin) stopGarminScan() else startGarminScan()
                            },
                            style = if (isScanningGarmin) FlowButtonStyle.Tonal else FlowButtonStyle.Primary,
                            height = FlowTargets.min
                        )
                    }
                }

                // Heart rate pill if available
                if (garminHr != null) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(FlowRadius.sm))
                            .background(Color(0xFFEF5350).copy(alpha = 0.15f))
                            .padding(horizontal = FlowSpace.s12, vertical = FlowSpace.s8),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Rounded.Favorite, contentDescription = null, tint = Color(0xFFEF5350), modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(FlowSpace.s8))
                        Text(
                            "Live Heart Rate: ${garminHr!!.bpm} bpm" + (garminHr!!.restingBpm?.let { " (Resting $it)" } ?: ""),
                            style = Flow.type.body,
                            color = Color(0xFFEF5350)
                        )
                    }
                }

                // Discovered Garmin Devices list
                if (garminConnState !is GarminConnectionState.Connected && discoveredGarminDevices.isNotEmpty()) {
                    Text("Found Devices:", style = Flow.type.caption, color = c.textSecondary)
                    discoveredGarminDevices.forEach { dev ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(FlowRadius.sm))
                                .background(c.surfaceRaised)
                                .padding(FlowSpace.s12),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(dev.name, style = Flow.type.body, color = c.textPrimary)
                                Text("${dev.address} · RSSI: ${dev.rssi} dBm", style = Flow.type.caption, color = c.textTertiary)
                            }
                            FlowButton(
                                text = "Connect",
                                onClick = {
                                    stopGarminScan()
                                    motionManager.garminDriver.connect(dev.device)
                                    scope.launch {
                                        app.settings.setGarminDevice(dev.address, dev.name)
                                    }
                                },
                                style = FlowButtonStyle.Primary,
                                height = FlowTargets.min
                            )
                        }
                    }
                }
            }
        }

        // Body Placement / Limb Assignment
        SectionHeader("Where it is worn")
        Column(Modifier.fillMaxWidth().flowCard(FlowRadius.card).padding(FlowSpace.s16), verticalArrangement = Arrangement.spacedBy(FlowSpace.s12)) {
            Text(
                "Assign where this sensor is worn so LiftoDroid routes exercise data appropriately:",
                style = Flow.type.caption, color = c.textSecondary,
            )

            FlowSegmented(
                options = listOf(
                    BodyLocation.EARS to "Ears",
                    BodyLocation.WRIST to "Wrist",
                    BodyLocation.ANKLE to "Ankle",
                    BodyLocation.BARBELL to "Barbell",
                ),
                selected = currentLocation,
                onSelect = { newLoc ->
                    scope.launch {
                        if (selectedSource == SensorSourceType.AIRPODS) {
                            motionManager.airpodsLocation.value = newLoc
                            app.settings.setAirpodsLocation(newLoc.id)
                        } else {
                            motionManager.phoneLocation.value = newLoc
                            app.settings.setPhoneLocation(newLoc.id)
                        }
                    }
                },
            )

            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(FlowSpace.s8)) {
                Icon(
                    when (currentLocation) {
                        BodyLocation.EARS -> Icons.Rounded.Headphones
                        BodyLocation.WRIST -> Icons.Rounded.Watch
                        BodyLocation.ANKLE -> Icons.Rounded.DirectionsRun
                        BodyLocation.BARBELL -> Icons.Rounded.FitnessCenter
                    },
                    contentDescription = null,
                    tint = c.accent,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    "${currentLocation.label}: ${currentLocation.description}",
                    style = Flow.type.caption,
                    color = c.textPrimary,
                )
            }
        }

        // Live Accelerometer Diagnostics
        SectionHeader("Live signal")
        Column(Modifier.fillMaxWidth().flowCard(FlowRadius.card).padding(FlowSpace.s16), verticalArrangement = Arrangement.spacedBy(FlowSpace.s12)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Text("What the sensor is sending", style = Flow.type.bodyLg, color = c.textPrimary)
                    Text(
                        if (isStreaming) "Streaming live" else "Stream paused",
                        style = Flow.type.caption,
                        color = if (isStreaming) c.accent else c.textTertiary,
                    )
                }

                FlowButton(
                    text = if (isStreaming) "Stop" else "Start Test",
                    onClick = { onToggleStream() },
                    icon = if (isStreaming) Icons.Rounded.Stop else Icons.Rounded.PlayArrow,
                    style = if (isStreaming) FlowButtonStyle.Tonal else FlowButtonStyle.Primary,
                    height = FlowTargets.min,
                )
            }

            if (selectedSource == SensorSourceType.AIRPODS && isStreaming) {
                Text(
                    text = airpodsDiag,
                    style = Flow.type.caption,
                    color = if (airpodsPkts > 0) c.accent else c.textTertiary,
                )
                if (airpodsPkts == 0) {
                    Text(
                        text = "💡 Tip: Make sure at least one AirPod is placed in your ear. Apple firmware suspends IMU telemetry while earbuds are resting in the case or on a table.",
                        style = Flow.type.caption,
                        color = c.textSecondary,
                    )
                }
            }

            if (errorMessage != null) {
                Text(
                    errorMessage ?: "",
                    style = Flow.type.caption,
                    color = c.danger,
                    modifier = Modifier.padding(top = FlowSpace.s4),
                )
            }

            val s = latestSample
            val vert = s?.verticalAccel ?: 0f
            val pitch = s?.pitchDeg ?: 0f
            val yaw = s?.yawDeg ?: 0f
            val roll = s?.rollDeg ?: 0f
            val mag = if (s != null) sqrt(s.accelX * s.accelX + s.accelY * s.accelY + s.accelZ * s.accelZ) else 0f

            // The sensor itself, moving live in 3D.
            MotionPreview(livePose, isStreaming, recognised, recognisedAt, selectedSource)

            // Vertical Acceleration Level Bar
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Vertical Accel (g)", style = Flow.type.caption, color = c.textSecondary)
                    Text(
                        "${"%+.2f".format(vert)} g (Peak: ${"%.2f".format(peakVertAccel)})",
                        style = Flow.type.caption,
                        fontFamily = FontFamily.Monospace,
                        color = c.textPrimary,
                    )
                }
                val normalizedLevel = (abs(vert) / 1.5f).coerceIn(0f, 1f)
                LinearProgressIndicator(
                    progress = { normalizedLevel },
                    modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)),
                    color = if (normalizedLevel > 0.4f) c.accent else c.textTertiary,
                    trackColor = c.accent.copy(alpha = 0.15f),
                )
            }

            // Tilt & Rotation Readouts
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(FlowSpace.s8)) {
                SensorMetricTile("Pitch", "${pitch.toInt()}°", Modifier.weight(1f))
                SensorMetricTile("Yaw", "${yaw.toInt()}°", Modifier.weight(1f))
                SensorMetricTile("Roll", "${roll.toInt()}°", Modifier.weight(1f))
                SensorMetricTile("Magnitude", "${"%.2f".format(mag)}g", Modifier.weight(1.2f))
            }

            // What the rep counter listens to: the last eight seconds of each signal.
            val laneColor = if (selectedSource == SensorSourceType.BLUETOOTH_LE) WristColor else c.accent
            MotionAxis.entries.forEach { axis -> SignalLane(axis, traces[axis].orEmpty(), laneColor) }

        }

        // Rep counter test
        SectionHeader("Rep counter test")
        Column(Modifier.fillMaxWidth().flowCard(FlowRadius.card).padding(FlowSpace.s16), verticalArrangement = Arrangement.spacedBy(FlowSpace.s12)) {
            Text(
                "Start the live signal, then do a few reps of any lift. Each signal counts on its own, exactly as in a workout, so you can see which one this sensor picks the movement up on. In a workout the counter learns that for you from the sets you log.",
                style = Flow.type.caption, color = c.textSecondary,
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(FlowSpace.s8)) {
                MotionAxis.entries.forEach { axis ->
                    val n = testReps[axis] ?: 0
                    SensorMetricTile(axisWords(axis).replaceFirstChar(Char::uppercase), "$n", Modifier.weight(1f), highlight = n > 0 && n == testReps.values.maxOrNull())
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Sensitivity: ${(headphone?.headphone?.repSensitivity ?: RepSensitivity.NORMAL).label.lowercase()} (change it in Settings)",
                    style = Flow.type.caption, color = c.textTertiary, modifier = Modifier.weight(1f),
                )
                FlowButton(
                    text = "Reset",
                    onClick = {
                        probe.resetCounts()
                        testReps = emptyMap()
                        peakVertAccel = 0f
                    },
                    icon = Icons.Rounded.Refresh,
                    style = FlowButtonStyle.Tonal,
                    height = FlowTargets.min,
                )
            }
        }
    }
}

/** One signal's last few seconds, in its own scale, with its name and current value. */
@Composable
private fun SignalLane(axis: MotionAxis, points: List<VelocityPoint>, color: Color) {
    val c = Flow.colors
    val last = points.lastOrNull()?.v ?: 0f
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(axisWords(axis).replaceFirstChar(Char::uppercase), style = Flow.type.caption, color = c.textSecondary)
            Text(
                axisValue(axis, last, signed = true),
                style = Flow.type.caption, fontFamily = FontFamily.Monospace, color = c.textPrimary,
            )
        }
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(44.dp)
                .clip(RoundedCornerShape(10.dp))
                .background(c.bgBase.copy(alpha = 0.5f))
                .semantics { contentDescription = "${axisWords(axis)} signal" },
        ) {
            val mid = size.height / 2f
            drawLine(c.textTertiary.copy(alpha = 0.35f), androidx.compose.ui.geometry.Offset(0f, mid), androidx.compose.ui.geometry.Offset(size.width, mid), 1.dp.toPx())
            if (points.size < 2) return@Canvas
            val right = points.last().tMs
            val left = right - GRAPH_WINDOW_MS
            val shown = points.filter { it.tMs >= left }
            if (shown.size < 2) return@Canvas
            val floor = graphFloor(axis)
            val scale = maxOf(floor, shown.maxOf { abs(it.v) } * 1.2f)
            fun x(t: Long) = (t - left).toFloat() / GRAPH_WINDOW_MS * size.width
            fun y(v: Float) = mid - (v / scale).coerceIn(-1f, 1f) * (mid - 4.dp.toPx())
            val path = androidx.compose.ui.graphics.Path().apply {
                moveTo(x(shown[0].tMs), y(shown[0].v))
                for (i in 1 until shown.size) lineTo(x(shown[i].tMs), y(shown[i].v))
            }
            drawPath(path, color, style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round))
        }
    }
}

@Composable
private fun SensorMetricTile(label: String, value: String, modifier: Modifier = Modifier, highlight: Boolean = false) {
    val c = Flow.colors
    Column(
        modifier
            .clip(FlowRadius.card)
            .background(if (highlight) c.accent.copy(alpha = 0.16f) else c.surfaceRaised)
            .padding(vertical = FlowSpace.s8, horizontal = FlowSpace.s8),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(label, style = Flow.type.caption, color = c.textTertiary)
        Text(value, style = Flow.type.label, color = if (highlight) c.accent else c.textPrimary, fontFamily = FontFamily.Monospace)
    }
}

@Composable
private fun SectionHeader(title: String) {
    Text(
        title.uppercase(),
        style = Flow.type.caption,
        color = Flow.colors.textSecondary,
        modifier = Modifier.padding(top = FlowSpace.s8, start = 4.dp),
    )
}

/**
 * The sensor drawn in 3D as it moves, with the path its tip has traced; any gesture recognised on it (nod, shake, or
 * one of your custom gestures for this sensor) flashes over the top. Recenter takes the current pose as neutral.
 */
@Composable
private fun MotionPreview(pose: MotionPose, streaming: Boolean, recognised: String?, at: Long, source: SensorSourceType) {
    val c = Flow.colors
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    androidx.compose.runtime.LaunchedEffect(at) {
        while (true) { now = System.currentTimeMillis(); kotlinx.coroutines.delay(200) }
    }
    val fresh = recognised != null && now - at < 1600
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Live in 3D", style = Flow.type.headline, color = c.textPrimary)
                Text(
                    if (streaming) "The line follows where your ${sourceNoun(source)} points; the arrow is up/down acceleration."
                    else "Start the live signal to see your ${sourceNoun(source)} move.",
                    style = Flow.type.caption, color = c.textSecondary,
                )
            }
            if (streaming) {
                androidx.compose.material3.TextButton(onClick = { pose.recenter() }) { Text("Recenter", color = c.accent) }
            }
        }
        MotionView3D(
            pose,
            Modifier.fillMaxWidth().height(260.dp),
            badge = if (fresh) "$recognised recognised" else null,
        )
    }
}
