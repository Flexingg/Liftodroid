package app.liftodroid.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.liftodroid.AppContainer
import app.liftodroid.data.BarbellCamera
import app.liftodroid.data.remote.HomeAssistantClient
import app.liftodroid.domain.Weight
import app.liftodroid.domain.barbell.BarbellReading
import app.liftodroid.domain.barbell.BarbellSettings
import app.liftodroid.ui.components.FlowButton
import app.liftodroid.ui.components.FlowButtonStyle
import app.liftodroid.ui.components.FlowSegmented
import app.liftodroid.ui.components.flowCard
import app.liftodroid.ui.theme.Flow
import app.liftodroid.ui.theme.FlowRadius
import app.liftodroid.ui.theme.FlowSpace
import coil.compose.AsyncImage
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

data class BarbellScreenUi(
    val url: String = "",
    val hasToken: Boolean = false,
    val settings: BarbellSettings = BarbellSettings(),
    val entity: String = "",
    /** "Connected", "Wrong token", … after Save & test; null before. */
    val test: String? = null,
    val testOk: Boolean = false,
    val reading: BarbellReading? = null,
    val imageUrl: String? = null,
    val nowMs: Long = 0L,
)

class BarbellScreenActions(
    val close: () -> Unit = {},
    val saveConnection: (url: String, token: String?) -> Unit = { _, _ -> },
    val setSettings: (BarbellSettings, String?) -> Unit = { _, _ -> },
    val readNow: () -> Unit = {},
)

/** Settings → Barbell camera: connect Home Assistant, choose how sure the camera must be, and check it live. */
@Composable
fun BarbellCameraScreen(app: AppContainer, onClose: () -> Unit) {
    val prefs by app.settings.prefs.collectAsStateWithLifecycle(initialValue = null)
    val scope = rememberCoroutineScope()
    var test by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    var reading by remember { mutableStateOf<BarbellReading?>(null) }
    var image by remember { mutableStateOf<String?>(null) }
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    BackHandler(onBack = onClose)
    val p = prefs ?: return

    // While this screen is open: the camera's latest reading, every two seconds (off the Main thread).
    LaunchedEffect(p.homeAssistantUrl, p.hasHomeAssistantToken, p.barbellEntity) {
        var lastImgFrameMs: Long? = null
        while (true) {
            if (p.hasHomeAssistantToken && !p.homeAssistantUrl.isNullOrBlank()) {
                val polled = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    runCatching {
                        val r = app.homeAssistant.state(p.barbellEntity)?.let { BarbellReading.fromHaState(it) }
                        val imgUrl = if (r != null && (r.frameMs != lastImgFrameMs || image == null)) {
                            val img = "image." + p.barbellEntity.substringAfter('.').removeSuffix("_weight") + "_last_reading"
                            ((app.homeAssistant.state(img)?.get("attributes") as? JsonObject)?.get("entity_picture") as? JsonPrimitive)
                                ?.contentOrNull?.let { app.homeAssistant.absolute(it) }
                        } else {
                            image
                        }
                        r to imgUrl
                    }.getOrNull()
                }
                if (polled != null) {
                    reading = polled.first
                    if (polled.second != null) {
                        image = polled.second
                        lastImgFrameMs = polled.first?.frameMs
                    }
                    now = System.currentTimeMillis()
                }
            }
            delay(2000)
        }
    }

    BarbellCameraContent(
        BarbellScreenUi(
            url = p.homeAssistantUrl.orEmpty(), hasToken = p.hasHomeAssistantToken, settings = p.barbell, entity = p.barbellEntity,
            test = test?.first, testOk = test?.second == true, reading = reading, imageUrl = image, nowMs = now,
        ),
        BarbellScreenActions(
            close = onClose,
            saveConnection = { url, token ->
                scope.launch {
                    app.settings.setHomeAssistant(url, token)
                    test = "Testing…" to false
                    test = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        try {
                            if (app.homeAssistant.ping()) {
                                val st = app.homeAssistant.state(p.barbellEntity)
                                when {
                                    st == null -> "Connected, but ${p.barbellEntity} doesn't exist yet. Install and start the LiftoDroid Barbell Camera app in Home Assistant." to false
                                    BarbellReading.fromHaState(st) == null && (st["state"] as? JsonPrimitive)?.contentOrNull != "unknown" ->
                                        "Connected, but ${p.barbellEntity} isn't the barbell camera's sensor." to false
                                    else -> "Connected. The barbell camera is there." to true
                                }
                            } else "Home Assistant refused the token." to false
                        } catch (e: HomeAssistantClient.NotConfigured) {
                            "Enter the address and a token." to false
                        } catch (e: Exception) {
                            "Can't reach Home Assistant at that address (${e.message ?: e.javaClass.simpleName})." to false
                        }
                    }
                }
            },
            setSettings = { s, entity -> scope.launch { app.settings.setBarbell(s, entity) } },
            readNow = { scope.launch(kotlinx.coroutines.Dispatchers.IO) { runCatching { app.homeAssistant.publish(BarbellCamera.TOPIC_DETECT, "") } } },
        ),
    )
}

