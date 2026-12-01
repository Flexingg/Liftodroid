@file:OptIn(ExperimentalMaterial3Api::class)

package app.liftodroid.ui.workout

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.liftodroid.data.remote.ExerciseDataDto
import app.liftodroid.data.remote.WarmupDefaultSetDto
import app.liftodroid.domain.ExerciseHistory
import app.liftodroid.domain.ExerciseSession
import app.liftodroid.domain.Rm1Formula
import app.liftodroid.domain.Weight
import app.liftodroid.domain.WeightUnit
import app.liftodroid.domain.describe
import app.liftodroid.ui.components.ExerciseImage
import app.liftodroid.ui.components.FlowButton
import app.liftodroid.ui.components.FlowButtonStyle
import app.liftodroid.ui.components.FlowSegmented
import app.liftodroid.ui.components.TrendChart
import app.liftodroid.ui.components.TrendStyle
import app.liftodroid.ui.components.flowCard
import app.liftodroid.ui.theme.Flow
import app.liftodroid.ui.theme.FlowRadius
import app.liftodroid.ui.theme.FlowSpace
import app.liftodroid.ui.theme.FlowTargets
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val dateFmt = DateTimeFormatter.ofPattern("EEE d MMM yyyy").withZone(ZoneId.systemDefault())

/**
 * Everything you've done on one lift, opened from the workout screen without leaving it: best estimated 1RM,
 * last session, 1RM and volume trends, rep records, and a log of every past session with its sets.
 */
@Composable
fun ExerciseHistorySheet(
    state: HistorySheetState,
    exerciseData: ExerciseDataDto? = null,
    rm1Formula: Rm1Formula = Rm1Formula.RTS,
    onSaveRm1: ((String?) -> Unit)? = null,
    onSaveWarmups: ((List<WarmupDefaultSetDto>?) -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    val c = Flow.colors
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        // Opaque: this is reading material, not chrome.
        containerColor = c.surfaceSolid,
        shape = FlowRadius.sheet,
    ) {
        ExerciseHistoryContent(
            state = state,
            exerciseData = exerciseData,
            rm1Formula = rm1Formula,
            onSaveRm1 = onSaveRm1,
            onSaveWarmups = onSaveWarmups,
        )
    }
}

