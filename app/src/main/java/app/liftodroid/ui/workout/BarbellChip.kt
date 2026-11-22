package app.liftodroid.ui.workout

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.liftodroid.data.BarbellUi
import app.liftodroid.domain.Weight
import app.liftodroid.domain.barbell.BarbellDecision
import app.liftodroid.domain.barbell.BarbellReading
import app.liftodroid.ui.components.FlowButton
import app.liftodroid.ui.components.FlowButtonStyle
import app.liftodroid.ui.components.FlowTonalIconButton
import app.liftodroid.ui.components.flowPressable
import app.liftodroid.ui.theme.Flow
import app.liftodroid.ui.theme.FlowRadius
import app.liftodroid.ui.theme.FlowSpace
import coil.compose.AsyncImage

class BarbellActions(
    val use: () -> Unit = {},
    val keep: () -> Unit = {},
    val readNow: () -> Unit = {},
)

private fun Weight.label() = "${Weight.formatNumber(value)} ${unit.suffix}"

/** The weight logging will use for this set, if the camera changes it. */
fun BarbellUi.loggedWeight(setId: String): Weight? = if (this.setId != setId) null else when (val d = decision) {
    is BarbellDecision.AutoApply -> d.weight.takeIf { choice != BarbellUi.Choice.KEEP_PLANNED }
    is BarbellDecision.Ask -> d.weight.takeIf { choice == BarbellUi.Choice.USE_CAMERA }
    else -> null
}

/**
 * What the barbell camera sees, on the Ready card. Quiet when it agrees, one line and an undo when it's sure and
 * different, two buttons when it isn't sure. Tap the line to see the frame it read.
 */
@Composable
fun BarbellChip(state: State<BarbellUi>, a: BarbellActions) {
    val ui by state
    val c = Flow.colors
    var showFrame by remember { mutableStateOf(false) }
    val reading: BarbellReading? = when (val d = ui.decision) {
        is BarbellDecision.Agrees -> d.reading
        is BarbellDecision.AutoApply -> d.reading
        is BarbellDecision.Ask -> d.reading
        is BarbellDecision.Unreadable -> d.reading
        else -> null
    }
    val (text, tint, emphasis) = when (val d = ui.decision) {
        BarbellDecision.Off -> return
        is BarbellDecision.Watching -> Triple(if (ui.offline) "Camera: Home Assistant unreachable" else "Camera: ${d.why.lowercase()}", c.textTertiary, false)
        is BarbellDecision.Unreadable -> Triple("Camera can't read the bar: ${d.why.removeSuffix(".")}", c.textSecondary, false)
        is BarbellDecision.Agrees -> Triple("Camera agrees: ${d.weight.label()}", c.success, false)
        is BarbellDecision.AutoApply -> when (ui.choice) {
            BarbellUi.Choice.KEEP_PLANNED -> Triple("Keeping the plan · camera saw ${d.weight.label()}", c.textSecondary, false)
            else -> Triple("Camera sees ${d.weight.label()} · will log it", c.accent, true)
        }
        is BarbellDecision.Ask -> when (ui.choice) {
            BarbellUi.Choice.USE_CAMERA -> Triple("Logging ${d.weight.label()} from the camera", c.accent, true)
            BarbellUi.Choice.KEEP_PLANNED -> Triple("Keeping the plan · camera saw ${d.weight.label()}", c.textSecondary, false)
            null -> Triple("Camera sees ${d.weight.label()}? ${d.why}", c.warning, true)
        }
    }
    Column(
        Modifier.fillMaxWidth().clip(FlowRadius.card)
            .background(if (emphasis) tint.copy(alpha = 0.10f) else Color.Transparent)
            .padding(horizontal = FlowSpace.s12, vertical = FlowSpace.s8),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                if (ui.decision is BarbellDecision.Agrees) Icons.Rounded.CheckCircle else Icons.Rounded.CameraAlt, null,
                tint = tint, modifier = Modifier.size(18.dp),
            )
            Text(
                text, style = Flow.type.label, color = tint,
                modifier = Modifier.padding(start = FlowSpace.s8).weight(1f)
                    .then(if (reading != null) Modifier.flowPressable(small = true) { showFrame = true } else Modifier)
                    .semantics { contentDescription = text + if (reading != null) ". Tap to see the camera's view." else "" },
            )
            if (ui.decision is BarbellDecision.Watching || ui.decision is BarbellDecision.Unreadable) {
                FlowTonalIconButton(Icons.Rounded.Refresh, "Ask the camera to look now", a.readNow, size = 36.dp, tint = c.textSecondary)
            }
        }
        when (val d = ui.decision) {
            is BarbellDecision.AutoApply -> if (ui.choice != BarbellUi.Choice.KEEP_PLANNED) {
                d.planned?.let { p -> Row(Modifier.padding(top = 6.dp)) { FlowButton("Keep ${p.label()}", a.keep, style = FlowButtonStyle.Tonal, height = 36.dp) } }
            } else {
                Row(Modifier.padding(top = 6.dp)) { FlowButton("Use ${d.weight.label()}", a.use, style = FlowButtonStyle.Tonal, height = 36.dp) }
            }
            is BarbellDecision.Ask -> if (ui.choice == null) {
                Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(FlowSpace.s8)) {
                    FlowButton("Use ${d.weight.label()}", a.use, height = 40.dp, color = c.warning)
                    FlowButton(d.planned?.let { "Keep ${it.label()}" } ?: "Ignore", a.keep, style = FlowButtonStyle.Tonal, height = 40.dp)
                }
            }
            else -> Unit
        }
    }
    if (showFrame && reading != null) FrameDialog(reading, ui.imageUrl) { showFrame = false }
}

@Composable
private fun FrameDialog(r: BarbellReading, imageUrl: String?, onDismiss: () -> Unit) {
    val c = Flow.colors
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onDismiss) { Text("Close") } },
        title = { Text(r.weight?.label() ?: "Couldn't read", style = Flow.type.titleMd) },
        text = {
            Column {
                if (imageUrl != null) {
                    val ctx = androidx.compose.ui.platform.LocalContext.current
                    val req = remember(imageUrl) {
                        coil.request.ImageRequest.Builder(ctx).data(imageUrl).size(960, 540).build()
                    }
                    AsyncImage(
                        model = req, contentDescription = "The camera's view of the bar, with what it found marked",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(FlowRadius.card).background(c.divider),
                    )
                    Spacer(Modifier.height(FlowSpace.s12))
                }
                Text("Sure: ${(r.confidence * 100).toInt()}%", style = Flow.type.body, color = c.textPrimary)
                Text(
                    "Per side: " + (r.perSide.takeIf { it.isNotEmpty() }?.joinToString(" + ") { Weight.formatNumber(it) } ?: "nothing"),
                    style = Flow.type.body, color = c.textPrimary,
                )
                r.perSideB?.let { b ->
                    Text("Other side: " + (b.takeIf { it.isNotEmpty() }?.joinToString(" + ") { Weight.formatNumber(it) } ?: "nothing"), style = Flow.type.body, color = c.textPrimary)
                }
                if (r.ocr.isNotEmpty()) {
                    Text("Read on plates: " + r.ocr.joinToString { "${it.text} (${(it.score * 100).toInt()}%)" }, style = Flow.type.caption, color = c.textSecondary)
                }
                r.reasons.forEach { Text("• $it", style = Flow.type.caption, color = c.textSecondary) }
            }
        },
        containerColor = c.glassThick, shape = FlowRadius.dialog,
    )
}