@Composable
fun BarbellCameraContent(ui: BarbellScreenUi, a: BarbellScreenActions) {
    val c = Flow.colors
    var url by rememberSaveable(ui.url) { mutableStateOf(ui.url) }
    var token by rememberSaveable { mutableStateOf("") }
    var entity by rememberSaveable(ui.entity) { mutableStateOf(ui.entity) }
    Column(
        Modifier.fillMaxSize().background(c.bgBase).statusBarsPadding().navigationBarsPadding()
            .verticalScroll(rememberScrollState()).padding(horizontal = FlowSpace.screenMargin).padding(bottom = FlowSpace.s24),
        verticalArrangement = Arrangement.spacedBy(FlowSpace.s12),
    ) {
        Row(Modifier.fillMaxWidth().padding(vertical = FlowSpace.s8), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = a.close) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back", tint = c.textPrimary) }
            Column(Modifier.weight(1f)) {
                Text("Barbell camera", style = Flow.type.titleLg, color = c.textPrimary)
                Text("Your gym camera reads the plates; LiftoDroid logs what's really on the bar", style = Flow.type.caption, color = c.textSecondary)
            }
        }

        val alreadyConfigured = ui.hasToken && ui.url.isNotBlank()
        var connectionExpanded by rememberSaveable(alreadyConfigured) { mutableStateOf(!alreadyConfigured) }
        Column(Modifier.fillMaxWidth().flowCard(FlowRadius.card).padding(FlowSpace.s16), verticalArrangement = Arrangement.spacedBy(FlowSpace.s8)) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Home Assistant", style = Flow.type.headline, color = c.textPrimary)
                    if (!connectionExpanded && alreadyConfigured) {
                        Text("Connected · ${ui.url}", style = Flow.type.caption, color = c.textSecondary)
                    }
                }
                if (alreadyConfigured) {
                    FlowButton(
                        if (connectionExpanded) "Hide" else "Edit",
                        { connectionExpanded = !connectionExpanded },
                        style = FlowButtonStyle.Tonal,
                        height = 36.dp,
                    )
                }
            }
            androidx.compose.animation.AnimatedVisibility(visible = connectionExpanded) {
                Column(verticalArrangement = Arrangement.spacedBy(FlowSpace.s8)) {
                    OutlinedTextField(
                        url, { url = it.trim() }, label = { Text("Address") }, placeholder = { Text("http://homeassistant.local:8123") },
                        singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri), modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        token, { token = it.trim() }, label = { Text(if (ui.hasToken) "Access token (saved; type to replace)" else "Long-lived access token") },
                        singleLine = true, visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth(),
                    )
                    Text("Make a token in Home Assistant: your profile → Security → Long-lived access tokens. It's stored encrypted.", style = Flow.type.caption, color = c.textSecondary)
                    FlowButton("Save & test", { a.saveConnection(url, token.takeIf { it.isNotBlank() }); token = "" }, Modifier.fillMaxWidth(), height = 48.dp, enabled = url.isNotBlank())
                    ui.test?.let { Text(it, style = Flow.type.label, color = if (ui.testOk) c.success else c.warning) }
                }
            }
        }

        Column(Modifier.fillMaxWidth().flowCard(FlowRadius.card).padding(FlowSpace.s16), verticalArrangement = Arrangement.spacedBy(FlowSpace.s8)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Read the weight on the bar", style = Flow.type.bodyLg, color = c.textPrimary)
                    Text("On barbell sets, the camera looks once the bar is still and you've stepped away.", style = Flow.type.caption, color = c.textSecondary)
                }
                Switch(ui.settings.enabled, { a.setSettings(ui.settings.copy(enabled = it), null) }, enabled = ui.hasToken)
            }
            Text("Use the camera's weight without asking when it's at least", style = Flow.type.label, color = c.textPrimary)
            val options = listOf<Double?>(null, 0.7, 0.8, 0.9)
            FlowSegmented(
                options.map { it to (it?.let { v -> "${(v * 100).toInt()}%" } ?: "Always ask") },
                ui.settings.autoApplyConfidence,
                onSelect = { a.setSettings(ui.settings.copy(autoApplyConfidence = it), null) },
            )
            Text(
                "Below that, or when the two sides don't match or your plates can't make it, the set card asks: Use or Keep. " +
                    "Pick the same value as auto_apply_confidence from the app's evaluate run.",
                style = Flow.type.caption, color = c.textSecondary,
            )
            OutlinedTextField(entity, { entity = it.trim() }, label = { Text("Weight sensor") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            if (entity != ui.entity && entity.isNotBlank()) FlowButton("Save sensor", { a.setSettings(ui.settings, entity) }, style = FlowButtonStyle.Tonal, height = 40.dp)
        }

        Column(Modifier.fillMaxWidth().flowCard(FlowRadius.card).padding(FlowSpace.s16), verticalArrangement = Arrangement.spacedBy(FlowSpace.s8)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Live check", style = Flow.type.headline, color = c.textPrimary, modifier = Modifier.weight(1f))
                FlowButton("Read now", a.readNow, style = FlowButtonStyle.Tonal, height = 40.dp, enabled = ui.hasToken)
            }
            val r = ui.reading
            if (r == null) {
                Text("No reading yet. Load the bar, step away, and tap Read now.", style = Flow.type.body, color = c.textSecondary)
            } else {
                Text(
                    (r.weight?.let { "${Weight.formatNumber(it.value)} ${it.unit.suffix}" } ?: "Couldn't read") + " · ${(r.confidence * 100).toInt()}% sure",
                    style = Flow.type.titleMd, color = c.textPrimary,
                )
                Text("Per side: " + (r.perSide.takeIf { it.isNotEmpty() }?.joinToString(" + ") { Weight.formatNumber(it) } ?: "nothing"), style = Flow.type.body, color = c.textPrimary)
                r.frameMs?.let { Text("Seen ${((ui.nowMs - it) / 1000).coerceAtLeast(0)} s ago · ${r.status}", style = Flow.type.caption, color = c.textSecondary) }
                r.reasons.forEach { Text("• $it", style = Flow.type.caption, color = c.textSecondary) }
            }
            ui.imageUrl?.let { imgUrl ->
                val ctx = androidx.compose.ui.platform.LocalContext.current
                val req = remember(imgUrl) {
                    coil.request.ImageRequest.Builder(ctx).data(imgUrl).size(960, 540).build()
                }
                AsyncImage(
                    model = req, contentDescription = "The camera's last reading, with the sleeve and plates it found marked",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(FlowRadius.card).background(c.divider),
                )
            }
            Text(
                "The marked frame shows the sleeve region, each plate found (alternating colours) and the result. If it's off, recalibrate in the Home Assistant app (its Documentation tab).",
                style = Flow.type.caption, color = c.textTertiary,
            )
        }
        Spacer(Modifier.height(FlowSpace.s8))
    }
}