/** The sheet's body, separate from the sheet window so it can be rendered on its own. */
@Composable
fun ExerciseHistoryContent(
    state: HistorySheetState,
    exerciseData: ExerciseDataDto? = null,
    rm1Formula: Rm1Formula = Rm1Formula.RTS,
    onSaveRm1: ((String?) -> Unit)? = null,
    onSaveWarmups: ((List<WarmupDefaultSetDto>?) -> Unit)? = null,
) {
    val c = Flow.colors
    val h = state.history
    var editingRm1 by remember { mutableStateOf(false) }

    LazyColumn(
        contentPadding = PaddingValues(start = FlowSpace.screenMargin, end = FlowSpace.screenMargin, bottom = FlowSpace.s24),
        verticalArrangement = Arrangement.spacedBy(FlowSpace.s12),
        modifier = Modifier.navigationBarsPadding(),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ExerciseImage(state.ref.imageUrl, size = 56.dp, contentDescription = state.ref.name)
                if (state.ref.imageUrl != null) Spacer(Modifier.width(12.dp))
                Column {
                    Text(state.ref.name, style = Flow.type.titleLg, color = c.textPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    state.ref.equipment?.let { Text(it.replaceFirstChar(Char::uppercase), style = Flow.type.label, color = c.textSecondary) }
                }
            }
        }
        if (onSaveRm1 != null) {
            item {
                Rm1Card(
                    storedRm1 = exerciseData?.rm1,
                    bestE1rm = h?.progress?.bestE1rm?.let { Weight(it.value, h.unit) },
                    onEdit = { editingRm1 = true },
                )
            }
        }
        if (onSaveWarmups != null) {
            item {
                WarmupDefaultsCard(
                    warmups = exerciseData?.warmups,
                    defaultUnit = h?.unit ?: Weight.parse(exerciseData?.rm1)?.unit ?: WeightUnit.KG,
                    onSave = onSaveWarmups,
                )
            }
        }
        when {
            h == null -> item { Text("Loading your history…", style = Flow.type.bodyLg, color = c.textSecondary) }
            h.isEmpty -> item {
                Text(
                    "No past sessions of this lift yet. Once you finish a workout with it, its history shows up here.",
                    style = Flow.type.bodyLg, color = c.textSecondary,
                )
            }
            else -> {
                item { StatRow(h) }
                if (h.progress.e1rm.size >= 2) item {
                    ChartCard("Estimated 1RM") { TrendChart(h.progress.e1rm, h.unit.suffix) }
                }
                if (h.progress.volume.size >= 2) item {
                    ChartCard("Volume per session") { TrendChart(h.progress.volume, h.unit.suffix, style = TrendStyle.Bars) }
                }
                if (h.progress.repPrs.isNotEmpty()) item { RepRecords(h) }
                item { Text("Sessions", style = Flow.type.headline, color = c.textPrimary, modifier = Modifier.padding(top = 4.dp)) }
                items(h.sessions.take(30)) { SessionRow(it) }
                if (h.sessions.size > 30) item { Text("Showing the latest 30 of ${h.sessions.size}", style = Flow.type.caption, color = c.textSecondary) }
            }
        }
    }

    if (editingRm1 && onSaveRm1 != null) {
        Rm1EditDialog(
            exerciseName = state.ref.name,
            storedRm1 = exerciseData?.rm1,
            bestE1rm = h?.progress?.bestE1rm?.let { Weight(it.value, h.unit) },
            defaultUnit = h?.unit ?: Weight.parse(exerciseData?.rm1)?.unit ?: WeightUnit.KG,
            rm1Formula = rm1Formula,
            onDismiss = { editingRm1 = false },
            onSave = { newRm1 ->
                onSaveRm1(newRm1)
                editingRm1 = false
            },
        )
    }
}

@Composable
private fun Rm1Card(
    storedRm1: String?,
    bestE1rm: Weight?,
    onEdit: () -> Unit,
) {
    val c = Flow.colors
    val parsedStored = remember(storedRm1) { Weight.parse(storedRm1) }
    val storedLabel = parsedStored?.display() ?: storedRm1?.takeIf { it.isNotBlank() } ?: "Not set"
    Row(
        Modifier
            .fillMaxWidth()
            .flowCard(FlowRadius.card)
            .clickable(onClick = onEdit)
            .padding(FlowSpace.s16),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("1RM", style = Flow.type.headline, color = c.textPrimary)
            Text("Liftosaur 1RM: $storedLabel", style = Flow.type.body, color = if (parsedStored != null) c.accent else c.textSecondary)
            bestE1rm?.let {
                Text("Best e1RM from history: ${Weight.formatNumber1(it.value)} ${it.unit.suffix}", style = Flow.type.caption, color = c.textSecondary)
            }
        }
        Icon(Icons.Rounded.Edit, contentDescription = "Edit 1RM", tint = c.accent)
    }
}

private enum class Rm1EditMode { DIRECT, CALCULATOR }

