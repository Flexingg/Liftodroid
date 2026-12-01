@file:OptIn(ExperimentalMaterial3Api::class)

package app.liftodroid.ui.insights

import app.liftodroid.data.remote.DashboardPreviewWidget
import app.liftodroid.domain.liftograph.LgData
import app.liftodroid.domain.liftograph.LgDoc
import app.liftodroid.domain.liftograph.LgPoint
import app.liftodroid.domain.liftograph.LgWidget
import app.liftodroid.domain.liftograph.Liftograph
import app.liftodroid.domain.liftograph.LiftographEval
import app.liftodroid.data.remote.MeasurementValue
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.liftodroid.AppContainer
import app.liftodroid.data.remote.ApiException
import app.liftodroid.data.remote.DashboardDto
import app.liftodroid.data.remote.DashboardPreviewDto
import app.liftodroid.data.remote.DashboardPreviewMuscleGroup
import app.liftodroid.data.remote.DashboardPreviewSeries
import app.liftodroid.data.remote.DashboardSummaryDto
import app.liftodroid.domain.HistoryRecord
import app.liftodroid.domain.ProgressAnalytics
import app.liftodroid.domain.Rm1Formula
import app.liftodroid.domain.Weight
import app.liftodroid.domain.WeightUnit
import app.liftodroid.ui.components.FlowButton
import app.liftodroid.ui.components.FlowButtonStyle
import app.liftodroid.ui.components.FlowTonalIconButton
import app.liftodroid.ui.components.TrendChart
import app.liftodroid.ui.components.flowCard
import app.liftodroid.ui.components.flowPressable
import app.liftodroid.ui.theme.Flow
import app.liftodroid.ui.theme.FlowRadius
import app.liftodroid.ui.theme.FlowSpace
import kotlinx.coroutines.launch
import kotlin.math.abs

data class DashboardsUiState(
    val loading: Boolean = true,
    val dashboards: List<DashboardSummaryDto> = emptyList(),
    val selectedId: String? = null,
    val activeDashboard: DashboardDto? = null,
    val preview: DashboardPreviewDto? = null,
    val error: String? = null,
    /** The dashboard's Liftograph text, parsed: what LiftoDroid lays out and evaluates itself. */
    val doc: LgDoc? = null,
    /** Raw measurement series the dashboard reads (stats keys, plus bodyweight for scripts). */
    val measures: Map<String, List<MeasurementValue>> = emptyMap(),
)

internal enum class EditorMode { Create, Edit }

internal data class EditorDraft(
    val mode: EditorMode,
    val id: String? = null,
    val name: String = "",
    val text: String = "",
)

/**
 * Liftosaur Dashboards synced via [AppContainer.dashboards].
 * Provides both a standalone composable [DashboardsSection] and a [LazyListScope] helper
 * [dashboardsSectionItems] so it integrates smoothly inside [ProgressContent]'s `LazyColumn`.
 */
@Composable
fun DashboardsSection(
    app: AppContainer,
    history: List<HistoryRecord>,
    unit: WeightUnit = WeightUnit.KG,
    formula: Rm1Formula = Rm1Formula.EPLEY,
    onOpenWorkout: ((Long) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val stateHolder = rememberDashboardsController(app)
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(FlowSpace.s12)) {
        DashboardsTopBar(
            state = stateHolder.state,
            onSelect = stateHolder::select,
            onRefresh = stateHolder::refreshCurrent,
            onNew = stateHolder::openCreate,
            onEdit = stateHolder::openEdit,
        )
        DashboardsBodyContent(
            state = stateHolder.state,
            history = history,
            unit = unit,
            formula = formula,
            onOpenWorkout = onOpenWorkout,
        )
    }
    stateHolder.editor?.let { draft ->
        DashboardEditorSheet(
            app = app,
            draft = draft,
            canDelete = stateHolder.state.dashboards.size > 1 && draft.mode == EditorMode.Edit,
            onDismiss = { stateHolder.editor = null },
            onSaved = stateHolder::onSaved,
            onDeleted = stateHolder::onDeleted,
        )
    }
}

