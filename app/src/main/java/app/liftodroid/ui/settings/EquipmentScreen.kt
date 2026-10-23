package app.liftodroid.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.liftodroid.AppContainer
import app.liftodroid.data.Equipment
import app.liftodroid.data.EquipmentSetup
import app.liftodroid.data.WeightRange
import app.liftodroid.data.remote.ApiException
import app.liftodroid.data.remote.EquipmentDto
import app.liftodroid.domain.Weight
import app.liftodroid.domain.WeightUnit
import app.liftodroid.ui.components.FlowButton
import app.liftodroid.ui.components.FlowButtonStyle
import app.liftodroid.ui.components.FlowIconButton
import app.liftodroid.ui.components.FlowSegmented
import app.liftodroid.ui.components.FlowTonalIconButton
import app.liftodroid.ui.components.flowCard
import app.liftodroid.ui.components.flowPressable
import app.liftodroid.ui.theme.Flow
import app.liftodroid.ui.theme.FlowRadius
import app.liftodroid.ui.theme.FlowSpace
import app.liftodroid.ui.theme.FlowTargets
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** One piece of the gym's kit, as listed and edited here. */
data class EquipmentItem(val dto: EquipmentDto, val setup: EquipmentSetup) {
    val name: String get() = dto.name ?: dto.id.replaceFirstChar(Char::uppercase)
}

data class EquipmentUi(
    val loading: Boolean = true,
    val gymId: String? = null,
    val gymName: String? = null,
    val items: List<EquipmentItem> = emptyList(),
    val saving: Boolean = false,
    val error: String? = null,
)

class EquipmentViewModel(private val app: AppContainer) : ViewModel() {
    val ui = MutableStateFlow(EquipmentUi())

    init { load() }

    private fun load() = viewModelScope.launch {
        val fallback = app.settings.prefs.first().unitPref.resolve(null)
        val result = runCatching { app.insights.currentGymEquipment() }.getOrNull()
        ui.value = if (result == null) EquipmentUi(loading = false, error = "Couldn't load your gym. Check your connection and try again.")
        else EquipmentUi(
            loading = false, gymId = result.first?.id, gymName = result.first?.name,
            items = result.second.map { EquipmentItem(it, Equipment.read(it, fallback)) },
        )
    }

    /** Save to Liftosaur; on success the workout screens reload their plates. Returns true when saved. */
    suspend fun save(item: EquipmentItem, edit: EquipmentSetup): Boolean {
        val gymId = ui.value.gymId ?: return false
        ui.update { it.copy(saving = true, error = null) }
        return try {
            app.insights.saveEquipment(gymId, item.dto.id, Equipment.toSetupJson(edit, item.dto.setup))
            app.equipmentVersion.value++
            load()
            true
        } catch (e: ApiException.Offline) {
            ui.update { it.copy(saving = false, error = "No connection. Equipment is saved in Liftosaur, so this needs to be online.") }
            false
        } catch (e: ApiException) {
            ui.update { it.copy(saving = false, error = "Liftosaur didn't accept that: ${e.message}") }
            false
        }
    }
}

/**
 * Settings → Plates & equipment. Lists the current gym's kit (from Liftosaur, so the Liftosaur app sees the same), and
 * edits plates, bar, sides, dumbbell racks and stacks in the units they're stamped in.
 */
@Composable
fun EquipmentScreen(ui: EquipmentUi, onSave: suspend (EquipmentItem, EquipmentSetup) -> Boolean, onClose: () -> Unit) {
    val c = Flow.colors
    var editing by remember { mutableStateOf<EquipmentItem?>(null) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    BackHandler { if (editing != null) editing = null else onClose() }

    Box(Modifier.fillMaxSize().background(c.bgBase)) {
        val open = editing
        if (open != null) {
            EquipmentEditor(open, ui.saving, ui.error, onCancel = { editing = null }) { edit ->
                scope.launch { if (onSave(open, edit)) editing = null }
            }
            return@Box
        }
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).statusBarsPadding().navigationBarsPadding()
                .padding(horizontal = FlowSpace.screenMargin).padding(bottom = FlowSpace.s32),
            verticalArrangement = Arrangement.spacedBy(FlowSpace.s12),
        ) {
            Header("Plates & equipment", onClose)
            Text(
                "Your gym in Liftosaur${ui.gymName?.let { ": $it" } ?: ""}. Plate counts are everything you own, both sides together. " +
                    "Changes save to Liftosaur and apply to your next workouts there too.",
                style = Flow.type.body, color = c.textSecondary,
            )
            ui.error?.let { Text(it, style = Flow.type.body, color = c.warning) }
            if (ui.loading) Text("Loading your gym…", style = Flow.type.body, color = c.textSecondary)
            ui.items.forEach { item ->
                Row(
                    Modifier.fillMaxWidth().flowPressable { editing = item }.flowCard(FlowRadius.card).padding(FlowSpace.s16)
                        .semantics(mergeDescendants = true) { contentDescription = "${item.name}: ${Equipment.summary(item.setup)}. Edit" },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(item.name, style = Flow.type.bodyLg, color = c.textPrimary)
                        Text(Equipment.summary(item.setup), style = Flow.type.caption, color = c.textSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                    Text(item.setup.unit.suffix, style = Flow.type.label, color = c.accent)
                    Icon(Icons.Rounded.ChevronRight, null, tint = c.textTertiary)
                }
            }
        }
    }
}

