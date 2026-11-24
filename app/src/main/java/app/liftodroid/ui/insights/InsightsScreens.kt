package app.liftodroid.ui.insights

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.liftodroid.AppContainer
import app.liftodroid.domain.HistoryRecord
import app.liftodroid.domain.ProgressAnalytics
import app.liftodroid.domain.ProgressPoint
import app.liftodroid.domain.Rm1Formula
import app.liftodroid.domain.Trends
import app.liftodroid.domain.Weight
import app.liftodroid.domain.WeightUnit
import app.liftodroid.domain.describe
import app.liftodroid.ui.components.FlowSegmented
import app.liftodroid.ui.components.MultiTrendChart
import app.liftodroid.ui.components.TrendChart
import app.liftodroid.ui.components.TrendSeries
import app.liftodroid.ui.components.TrendStyle
import app.liftodroid.ui.components.flowCard
import app.liftodroid.ui.components.flowPressable
import app.liftodroid.ui.theme.Flow
import app.liftodroid.ui.theme.FlowRadius
import app.liftodroid.ui.theme.FlowSpace
import app.liftodroid.ui.theme.LocalHazeState
import dev.chrisbanes.haze.haze
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

data class InsightsUi(
    val loading: Boolean = true,
    val records: List<HistoryRecord> = emptyList(),
    val exercises: List<String> = emptyList(),
    val bodyweight: List<ProgressPoint> = emptyList(),
    val unit: WeightUnit = WeightUnit.KG,
    val formula: Rm1Formula = Rm1Formula.EPLEY,
)

class InsightsViewModel(val app: AppContainer) : ViewModel() {
    private class Loaded(val records: List<HistoryRecord>, val bodyweight: List<Pair<Long, Weight>>)

    private val loaded = MutableStateFlow<Loaded?>(null)

    /** Charts and totals are shown in the Settings unit, or on Auto in whatever unit the history is written in. */
    val ui: StateFlow<InsightsUi> = combine(
        loaded,
        app.settings.prefs.map { it.unitPref to it.rm1Formula }.distinctUntilChanged(),
    ) { l, (pref, formula) ->
        if (l == null) InsightsUi()
        else {
            val unit = pref.resolve(ProgressAnalytics.dominantUnit(l.records) ?: l.bodyweight.lastOrNull()?.second?.unit)
            InsightsUi(
                loading = false,
                records = l.records,
                exercises = ProgressAnalytics.exerciseLabels(l.records),
                bodyweight = l.bodyweight.map { (ts, w) -> ProgressPoint(Instant.ofEpochMilli(ts), w.to(unit).value) },
                unit = unit,
                formula = formula,
            )
        }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, InsightsUi())

    /** Why "Edit" didn't open (another workout in progress); null when there's nothing to say. */
    val message = MutableStateFlow<String?>(null)

    /** Selected workout when jumping from a chart point (`"Workout →"`). */
    val selectedWorkout = MutableStateFlow<HistoryRecord?>(null)

    init {
        load()
        // An edited or quick workout reached Liftosaur: show it.
        viewModelScope.launch { app.adhoc.saved.collect { if (it > 0) load() } }
    }

    private fun load() = viewModelScope.launch {
        val records = runCatching { app.insights.history() }.getOrDefault(emptyList())
        val bw = runCatching { app.insights.bodyweight() }.getOrDefault(emptyList())
        loaded.value = Loaded(records, bw)
    }

    fun openWorkoutById(id: Long) {
        selectedWorkout.value = ui.value.records.firstOrNull { it.id == id }
    }

    fun dismissSelectedWorkout() {
        selectedWorkout.value = null
    }

    /** Open a past workout in the logger (the Workout tab takes over), unless a workout is already in progress. */
    fun edit(record: HistoryRecord) = viewModelScope.launch {
        message.value = when {
            app.workouts.active.first() != null -> "Finish or discard the workout in progress first, then edit this one."
            !app.adhoc.startEdit(record) -> "Finish or discard the quick workout (or edit) in progress first."
            else -> null
        }
    }
}

private val dayFmt = DateTimeFormatter.ofPattern("EEE d MMM").withZone(ZoneId.systemDefault())