internal class DashboardsController(
    private val app: AppContainer,
    private val scope: kotlinx.coroutines.CoroutineScope,
) {
    var state by mutableStateOf(DashboardsUiState())
        private set
    var editor by mutableStateOf<EditorDraft?>(null)

    fun loadInitial(forceRefresh: Boolean = false) {
        scope.launch {
            state = state.copy(loading = true, error = null)
            try {
                val list = app.dashboards.list(forceRefresh)
                val targetId = state.selectedId?.takeIf { id -> list.any { it.id == id } }
                    ?: list.firstOrNull { it.isCurrent }?.id
                    ?: list.firstOrNull()?.id
                    ?: "current"
                val dash = app.dashboards.get(targetId, forceRefresh)
                val preview = dash?.let { app.dashboards.preview(it.id, it.text, forceRefresh) }
                state = DashboardsUiState(
                    loading = false,
                    dashboards = list,
                    selectedId = dash?.id ?: targetId,
                    activeDashboard = dash,
                    preview = preview,
                    error = null,
                )
                enrich(forceRefresh)
            } catch (e: ApiException) {
                state = state.copy(loading = false, error = e.message ?: "Failed to load dashboards.")
            } catch (e: Exception) {
                state = state.copy(loading = false, error = e.message ?: "Failed to load dashboards.")
            }
        }
    }

    fun select(id: String) {
        if (id == state.selectedId && state.activeDashboard != null) return
        scope.launch {
            state = state.copy(loading = true, selectedId = id, error = null)
            try {
                val dash = app.dashboards.get(id, forceRefresh = false)
                val preview = dash?.let { app.dashboards.preview(it.id, it.text, forceRefresh = false) }
                state = state.copy(loading = false, activeDashboard = dash, preview = preview, doc = null, measures = emptyMap())
                enrich(false)
            } catch (e: Exception) {
                state = state.copy(loading = false, error = e.message ?: "Could not load dashboard.")
            }
        }
    }

    fun refreshCurrent() {
        val id = state.selectedId
        if (id == null) {
            loadInitial(forceRefresh = true)
            return
        }
        scope.launch {
            state = state.copy(loading = true, error = null)
            try {
                val list = app.dashboards.list(forceRefresh = true)
                val dash = app.dashboards.get(id, forceRefresh = true)
                val preview = dash?.let { app.dashboards.preview(it.id, it.text, forceRefresh = true) }
                state = state.copy(loading = false, dashboards = list, activeDashboard = dash, preview = preview)
                enrich(true)
            } catch (e: Exception) {
                state = state.copy(loading = false, error = e.message ?: "Refresh failed.")
            }
        }
    }

    /** Parse the active dashboard and load the measurement series it uses; the charts are evaluated on the phone. */
    private suspend fun enrich(force: Boolean) {
        val dash = state.activeDashboard ?: return
        val doc = runCatching { Liftograph.parse(dash.text) }.getOrNull() ?: return
        val keys = doc.blocks.flatMap { it.items }.flatMap { w ->
            when (w) {
                is LgWidget.Graph -> w.series
                is LgWidget.Value -> listOf(w.series)
                else -> emptyList()
            }
        }.flatMap { s -> listOfNotNull(s.source?.takeIf { it.kind == "stats" }?.args?.firstOrNull(), "weight".takeIf { s.script != null }) }.toSet()
        state = state.copy(doc = doc)
        val measures = keys.associateWith { k -> runCatching { app.insights.measurement(k) }.getOrDefault(emptyList()) }
        state = state.copy(measures = measures)
    }

    fun openCreate() {
        editor = EditorDraft(
            mode = EditorMode.Create,
            name = "New Dashboard",
            text = "# Overview\n",
        )
    }

    fun openEdit() {
        val dash = state.activeDashboard ?: return
        editor = EditorDraft(
            mode = EditorMode.Edit,
            id = dash.id,
            name = dash.name,
            text = dash.text,
        )
    }

    fun onSaved(saved: DashboardDto) {
        editor = null
        scope.launch {
            state = state.copy(loading = true, selectedId = saved.id, activeDashboard = saved, error = null)
            try {
                val list = app.dashboards.list(forceRefresh = true)
                val preview = app.dashboards.preview(saved.id, saved.text, forceRefresh = true)
                state = state.copy(loading = false, dashboards = list, activeDashboard = saved, preview = preview)
                enrich(true)
            } catch (e: Exception) {
                state = state.copy(loading = false, error = e.message)
            }
        }
    }

    fun onDeleted(deletedId: String) {
        editor = null
        state = state.copy(selectedId = if (state.selectedId == deletedId) null else state.selectedId)
        loadInitial(forceRefresh = true)
    }
}