@Composable
private fun Header(title: String, onBack: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = FlowSpace.s16), verticalAlignment = Alignment.CenterVertically) {
        FlowTonalIconButton(Icons.AutoMirrored.Rounded.ArrowBack, "Back", onBack, size = 44.dp)
        Spacer(Modifier.width(12.dp))
        Text(title, style = Flow.type.titleMd, color = Flow.colors.textPrimary)
    }
}

private class PlateRow(weight: String, count: Int) {
    var weight by mutableStateOf(weight)
    var count by mutableStateOf(count)
}

private class RangeRow(from: String, to: String, step: String) {
    var from by mutableStateOf(from)
    var to by mutableStateOf(to)
    var step by mutableStateOf(step)
}

private fun num(v: Double) = Weight.formatNumber(v)
private fun String.toNum() = replace(',', '.').trim().toDoubleOrNull()

private val standardKg = listOf(25.0, 20.0, 15.0, 10.0, 5.0, 2.5, 1.25)
private val standardLb = listOf(45.0, 35.0, 25.0, 10.0, 5.0, 2.5)

@Composable
private fun EquipmentEditor(item: EquipmentItem, saving: Boolean, error: String?, onCancel: () -> Unit, onSave: (EquipmentSetup) -> Unit) {
    val c = Flow.colors
    val s = item.setup
    var unit by remember { mutableStateOf(s.unit) }
    // Plates
    var bar by remember { mutableStateOf((s as? EquipmentSetup.Plates)?.base?.let(::num) ?: "") }
    var sides by remember { mutableStateOf((s as? EquipmentSetup.Plates)?.sides ?: 2) }
    val plates = remember { mutableStateListOf<PlateRow>().apply { (s as? EquipmentSetup.Plates)?.plates?.sortedByDescending { it.first }?.forEach { add(PlateRow(num(it.first), it.second)) } } }
    // Ranges
    val ranges = remember { mutableStateListOf<RangeRow>().apply { (s as? EquipmentSetup.Ranges)?.ranges?.forEach { add(RangeRow(num(it.from), num(it.to), num(it.step))) } } }
    var values by remember { mutableStateOf((s as? EquipmentSetup.Ranges)?.values?.joinToString(", ") { num(it) } ?: "") }
    var base by remember { mutableStateOf((s as? EquipmentSetup.Ranges)?.base?.let(::num) ?: "") }

    fun build(): EquipmentSetup? = when (s) {
        is EquipmentSetup.Plates -> bar.toNum()?.let { barWeight -> EquipmentSetup.Plates(
            unit, barWeight, sides,
            plates.mapNotNull { r -> r.weight.toNum()?.takeIf { it > 0 }?.let { it to r.count } },
        ) }
        is EquipmentSetup.Ranges -> EquipmentSetup.Ranges(
            unit, s.type,
            ranges.mapNotNull { r -> WeightRange(r.from.toNum() ?: return@mapNotNull null, r.to.toNum() ?: return@mapNotNull null, r.step.toNum()?.takeIf { it > 0 } ?: return@mapNotNull null) },
            values.split(',', ' ').mapNotNull { it.toNum() },
            if (s.type == "stack") base.toNum() else null,
        )
        is EquipmentSetup.Other -> null
    }
    val built = build()

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).statusBarsPadding().navigationBarsPadding().imePadding()
            .padding(horizontal = FlowSpace.screenMargin).padding(bottom = FlowSpace.s32),
        verticalArrangement = Arrangement.spacedBy(FlowSpace.s12),
    ) {
        Header(item.name, onCancel)
        if (s is EquipmentSetup.Other) {
            Text("This is a ${s.type} setup. Edit it in the Liftosaur app; LiftoDroid uses it as it is.", style = Flow.type.body, color = c.textSecondary)
            return@Column
        }
        Text("Units these are stamped in", style = Flow.type.label, color = c.textSecondary)
        FlowSegmented(listOf(WeightUnit.KG to "Kilograms", WeightUnit.LB to "Pounds"), unit, { unit = it })
        Text(
            "Workouts in the other unit still load these plates: the target is converted, the plates aren't.",
            style = Flow.type.caption, color = c.textTertiary,
        )

        when (s) {
            is EquipmentSetup.Plates -> {
                Column(Modifier.fillMaxWidth().flowCard(FlowRadius.card).padding(FlowSpace.s16), verticalArrangement = Arrangement.spacedBy(FlowSpace.s12)) {
                    NumberField("Bar (empty) weight, ${unit.suffix}", bar, { bar = it }, Modifier.fillMaxWidth().testTag("bar-weight"))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Sides that take plates", style = Flow.type.bodyLg, color = c.textPrimary)
                            Text("A barbell has 2. Some machines load on 1.", style = Flow.type.caption, color = c.textSecondary)
                        }
                        FlowIconButton(Icons.Rounded.Remove, "Fewer sides", { sides = (sides - 1).coerceAtLeast(1) }, size = 44.dp)
                        Text("$sides", style = Flow.type.headline, color = c.textPrimary, modifier = Modifier.padding(horizontal = 12.dp))
                        FlowIconButton(Icons.Rounded.Add, "More sides", { sides = (sides + 1).coerceAtMost(10) }, size = 44.dp)
                    }
                }
                Text("Plates you own (total, all sides)", style = Flow.type.headline, color = c.textPrimary)
                plates.forEachIndexed { i, r ->
                    Row(Modifier.fillMaxWidth().flowCard(FlowRadius.card).padding(horizontal = FlowSpace.s12, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        NumberField(unit.suffix, r.weight, { r.weight = it }, Modifier.width(96.dp).testTag("plate-$i"))
                        Spacer(Modifier.width(8.dp))
                        FlowIconButton(Icons.Rounded.Remove, "Fewer ${r.weight} ${unit.suffix} plates", { r.count = (r.count - 1).coerceAtLeast(0) }, size = 40.dp)
                        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("${r.count}", style = Flow.type.headline, color = c.textPrimary)
                            Text("${r.count / sides} a side", style = Flow.type.caption, color = c.textTertiary)
                        }
                        FlowIconButton(Icons.Rounded.Add, "More ${r.weight} ${unit.suffix} plates", { r.count += 1 }, size = 40.dp)
                        FlowTonalIconButton(Icons.Rounded.Close, "Remove ${r.weight} ${unit.suffix} plates", { plates.removeAt(i) }, size = 36.dp)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(FlowSpace.s8)) {
                    FlowButton("Add plate", { plates.add(PlateRow("", sides)) }, Modifier.weight(1f), style = FlowButtonStyle.Tonal, icon = Icons.Rounded.Add, height = 44.dp)
                    FlowButton(
                        if (unit == WeightUnit.KG) "Standard kg set" else "Standard lb set",
                        {
                            plates.clear()
                            (if (unit == WeightUnit.KG) standardKg else standardLb).forEach { plates.add(PlateRow(num(it), 2 * sides)) }
                        },
                        Modifier.weight(1f), style = FlowButtonStyle.Tonal, height = 44.dp,
                    )
                }
                (built as? EquipmentSetup.Plates)?.let { p ->
                    val max = p.base + p.plates.sumOf { (w, n) -> w * (n / p.sides) * p.sides }
                    Text("Heaviest you can load: ${num(max)} ${unit.suffix}", style = Flow.type.label, color = c.textSecondary)
                }
            }
            is EquipmentSetup.Ranges -> {
                if (s.type == "stack") NumberField("Weight always lifted (sled, handle), ${unit.suffix}", base, { base = it }, Modifier.fillMaxWidth())
                Text(if (s.type == "electric") "Range" else "Weights you have", style = Flow.type.headline, color = c.textPrimary)
                ranges.forEachIndexed { i, r ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        NumberField("From", r.from, { r.from = it }, Modifier.weight(1f))
                        NumberField("To", r.to, { r.to = it }, Modifier.weight(1f))
                        NumberField("Step", r.step, { r.step = it }, Modifier.weight(1f))
                        if (s.type != "electric") FlowTonalIconButton(Icons.Rounded.Close, "Remove range", { ranges.removeAt(i) }, size = 36.dp)
                    }
                }
                if (s.type != "electric") {
                    FlowButton("Add range", { ranges.add(RangeRow("", "", if (unit == WeightUnit.KG) "2.5" else "5")) }, Modifier.fillMaxWidth(), style = FlowButtonStyle.Tonal, icon = Icons.Rounded.Add, height = 44.dp)
                    OutlinedTextField(values, { values = it }, label = { Text("Other single weights, e.g. 22.5, 27.5") }, modifier = Modifier.fillMaxWidth())
                }
                built?.let { Text(Equipment.summary(it), style = Flow.type.label, color = c.textSecondary) }
            }
            is EquipmentSetup.Other -> Unit
        }

        error?.let { Text(it, style = Flow.type.body, color = c.warning) }
        Spacer(Modifier.height(FlowSpace.s8))
        FlowButton(
            if (saving) "Saving…" else "Save to Liftosaur", { built?.let(onSave) }, Modifier.fillMaxWidth().testTag("equipment-save"),
            enabled = built != null && !saving, color = c.success, height = FlowTargets.primary,
        )
        if (built == null) Text("Fill in every number to save.", style = Flow.type.caption, color = c.warning)
    }
}

@Composable
private fun NumberField(label: String, value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier) {
    OutlinedTextField(
        value, { v -> onChange(v.filter { it.isDigit() || it == '.' || it == ',' }) },
        label = { Text(label, maxLines = 1) }, singleLine = true, modifier = modifier,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
    )
}
