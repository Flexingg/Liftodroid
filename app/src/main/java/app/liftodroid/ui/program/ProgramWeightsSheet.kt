@file:OptIn(ExperimentalMaterial3Api::class)

package app.liftodroid.ui.program

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.liftodroid.AppContainer
import app.liftodroid.data.remote.ExerciseDataDto
import app.liftodroid.data.remote.ProgramDto
import app.liftodroid.data.remote.ProgramUpdate
import app.liftodroid.domain.ProgramExerciseSummary
import app.liftodroid.domain.ProgramWeightScaler
import app.liftodroid.domain.Weight
import app.liftodroid.domain.WeightUnit
import app.liftodroid.ui.components.FlowButton
import app.liftodroid.ui.components.FlowButtonStyle
import app.liftodroid.ui.components.flowCard
import app.liftodroid.ui.theme.Flow
import app.liftodroid.ui.theme.FlowRadius
import app.liftodroid.ui.theme.FlowSpace
import app.liftodroid.ui.theme.FlowTargets
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.abs

private data class BulkExerciseRow(
    val summary: ProgramExerciseSummary,
    val matchedData: ExerciseDataDto?,
    val exerciseKey: String,
    val initialRm1: Weight?,
    val rm1Text: String,
    val rm1Unit: WeightUnit,
    val primaryWeight: Weight?,
    val weightText: String,
    val weightUnit: WeightUnit,
) {
    val rm1Changed: Boolean
        get() {
            val trimmed = rm1Text.trim()
            if (trimmed.isEmpty()) return initialRm1 != null
            val parsed = trimmed.replace(',', '.').toDoubleOrNull()?.takeIf { it > 0.0 } ?: return false
            val initial = initialRm1 ?: return true
            return initial.unit != rm1Unit || abs(initial.value - parsed) > 1e-6
        }

    val newRm1Api: String?
        get() {
            val trimmed = rm1Text.trim()
            if (trimmed.isEmpty()) return null
            val parsed = trimmed.replace(',', '.').toDoubleOrNull()?.takeIf { it > 0.0 } ?: return initialRm1?.toApi()
            return Weight(parsed, rm1Unit).toApi()
        }

    val weightChanged: Boolean
        get() {
            val initial = primaryWeight ?: return false
            val parsed = weightText.replace(',', '.').trim().toDoubleOrNull()?.takeIf { it > 0.0 } ?: return false
            return abs(initial.value - parsed) > 1e-6
        }

    val newWeight: Weight?
        get() {
            val initial = primaryWeight ?: return null
            val parsed = weightText.replace(',', '.').trim().toDoubleOrNull()?.takeIf { it > 0.0 } ?: return null
            return Weight(parsed, initial.unit)
        }
}

/**
 * Bulk setup sheet opened from Dashboard for setting program exercise working weights and 1RMs.
 */
@Composable
fun ProgramWeightsSheet(
    app: AppContainer,
    onDismiss: () -> Unit,
    onUpdated: () -> Unit,
) {
    val c = Flow.colors
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = c.surfaceSolid,
        shape = FlowRadius.sheet,
    ) {
        ProgramWeightsContent(app = app, onDismiss = onDismiss, onUpdated = onUpdated)
    }
}