@Composable
internal fun rememberDashboardsController(app: AppContainer): DashboardsController {
    val scope = rememberCoroutineScope()
    val controller = remember(app) { DashboardsController(app, scope) }
    LaunchedEffect(controller) { controller.loadInitial(forceRefresh = false) }
    return controller
}

internal fun LazyListScope.dashboardsSectionItems(
    controller: DashboardsController,
    history: List<HistoryRecord>,
    unit: WeightUnit,
    formula: Rm1Formula,
    onOpenWorkout: ((Long) -> Unit)? = null,
) {
    val state = controller.state
    item(key = "dashboards-topbar") {
        DashboardsTopBar(
            state = state,
            onSelect = controller::select,
            onRefresh = controller::refreshCurrent,
            onNew = controller::openCreate,
            onEdit = controller::openEdit,
        )
    }
    if (state.loading && state.preview == null) {
        item(key = "dashboards-loading") {
            Text("Loading dashboards…", style = Flow.type.body, color = Flow.colors.textSecondary)
        }
    }
    state.error?.let { err ->
        item(key = "dashboards-error") {
            DiagnosticCard(title = "Could not sync dashboards", message = err)
        }
    }
    val preview = state.preview
    if (preview != null) {
        if (preview.errors.isNotEmpty()) {
            item(key = "dashboards-syntax-errors") {
                SyntaxErrorsBanner(preview)
            }
        }
        if (preview.widgets.isEmpty() && preview.errors.isEmpty()) {
            item(key = "dashboards-empty-widgets") {
                EmptyDashboardCard(onEdit = if (state.activeDashboard != null) controller::openEdit else null)
            }
        }
        val doc = state.doc
        if (doc != null) {
            items(doc.blocks.withIndex().toList(), key = { (idx, _) -> "block-${state.selectedId}-$idx" }) { (_, block) ->
                val data = rememberLgData(history, state.measures, unit, formula)
                val match = remember(doc, preview) { matchPreview(doc, preview) }
                LgBlockView(block, { w -> match[w] }, data, history)
            }
        } else {
            items(preview.widgets.withIndex().toList(), key = { (idx, w) -> "widget-$idx-${w.kind}-${w.name.orEmpty()}" }) { (_, widget) ->
                DashboardWidgetCard(
                    widget = widget,
                    history = history,
                    unit = unit,
                    formula = formula,
                    onOpenWorkout = onOpenWorkout,
                )
            }
        }
    } else if (!state.loading && state.error == null) {
        item(key = "dashboards-empty") {
            EmptyDashboardCard(onEdit = controller::openCreate)
        }
    }
}

@Composable
private fun DashboardsTopBar(
    state: DashboardsUiState,
    onSelect: (String) -> Unit,
    onRefresh: () -> Unit,
    onNew: () -> Unit,
    onEdit: () -> Unit,
) {
    val c = Flow.colors
    Column(verticalArrangement = Arrangement.spacedBy(FlowSpace.s8)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(FlowSpace.s8)) {
            Row(
                Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(FlowSpace.s8),
            ) {
                state.dashboards.forEach { d ->
                    val on = d.id == state.selectedId
                    Box(
                        Modifier
                            .flowPressable(small = true) { onSelect(d.id) }
                            .clip(FlowRadius.pill)
                            .background(if (on) c.accent else c.accent.copy(alpha = 0.10f))
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                    ) {
                        Text(d.name.ifBlank { "Dashboard" }, style = Flow.type.label, color = if (on) c.onAccent else c.textPrimary, maxLines = 1)
                    }
                }
            }
            FlowTonalIconButton(Icons.Rounded.Refresh, "Refresh dashboard", onRefresh, size = 40.dp)
            FlowTonalIconButton(Icons.Rounded.Add, "New dashboard", onNew, size = 40.dp)
            if (state.activeDashboard != null) {
                FlowTonalIconButton(Icons.Rounded.Edit, "Edit dashboard", onEdit, size = 40.dp)
            }
        }
    }
}

