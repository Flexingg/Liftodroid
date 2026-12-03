package app.liftodroid.ui.live

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import app.liftodroid.live.LiveCastServer
import app.liftodroid.ui.components.FlowButton
import app.liftodroid.ui.components.FlowButtonStyle
import app.liftodroid.ui.theme.Flow
import app.liftodroid.ui.theme.FlowSpace
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.common.BitMatrix
import com.google.zxing.qrcode.QRCodeWriter

/** The modules of a QR code for [text] (quiet zone included). */
internal fun qrMatrix(text: String): BitMatrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.MARGIN to 2))

@Composable
fun QrCode(text: String, modifier: Modifier = Modifier) {
    val m = remember(text) { qrMatrix(text) }
    Canvas(modifier.background(Color.White).semantics { contentDescription = "QR code for $text" }) {
        val cell = size.width / m.width
        for (y in 0 until m.height) for (x in 0 until m.width) {
            if (m[x, y]) drawRect(Color.Black, Offset(x * cell, y * cell), Size(cell + 0.5f, cell + 0.5f))
        }
    }
}

/**
 * "Show on another screen": the Live view in any browser on the same Wi-Fi (served by the phone, with a QR code to
 * open it), or the whole phone screen mirrored to a Chromecast or smart TV with Android's own casting.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CastSheet(running: LiveCastServer.Running?, onStart: () -> Boolean, onStop: () -> Unit, onDismiss: () -> Unit) {
    val c = Flow.colors
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = c.surfaceSolid) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(androidx.compose.foundation.rememberScrollState()).padding(horizontal = FlowSpace.screenMargin).padding(bottom = FlowSpace.s24).testTag("cast_sheet"),
            verticalArrangement = Arrangement.spacedBy(FlowSpace.s12),
        ) {
            Text("Show on another screen", style = Flow.type.titleMd, color = c.textPrimary)
            Text("Any screen on this Wi-Fi", style = Flow.type.label, color = c.accent)
            if (running == null) {
                Text(
                    "Open the Live view in the browser of a smart TV, tablet or laptop on the same Wi-Fi (or this phone's " +
                        "hotspot). It keeps going with the phone in your pocket, until you stop it or finish the workout.",
                    style = Flow.type.caption, color = c.textSecondary,
                )
                val failed = androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
                FlowButton("Start sharing", { failed.value = !onStart() }, height = 48.dp, modifier = Modifier.testTag("cast_start"))
                if (failed.value) Text("No Wi-Fi or hotspot found. Connect to Wi-Fi and try again.", style = Flow.type.caption, color = c.danger)
            } else {
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    QrCode(running.url, Modifier.size(200.dp).clip(RoundedCornerShape(12.dp)))
                }
                Text("Scan it, or type this into the other screen's browser:", style = Flow.type.caption, color = c.textSecondary)
                Text(running.url, style = Flow.type.bodyLg, color = c.textPrimary, modifier = Modifier.testTag("cast_url"))
                FlowButton("Copy link", { clipboard.setText(AnnotatedString(running.url)) }, style = FlowButtonStyle.Tonal, height = 44.dp)
                FlowButton("Stop sharing", onStop, style = FlowButtonStyle.Tonal, height = 44.dp, color = c.danger)
            }
            Text("Chromecast or smart TV", style = Flow.type.label, color = c.accent, modifier = Modifier.padding(top = FlowSpace.s8))
            Text(
                "Mirror the whole phone screen with Android's Cast. Turn the phone sideways on the Live screen for the TV layout.",
                style = Flow.type.caption, color = c.textSecondary,
            )
            FlowButton("Open Cast", {
                runCatching { context.startActivity(Intent(Settings.ACTION_CAST_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    .onFailure { runCatching { context.startActivity(Intent(Settings.ACTION_WIRELESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
            }, style = FlowButtonStyle.Tonal, height = 44.dp)
        }
    }
}
