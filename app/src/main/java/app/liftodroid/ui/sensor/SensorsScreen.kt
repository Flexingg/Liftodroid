package app.liftodroid.ui.sensor

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Headphones
import androidx.compose.material.icons.rounded.PriorityHigh
import androidx.compose.material.icons.rounded.Watch
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.liftodroid.AppContainer
import app.liftodroid.sensor.garmin.DiscoveredGarminDevice
import app.liftodroid.sensor.garmin.GarminBleScanner
import app.liftodroid.sensor.garmin.GarminConnectionState
import app.liftodroid.sensor.hub.HeadDevices
import app.liftodroid.sensor.hub.PairedDevice
import app.liftodroid.sensor.hub.SensorCheck
import app.liftodroid.sensor.hub.SensorFix
import app.liftodroid.sensor.hub.SensorHealth
import app.liftodroid.sensor.hub.SensorSnapshot
import app.liftodroid.sensor.hub.WatchLink
import app.liftodroid.sensor.model.CountSensor
import app.liftodroid.sensor.model.GestureSensor
import app.liftodroid.sensor.model.SensorSourceType
import app.liftodroid.ui.components.FlowButton
import app.liftodroid.ui.components.FlowButtonStyle
import app.liftodroid.ui.components.FlowSegmented
import app.liftodroid.ui.components.flowCard
import app.liftodroid.ui.components.flowPressable
import app.liftodroid.ui.theme.Flow
import app.liftodroid.ui.theme.FlowRadius
import app.liftodroid.ui.theme.FlowSpace
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** A watch seen nearby while scanning. */
data class FoundWatch(val name: String, val address: String, val rssi: Int)

/** The AirPods check: streaming a few seconds of head motion to prove the link works end to end. */
sealed interface HeadTest {
    data object Idle : HeadTest
    data class Running(val samples: Int) : HeadTest
    data class Passed(val samples: Int) : HeadTest
    data class Failed(val message: String) : HeadTest
}

data class SensorsUi(
    val snapshot: SensorSnapshot,
    /** Every paired device that could be the head sensor. */
    val earbuds: List<PairedDevice> = emptyList(),
    /** The address the lifter chose, or null for automatic. */
    val chosenHead: String? = null,
    val watchState: GarminConnectionState = GarminConnectionState.Disconnected,
    val watchSaved: String? = null,
    val scanning: Boolean = false,
    val found: List<FoundWatch> = emptyList(),
    val headTest: HeadTest = HeadTest.Idle,
) {
    val checks: List<SensorCheck> get() = SensorHealth.checklist(snapshot)
}

class SensorsActions(
    val close: () -> Unit = {},
    val fix: (SensorFix) -> Unit = {},
    val chooseHead: (PairedDevice?) -> Unit = {},
    val testHead: () -> Unit = {},
    val openBluetoothSettings: () -> Unit = {},
    val toggleScan: () -> Unit = {},
    val connectWatch: (FoundWatch) -> Unit = {},
    val reconnectWatch: () -> Unit = {},
    val disconnectWatch: () -> Unit = {},
    val forgetWatch: () -> Unit = {},
    val setGestures: (GestureSensor) -> Unit = {},
    val setCounting: (CountSensor) -> Unit = {},
    val openLiveSignal: () -> Unit = {},
)

/**
 * Sensors: what's connected, what isn't and the one tap that fixes it; which earbuds are "the AirPods"; finding and
 * connecting a Garmin watch; and which sensor takes gestures and which counts reps.
 */
