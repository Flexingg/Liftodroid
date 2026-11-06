package app.liftodroid.ui.nfc

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.FitnessCenter
import androidx.compose.material.icons.rounded.HourglassBottom
import androidx.compose.material.icons.rounded.HourglassEmpty
import androidx.compose.material.icons.rounded.Nfc
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import app.liftodroid.nfc.NfcAction
import app.liftodroid.ui.components.FlowButton
import app.liftodroid.ui.components.FlowButtonStyle
import app.liftodroid.ui.components.flowCard
import app.liftodroid.ui.theme.Flow
import app.liftodroid.ui.theme.FlowRadius
import app.liftodroid.ui.theme.FlowSpace
import app.liftodroid.ui.theme.FlowTargets

data class TagTemplate(
    val title: String,
    val description: String,
    val icon: ImageVector,
    val action: NfcAction,
    val placementTip: String,
)

val DEFAULT_TAG_TEMPLATES = listOf(
    TagTemplate(
        title = "Log Current Set",
        description = "Advances workout and logs active target set",
        icon = Icons.Rounded.CheckCircle,
        action = NfcAction.LogSet,
        placementTip = "Stick on barbell rack upright, dumbbell handle, or bench upright",
    ),
    TagTemplate(
        title = "Skip Rest Timer",
        description = "Ends rest timer immediately and arms the next set",
        icon = Icons.Rounded.HourglassEmpty,
        action = NfcAction.SkipRest,
        placementTip = "Stick on water bottle lid, lifting belt buckle, or chalk bucket",
    ),
    TagTemplate(
        title = "Add 30s Rest",
        description = "Extends the countdown when you need extra breathing room",
        icon = Icons.Rounded.HourglassBottom,
        action = NfcAction.AdjustRest(30),
        placementTip = "Stick on bench or squat platform post",
    ),
    TagTemplate(
        title = "Switch: Home Gym",
        description = "Switch equipment to Home Gym plates and bars",
        icon = Icons.Rounded.SwapHoriz,
        action = NfcAction.SwitchGym("Home Gym"),
        placementTip = "Stick by home gym entrance or garage doorway",
    ),
    TagTemplate(
        title = "Switch: Commercial Gym",
        description = "Switch equipment to Commercial Gym plates & calibrated racks",
        icon = Icons.Rounded.FitnessCenter,
        action = NfcAction.SwitchGym("Commercial Gym"),
        placementTip = "Stick on gym bag tag or car dashboard",
    ),
    TagTemplate(
        title = "Quick Start Workout",
        description = "Instantly starts today's scheduled Liftosaur workout",
        icon = Icons.Rounded.PlayArrow,
        action = NfcAction.StartWorkout(),
        placementTip = "Stick on locker, gym card, or gym bag keychain",
    ),
)