/** History feed: calm, opaque cards; tap to expand into the full set log (animateContentSize morph). */
@Composable
fun HistoryScreen(vm: InsightsViewModel, bottomInset: Dp) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    var mode by rememberSaveable { mutableStateOf(0) } // 0 = Mine, 1 = Friends
    Column(Modifier.fillMaxSize().background(Flow.colors.bgBase)) {
        FlowSegmented(
            options = listOf(0 to "Mine", 1 to "Friends"),
            selected = mode,
            onSelect = { mode = it },
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    start = FlowSpace.screenMargin,
                    end = FlowSpace.screenMargin,
                    top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + FlowSpace.s12,
                ),
        )
        if (mode == 0) {
            HistoryContent(ui, bottomInset, onEdit = vm::edit, message = message)
        } else {
            app.liftodroid.ui.friends.FriendsContent(app = vm.app, bottomPad = bottomInset)
        }
    }
}

@Composable
fun HistoryContent(ui: InsightsUi, bottomInset: Dp, onEdit: ((HistoryRecord) -> Unit)? = null, message: String? = null) {
    val c = Flow.colors
    LazyColumn(
        Modifier.fillMaxSize().background(c.bgBase).haze(LocalHazeState.current),
        contentPadding = PaddingValues(
            start = FlowSpace.screenMargin, end = FlowSpace.screenMargin,
            top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + FlowSpace.s24,
            bottom = bottomInset + FlowSpace.s24,
        ),
        verticalArrangement = Arrangement.spacedBy(FlowSpace.s12),
    ) {
        item { Text("History", style = Flow.type.titleLg, color = c.textPrimary) }
        if (onEdit != null) item { Text("Tap a workout to see it all, then edit it or add sets.", style = Flow.type.caption, color = c.textSecondary) }
        message?.let { m -> item { Text(m, style = Flow.type.body, color = c.warning) } }
        if (!ui.loading && ui.records.isEmpty()) item { Text("No workouts yet. Your first one lands here.", style = Flow.type.body, color = c.textSecondary) }
        items(ui.records, key = { it.id }) { r -> HistoryCard(r, onEdit) }
    }
}

@Composable
internal fun HistoryCard(r: HistoryRecord, onEdit: ((HistoryRecord) -> Unit)? = null) {
    val c = Flow.colors
    var open by rememberSaveable(r.id) { mutableStateOf(false) }
    Column(
        Modifier
            .fillMaxWidth()
            .flowPressable { open = !open }
            .flowCard(FlowRadius.card)
            .animateContentSize(Flow.motion.morph())
            .padding(FlowSpace.s16),
    ) {
        val subtitle = listOfNotNull(
            r.date?.let(dayFmt::format), r.program.takeIf { r.dayName != null }, r.durationSec?.let { "${it / 60} min" },
        ).joinToString(" · ")
        Row {
            Column(Modifier.weight(1f)) {
                Text(r.dayName ?: r.program ?: "Workout", style = Flow.type.headline, color = c.textPrimary)
                // If the header couldn't be read, show the first raw line rather than nothing.
                Text(subtitle.ifEmpty { r.rawTitle.orEmpty() }, style = Flow.type.caption, color = c.textSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            r.totalVolume.entries.firstOrNull()?.let { (u, v) ->
                Text("${Weight.formatNumber(v / 1000)}k ${u.suffix}", style = Flow.type.label, color = c.textSecondary)
            }
        }
        Spacer(Modifier.height(FlowSpace.s8))
        if (r.exercises.isEmpty()) {
            // Nothing parsed: show the record exactly as Liftosaur sent it instead of an empty card.
            val all = r.raw.lines().map { it.trim() }.filter { it.isNotEmpty() }
            // The first line is already the card's subtitle when the header couldn't be read.
            val lines = if (subtitle.isEmpty() && all.isNotEmpty()) all.drop(1) else all
            (if (open) lines else lines.take(2)).forEach {
                Text(it, style = Flow.type.caption, color = c.textSecondary, modifier = Modifier.padding(vertical = 2.dp))
            }
            if (!open && lines.size > 2) Text("Tap for the full record", style = Flow.type.caption, color = c.accent)
            return@Column
        }
        val shown = if (open) r.exercises else r.exercises.take(3)
        shown.forEach { e ->
            if (open) {
                Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                    Text(e.label, style = Flow.type.body, color = c.textPrimary)
                    Text(e.sets.describe(), style = Flow.type.label, color = c.textSecondary)
                    if (e.warmups.isNotEmpty()) Text("Warm-up: ${e.warmups.describe()}", style = Flow.type.caption, color = c.textTertiary)
                    e.note?.let { Text("“$it”", style = Flow.type.caption, color = c.textSecondary) }
                }
            } else {
                Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
                    Text(e.name, style = Flow.type.body, color = c.textPrimary, modifier = Modifier.weight(1f))
                    Text(summarize(e.sets, false), style = Flow.type.body, color = c.textSecondary)
                }
            }
        }
        if (!open && r.exercises.size > 3) Text("+${r.exercises.size - 3} more", style = Flow.type.caption, color = c.accent)
        if (open) r.note?.let { Text("“$it”", style = Flow.type.body, color = c.textSecondary, modifier = Modifier.padding(top = 8.dp)) }
        if (open && onEdit != null) {
            Spacer(Modifier.height(FlowSpace.s12))
            app.liftodroid.ui.components.FlowButton(
                "Edit or add sets", { onEdit(r) }, Modifier.fillMaxWidth(),
                style = app.liftodroid.ui.components.FlowButtonStyle.Tonal, icon = Icons.Rounded.Edit, height = 48.dp,
            )
        }
    }
}