@Composable
fun SensorsScreen(app: AppContainer, onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs by app.settings.prefs.collectAsStateWithLifecycle(initialValue = null)
    val watchState by app.motion.garminDriver.connectionState.collectAsStateWithLifecycle()
    var liveSignal by remember { mutableStateOf(false) }
    var tick by remember { mutableIntStateOf(0) }
    var scanJob by remember { mutableStateOf<Job?>(null) }
    var found by remember { mutableStateOf<List<DiscoveredGarminDevice>>(emptyList()) }
    var headTest by remember { mutableStateOf<HeadTest>(HeadTest.Idle) }

    // Paired devices and Bluetooth state change outside the app (the lifter pops into Settings): look again often.
    LaunchedEffect(Unit) { while (true) { delay(2000); tick++ } }
    DisposableEffect(Unit) { onDispose { scanJob?.cancel(); app.tracker.holdOff.value = false } }

    val permissions = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        app.tracker.permissionVersion.value++
        tick++
    }
    fun askPermissions() = permissions.launch(bluetoothPermissions())

    if (liveSignal) {
        SensorTestScreen(app = app, onClose = { liveSignal = false })
        return
    }
    BackHandler(onBack = onClose)

    val p = prefs ?: return
    val h = p.headphone
    val btOn = remember(tick) { bluetoothOn(context) }
    val permitted = remember(tick) { hasBluetoothPermission(context) }
    var paired by remember { mutableStateOf<List<PairedDevice>>(emptyList()) }
    LaunchedEffect(permitted, tick) {
        paired = if (permitted) {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                app.motion.pairedDevices().map { it.second }
            }
        } else {
            emptyList()
        }
    }
    val head = HeadDevices.pick(paired, p.headDeviceAddress)
    val watchLink = when {
        watchState is GarminConnectionState.Connected -> WatchLink.CONNECTED
        watchState is GarminConnectionState.Connecting || watchState is GarminConnectionState.Handshake -> WatchLink.CONNECTING
        p.garminDeviceAddress.isNullOrBlank() -> WatchLink.NONE_SAVED
        watchState is GarminConnectionState.Error -> WatchLink.ERROR
        else -> WatchLink.DISCONNECTED
    }
    val ui = SensorsUi(
        snapshot = SensorSnapshot(
            bluetoothOn = btOn, permission = permitted, trackingOn = h.airpodsMotionTracking,
            head = head, headCandidates = HeadDevices.candidates(paired).size, headChosen = p.headDeviceAddress != null && head?.address == p.headDeviceAddress,
            watch = watchLink, watchName = p.garminDeviceName ?: (watchState as? GarminConnectionState.Connected)?.deviceName,
            watchError = (watchState as? GarminConnectionState.Error)?.message,
            gestures = h.gestureSensor, counting = h.countSensor,
        ),
        earbuds = HeadDevices.candidates(paired),
        chosenHead = p.headDeviceAddress,
        watchState = watchState,
        watchSaved = p.garminDeviceName ?: p.garminDeviceAddress,
        scanning = scanJob?.isActive == true,
        found = found.map { FoundWatch(it.name, it.address, it.rssi) },
        headTest = headTest,
    )

    fun openBtSettings() = runCatching { context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }

    fun startScan() {
        if (!permitted || (Build.VERSION.SDK_INT < 31 && !granted(context, Manifest.permission.ACCESS_FINE_LOCATION))) { askPermissions(); return }
        scanJob?.cancel()
        found = emptyList()
        scanJob = scope.launch {
            val adapter = (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter
            // A scan drains the battery; stop by itself after 30 seconds.
            withTimeoutOrNull(30_000) { GarminBleScanner.scan(adapter).catch { }.collect { found = it } }
            scanJob = null
            tick++
        }
        tick++
    }

    val actions = SensorsActions(
        close = onClose,
        fix = { f ->
            when (f) {
                SensorFix.TURN_ON_BLUETOOTH -> if (!permitted) askPermissions() else runCatching {
                    context.startActivity(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }.onFailure { openBtSettings() }
                SensorFix.ALLOW_BLUETOOTH -> askPermissions()
                SensorFix.TURN_ON_TRACKING -> scope.launch { app.settings.setHeadphone(h.copy(airpodsMotionTracking = true)) }
                SensorFix.PAIR_EARBUDS, SensorFix.CONNECT_EARBUDS -> openBtSettings()
                SensorFix.CHOOSE_EARBUDS -> ui.earbuds.firstOrNull()?.let { d -> scope.launch { app.settings.setHeadDevice(d.address, d.name) } }
                SensorFix.FIND_WATCH -> startScan()
                SensorFix.RECONNECT_WATCH -> p.garminDeviceAddress?.let { a -> app.motion.garminDriver.disconnect(); app.motion.garminDriver.connectAddress(a) }
            }
            tick++
        },
        chooseHead = { d -> scope.launch { app.settings.setHeadDevice(d?.address, d?.name) } },
        testHead = {
            if (!permitted) { askPermissions(); return@SensorsActions }
            scope.launch {
                // Only one app connection to the AirPods can be open: the workout's tracker steps aside meanwhile.
                app.tracker.holdOff.value = true
                headTest = HeadTest.Running(0)
                var n = 0
                var error: String? = null
                withTimeoutOrNull(8_000) {
                    app.motion.testMotionStream(SensorSourceType.AIRPODS)
                        .catch { e -> error = e.message ?: "Couldn't connect." }
                        .takeWhile { n < 75 }
                        .collect { n++; if (n % 5 == 0) headTest = HeadTest.Running(n) }
                }
                app.tracker.holdOff.value = false
                headTest = when {
                    n >= 25 -> HeadTest.Passed(n)
                    error != null -> HeadTest.Failed(error!!)
                    n > 0 -> HeadTest.Failed("Only $n motion readings in 8 seconds. Take them out and put them back in, then test again.")
                    else -> HeadTest.Failed("Connected, but no motion came through. Only AirPods with motion sensors (3rd gen, Pro, Max) send it.")
                }
            }
        },
        openBluetoothSettings = { openBtSettings() },
        toggleScan = { if (scanJob?.isActive == true) { scanJob?.cancel(); scanJob = null; tick++ } else startScan() },
        connectWatch = { w ->
            found.firstOrNull { it.address == w.address }?.let { d ->
                scanJob?.cancel(); scanJob = null
                app.motion.garminDriver.disconnect()
                app.motion.garminDriver.connect(d.device)
                scope.launch { app.settings.setGarminDevice(d.address, d.name) }
            }
        },
        reconnectWatch = { p.garminDeviceAddress?.let { a -> app.motion.garminDriver.disconnect(); app.motion.garminDriver.connectAddress(a) } },
        disconnectWatch = { app.motion.garminDriver.disconnect() },
        forgetWatch = { app.motion.garminDriver.disconnect(); scope.launch { app.settings.setGarminDevice(null, null) } },
        setGestures = { g -> scope.launch { app.settings.setHeadphone(h.copy(gestureSensor = g)) } },
        setCounting = { s -> scope.launch { app.settings.setHeadphone(h.copy(countSensor = s)) } },
        openLiveSignal = { liveSignal = true },
    )
    SensorsContent(ui, actions)
}

private fun granted(context: Context, permission: String) =
    ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

private fun bluetoothPermissions(): Array<String> =
    if (Build.VERSION.SDK_INT >= 31) arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN)
    else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)

