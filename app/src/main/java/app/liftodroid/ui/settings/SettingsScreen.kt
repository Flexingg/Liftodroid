package app.liftodroid.ui.settings

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import app.liftodroid.domain.UnitPref
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
    SettingsContent(
        showImages = prefs?.showExerciseImages ?: true,
        reduceTransparency = prefs?.reduceTransparency ?: false,
        unitPref = prefs?.unitPref ?: UnitPref.AUTO,
        onUnitPref = { scope.launch { app.settings.setUnitPref(it) } },
        onShowImages = { scope.launch { app.settings.setShowExerciseImages(it) } },
        onReduceTransparency = { scope.launch { app.settings.setReduceTransparency(it) } },
        onDisconnect = { scope.launch { app.settings.setApiKey(null) } },
        bottomInset = bottomInset,
    )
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

/** Three big segments: Auto / Kilograms / Pounds. */
@Composable
private fun UnitSelector(selected: UnitPref, onSelect: (UnitPref) -> Unit) {
    val c = Flow.colors
    Row(
        Modifier.fillMaxWidth().clip(FlowRadius.pill).background(c.accent.copy(alpha = 0.10f)).padding(4.dp).selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        listOf(UnitPref.AUTO to "Auto", UnitPref.KG to "Kilograms", UnitPref.LB to "Pounds").forEach { (pref, label) ->
            val on = pref == selected
            val bg by animateColorAsState(if (on) c.accent else Color.Transparent, Flow.motion.gentle(), label = "unit")
            Box(
                Modifier
                    .weight(1f)
                    .height(FlowTargets.min)
                    .clip(FlowRadius.pill)
                    .background(bg)
                    .selectable(selected = on, role = Role.RadioButton, onClick = { onSelect(pref) }),
                contentAlignment = Alignment.Center,
            ) { Text(label, style = Flow.type.label, color = if (on) c.onAccent else c.textPrimary) }
        }
    }
}

@Composable
private fun Section(title: String) {
    Text(title.uppercase(), style = Flow.type.caption, color = Flow.colors.textSecondary, modifier = Modifier.padding(top = FlowSpace.s8, start = 4.dp))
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