@Composable
fun NfcTagScreen(
    isWritingTag: Boolean,
    writeSuccess: Boolean,
    onStartWriting: (NfcAction) -> Unit,
    onCancelWriting: () -> Unit,
    onClose: () -> Unit,
) {
    val c = Flow.colors
    var selectedAction by remember { mutableStateOf<NfcAction>(NfcAction.LogSet) }

    Box(Modifier.fillMaxSize().background(c.bgBase)) {
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .statusBarsPadding()
                .padding(horizontal = FlowSpace.screenMargin)
                .padding(bottom = FlowTargets.hero + 48.dp),
            verticalArrangement = Arrangement.spacedBy(FlowSpace.s12),
        ) {
            Spacer(Modifier.height(FlowSpace.s12))

            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose) {
                    Icon(Icons.Rounded.ArrowBack, contentDescription = "Back", tint = c.textPrimary)
                }
                Spacer(Modifier.width(8.dp))
                Text("NFC Gym Tags", style = Flow.type.titleLg, color = c.textPrimary)
            }

            Text(
                "Write physical NFC stickers or gym wristbands to control your workout with a single tap of your phone.",
                style = Flow.type.body,
                color = c.textSecondary,
                modifier = Modifier.padding(start = 4.dp),
            )

            Text("Select tag function", style = Flow.type.caption, color = c.textSecondary, modifier = Modifier.padding(top = FlowSpace.s8, start = 4.dp))

            DEFAULT_TAG_TEMPLATES.forEach { template ->
                val isSelected = selectedAction == template.action
                Row(
                    Modifier
                        .fillMaxWidth()
                        .flowCard(
                            FlowRadius.card,
                            glow = if (isSelected) c.accent else Color.Unspecified,
                        )
                        .clickable { selectedAction = template.action }
                        .padding(FlowSpace.s16),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        template.icon,
                        null,
                        tint = if (isSelected) c.accent else c.textSecondary,
                        modifier = Modifier.size(28.dp),
                    )
                    Spacer(Modifier.width(16.dp))
                    Column(Modifier.weight(1f)) {
                        Text(template.title, style = Flow.type.bodyLg, color = if (isSelected) c.accent else c.textPrimary)
                        Text(template.description, style = Flow.type.caption, color = c.textSecondary)
                        Text("Tip: ${template.placementTip}", style = Flow.type.caption, color = c.textTertiary, modifier = Modifier.padding(top = 2.dp))
                    }
                }
            }
        }

        // Action button bottom bar
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(c.bgBase.copy(alpha = 0.95f))
                .navigationBarsPadding()
                .padding(FlowSpace.screenMargin),
        ) {
            FlowButton(
                text = "Write to NFC Tag",
                onClick = { onStartWriting(selectedAction) },
                modifier = Modifier.fillMaxWidth(),
                height = FlowTargets.hero,
                color = c.accent,
            )
        }

        // Animated Tag Writing Modal Overlay
        AnimatedVisibility(visible = isWritingTag) {
            WritingOverlay(
                writeSuccess = writeSuccess,
                onCancel = onCancelWriting,
            )
        }
    }
}

@Composable
private fun WritingOverlay(
    writeSuccess: Boolean,
    onCancel: () -> Unit,
) {
    val c = Flow.colors
    val infiniteTransition = rememberInfiniteTransition(label = "nfcPulse")
    val pulseScale by infiniteTransition.animateFloat(
        initialValue = 0.85f,
        targetValue = 1.25f,
        animationSpec = infiniteRepeatable(
            animation = tween(1200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "nfcScale",
    )

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.85f))
            .clickable(onClick = {}), // Block background touches
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(FlowSpace.s24),
        ) {
            Box(contentAlignment = Alignment.Center) {
                // Glowing radar ring
                Box(
                    Modifier
                        .size(160.dp)
                        .scale(if (writeSuccess) 1f else pulseScale)
                        .clip(CircleShape)
                        .background(
                            Brush.radialGradient(
                                listOf(
                                    if (writeSuccess) c.success.copy(alpha = 0.4f) else c.accent.copy(alpha = 0.35f),
                                    Color.Transparent,
                                ),
                            ),
                        ),
                )
                // Center icon
                Box(
                    Modifier
                        .size(90.dp)
                        .clip(CircleShape)
                        .background(c.glassThick)
                        .border(2.dp, if (writeSuccess) c.success else c.accent, CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        if (writeSuccess) Icons.Rounded.CheckCircle else Icons.Rounded.Nfc,
                        contentDescription = null,
                        tint = if (writeSuccess) c.success else c.accent,
                        modifier = Modifier.size(48.dp),
                    )
                }
            }

            Spacer(Modifier.height(FlowSpace.s24))

            Text(
                if (writeSuccess) "Tag Written Successfully!" else "Ready to Write",
                style = Flow.type.titleMd,
                color = c.textPrimary,
            )

            Spacer(Modifier.height(8.dp))

            Text(
                if (writeSuccess) "Your gym tag is armed and ready to use." else "Hold the back of your phone directly against the NFC tag or sticker.",
                style = Flow.type.body,
                color = c.textSecondary,
                modifier = Modifier.padding(horizontal = FlowSpace.s16),
            )

            Spacer(Modifier.height(FlowSpace.s24))

            FlowButton(
                text = if (writeSuccess) "Done" else "Cancel",
                onClick = onCancel,
                modifier = Modifier.fillMaxWidth(0.6f),
                style = FlowButtonStyle.Tonal,
                height = FlowTargets.min + 8.dp,
                color = if (writeSuccess) c.success else c.textSecondary,
            )
        }
    }
}