@Composable
private fun Rm1EditDialog(
    exerciseName: String,
    storedRm1: String?,
    bestE1rm: Weight?,
    defaultUnit: WeightUnit,
    rm1Formula: Rm1Formula,
    onDismiss: () -> Unit,
    onSave: (String?) -> Unit,
) {
    val c = Flow.colors
    val parsedInitial = remember(storedRm1) { Weight.parse(storedRm1) }
    var mode by remember { mutableStateOf(Rm1EditMode.DIRECT) }
    var unit by remember { mutableStateOf(parsedInitial?.unit ?: defaultUnit) }
    var weightText by remember { mutableStateOf(parsedInitial?.let { Weight.formatNumber(it.value) } ?: "") }

    // Calculator inputs
    var calcWeight by remember { mutableStateOf(parsedInitial?.let { Weight.formatNumber(it.value) } ?: "") }
    var calcReps by remember { mutableStateOf("5") }
    var calcRpe by remember { mutableStateOf("10") }

    val computedRm1 = remember(calcWeight, calcReps, calcRpe, rm1Formula) {
        val w = calcWeight.replace(',', '.').toDoubleOrNull()
        val r = calcReps.toIntOrNull()
        val rpe = calcRpe.replace(',', '.').toDoubleOrNull() ?: 10.0
        if (w != null && r != null) Rm1Formula.estimate1Rm(w, r, rpe, rm1Formula) else null
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("1RM · $exerciseName") },
        text = {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(FlowSpace.s12),
            ) {
                FlowSegmented(
                    options = listOf(Rm1EditMode.DIRECT to "Direct", Rm1EditMode.CALCULATOR to "Rep Max Calculator"),
                    selected = mode,
                    onSelect = { mode = it },
                )
                FlowSegmented(
                    options = listOf(WeightUnit.KG to "kg", WeightUnit.LB to "lb"),
                    selected = unit,
                    onSelect = { nextUnit ->
                        if (nextUnit != unit) {
                            weightText.replace(',', '.').toDoubleOrNull()?.let { v ->
                                weightText = Weight.formatNumber(Weight(v, unit).to(nextUnit).value)
                            }
                            calcWeight.replace(',', '.').toDoubleOrNull()?.let { v ->
                                calcWeight = Weight.formatNumber(Weight(v, unit).to(nextUnit).value)
                            }
                            unit = nextUnit
                        }
                    },
                )
                when (mode) {
                    Rm1EditMode.DIRECT -> {
                        OutlinedTextField(
                            value = weightText,
                            onValueChange = { weightText = it },
                            label = { Text("1RM (${unit.suffix})") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        if (bestE1rm != null) {
                            val convertedBest = bestE1rm.to(unit)
                            FlowButton(
                                text = "Use best e1RM (${Weight.formatNumber1(convertedBest.value)} ${unit.suffix})",
                                onClick = { weightText = Weight.formatNumber1(convertedBest.value) },
                                modifier = Modifier.fillMaxWidth(),
                                style = FlowButtonStyle.Tonal,
                                height = FlowTargets.min,
                            )
                        }
                    }
                    Rm1EditMode.CALCULATOR -> {
                        Text("Using ${rm1Formula.label}", style = Flow.type.caption, color = c.textSecondary)
                        OutlinedTextField(
                            value = calcWeight,
                            onValueChange = { calcWeight = it },
                            label = { Text("Weight (${unit.suffix})") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(FlowSpace.s8)) {
                            OutlinedTextField(
                                value = calcReps,
                                onValueChange = { calcReps = it },
                                label = { Text("Reps") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier.weight(1f),
                            )
                            OutlinedTextField(
                                value = calcRpe,
                                onValueChange = { calcRpe = it },
                                label = { Text("RPE") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                modifier = Modifier.weight(1f),
                            )
                        }
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(androidx.compose.foundation.shape.RoundedCornerShape(FlowRadius.sm))
                                .background(c.surfaceRaised)
                                .padding(FlowSpace.s12),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("Estimated 1RM", style = Flow.type.label, color = c.textSecondary, modifier = Modifier.weight(1f))
                            Text(
                                computedRm1?.let { "${Weight.formatNumber1(it)} ${unit.suffix}" } ?: "—",
                                style = Flow.type.headline,
                                color = if (computedRm1 != null) c.accent else c.textTertiary,
                            )
                        }
                        if (computedRm1 != null) {
                            FlowButton(
                                text = "Apply ${Weight.formatNumber1(computedRm1)} ${unit.suffix}",
                                onClick = {
                                    weightText = Weight.formatNumber1(computedRm1)
                                    mode = Rm1EditMode.DIRECT
                                },
                                modifier = Modifier.fillMaxWidth(),
                                style = FlowButtonStyle.Tonal,
                                height = FlowTargets.min,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            val valueToSave = when (mode) {
                Rm1EditMode.DIRECT -> weightText.replace(',', '.').toDoubleOrNull()?.takeIf { it > 0 }?.let { Weight(it, unit).toApi() }
                Rm1EditMode.CALCULATOR -> computedRm1?.takeIf { it > 0 }?.let { Weight(it, unit).toApi() }
            }
            Row {
                TextButton(onClick = { onSave(null) }) {
                    Text("Clear", color = c.danger)
                }
                TextButton(
                    onClick = { if (valueToSave != null) onSave(valueToSave) },
                    enabled = valueToSave != null,
                ) {
                    Text("Save")
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        },
        containerColor = c.glassThick,
        shape = FlowRadius.dialog,
    )
}

private enum class WarmupMode { BUILT_IN, NONE, CUSTOM }

private data class WarmupRowDraft(
    val sets: String,
    val reps: String,
    val isPercentage: Boolean,
    val loadValue: String,
    val restSec: String,
    val threshold: String,
) {
    fun toDto(unit: WeightUnit): WarmupDefaultSetDto? {
        val repsInt = reps.trim().toIntOrNull()?.takeIf { it > 0 } ?: return null
        val setsInt = sets.trim().toIntOrNull()?.takeIf { it > 0 } ?: 1
        val loadNum = loadValue.replace(',', '.').trim().toDoubleOrNull()
        val weightStr = if (!isPercentage && loadNum != null) Weight(loadNum, unit).toApi() else null
        val pct = if (isPercentage) loadNum else null
        val timer = restSec.trim().toIntOrNull()?.takeIf { it >= 0 }
        val thresh = threshold.trim().takeIf { it.isNotEmpty() }?.let { raw ->
            raw.replace(',', '.').toDoubleOrNull()?.let { Weight(it, unit).toApi() } ?: raw
        }
        return WarmupDefaultSetDto(
            numberOfSets = setsInt,
            reps = repsInt,
            weight = weightStr,
            percentage = pct,
            timer = timer,
            threshold = thresh,
        )
    }

    companion object {
        fun fromDto(dto: WarmupDefaultSetDto): WarmupRowDraft {
            val isPct = dto.percentage != null || dto.weight == null
            val pct = dto.percentage
            val wt = dto.weight
            val load = when {
                pct != null -> Weight.formatNumber(pct)
                wt != null -> Weight.parse(wt)?.let { Weight.formatNumber(it.value) } ?: wt
                else -> ""
            }
            val thresh = dto.threshold?.let { Weight.parse(it)?.let { w -> Weight.formatNumber(w.value) } ?: it } ?: ""
            return WarmupRowDraft(
                sets = dto.numberOfSets.toString(),
                reps = dto.reps.toString(),
                isPercentage = isPct,
                loadValue = load,
                restSec = dto.timer?.toString() ?: "",
                threshold = thresh,
            )
        }

        fun blank() = WarmupRowDraft(
            sets = "1",
            reps = "5",
            isPercentage = true,
            loadValue = "50",
            restSec = "",
            threshold = "",
        )
    }
}

@Composable
private fun WarmupDefaultsCard(
    warmups: List<WarmupDefaultSetDto>?,
    defaultUnit: WeightUnit,
    onSave: (List<WarmupDefaultSetDto>?) -> Unit,
) {
    val c = Flow.colors
    var expanded by remember { mutableStateOf(false) }
    var mode by remember(warmups) {
        mutableStateOf(
            when {
                warmups == null -> WarmupMode.BUILT_IN
                warmups.isEmpty() -> WarmupMode.NONE
                else -> WarmupMode.CUSTOM
            },
        )
    }
    val rows = remember(warmups) {
        mutableStateListOf<WarmupRowDraft>().apply {
            if (!warmups.isNullOrEmpty()) addAll(warmups.map(WarmupRowDraft::fromDto))
        }
    }

    val summary = when (mode) {
        WarmupMode.BUILT_IN -> "Built-in Liftosaur warm-ups"
        WarmupMode.NONE -> "No warm-ups"
        WarmupMode.CUSTOM -> "${rows.size} custom warm-up ${if (rows.size == 1) "step" else "steps"}"
    }

    Column(
        Modifier
            .fillMaxWidth()
            .flowCard(FlowRadius.card)
            .padding(FlowSpace.s16),
        verticalArrangement = Arrangement.spacedBy(FlowSpace.s12),
    ) {
        Row(
            Modifier.fillMaxWidth().clickable { expanded = !expanded },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("Warm-up Defaults", style = Flow.type.headline, color = c.textPrimary)
                Text(summary, style = Flow.type.caption, color = c.textSecondary)
            }
            Text(if (expanded) "Hide" else "Edit", style = Flow.type.label, color = c.accent)
        }

        if (expanded) {
            FlowSegmented(
                options = listOf(
                    WarmupMode.BUILT_IN to "Built-in",
                    WarmupMode.NONE to "No warm-ups",
                    WarmupMode.CUSTOM to "Custom",
                ),
                selected = mode,
                onSelect = { next ->
                    mode = next
                    if (next == WarmupMode.CUSTOM && rows.isEmpty()) {
                        rows.add(WarmupRowDraft.blank())
                    }
                },
            )

            if (mode == WarmupMode.CUSTOM) {
                rows.forEachIndexed { idx, row ->
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(androidx.compose.foundation.shape.RoundedCornerShape(FlowRadius.sm))
                            .background(c.surfaceRaised.copy(alpha = 0.6f))
                            .border(1.dp, c.divider, androidx.compose.foundation.shape.RoundedCornerShape(FlowRadius.sm))
                            .padding(FlowSpace.s12),
                        verticalArrangement = Arrangement.spacedBy(FlowSpace.s8),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Warm-up ${idx + 1}", style = Flow.type.label, color = c.textPrimary, modifier = Modifier.weight(1f))
                            IconButton(
                                onClick = { rows.removeAt(idx) },
                                modifier = Modifier.size(32.dp),
                            ) {
                                Icon(Icons.Rounded.Delete, contentDescription = "Remove warm-up set", tint = c.danger, modifier = Modifier.size(18.dp))
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(FlowSpace.s8)) {
                            OutlinedTextField(
                                value = row.sets,
                                onValueChange = { rows[idx] = row.copy(sets = it) },
                                label = { Text("Sets") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier.weight(1f),
                            )
                            OutlinedTextField(
                                value = row.reps,
                                onValueChange = { rows[idx] = row.copy(reps = it) },
                                label = { Text("Reps") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier.weight(1f),
                            )
                        }
                        FlowSegmented(
                            options = listOf(true to "% of work", false to "Weight (${defaultUnit.suffix})"),
                            selected = row.isPercentage,
                            onSelect = { isPct -> rows[idx] = row.copy(isPercentage = isPct) },
                        )
                        OutlinedTextField(
                            value = row.loadValue,
                            onValueChange = { rows[idx] = row.copy(loadValue = it) },
                            label = { Text(if (row.isPercentage) "Percentage (%)" else "Weight (${defaultUnit.suffix})") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(FlowSpace.s8)) {
                            OutlinedTextField(
                                value = row.restSec,
                                onValueChange = { rows[idx] = row.copy(restSec = it) },
                                label = { Text("Rest (s)") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier.weight(1f),
                            )
                            OutlinedTextField(
                                value = row.threshold,
                                onValueChange = { rows[idx] = row.copy(threshold = it) },
                                label = { Text("Skip if <= (${defaultUnit.suffix})") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
                FlowButton(
                    text = "+ Add set",
                    onClick = { rows.add(WarmupRowDraft.blank()) },
                    modifier = Modifier.fillMaxWidth(),
                    style = FlowButtonStyle.Tonal,
                    height = FlowTargets.min,
                    icon = Icons.Rounded.Add,
                )
            }

            FlowButton(
                text = "Save",
                onClick = {
                    val payload: List<WarmupDefaultSetDto>? = when (mode) {
                        WarmupMode.BUILT_IN -> null
                        WarmupMode.NONE -> emptyList()
                        WarmupMode.CUSTOM -> rows.mapNotNull { it.toDto(defaultUnit) }
                    }
                    onSave(payload)
                    expanded = false
                },
                modifier = Modifier.fillMaxWidth(),
                height = FlowTargets.min,
            )
        }
    }
}

@Composable
private fun StatRow(h: ExerciseHistory) {
    val last = h.lastSession
    val top = last?.sets?.maxByOrNull { it.weight?.to(h.unit)?.value ?: 0.0 }
    Row(horizontalArrangement = Arrangement.spacedBy(FlowSpace.s8)) {
        Stat("Best e1RM", h.progress.bestE1rm?.let { "${Weight.formatNumber1(it.value)} ${h.unit.suffix}" } ?: "—", Modifier.weight(1f))
        Stat("Last top set", top?.let { "${it.reps} × ${it.weight?.takeIf { w -> w.value > 0 }?.display() ?: "BW"}" } ?: "—", Modifier.weight(1f))
        Stat("Sessions", h.sessions.size.toString(), Modifier.weight(1f))
    }
}

@Composable
private fun Stat(label: String, value: String, modifier: Modifier) {
    val c = Flow.colors
    Column(modifier.flowCard(FlowRadius.card).padding(horizontal = FlowSpace.s12, vertical = FlowSpace.s12)) {
        Text(label.uppercase(), style = Flow.type.caption, color = c.textSecondary, maxLines = 1)
        Text(value, style = Flow.type.headline, color = c.textPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun ChartCard(title: String, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().flowCard(FlowRadius.card).padding(FlowSpace.s16)) {
        Text(title, style = Flow.type.headline, color = Flow.colors.textPrimary)
        Spacer(Modifier.height(FlowSpace.s8))
        content()
    }
}

@Composable
private fun RepRecords(h: ExerciseHistory) {
    val c = Flow.colors
    Column(Modifier.fillMaxWidth().flowCard(FlowRadius.card).padding(FlowSpace.s16)) {
        Text("Rep records", style = Flow.type.headline, color = c.textPrimary)
        Spacer(Modifier.height(FlowSpace.s8))
        h.progress.repPrs.entries.take(10).forEach { (reps, w) ->
            Row(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
                Text("$reps ${if (reps == 1) "rep" else "reps"}", style = Flow.type.bodyLg, color = c.textSecondary, modifier = Modifier.weight(1f))
                Text(w.display(), style = Flow.type.bodyLg, color = c.textPrimary)
            }
        }
    }
}

@Composable
private fun SessionRow(s: ExerciseSession) {
    val c = Flow.colors
    Column(Modifier.fillMaxWidth().flowCard(FlowRadius.card).padding(FlowSpace.s16)) {
        Row {
            Text(s.date?.let(dateFmt::format) ?: "Unknown date", style = Flow.type.label, color = c.textPrimary, modifier = Modifier.weight(1f))
            s.dayName?.let { Text(it, style = Flow.type.caption, color = c.textSecondary) }
        }
        Spacer(Modifier.height(4.dp))
        Text(s.sets.describe(), style = Flow.type.bodyLg, color = c.textPrimary)
        if (s.warmups.isNotEmpty()) Text("Warm-up: ${s.warmups.describe()}", style = Flow.type.caption, color = c.textTertiary)
        s.note?.let { Text("“$it”", style = Flow.type.caption, color = c.textSecondary) }
    }
}