@Composable
private fun DashboardsBodyContent(
    state: DashboardsUiState,
    history: List<HistoryRecord>,
    unit: WeightUnit,
    formula: Rm1Formula,
    onOpenWorkout: ((Long) -> Unit)?,
) {
    val c = Flow.colors
    if (state.loading && state.preview == null) {
        Text("Loading dashboards…", style = Flow.type.body, color = c.textSecondary)
    }
    state.error?.let { err ->
        DiagnosticCard(title = "Could not sync dashboards", message = err)
    }
    val preview = state.preview ?: return
    if (preview.errors.isNotEmpty()) {
        SyntaxErrorsBanner(preview)
    }
    if (preview.widgets.isEmpty() && preview.errors.isEmpty()) {
        EmptyDashboardCard(onEdit = null)
        return
    }
    val doc = state.doc
    if (doc != null) {
        val data = rememberLgData(history, state.measures, unit, formula)
        val match = remember(doc, preview) { matchPreview(doc, preview) }
        doc.blocks.forEach { block -> LgBlockView(block, { w -> match[w] }, data, history) }
        return
    }
    preview.widgets.forEach { widget ->
        DashboardWidgetCard(
            widget = widget,
            history = history,
            unit = unit,
            formula = formula,
            onOpenWorkout = onOpenWorkout,
        )
    }
}

/** History and measurements as the Liftograph evaluator wants them (local time zone, display units). */
@Composable
internal fun rememberLgData(
    history: List<HistoryRecord>,
    measures: Map<String, List<MeasurementValue>>,
    unit: WeightUnit,
    formula: Rm1Formula,
): LgData = remember(history, measures, unit, formula) {
    val stats = measures.mapValues { (key, vs) ->
        vs.mapNotNull { v ->
            LiftographEval.measurementValue(key, v.value, unit)
                ?.let { LgPoint(java.time.Instant.ofEpochMilli(v.timestamp), it) }
        }.sortedBy { it.t }
    }
    LgData(
        history = history, stats = stats, unit = unit, formula = formula,
        firstDayOfWeek = java.time.temporal.WeekFields.of(java.util.Locale.getDefault()).firstDayOfWeek,
    )
}

/** Pairs each parsed widget with the server's preview of it (same order, same kind), for fallback numbers. */
internal fun matchPreview(doc: LgDoc, preview: DashboardPreviewDto): Map<LgWidget, DashboardPreviewWidget> {
    fun kind(w: LgWidget) = when (w) {
        is LgWidget.Text -> "text"
        is LgWidget.Graph -> "graph"
        is LgWidget.Value -> "value"
        is LgWidget.Muscles -> "muscles"
        is LgWidget.Calendar -> "calendar"
        is LgWidget.Unknown -> "?"
    }
    val out = HashMap<LgWidget, DashboardPreviewWidget>()
    var j = 0
    doc.blocks.flatMap { it.items }.forEach { w ->
        val k = kind(w)
        val at = (j until preview.widgets.size).firstOrNull { preview.widgets[it].kind.equals(k, ignoreCase = true) } ?: return@forEach
        out[w] = preview.widgets[at]
        j = at + 1
    }
    return out
}

@Composable
private fun SyntaxErrorsBanner(preview: DashboardPreviewDto) {
    val c = Flow.colors
    Column(
        Modifier
            .fillMaxWidth()
            .flowCard(FlowRadius.card, glow = c.danger)
            .padding(FlowSpace.s16),
        verticalArrangement = Arrangement.spacedBy(FlowSpace.s4),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(FlowSpace.s8)) {
            Icon(Icons.Rounded.ErrorOutline, contentDescription = null, tint = c.danger, modifier = Modifier.size(18.dp))
            Text("Liftograph errors (${preview.errors.size})", style = Flow.type.headline, color = c.danger)
        }
        preview.errors.forEach { e ->
            val loc = if (e.line > 0) "Line ${e.line}: " else ""
            Text("$loc${e.message}", style = Flow.type.caption, color = c.textPrimary)
        }
    }
}

@Composable
private fun EmptyDashboardCard(onEdit: (() -> Unit)?) {
    val c = Flow.colors
    Column(
        Modifier.fillMaxWidth().flowCard(FlowRadius.card).padding(FlowSpace.s16),
        verticalArrangement = Arrangement.spacedBy(FlowSpace.s8),
    ) {
        Text("No widgets yet", style = Flow.type.headline, color = c.textPrimary)
        Text(
            "Add Liftograph widgets to track custom metrics, muscle volume, streaks, and lift charts.",
            style = Flow.type.body,
            color = c.textSecondary,
        )
        if (onEdit != null) {
            FlowButton("Edit dashboard", onEdit, Modifier.fillMaxWidth(), style = FlowButtonStyle.Tonal, height = 48.dp)
        }
    }
}