/** Connect (to stream) and scan (to find a watch) on Android 12+; nothing to ask for before that. */
private fun hasBluetoothPermission(context: Context): Boolean =
    Build.VERSION.SDK_INT < 31 ||
        (granted(context, Manifest.permission.BLUETOOTH_CONNECT) && granted(context, Manifest.permission.BLUETOOTH_SCAN))

private fun bluetoothOn(context: Context): Boolean =
    runCatching { (context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter?.isEnabled == true }.getOrDefault(false)

// ------------------------------------------------------------------------------------------------ content

@Composable
fun SensorsContent(ui: SensorsUi, a: SensorsActions) {
    val c = Flow.colors
    Column(
        Modifier.fillMaxSize().background(c.bgBase).statusBarsPadding().navigationBarsPadding()
            .verticalScroll(rememberScrollState()).padding(horizontal = FlowSpace.screenMargin).padding(bottom = FlowSpace.s24),
        verticalArrangement = Arrangement.spacedBy(FlowSpace.s12),
    ) {
        Row(Modifier.fillMaxWidth().padding(vertical = FlowSpace.s8), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = a.close) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back", tint = c.textPrimary) }
            Column(Modifier.weight(1f)) {
                Text("Sensors", style = Flow.type.titleLg, color = c.textPrimary)
                Text("Connect, choose and test your AirPods and watch", style = Flow.type.caption, color = c.textSecondary)
            }
        }
        StatusCard(ui, a)
        RolesCard(ui, a)
        EarbudsCard(ui, a)
        WatchCard(ui, a)
        Row(
            Modifier.fillMaxWidth().flowCard(FlowRadius.card).flowPressable(onClick = a.openLiveSignal).padding(FlowSpace.s16),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("Live signal & tests", style = Flow.type.bodyLg, color = c.textPrimary)
                Text("See what each sensor sends, try your gestures and the rep counter.", style = Flow.type.caption, color = c.textSecondary)
            }
            Icon(Icons.Rounded.ChevronRight, null, tint = c.textTertiary)
        }
    }
}

