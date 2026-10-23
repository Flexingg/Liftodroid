package app.liftodroid.ui.settings

import androidx.compose.animation.animateColorAsState
import app.liftodroid.domain.AppIcon
import app.liftodroid.ui.components.flowPressable
import androidx.compose.material3.Icon
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import app.liftodroid.ui.splash.IconSwitcher
import app.liftodroid.ui.splash.LauncherIcon
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import app.liftodroid.domain.RestAlert
import app.liftodroid.domain.RestPrefs
import app.liftodroid.domain.RestSource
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
    val context = androidx.compose.ui.platform.LocalContext.current
    var equipmentOpen by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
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
        appIcon = prefs?.appIcon ?: AppIcon.PLATE,
        onAppIcon = { icon ->
            scope.launch { app.settings.setAppIcon(icon) }
            IconSwitcher.apply(context, icon)
        },
        onPreviewSplash = { app.splash.value = prefs?.appIcon ?: AppIcon.PLATE },
        onOpenEquipment = { equipmentOpen = true },
    )
    if (equipmentOpen) {
        val vm = androidx.lifecycle.viewmodel.compose.viewModel { EquipmentViewModel(app) }
        val eq by vm.ui.collectAsStateWithLifecycle()
        EquipmentScreen(eq, onSave = vm::save, onClose = { equipmentOpen = false })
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
    appIcon: AppIcon = AppIcon.PLATE,
    onAppIcon: (AppIcon) -> Unit = {},
    onPreviewSplash: () -> Unit = {},
    onOpenEquipment: () -> Unit = {},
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
        Row(
            Modifier.fillMaxWidth().flowPressable(onClick = onOpenEquipment).flowCard(FlowRadius.card).padding(FlowSpace.s16),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("Plates & equipment", style = Flow.type.bodyLg, color = c.textPrimary)
                Text("Bar, plates and racks at your current gym, in the units they're stamped in.", style = Flow.type.caption, color = c.textSecondary)
            }
            Icon(Icons.Rounded.ChevronRight, null, tint = c.textTertiary)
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

        Section("App icon")
        Column(Modifier.fillMaxWidth().flowCard(FlowRadius.card).padding(FlowSpace.s16), verticalArrangement = Arrangement.spacedBy(FlowSpace.s12)) {
            Row(Modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(FlowSpace.s8)) {
                AppIcon.entries.forEach { icon ->
                    val on = icon == appIcon
                    Column(
                        Modifier
                            .weight(1f)
                            .clip(FlowRadius.card)
                            .background(if (on) c.accent.copy(alpha = 0.16f) else Color.Transparent)
                            .selectable(on, role = Role.RadioButton) { if (!on) onAppIcon(icon) }
                            .padding(vertical = FlowSpace.s12),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        LauncherIcon(icon, 56.dp)
                        Spacer(Modifier.height(6.dp))
                        Text(icon.label, style = Flow.type.label, color = if (on) c.accent else c.textPrimary)
                    }
                }
            }
            Text(appIcon.blurb, style = Flow.type.caption, color = c.textSecondary)
            Text(
                "Your home screen can take a few seconds to show the new icon, and a shortcut to the old one may disappear.",
                style = Flow.type.caption, color = c.textTertiary,
            )
            FlowButton("Preview splash", onPreviewSplash, Modifier.fillMaxWidth(), style = FlowButtonStyle.Tonal, height = 48.dp)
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