@Composable
internal fun DashboardWidgetCard(
    widget: DashboardPreviewWidget,
    history: List<HistoryRecord>,
    unit: WeightUnit,
    formula: Rm1Formula,
    onOpenWorkout: ((Long) -> Unit)? = null,
) {
    when (widget.kind.lowercase()) {
        "value", "stat" -> ValueWidgetCard(widget)
        "muscles" -> MusclesWidgetCard(widget)
        "calendar" -> CalendarWidgetCard(widget)
        "graph" -> GraphWidgetCard(widget, history, unit, formula, onOpenWorkout)
        "text" -> TextWidgetCard(widget)
        "error", "unsupported" -> DiagnosticCard(
            title = widget.name ?: widget.kind.replaceFirstChar(Char::uppercase),
            message = widget.error ?: widget.message ?: "Unsupported widget (${widget.kind})",
        )
        else -> DiagnosticCard(
            title = widget.name ?: "Widget",
            message = widget.error ?: widget.message ?: "Unsupported widget kind: ${widget.kind}",
        )
    }
}

@Composable
private fun ValueWidgetCard(w: DashboardPreviewWidget) {
    val c = Flow.colors
    Column(Modifier.fillMaxWidth().flowCard(FlowRadius.card).padding(FlowSpace.s16)) {
        val header = w.name ?: w.caption ?: "Metric"
        Text(header.uppercase(), style = Flow.type.caption, color = c.textSecondary)
        Spacer(Modifier.height(FlowSpace.s4))
        if (w.error != null) {
            Text(w.error.orEmpty(), style = Flow.type.body, color = c.danger)
            return@Column
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(FlowSpace.s12)) {
            val formattedValue = w.value?.let { v ->
                val num = if (v % 1.0 == 0.0) Weight.formatNumber(v) else Weight.formatNumber1(v)
                if (w.unit.isNullOrBlank()) num else "$num ${w.unit}"
            } ?: if (w.isEmpty) "—" else "—"
            Text(formattedValue, style = Flow.type.titleLg, color = c.textPrimary, modifier = Modifier.weight(1f))
            w.delta?.let { d ->
                val positive = d >= 0.0
                val badgeColor = if (positive) c.success else c.danger
                val sign = if (positive) "+" else "−"
                val absStr = if (abs(d) % 1.0 == 0.0) Weight.formatNumber(abs(d)) else Weight.formatNumber1(abs(d))
                val suffix = w.unit?.takeIf { it.isNotBlank() }?.let { " $it" }.orEmpty()
                Box(
                    Modifier
                        .clip(FlowRadius.pill)
                        .background(badgeColor.copy(alpha = 0.16f))
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                ) {
                    Text("$sign$absStr$suffix", style = Flow.type.caption, color = badgeColor)
                }
            }
        }
        w.rowCaption?.takeIf { it.isNotBlank() }?.let {
            Spacer(Modifier.height(FlowSpace.s4))
            Text(it, style = Flow.type.caption, color = c.textSecondary)
        }
    }
}

@Composable
private fun MusclesWidgetCard(w: DashboardPreviewWidget) {
    val c = Flow.colors
    val maxSets = w.groups.maxOfOrNull { it.sets }?.takeIf { it > 0.0 } ?: 1.0
    Column(Modifier.fillMaxWidth().flowCard(FlowRadius.card).padding(FlowSpace.s16)) {
        Text(w.name ?: "Muscle volume", style = Flow.type.headline, color = c.textPrimary)
        w.window?.let { win ->
            if (win.from.isNotBlank() || win.to.isNotBlank()) {
                Text("${win.from} → ${win.to}", style = Flow.type.caption, color = c.textSecondary)
            }
        }
        if (w.error != null) {
            Spacer(Modifier.height(FlowSpace.s8))
            Text(w.error.orEmpty(), style = Flow.type.body, color = c.danger)
            return@Column
        }
        if (w.groups.isEmpty()) {
            Spacer(Modifier.height(FlowSpace.s8))
            Text("No muscle sets logged in this window.", style = Flow.type.body, color = c.textSecondary)
            return@Column
        }
        Spacer(Modifier.height(FlowSpace.s12))
        w.groups.forEach { g ->
            MuscleBarRow(g, maxSets)
        }
        if (w.truncated) {
            Spacer(Modifier.height(FlowSpace.s4))
            Text("Showing top muscle groups", style = Flow.type.caption, color = c.textTertiary)
        }
    }
}