@Composable
private fun StatusCard(ui: SensorsUi, a: SensorsActions) {
    val c = Flow.colors
    val checks = ui.checks
    val problems = checks.count { !it.ok }
    Column(Modifier.fillMaxWidth().flowCard(FlowRadius.card, glow = if (problems == 0) c.success else c.warning).padding(FlowSpace.s16)) {
        Text(
            if (problems == 0) "Ready to count" else if (problems == 1) "1 thing to sort out" else "$problems things to sort out",
            style = Flow.type.headline, color = c.textPrimary,
        )
        Text(
            if (problems == 0) "Everything your settings need is connected." else "Not picking up? Work down this list; each fix is one tap.",
            style = Flow.type.caption, color = c.textSecondary,
        )
        checks.forEach { ch ->
            Row(Modifier.fillMaxWidth().padding(top = FlowSpace.s12), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(28.dp).clip(CircleShape).background(if (ch.ok) c.success.copy(alpha = 0.16f) else c.warning.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(if (ch.ok) Icons.Rounded.Check else Icons.Rounded.PriorityHigh, null, tint = if (ch.ok) c.success else c.warning, modifier = Modifier.size(16.dp))
                }
                Column(Modifier.weight(1f).padding(horizontal = FlowSpace.s12)) {
                    Text(ch.title, style = Flow.type.label, color = c.textPrimary)
                    Text(ch.detail, style = Flow.type.caption, color = c.textSecondary)
                }
                ch.fix?.takeIf { !ch.ok }?.let { f -> FlowButton(f.label, { a.fix(f) }, style = FlowButtonStyle.Tonal, height = 40.dp, color = c.warning) }
            }
        }
    }
}

@Composable
private fun RolesCard(ui: SensorsUi, a: SensorsActions) {
    val c = Flow.colors
    val s = ui.snapshot
    Column(Modifier.fillMaxWidth().flowCard(FlowRadius.card).padding(FlowSpace.s16), verticalArrangement = Arrangement.spacedBy(FlowSpace.s8)) {
        Text("Who does what", style = Flow.type.headline, color = c.textPrimary)
        Text("Start & stop gestures from", style = Flow.type.label, color = c.textPrimary)
        FlowSegmented(GestureSensor.entries.map { it to it.label }, s.gestures, a.setGestures)
        Text(
            when (s.gestures) {
                GestureSensor.HEAD -> "Nod and shake your head."
                GestureSensor.WRIST -> "On the watch, a nod is a quick flick of the hand up and down, a shake is a twist of the forearm. Twice (the default) keeps your reps from setting it off."
                GestureSensor.EITHER -> "Whichever sensor sees it: head nods and shakes, or wrist flicks and twists."
            },
            style = Flow.type.caption, color = c.textSecondary,
        )
        Spacer(Modifier.height(4.dp))
        Text("Count reps on", style = Flow.type.label, color = c.textPrimary)
        FlowSegmented(CountSensor.entries.map { it to it.label }, s.counting, a.setCounting)
        Text(
            when (s.counting) {
                CountSensor.AUTO -> "Each lift counts on the sensor that tracks it best, learned from the sets you log."
                CountSensor.HEAD -> "Every lift counts on the AirPods, unless you pinned that lift to the watch on the set card."
                CountSensor.WRIST -> "Every lift counts on the watch, unless you pinned that lift to the AirPods on the set card."
            },
            style = Flow.type.caption, color = c.textSecondary,
        )
        SensorHealth.roleWarning(s)?.let { Text(it, style = Flow.type.caption, color = c.warning) }
    }
}