@Composable
fun ProgramWeightsContent(
    app: AppContainer,
    onDismiss: () -> Unit,
    onUpdated: () -> Unit,
) {
    val c = Flow.colors
    val scope = rememberCoroutineScope()

    var loading by remember { mutableStateOf(true) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var program by remember { mutableStateOf<ProgramDto?>(null) }
    val rows = remember { mutableStateListOf<BulkExerciseRow>() }

    LaunchedEffect(Unit) {
        loading = true
        error = null
        try {
            val prefUnit = app.settings.prefs.first().unitPref.resolve(null)
            val (prog, exData) = coroutineScope {
                val progDeferred = async {
                    runCatching { app.insights.program(forceRefresh = true) }.getOrNull()
                        ?: app.insights.program(forceRefresh = false)
                }
                val dataDeferred = async {
                    runCatching { app.exerciseData.all(forceRefresh = true) }.getOrNull()
                        ?: app.exerciseData.all(forceRefresh = false)
                }
                progDeferred.await() to dataDeferred.await()
            }
            program = prog
            if (prog == null) {
                error = "Couldn't load your current program. Check your connection and try again."
            } else {
                val extracted = ProgramWeightScaler.extractExercises(prog.text)
                rows.clear()
                extracted.forEach { summary ->
                    val (rawName, rawEquip) = splitNameAndEquipment(summary.exerciseName)
                    val matched = matchExerciseData(exData, summary.exerciseName, rawName, rawEquip)
                        ?: runCatching { app.exerciseData.findByNameOrKey(rawName, rawEquip, forceRefresh = false) }.getOrNull()
                    val initialRm1 = matched?.rm1?.let { Weight.parse(it) }
                    val primaryWeight = summary.absoluteSlots.firstOrNull()?.originalWeight
                    val defaultRm1Unit = initialRm1?.unit ?: primaryWeight?.unit ?: prefUnit
                    val resolvedKey = matched?.key ?: buildFallbackExerciseKey(rawName, rawEquip)
                    rows += BulkExerciseRow(
                        summary = summary,
                        matchedData = matched,
                        exerciseKey = resolvedKey,
                        initialRm1 = initialRm1,
                        rm1Text = initialRm1?.let { Weight.formatNumber(it.value) } ?: "",
                        rm1Unit = defaultRm1Unit,
                        primaryWeight = primaryWeight,
                        weightText = primaryWeight?.let { Weight.formatNumber(it.value) } ?: "",
                        weightUnit = primaryWeight?.unit ?: prefUnit,
                    )
                }
            }
        } catch (e: Exception) {
            error = e.message ?: "Failed to load program weights"
        } finally {
            loading = false
        }
    }

    val hasAnyChanges = rows.any { it.rm1Changed || it.weightChanged }

    Column(
        Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .imePadding(),
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = false),
            contentPadding = PaddingValues(
                start = FlowSpace.screenMargin,
                end = FlowSpace.screenMargin,
                bottom = FlowSpace.s16,
            ),
            verticalArrangement = Arrangement.spacedBy(FlowSpace.s12),
        ) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(FlowSpace.s4)) {
                    Text("Weights & 1RMs", style = Flow.type.titleMd, color = c.textPrimary)
                    Text(
                        program?.name?.takeIf { it.isNotBlank() }?.let { "$it · Set working weights or 1RMs for each lift" }
                            ?: "Set working weights or 1RMs for each lift in your program",
                        style = Flow.type.body,
                        color = c.textSecondary,
                    )
                }
            }

            error?.let { msg ->
                item { Text(msg, style = Flow.type.body, color = c.danger) }
            }

            if (loading) {
                item { Text("Loading program exercises…", style = Flow.type.body, color = c.textSecondary) }
            } else if (rows.isEmpty() && error == null) {
                item { Text("No exercises found in the current program.", style = Flow.type.body, color = c.textSecondary) }
            } else {
                itemsIndexed(rows, key = { idx, r -> "${r.exerciseKey}:$idx" }) { index, row ->
                    BulkExerciseCard(
                        row = row,
                        onRm1Change = { newText ->
                            rows[index] = row.copy(rm1Text = newText.filter { it.isDigit() || it == '.' || it == ',' })
                        },
                        onToggleRm1Unit = {
                            val nextUnit = if (row.rm1Unit == WeightUnit.KG) WeightUnit.LB else WeightUnit.KG
                            val converted = row.rm1Text.replace(',', '.').toDoubleOrNull()?.let { v ->
                                Weight.formatNumber(Weight(v, row.rm1Unit).to(nextUnit).value)
                            } ?: row.rm1Text
                            rows[index] = row.copy(rm1Unit = nextUnit, rm1Text = converted)
                        },
                        onWeightChange = { newText ->
                            rows[index] = row.copy(weightText = newText.filter { it.isDigit() || it == '.' || it == ',' })
                        },
                    )
                }
            }
        }

        Column(
            Modifier
                .fillMaxWidth()
                .background(c.surfaceSolid)
                .padding(horizontal = FlowSpace.screenMargin, vertical = FlowSpace.s12),
            verticalArrangement = Arrangement.spacedBy(FlowSpace.s8),
        ) {
            FlowButton(
                text = if (saving) "Saving…" else "Save changes",
                onClick = {
                    val currentProgram = program ?: return@FlowButton
                    saving = true
                    error = null
                    scope.launch {
                        try {
                            for (row in rows) {
                                if (row.rm1Changed) {
                                    app.exerciseData.updateRm1(row.exerciseKey, row.newRm1Api)
                                }
                            }
                            var updatedText = currentProgram.text
                            val allEdits = linkedMapOf<String, Weight>()
                            for (row in rows) {
                                val initial = row.primaryWeight ?: continue
                                val nextWeight = row.newWeight ?: continue
                                if (!row.weightChanged) continue
                                val scaled = ProgramWeightScaler.planScale(
                                    programText = updatedText,
                                    exerciseName = row.summary.exerciseName,
                                    originalWeight = initial,
                                    completedWeight = nextWeight,
                                )
                                scaled.forEach { slot -> allEdits[slot.id] = slot.scaledWeight }
                            }
                            if (allEdits.isNotEmpty()) {
                                updatedText = ProgramWeightScaler.applyEdits(updatedText, allEdits)
                                val savedProg = app.api.updateProgram("current", ProgramUpdate(updatedText))
                                app.insights.cacheProgram(savedProg)
                                runCatching { app.workouts.next() }
                            }
                            app.toastMessage.value = "Program weights updated"
                            onUpdated()
                        } catch (e: Exception) {
                            error = e.message ?: "Failed to save changes"
                        } finally {
                            saving = false
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                enabled = !loading && !saving && hasAnyChanges,
                height = FlowTargets.primary,
            )
            FlowButton(
                text = "Close",
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth(),
                style = FlowButtonStyle.Tonal,
                height = FlowTargets.min,
                enabled = !saving,
            )
        }
    }
}

@Composable
private fun BulkExerciseCard(
    row: BulkExerciseRow,
    onRm1Change: (String) -> Unit,
    onToggleRm1Unit: () -> Unit,
    onWeightChange: (String) -> Unit,
) {
    val c = Flow.colors
    Column(
        Modifier
            .fillMaxWidth()
            .flowCard(FlowRadius.card)
            .padding(FlowSpace.s16),
        verticalArrangement = Arrangement.spacedBy(FlowSpace.s8),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                row.summary.exerciseName,
                style = Flow.type.headline,
                color = c.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(FlowSpace.s8))
            val badgeBg = if (row.summary.usesPercentage) c.accent.copy(alpha = 0.16f) else c.rest.copy(alpha = 0.16f)
            val badgeFg = if (row.summary.usesPercentage) c.accent else c.rest
            Box(
                Modifier
                    .clip(FlowRadius.pill)
                    .background(badgeBg)
                    .padding(horizontal = 10.dp, vertical = 4.dp),
            ) {
                Text(
                    if (row.summary.usesPercentage) "% of 1RM" else "Fixed weight",
                    style = Flow.type.caption,
                    color = badgeFg,
                )
            }
        }

        if (row.summary.sampleSpec.isNotEmpty()) {
            Text(
                row.summary.sampleSpec,
                style = Flow.type.caption,
                color = c.textSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }

        if (row.primaryWeight != null) {
            val distinctWeights = row.summary.absoluteSlots
                .map { it.originalWeight.display() }
                .distinct()
                .joinToString(", ")
            if (distinctWeights.isNotEmpty()) {
                Text(
                    "Programmed: $distinctWeights",
                    style = Flow.type.caption,
                    color = c.textTertiary,
                )
            }
            OutlinedTextField(
                value = row.weightText,
                onValueChange = onWeightChange,
                label = { Text("Working weight (${row.weightUnit.suffix})") },
                suffix = { Text(row.weightUnit.suffix, style = Flow.type.label, color = c.textSecondary) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.fillMaxWidth(),
            )
        }

        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(FlowSpace.s8),
        ) {
            OutlinedTextField(
                value = row.rm1Text,
                onValueChange = onRm1Change,
                label = { Text("1RM (${row.rm1Unit.suffix})") },
                placeholder = { Text("Not set") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.weight(1f),
            )
            Box(
                Modifier
                    .clip(FlowRadius.pill)
                    .background(c.accent.copy(alpha = 0.12f))
                    .clickable(onClick = onToggleRm1Unit)
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(row.rm1Unit.suffix, style = Flow.type.label, color = c.accent)
            }
        }
    }
}

private fun splitNameAndEquipment(raw: String): Pair<String, String?> {
    val idx = raw.indexOf(',')
    if (idx < 0) return raw.trim() to null
    val name = raw.substring(0, idx).trim()
    val equip = raw.substring(idx + 1).trim().takeIf { it.isNotEmpty() }
    return name to equip
}

private fun buildFallbackExerciseKey(name: String, equipment: String?): String {
    val cleanName = name.trim().lowercase().replace(Regex("""\s+"""), "_")
    val cleanEquip = equipment?.trim()?.lowercase()?.replace(Regex("""\s+"""), "_")
    return if (cleanEquip != null) "${cleanName}_${cleanEquip}" else cleanName
}

private fun matchExerciseData(
    list: List<ExerciseDataDto>,
    fullName: String,
    name: String,
    equipment: String?,
): ExerciseDataDto? {
    val candidateKeys = buildList {
        if (equipment != null) {
            add("${name}_${equipment}")
            add("${name.lowercase()}_${equipment.lowercase()}")
            add("${name.lowercase().replace(' ', '_')}_${equipment.lowercase()}")
        }
        add(fullName)
        add(name)
        add(name.lowercase())
        add(name.lowercase().replace(' ', '_'))
    }
    return list.firstOrNull { dto -> candidateKeys.any { it.equals(dto.key, ignoreCase = true) } }
        ?: list.firstOrNull { dto ->
            dto.exerciseName?.equals(name, ignoreCase = true) == true &&
                (equipment == null || dto.key.contains(equipment, ignoreCase = true))
        }
        ?: list.firstOrNull { dto -> dto.exerciseName?.equals(name, ignoreCase = true) == true }
}