@Composable
private fun MuscleBarRow(g: DashboardPreviewMuscleGroup, maxSets: Double) {
    val c = Flow.colors
    val label = g.name.ifBlank { g.key.replaceFirstChar(Char::uppercase) }
    val setsText = if (g.sets % 1.0 == 0.0) Weight.formatNumber(g.sets) else Weight.formatNumber1(g.sets)
    Column(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = Flow.type.body, color = c.textPrimary, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("$setsText sets/wk", style = Flow.type.label, color = c.textSecondary)
        }
        Spacer(Modifier.height(4.dp))
        Box(Modifier.fillMaxWidth().height(6.dp).clip(FlowRadius.pill).background(c.accent.copy(alpha = 0.12f))) {
            Box(
                Modifier
                    .fillMaxWidth((g.sets / maxSets).toFloat().coerceIn(0.03f, 1f))
                    .height(6.dp)
                    .clip(FlowRadius.pill)
                    .background(c.accent),
            )
        }
    }
}

@Composable
private fun CalendarWidgetCard(w: DashboardPreviewWidget) {
    val c = Flow.colors
    Column(Modifier.fillMaxWidth().flowCard(FlowRadius.card).padding(FlowSpace.s16)) {
        Text(w.name ?: "Training consistency", style = Flow.type.headline, color = c.textPrimary)
        w.window?.let { win ->
            if (win.from.isNotBlank() || win.to.isNotBlank()) {
                Text("${win.from} → ${win.to}", style = Flow.type.caption, color = c.textSecondary)
            }
        }
        Spacer(Modifier.height(FlowSpace.s12))
        Row(horizontalArrangement = Arrangement.spacedBy(FlowSpace.s8)) {
            Column(Modifier.weight(1f).clip(androidx.compose.foundation.shape.RoundedCornerShape(FlowRadius.md)).background(c.accent.copy(alpha = 0.10f)).padding(FlowSpace.s12)) {
                Text("WORKOUTS", style = Flow.type.caption, color = c.textSecondary)
                Text("${w.total}", style = Flow.type.titleMd, color = c.textPrimary)
            }
            val streakHighlight = w.streakWeeks > 0
            Column(
                Modifier
                    .weight(1f)
                    .clip(androidx.compose.foundation.shape.RoundedCornerShape(FlowRadius.md))
                    .background((if (streakHighlight) c.record else c.accent).copy(alpha = 0.12f))
                    .padding(FlowSpace.s12),
            ) {
                Text("WEEK STREAK", style = Flow.type.caption, color = c.textSecondary)
                Text("${w.streakWeeks}", style = Flow.type.titleMd, color = if (streakHighlight) c.record else c.textPrimary)
            }
        }
    }
}

@Composable
private fun GraphWidgetCard(
    w: DashboardPreviewWidget,
    history: List<HistoryRecord>,
    unit: WeightUnit,
    formula: Rm1Formula,
    onOpenWorkout: ((Long) -> Unit)?,
) {
    val c = Flow.colors
    val labels = remember(history) { ProgressAnalytics.exerciseLabels(history) }
    Column(Modifier.fillMaxWidth().flowCard(FlowRadius.card).padding(FlowSpace.s16)) {
        Text(w.name ?: w.caption ?: "Graph", style = Flow.type.headline, color = c.textPrimary)
        w.window?.let { win ->
            if (win.from.isNotBlank() || win.to.isNotBlank()) {
                Text("${win.from} → ${win.to}", style = Flow.type.caption, color = c.textSecondary)
            }
        }
        if (w.error != null) {
            Spacer(Modifier.height(FlowSpace.s8))
            Text(w.error.orEmpty(), style = Flow.type.body, color = c.danger)
            return@Column
        }
        Spacer(Modifier.height(FlowSpace.s12))
        if (w.series.isNotEmpty()) {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(FlowSpace.s8),
            ) {
                w.series.forEach { s ->
                    SeriesSummaryChip(s)
                }
            }
        }

        // Match any series name against the user's loaded HistoryRecords and embed an interactive TrendChart.
        val matchedLabels = remember(w.series, labels) {
            w.series.mapNotNull { s ->
                val rawName = s.name?.trim().orEmpty()
                if (rawName.isEmpty()) null else matchHistoryLabel(rawName, labels)
            }.distinct()
        }
        matchedLabels.forEach { matched ->
            val progress = remember(history, matched, unit, formula) {
                ProgressAnalytics.forExercise(history, matched, unit, formula)
            }
            if (progress.e1rm.size >= 2) {
                Spacer(Modifier.height(FlowSpace.s12))
                Text(matched, style = Flow.type.label, color = c.textSecondary)
                Spacer(Modifier.height(FlowSpace.s4))
                TrendChart(
                    points = progress.e1rm,
                    unitLabel = progress.unit.suffix,
                    showRangePills = true,
                    onOpenWorkout = onOpenWorkout,
                )
            }
        }
    }
}