@Composable
private fun DeviceHeader(icon: ImageVector, title: String, status: String, statusColor: Color) {
    val c = Flow.colors
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = c.accent)
        Text(title, style = Flow.type.headline, color = c.textPrimary, modifier = Modifier.padding(start = FlowSpace.s8).weight(1f))
        Box(Modifier.size(8.dp).clip(CircleShape).background(statusColor))
        Text(status, style = Flow.type.caption, color = c.textSecondary, modifier = Modifier.padding(start = 6.dp))
    }
}

@Composable
private fun EarbudsCard(ui: SensorsUi, a: SensorsActions) {
    val c = Flow.colors
    val active = ui.snapshot.head
    Column(Modifier.fillMaxWidth().flowCard(FlowRadius.card).padding(FlowSpace.s16)) {
        DeviceHeader(
            Icons.Rounded.Headphones, "AirPods & earbuds",
            when { active == null -> "None paired"; active.connected -> "Connected"; else -> "Not connected" },
            when { active == null -> c.textTertiary; active.connected -> c.success; else -> c.warning },
        )
        Text("Head motion streams from the pair ticked below.", style = Flow.type.caption, color = c.textSecondary, modifier = Modifier.padding(top = 4.dp))
        Spacer(Modifier.height(FlowSpace.s8))
        if (ui.earbuds.isEmpty()) {
            Text(
                "Nothing paired looks like earbuds. Pair your AirPods in Bluetooth settings: open the case next to the phone, or hold the button on the back until the light flashes white.",
                style = Flow.type.body, color = c.textPrimary,
            )
        } else {
            ChoiceRow("Automatic", "Connected AirPods first, then any paired earbuds.", ui.chosenHead == null, null) { a.chooseHead(null) }
            ui.earbuds.forEach { d ->
                ChoiceRow(d.name, if (d.connected) "Connected" else "Paired, not connected", ui.chosenHead == d.address, if (d.connected) c.success else null) { a.chooseHead(d) }
            }
        }
        Spacer(Modifier.height(FlowSpace.s12))
        when (val t = ui.headTest) {
            HeadTest.Idle -> Unit
            is HeadTest.Running -> {
                LinearProgressIndicator(progress = { (t.samples / 75f).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth(), color = c.accent, trackColor = c.divider)
                Text("Listening… ${t.samples} motion readings. Move your head.", style = Flow.type.caption, color = c.textSecondary, modifier = Modifier.padding(top = 6.dp, bottom = 8.dp))
            }
            is HeadTest.Passed -> Text("Working: ${t.samples} motion readings came through.", style = Flow.type.label, color = c.success, modifier = Modifier.padding(bottom = 8.dp))
            is HeadTest.Failed -> Text(t.message, style = Flow.type.label, color = c.warning, modifier = Modifier.padding(bottom = 8.dp))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(FlowSpace.s8)) {
            FlowButton("Test", a.testHead, Modifier.weight(1f), style = FlowButtonStyle.Tonal, height = 48.dp, enabled = active != null && ui.headTest !is HeadTest.Running)
            FlowButton("Pair new", a.openBluetoothSettings, Modifier.weight(1f), style = FlowButtonStyle.Tonal, height = 48.dp)
        }
    }
}

@Composable
private fun ChoiceRow(title: String, detail: String, selected: Boolean, dot: Color?, onClick: () -> Unit) {
    val c = Flow.colors
    Row(
        Modifier.fillMaxWidth().clip(FlowRadius.card)
            .background(if (selected) c.accent.copy(alpha = 0.12f) else Color.Transparent)
            .flowPressable(small = true, onClick = onClick)
            .semantics { role = Role.RadioButton; this.selected = selected }
            .padding(horizontal = FlowSpace.s12, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(20.dp).clip(CircleShape).border(2.dp, if (selected) c.accent else c.textTertiary, CircleShape),
            contentAlignment = Alignment.Center,
        ) { if (selected) Box(Modifier.size(10.dp).clip(CircleShape).background(c.accent)) }
        Column(Modifier.weight(1f).padding(start = FlowSpace.s12)) {
            Text(title, style = Flow.type.body, color = c.textPrimary)
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (dot != null) Box(Modifier.padding(end = 6.dp).size(6.dp).clip(CircleShape).background(dot))
                Text(detail, style = Flow.type.caption, color = c.textSecondary)
            }
        }
    }
}