private fun summarize(sets: List<app.liftodroid.domain.LoggedSet>, detailed: Boolean): String {
    if (sets.isEmpty()) return "—"
    if (detailed) return sets.joinToString(", ") { s -> "${s.reps}${s.weight?.let { " × ${Weight.formatNumber(it.value)}" } ?: ""}" }
    val top = sets.maxBy { it.weight?.value ?: 0.0 }
    return "${sets.size} sets · top ${top.reps}${top.weight?.let { " × ${it.display()}" } ?: ""}"
}

private enum class ProgressTab { OVERVIEW, DASHBOARDS }

/**
 * Progress: pick an exercise (chips, most-trained first), see e1RM + max weight and per-session volume,
 * rep PRs as a table, bodyweight, and Liftosaur Dashboards.
 */
@Composable
fun ProgressScreen(vm: InsightsViewModel, bottomInset: Dp) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val selectedWorkout by vm.selectedWorkout.collectAsStateWithLifecycle()
    ProgressContent(
        ui = ui,
        bottomInset = bottomInset,
        app = vm.app,
        onOpenWorkout = vm::openWorkoutById,
    )
    selectedWorkout?.let { rec ->
        WorkoutDetailSheet(record = rec, onDismiss = vm::dismissSelectedWorkout)
    }
}