@Composable
private fun SeriesSummaryChip(s: DashboardPreviewSeries) {
    val c = Flow.colors
    Column(
        Modifier
            .clip(androidx.compose.foundation.shape.RoundedCornerShape(FlowRadius.md))
            .background(c.accent.copy(alpha = 0.08f))
            .border(1.dp, c.divider, androidx.compose.foundation.shape.RoundedCornerShape(FlowRadius.md))
            .padding(horizontal = FlowSpace.s12, vertical = FlowSpace.s8),
    ) {
        Text(s.name ?: "Series", style = Flow.type.label, color = c.textPrimary, maxLines = 1)
        if (s.message != null && s.status != "ready") {
            Text(s.message.orEmpty(), style = Flow.type.caption, color = c.warning, maxLines = 2)
        } else {
            val latest = s.last?.y?.let { formatNum(it) } ?: "—"
            val suffix = s.unit?.takeIf { it.isNotBlank() }?.let { " $it" }.orEmpty()
            val first = s.first
            val last = s.last
            val delta = if (first != null && last != null) {
                val d = last.y - first.y
                val sign = if (d >= 0) "+" else "−"
                " · $sign${formatNum(abs(d))}$suffix"
            } else ""
            Text("$latest$suffix$delta", style = Flow.type.caption, color = c.textPrimary)
            Text("${s.pointCount} pts", style = Flow.type.caption, color = c.textTertiary)
        }
    }
}

@Composable
private fun TextWidgetCard(w: DashboardPreviewWidget) {
    val c = Flow.colors
    Column(Modifier.fillMaxWidth().flowCard(FlowRadius.card).padding(FlowSpace.s16)) {
        w.name?.takeIf { it.isNotBlank() }?.let {
            Text(it, style = Flow.type.headline, color = c.textPrimary)
            Spacer(Modifier.height(FlowSpace.s4))
        }
        Text(
            w.markdown ?: w.caption ?: w.message ?: "",
            style = Flow.type.body,
            color = c.textSecondary,
        )
    }
}

@Composable
private fun DiagnosticCard(title: String, message: String) {
    val c = Flow.colors
    Column(
        Modifier
            .fillMaxWidth()
            .flowCard(FlowRadius.card)
            .padding(FlowSpace.s16),
        verticalArrangement = Arrangement.spacedBy(FlowSpace.s4),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(FlowSpace.s8)) {
            Icon(Icons.Rounded.ErrorOutline, contentDescription = null, tint = c.warning, modifier = Modifier.size(18.dp))
            Text(title, style = Flow.type.headline, color = c.textPrimary)
        }
        Text(message, style = Flow.type.body, color = c.textSecondary)
    }
}

