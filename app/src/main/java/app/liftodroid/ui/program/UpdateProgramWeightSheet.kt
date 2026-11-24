@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package app.liftodroid.ui.program

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.liftodroid.domain.ProgramWeightSlot
import app.liftodroid.domain.Weight
import app.liftodroid.domain.WeightUnit
import app.liftodroid.ui.components.FlowButton
import app.liftodroid.ui.components.FlowButtonStyle
import app.liftodroid.ui.components.FlowTonalIconButton
import app.liftodroid.ui.components.flowCard
import app.liftodroid.ui.theme.Flow
import app.liftodroid.ui.theme.FlowRadius
import app.liftodroid.ui.theme.FlowSpace
import app.liftodroid.ui.theme.FlowTargets
import kotlin.math.abs

/**
 * In-workout sheet for propagating a weight deviation back into the current program's Liftoscript.
 * Lets the user review and fine-tune every scaled slot before saving via `PUT /programs/current`.
 */
@Composable
fun UpdateProgramWeightSheet(
    exerciseName: String,
    originalWeight: Weight,
    completedWeight: Weight,
    slots: List<ProgramWeightSlot>,
    saving: Boolean,
    error: String?,
    onDismiss: () -> Unit,
    onApply: (Map<String, Weight>) -> Unit,
) {
    val c = Flow.colors
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = c.surfaceSolid,
        shape = FlowRadius.sheet,
    ) {
        UpdateProgramWeightContent(
            exerciseName = exerciseName,
            originalWeight = originalWeight,
            completedWeight = completedWeight,
            slots = slots,
            saving = saving,
            error = error,
            onDismiss = onDismiss,
            onApply = onApply,
        )
    }
}