@Composable
private fun WatchCard(ui: SensorsUi, a: SensorsActions) {
    val c = Flow.colors
    val st = ui.watchState
    val (status, color) = when (st) {
        is GarminConnectionState.Connected -> "Connected" to c.success
        GarminConnectionState.Connecting, GarminConnectionState.Handshake -> "Connecting…" to c.accent
        is GarminConnectionState.Error -> "Failed" to c.danger
        GarminConnectionState.Disconnected -> (if (ui.watchSaved != null) "Not connected" else "Not set up") to (if (ui.watchSaved != null) c.warning else c.textTertiary)
    }
    Column(Modifier.fillMaxWidth().flowCard(FlowRadius.card).padding(FlowSpace.s16)) {
        DeviceHeader(Icons.Rounded.Watch, "Garmin watch", status, color)
        Text(
            when (st) {
                is GarminConnectionState.Connected -> listOfNotNull(st.deviceName, st.model).distinct().joinToString(" · ") + ". Wrist motion and heart rate are streaming."
                is GarminConnectionState.Error -> "${st.message} Keep the watch close and awake, then reconnect."
                else -> ui.watchSaved?.let { "$it. It connects by itself when a workout starts." } ?: "Find your watch nearby to set it up. Wake it and keep it close."
            },
            style = Flow.type.caption, color = c.textSecondary, modifier = Modifier.padding(top = 4.dp),
        )
        Spacer(Modifier.height(FlowSpace.s12))
        Row(horizontalArrangement = Arrangement.spacedBy(FlowSpace.s8)) {
            when {
                st is GarminConnectionState.Connected -> FlowButton("Disconnect", a.disconnectWatch, Modifier.weight(1f), style = FlowButtonStyle.Tonal, height = 48.dp)
                ui.watchSaved != null -> FlowButton("Reconnect", a.reconnectWatch, Modifier.weight(1f), style = FlowButtonStyle.Tonal, height = 48.dp, enabled = st !is GarminConnectionState.Connecting && st !is GarminConnectionState.Handshake)
            }
            FlowButton(if (ui.scanning) "Stop looking" else "Find nearby", a.toggleScan, Modifier.weight(1f), style = FlowButtonStyle.Tonal, height = 48.dp)
        }
        if (ui.scanning) {
            LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = FlowSpace.s12), color = c.accent, trackColor = c.divider)
            if (ui.found.isEmpty()) Text("Looking for Garmin watches…", style = Flow.type.caption, color = c.textSecondary, modifier = Modifier.padding(top = 6.dp))
        }
        ui.found.sortedByDescending { it.rssi }.forEach { w ->
            Row(Modifier.fillMaxWidth().padding(top = FlowSpace.s8), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(w.name, style = Flow.type.body, color = c.textPrimary)
                    Text(signal(w.rssi), style = Flow.type.caption, color = c.textSecondary)
                }
                FlowButton("Connect", { a.connectWatch(w) }, height = 40.dp)
            }
        }
        if (ui.watchSaved != null) {
            Text(
                "Forget this watch", style = Flow.type.label.copy(fontWeight = FontWeight.Medium), color = c.danger,
                modifier = Modifier.padding(top = FlowSpace.s12).clip(FlowRadius.pill).flowPressable(small = true, onClick = a.forgetWatch).padding(vertical = 6.dp),
            )
        }
    }
}

private fun signal(rssi: Int): String = when {
    rssi >= -60 -> "Strong signal"
    rssi >= -75 -> "Good signal"
    else -> "Weak signal: bring it closer"
}