@Composable
private fun DashboardEditorSheet(
    app: AppContainer,
    draft: EditorDraft,
    canDelete: Boolean,
    onDismiss: () -> Unit,
    onSaved: (DashboardDto) -> Unit,
    onDeleted: (String) -> Unit,
) {
    val c = Flow.colors
    val scope = rememberCoroutineScope()
    var name by remember(draft) { mutableStateOf(draft.name) }
    var text by remember(draft) { mutableStateOf(draft.text) }
    var busy by remember { mutableStateOf(false) }
    var previewInfo by remember { mutableStateOf<DashboardPreviewDto?>(null) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = c.surfaceSolid,
        shape = FlowRadius.sheet,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = FlowSpace.screenMargin, vertical = FlowSpace.s12),
            verticalArrangement = Arrangement.spacedBy(FlowSpace.s12),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (draft.mode == EditorMode.Create) "New dashboard" else "Edit dashboard",
                    style = Flow.type.titleMd,
                    color = c.textPrimary,
                    modifier = Modifier.weight(1f),
                )
                if (canDelete && draft.id != null) {
                    TextButton(
                        enabled = !busy,
                        onClick = {
                            scope.launch {
                                busy = true
                                errorMsg = null
                                try {
                                    app.dashboards.delete(draft.id)
                                    onDeleted(draft.id)
                                } catch (e: Exception) {
                                    errorMsg = e.message ?: "Delete failed."
                                } finally {
                                    busy = false
                                }
                            }
                        },
                    ) {
                        Icon(Icons.Rounded.Delete, contentDescription = null, tint = c.danger, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("Delete", color = c.danger)
                    }
                }
            }

            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text("Dashboard name") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                label = { Text("Liftograph script") },
                textStyle = TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp, lineHeight = 18.sp),
                minLines = 6,
                maxLines = 14,
                modifier = Modifier.fillMaxWidth(),
            )

            errorMsg?.let { msg ->
                Text(msg, style = Flow.type.caption, color = c.danger)
            }

            previewInfo?.let { pv ->
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(androidx.compose.foundation.shape.RoundedCornerShape(FlowRadius.md))
                        .background(if (pv.errors.isEmpty()) c.success.copy(alpha = 0.12f) else c.danger.copy(alpha = 0.12f))
                        .padding(FlowSpace.s12),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        "Preview: ${pv.widgets.size} widgets, ${pv.errors.size} errors",
                        style = Flow.type.label,
                        color = if (pv.errors.isEmpty()) c.success else c.danger,
                    )
                    pv.errors.forEach { err ->
                        val loc = if (err.line > 0) "Line ${err.line}: " else ""
                        Text("$loc${err.message}", style = Flow.type.caption, color = c.textPrimary)
                    }
                }
            }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(FlowSpace.s8)) {
                FlowButton(
                    text = "Preview",
                    onClick = {
                        scope.launch {
                            busy = true
                            errorMsg = null
                            try {
                                previewInfo = app.api.previewDashboard(text)
                            } catch (e: Exception) {
                                errorMsg = e.message ?: "Preview failed."
                            } finally {
                                busy = false
                            }
                        }
                    },
                    modifier = Modifier.weight(1f),
                    style = FlowButtonStyle.Tonal,
                    height = 48.dp,
                    enabled = !busy,
                )
                FlowButton(
                    text = "Save",
                    onClick = {
                        scope.launch {
                            busy = true
                            errorMsg = null
                            try {
                                val saved = when (draft.mode) {
                                    EditorMode.Create -> app.dashboards.create(
                                        name = name.trim().takeIf { it.isNotEmpty() },
                                        text = text,
                                        makeCurrent = true,
                                    )
                                    EditorMode.Edit -> app.dashboards.update(
                                        id = draft.id!!,
                                        name = name.trim().takeIf { it.isNotEmpty() },
                                        text = text,
                                    )
                                }
                                onSaved(saved)
                            } catch (e: Exception) {
                                errorMsg = e.message ?: "Save failed."
                            } finally {
                                busy = false
                            }
                        }
                    },
                    modifier = Modifier.weight(1f),
                    style = FlowButtonStyle.Primary,
                    height = 48.dp,
                    enabled = !busy && text.isNotBlank(),
                )
            }
            Spacer(Modifier.height(FlowSpace.s8))
        }
    }
}

private fun matchHistoryLabel(seriesName: String, historyLabels: List<String>): String? {
    val normSeries = seriesName.lowercase().filter { it.isLetterOrDigit() }
    if (normSeries.isEmpty()) return null
    historyLabels.firstOrNull { it.equals(seriesName, ignoreCase = true) }?.let { return it }
    historyLabels.firstOrNull { it.lowercase().filter(Char::isLetterOrDigit) == normSeries }?.let { return it }
    return historyLabels.firstOrNull { label ->
        val normLabel = label.lowercase().filter(Char::isLetterOrDigit)
        normLabel.contains(normSeries) || normSeries.contains(normLabel)
    }
}

private fun formatNum(v: Double): String =
    if (v % 1.0 == 0.0) Weight.formatNumber(v) else Weight.formatNumber1(v)