@Composable
fun UpdateProgramWeightContent(
    exerciseName: String,
    originalWeight: Weight,
    completedWeight: Weight,
    slots: List<ProgramWeightSlot>,
    saving: Boolean,
    error: String?,
    onDismiss: () -> Unit,
    onApply: (Map<String, Weight>) -> Unit,
) {
    val c = Flow.colors
    val weeks = remember(slots) { slots.map { it.week to it.weekName }.distinctBy { it.first }.sortedBy { it.first } }
    var selectedWeek by remember(slots) { mutableStateOf<Int?>(null) }

    val editedWeights = remember(slots) {
        mutableStateMapOf<String, Weight>().apply {
            slots.forEach { put(it.id, it.scaledWeight) }
        }
    }
    val textValues = remember(slots) {
        mutableStateMapOf<String, String>().apply {
            slots.forEach { put(it.id, Weight.formatNumber(it.scaledWeight.value)) }
        }
    }

    val filteredSlots = remember(slots, selectedWeek) {
        if (selectedWeek == null) slots else slots.filter { it.week == selectedWeek }
    }
    val grouped = remember(filteredSlots) {
        filteredSlots.groupBy { SlotGroupKey(it.week, it.weekName, it.dayInWeek, it.dayName) }
    }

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
                    Text("Update program weights", style = Flow.type.titleMd, color = c.textPrimary)
                    Text(
                        "Today you lifted ${completedWeight.display()} instead of ${originalWeight.display()}",
                        style = Flow.type.body,
                        color = c.textSecondary,
                    )
                    Text(
                        exerciseName,
                        style = Flow.type.label,
                        color = c.accent,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            if (weeks.size > 1) {
                item {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(FlowSpace.s8),
                    ) {
                        FilterChip(
                            selected = selectedWeek == null,
                            onClick = { selectedWeek = null },
                            label = { Text("All weeks") },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = c.accent.copy(alpha = 0.18f),
                                selectedLabelColor = c.accent,
                            ),
                        )
                        weeks.forEach { (w, wName) ->
                            FilterChip(
                                selected = selectedWeek == w,
                                onClick = { selectedWeek = if (selectedWeek == w) null else w },
                                label = { Text(wName ?: "Week $w") },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = c.accent.copy(alpha = 0.18f),
                                    selectedLabelColor = c.accent,
                                ),
                            )
                        }
                    }
                }
            }

            error?.let { msg ->
                item {
                    Text(msg, style = Flow.type.body, color = c.danger)
                }
            }

            if (slots.isEmpty() && error == null) {
                item {
                    Text(
                        "No fixed weights for $exerciseName were found in this program. It may use percentages of 1RM or a custom script.",
                        style = Flow.type.body,
                        color = c.textSecondary,
                    )
                }
            } else {
                grouped.forEach { (group, groupSlots) ->
                    item(key = "hdr-${group.week}-${group.dayInWeek}-${group.dayName}") {
                        val headerText = buildString {
                            if (weeks.size > 1) {
                                append(group.weekName ?: "Week ${group.week}")
                                append(" · ")
                            }
                            append(group.dayName)
                        }
                        Text(
                            headerText.uppercase(),
                            style = Flow.type.caption,
                            color = c.textSecondary,
                            modifier = Modifier.padding(top = FlowSpace.s4),
                        )
                    }
                    items(groupSlots, key = { it.id }) { slot ->
                        val current = editedWeights[slot.id] ?: slot.scaledWeight
                        val text = textValues[slot.id] ?: Weight.formatNumber(current.value)
                        SlotEditorRow(
                            slot = slot,
                            current = current,
                            text = text,
                            onStep = { delta ->
                                val step = if (current.unit == WeightUnit.KG) 2.5 else 5.0
                                val nextVal = (current.value + delta * step).coerceAtLeast(0.0)
                                val next = Weight(nextVal, current.unit)
                                editedWeights[slot.id] = next
                                textValues[slot.id] = Weight.formatNumber(nextVal)
                            },
                            onTextChange = { raw ->
                                val filtered = raw.filter { it.isDigit() || it == '.' || it == ',' }
                                textValues[slot.id] = filtered
                                filtered.replace(',', '.').toDoubleOrNull()?.takeIf { it >= 0.0 }?.let { v ->
                                    editedWeights[slot.id] = Weight(v, current.unit)
                                }
                            },
                        )
                    }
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
                text = if (saving) "Applying…" else "Apply to program",
                onClick = { onApply(editedWeights.toMap()) },
                modifier = Modifier.fillMaxWidth(),
                enabled = !saving && slots.isNotEmpty(),
                height = FlowTargets.primary,
            )
            FlowButton(
                text = "Cancel",
                onClick = onDismiss,
                modifier = Modifier.fillMaxWidth(),
                style = FlowButtonStyle.Tonal,
                height = FlowTargets.min,
                enabled = !saving,
            )
        }
    }
}

private data class SlotGroupKey(
    val week: Int,
    val weekName: String?,
    val dayInWeek: Int,
    val dayName: String,
)

@Composable
private fun SlotEditorRow(
    slot: ProgramWeightSlot,
    current: Weight,
    text: String,
    onStep: (Int) -> Unit,
    onTextChange: (String) -> Unit,
) {
    val c = Flow.colors
    val changed = abs(current.value - slot.originalWeight.value) > 1e-6
    Column(
        Modifier
            .fillMaxWidth()
            .flowCard(FlowRadius.card)
            .padding(FlowSpace.s12),
        verticalArrangement = Arrangement.spacedBy(FlowSpace.s8),
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                slot.setSpec,
                style = Flow.type.bodyLg,
                color = c.textPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(FlowSpace.s8))
            Text(
                "${slot.originalWeight.display()} → ${current.display()}",
                style = Flow.type.label,
                color = if (changed) c.accent else c.textSecondary,
            )
        }
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(FlowSpace.s8),
        ) {
            FlowTonalIconButton(
                icon = Icons.Rounded.Remove,
                contentDescription = "Decrease weight",
                onClick = { onStep(-1) },
                size = FlowTargets.min,
            )
            OutlinedTextField(
                value = text,
                onValueChange = onTextChange,
                singleLine = true,
                suffix = { Text(current.unit.suffix, style = Flow.type.label, color = c.textSecondary) },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.weight(1f),
            )
            FlowTonalIconButton(
                icon = Icons.Rounded.Add,
                contentDescription = "Increase weight",
                onClick = { onStep(+1) },
                size = FlowTargets.min,
            )
        }
    }
}