/** Stateless Progress, so it can be rendered in tests without a ViewModel. */
@Composable
fun ProgressContent(
    ui: InsightsUi,
    bottomInset: Dp,
    app: AppContainer? = null,
    onOpenWorkout: ((Long) -> Unit)? = null,
) {
    val c = Flow.colors
    var tab by rememberSaveable { mutableStateOf(ProgressTab.OVERVIEW) }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    val label = selected ?: ui.exercises.firstOrNull()
    val progress = remember(ui.records, label, ui.unit, ui.formula) {
        label?.let { ProgressAnalytics.forExercise(ui.records, it, ui.unit, ui.formula) }
    }
    val repRows = remember(ui.records, label, ui.unit, ui.formula) {
        label?.let { Trends.repTable(ui.records, it, ui.unit, formula = ui.formula) }.orEmpty()
    }
    val weekly = remember(ui.records, ui.unit) { Trends.weekly(ui.records, ui.unit, java.time.LocalDate.now()) }
    val share = remember(ui.records, ui.unit) { Trends.liftShare(ui.records, ui.unit, java.time.Instant.now()) }

    LazyColumn(
        Modifier.fillMaxSize().background(c.bgBase).haze(LocalHazeState.current),
        contentPadding = PaddingValues(
            start = FlowSpace.screenMargin, end = FlowSpace.screenMargin,
            top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + FlowSpace.s24,
            bottom = bottomInset + FlowSpace.s24,
        ),
        verticalArrangement = Arrangement.spacedBy(FlowSpace.s16),
    ) {
        item { Text("Progress", style = Flow.type.titleLg, color = c.textPrimary) }
        if (app != null) {
            item {
                FlowSegmented(
                    options = listOf(ProgressTab.OVERVIEW to "Overview", ProgressTab.DASHBOARDS to "Dashboards"),
                    selected = tab,
                    onSelect = { tab = it },
                )
            }
        }
        if (tab == ProgressTab.DASHBOARDS && app != null) {
            item {
                DashboardsSection(
                    app = app,
                    history = ui.records,
                    unit = ui.unit,
                    formula = ui.formula,
                    onOpenWorkout = onOpenWorkout,
                )
            }
        } else {
            if (ui.records.isNotEmpty()) {
                item { WeeklyCards(weekly, ui.unit) }
                if (share.isNotEmpty()) item { LiftShareCard(share, ui.unit) }
                item { Text("By lift", style = Flow.type.headline, color = c.textPrimary, modifier = Modifier.padding(top = FlowSpace.s8)) }
            }
            item { LiftChips(ui.exercises, label, onSelect = { selected = it }) }
            progress?.let { p ->
                item {
                    Column(Modifier.fillMaxWidth().flowCard(FlowRadius.card).padding(FlowSpace.s16)) {
                        Text("Estimated 1RM & Max Weight", style = Flow.type.headline, color = c.textPrimary)
                        p.bestE1rm?.let {
                            Text(
                                "Best e1RM ${Weight.formatNumber1(it.value)} ${p.unit.suffix} · ${dayFmt.format(it.at)}",
                                style = Flow.type.caption,
                                color = c.textSecondary,
                            )
                        }
                        Spacer(Modifier.height(FlowSpace.s12))
                        MultiTrendChart(
                            series = buildList {
                                add(TrendSeries("Estimated 1RM", p.e1rm, c.chartSeries))
                                if (p.maxWeight.isNotEmpty()) {
                                    add(TrendSeries("Max Weight", p.maxWeight, c.record))
                                }
                            },
                            unit = p.unit.suffix,
                            showRangePills = true,
                            onOpenWorkout = onOpenWorkout,
                        )
                    }
                }
                item {
                    Column(Modifier.fillMaxWidth().flowCard(FlowRadius.card).padding(FlowSpace.s16)) {
                        Text("Volume per session", style = Flow.type.headline, color = c.textPrimary)
                        Spacer(Modifier.height(FlowSpace.s12))
                        TrendChart(
                            points = p.volume,
                            unitLabel = p.unit.suffix,
                            style = TrendStyle.Bars,
                            showRangePills = true,
                            onOpenWorkout = onOpenWorkout,
                        )
                    }
                }
                if (p.repPrs.isNotEmpty()) item { RepTableCard(repRows, ui.unit) }
            }
            item {
                Column(Modifier.fillMaxWidth().flowCard(FlowRadius.card).padding(FlowSpace.s16)) {
                    Text("Bodyweight", style = Flow.type.headline, color = c.textPrimary)
                    Spacer(Modifier.height(FlowSpace.s12))
                    TrendChart(
                        points = ui.bodyweight,
                        unitLabel = ui.unit.suffix,
                        showRangePills = true,
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WorkoutDetailSheet(record: HistoryRecord, onDismiss: () -> Unit) {
    val c = Flow.colors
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
                .verticalScroll(rememberScrollState())
                .padding(horizontal = FlowSpace.screenMargin, vertical = FlowSpace.s12),
            verticalArrangement = Arrangement.spacedBy(FlowSpace.s12),
        ) {
            val subtitle = listOfNotNull(
                record.date?.let(dayFmt::format),
                record.program.takeIf { record.dayName != null },
                record.durationSec?.let { "${it / 60} min" },
            ).joinToString(" · ")
            Text(record.dayName ?: record.program ?: "Workout", style = Flow.type.titleMd, color = c.textPrimary)
            if (subtitle.isNotEmpty()) {
                Text(subtitle, style = Flow.type.caption, color = c.textSecondary)
            }
            if (record.exercises.isEmpty()) {
                Text(record.raw, style = Flow.type.body, color = c.textSecondary)
            } else {
                record.exercises.forEach { e ->
                    Column(Modifier.fillMaxWidth().flowCard(FlowRadius.card).padding(FlowSpace.s16)) {
                        Text(e.label, style = Flow.type.headline, color = c.textPrimary)
                        Spacer(Modifier.height(4.dp))
                        Text(e.sets.describe(), style = Flow.type.body, color = c.textSecondary)
                        if (e.warmups.isNotEmpty()) {
                            Text("Warm-up: ${e.warmups.describe()}", style = Flow.type.caption, color = c.textTertiary)
                        }
                        e.note?.let {
                            Text("“$it”", style = Flow.type.caption, color = c.textSecondary)
                        }
                    }
                }
            }
            record.note?.let {
                Text("“$it”", style = Flow.type.body, color = c.textSecondary)
            }
            Spacer(Modifier.height(FlowSpace.s8))
        }
    }
}

