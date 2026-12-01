@file:OptIn(ExperimentalMaterial3Api::class)

package app.liftodroid.ui.dashboard

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.FitnessCenter
import androidx.compose.material.icons.rounded.EmojiEvents
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Place
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import app.liftodroid.AppContainer
import app.liftodroid.data.remote.FinishedWorkoutDto
import app.liftodroid.data.remote.GymsPayload
import app.liftodroid.data.remote.WorkoutDto
import app.liftodroid.domain.HistoryRecord
import app.liftodroid.domain.PlateCalculator
import app.liftodroid.domain.PrTargets
import app.liftodroid.domain.ProgressAnalytics
import app.liftodroid.domain.WeightUnit
import app.liftodroid.domain.historyFor
import app.liftodroid.ui.workout.PrTargetLine
import app.liftodroid.domain.ProgramDay
import app.liftodroid.domain.UnitPref
import app.liftodroid.domain.Weight
import app.liftodroid.ui.workout.SetFlow
import app.liftodroid.ui.components.FlowButton
import app.liftodroid.ui.components.FlowButtonStyle
import app.liftodroid.ui.components.Glass
import app.liftodroid.ui.components.flowCard
import app.liftodroid.ui.components.toneCard
import app.liftodroid.ui.components.groupedRow
import app.liftodroid.ui.components.flowPressable
import app.liftodroid.ui.components.glass
import app.liftodroid.ui.theme.Flow
import app.liftodroid.ui.theme.FlowRadius
import app.liftodroid.ui.theme.FlowSpace
import app.liftodroid.ui.theme.FlowTargets
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class DashboardUi(
    val next: WorkoutDto? = null,
    val loading: Boolean = true,
    val gyms: GymsPayload? = null,
    val lastFinished: FinishedWorkoutDto? = null,
    val starting: Boolean = false,
    /** The day Liftosaur has scheduled; [next] differs from it when another day was picked. */
    val scheduled: WorkoutDto? = null,
    /** The program's days for the picker; null until loaded. */
    val days: List<ProgramDay>? = null,
    val dayMessage: String? = null,
    /** Past workouts, for the records within reach on this day. Null until loaded. */
    val records: List<HistoryRecord>? = null,
    /** Quick workouts not yet in Liftosaur, including any it refused. */
    val adhocPending: List<app.liftodroid.data.PendingHistory> = emptyList(),
) {
    val isCustomDay: Boolean
        get() = next != null && scheduled != null &&
            (next.dayData?.week != scheduled.dayData?.week || next.dayData?.dayInWeek != scheduled.dayData?.dayInWeek)
}

class DashboardViewModel(val app: AppContainer) : ViewModel() {
    val unitPref = app.settings.prefs.map { it.unitPref }.distinctUntilChanged()
        .stateIn(viewModelScope, kotlinx.coroutines.flow.SharingStarted.Eagerly, UnitPref.AUTO)
    val ui = MutableStateFlow(DashboardUi(next = null))

    init {
        refresh()
        viewModelScope.launch { app.adhoc.pending.collect { p -> ui.update { it.copy(adhocPending = p) } } }
    }

    fun startQuick() = viewModelScope.launch { app.adhoc.start() }
    fun dismissAdhoc(startTime: Long) = viewModelScope.launch { app.adhoc.dismiss(startTime) }

    fun refresh() = viewModelScope.launch {
        ui.update { it.copy(next = app.workouts.cachedNext() ?: it.next, lastFinished = app.workouts.lastFinished) }
        val next = runCatching { app.workouts.next() }.getOrNull()
        val gyms = runCatching { app.insights.gyms() }.getOrNull()
        ui.update { it.copy(next = next ?: it.next, scheduled = next ?: it.scheduled ?: it.next, gyms = gyms ?: it.gyms, loading = false) }
        val records = runCatching { app.insights.history() }.getOrNull()
        ui.update { it.copy(records = records ?: it.records) }
    }

    /** Load the program's days for the picker (from the program text; cached for offline). */
    fun loadDays() = viewModelScope.launch {
        if (ui.value.days != null) return@launch
        val days = runCatching { app.insights.programDays(ui.value.scheduled?.programId ?: ui.value.next?.programId) }.getOrDefault(emptyList())
        ui.update { it.copy(days = days, dayMessage = if (days.isEmpty()) "Couldn't load this program's days. Check your connection and try again." else null) }
    }

    /** Preview a different day; Start then starts that day instead of the scheduled one. */
    fun pickDay(day: ProgramDay) = viewModelScope.launch {
        ui.update { it.copy(dayMessage = null) }
        val programId = ui.value.scheduled?.programId ?: ui.value.next?.programId
        runCatching { app.insights.previewDay(programId, day.week, day.dayInWeek) }
            .onSuccess { w -> ui.update { it.copy(next = w ?: it.next) } }
            .onFailure { ui.update { it.copy(dayMessage = "Couldn't load ${day.name}. Picking a day needs a connection.") } }
    }

    fun backToScheduled() = ui.update { it.copy(next = it.scheduled ?: it.next) }

    fun start(onStarted: () -> Unit) {
        val preview = ui.value.next ?: return
        ui.update { it.copy(starting = true) }
        viewModelScope.launch {
            app.workouts.start(preview)
            onStarted()
            ui.update { it.copy(starting = false) }
        }
    }

    fun switchGym(id: String) = viewModelScope.launch {
        runCatching { app.insights.switchGym(id) }
        refresh() // new gym → new rounding and plates in the preview
    }
}

/**
 * Up Next. Glanceable from the doorway: day name huge, what's on the bar listed plainly, one giant
 * Start pill parked in the thumb zone just above the floating island.
 */
@Composable
fun DashboardScreen(vm: DashboardViewModel, onStarted: () -> Unit, bottomInset: androidx.compose.ui.unit.Dp) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val pref by vm.unitPref.collectAsStateWithLifecycle()
    var programWeightsSheet by remember { mutableStateOf(false) }

    DashboardContent(
        ui, onStart = { vm.start(onStarted) }, onSwitchGym = vm::switchGym, bottomInset = bottomInset, unitPref = pref,
        onOpenDays = { vm.loadDays() }, onPickDay = { vm.pickDay(it) }, onBackToScheduled = vm::backToScheduled,
        onQuick = { vm.startQuick() }, onDismissAdhoc = { vm.dismissAdhoc(it) },
        onOpenProgramWeights = { programWeightsSheet = true },
    )

    if (programWeightsSheet) {
        app.liftodroid.ui.program.ProgramWeightsSheet(
            app = vm.app,
            onDismiss = { programWeightsSheet = false },
            onUpdated = {
                programWeightsSheet = false
                vm.refresh()
            },
        )
    }
}

/** Stateless Up Next, so it can be rendered (and drawn) in tests without a ViewModel. */
@Composable
fun DashboardContent(
    ui: DashboardUi, onStart: () -> Unit, onSwitchGym: (String) -> Unit, bottomInset: androidx.compose.ui.unit.Dp,
    unitPref: UnitPref = UnitPref.AUTO,
    onOpenDays: () -> Unit = {},
    onPickDay: (ProgramDay) -> Unit = {},
    onBackToScheduled: () -> Unit = {},
    onQuick: () -> Unit = {},
    onDismissAdhoc: (Long) -> Unit = {},
    onOpenProgramWeights: () -> Unit = {},
) {
    val c = Flow.colors
    var gymSheet by remember { mutableStateOf(false) }
    var daySheet by remember { mutableStateOf(false) }

    Box(Modifier.fillMaxSize().background(c.bgBase)) {
        Column(
            Modifier
                .fillMaxSize()
                
                .verticalScroll(rememberScrollState())
                .statusBarsPadding()
                .padding(horizontal = FlowSpace.screenMargin)
                .padding(bottom = bottomInset + FlowTargets.hero + 32.dp),
        ) {
            Spacer(Modifier.height(FlowSpace.s24))
            // The gym chip is glass, so it lives outside this Modifier.haze container (see overlay below):
            // Haze throws if a blurred element is a descendant of the container it blurs.
            Text("Up next", style = Flow.type.titleLg, color = c.textPrimary, modifier = Modifier.height(40.dp))
            ui.lastFinished?.let { f ->
                Spacer(Modifier.height(FlowSpace.s16))
                Text(
                    "Saved ${f.dayName ?: "workout"}. Liftosaur has run your progression.",
                    style = Flow.type.body, color = c.success,
                )
            }
            ui.adhocPending.forEach { p ->
                Spacer(Modifier.height(FlowSpace.s12))
                if (p.error == null) {
                    Text("${if (p.isEdit) "An edited workout" else "A quick workout"} is waiting to upload. It'll go as soon as you're online.", style = Flow.type.body, color = c.warning)
                } else {
                    Column(Modifier.fillMaxWidth().flowCard(FlowRadius.card, glow = c.danger).padding(FlowSpace.s16)) {
                        Text("Liftosaur didn't accept ${if (p.isEdit) "your edit to a workout" else "a quick workout"}", style = Flow.type.headline, color = c.danger)
                        Text(p.error, style = Flow.type.caption, color = c.textSecondary)
                        Text(p.text, style = Flow.type.caption, color = c.textTertiary, modifier = Modifier.padding(top = 6.dp))
                        Spacer(Modifier.height(FlowSpace.s8))
                        FlowButton("Dismiss", { onDismissAdhoc(p.startTime) }, style = FlowButtonStyle.Tonal, height = 44.dp)
                    }
                }
            }
            Spacer(Modifier.height(FlowSpace.s16))
            val next = ui.next
            if (next == null) {
                Text(if (ui.loading) "Loading your program…" else "No scheduled workout. Pick a program in Liftosaur.", style = Flow.type.bodyLg, color = c.textSecondary)
            } else {
                val ms = androidx.compose.material3.MaterialTheme.colorScheme
                // Hero: the day, in the theme's primary container (the watch's "Up next" tile, phone-sized).
                Column(Modifier.fillMaxWidth().toneCard(FlowRadius.card, ms.primaryContainer).padding(FlowSpace.s20)) {
                    Text(next.programName.orEmpty().uppercase(), style = Flow.type.caption, color = ms.onPrimaryContainer.copy(alpha = 0.8f))
                    Text(next.dayName ?: "Day ${next.dayData?.day ?: ""}", style = Flow.type.display, color = ms.onPrimaryContainer)
                    next.dayData?.let { d ->
                        Text(
                            listOfNotNull(d.week?.let { "Week $it" }, d.dayInWeek?.let { "Day $it" }, "${next.entries.size} exercises", "${next.entries.sumOf { it.sets.size }} sets").joinToString(" · "),
                            style = Flow.type.label, color = ms.onPrimaryContainer.copy(alpha = 0.85f),
                        )
                    }
                    Spacer(Modifier.height(FlowSpace.s12))
                    @OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
                    androidx.compose.foundation.layout.FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(FlowSpace.s8),
                        verticalArrangement = Arrangement.spacedBy(FlowSpace.s8),
                    ) {
                        FlowButton("Change day", { daySheet = true; onOpenDays() }, style = FlowButtonStyle.Primary, height = 44.dp, color = ms.primary)
                        FlowButton("Weights & 1RMs", onOpenProgramWeights, style = FlowButtonStyle.Tonal, height = 44.dp, color = ms.onPrimaryContainer)
                        if (ui.isCustomDay) FlowButton("Use scheduled", onBackToScheduled, style = FlowButtonStyle.Tonal, height = 44.dp, color = ms.onPrimaryContainer)
                    }
                    if (ui.isCustomDay) {
                        Text("Not your scheduled day. Liftosaur moves on from whichever day you finish.", style = Flow.type.caption, color = ms.onPrimaryContainer, modifier = Modifier.padding(top = 6.dp))
                    }
                }
                Spacer(Modifier.height(FlowSpace.s12))
                val shownUnit = unitPref.resolve(SetFlow.observedUnit(next))
                val targets = androidx.compose.runtime.remember(next, ui.records, shownUnit) { prTargets(next, ui.records, shownUnit) }
                val reachable = targets.count { it != null && PrTargets.describe(it) != null }
                if (reachable > 0) {
                    val rt = Flow.tones.record
                    Row(
                        Modifier.padding(bottom = FlowSpace.s8).toneCard(FlowRadius.pill, rt.container).padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Rounded.EmojiEvents, null, tint = rt.accent, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.size(6.dp))
                        Text("$reachable ${if (reachable == 1) "record" else "records"} within reach today", style = Flow.type.label, color = rt.content)
                    }
                }
                // Exercises: an expressive grouped list, each lift with a colored number badge.
                val badges = listOf(ms.primaryContainer to ms.onPrimaryContainer, ms.secondaryContainer to ms.onSecondaryContainer, ms.tertiaryContainer to ms.onTertiaryContainer)
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    next.entries.forEachIndexed { i, e ->
                        val work = e.sets.filterNot { it.isWarmup }
                        val top = work.mapNotNull { Weight.parse(it.weight) }.maxOrNull()?.let { PlateCalculator.convert(it, shownUnit, null) }
                        Column(Modifier.fillMaxWidth().groupedRow(i, next.entries.size, ms.surfaceContainer).padding(horizontal = FlowSpace.s16, vertical = 12.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                val (bg, fg) = badges[i % badges.size]
                                Box(Modifier.size(36.dp).toneCard(FlowRadius.pill, bg), contentAlignment = Alignment.Center) {
                                    Text("${i + 1}", style = Flow.type.label, color = fg)
                                }
                                Spacer(Modifier.size(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(e.name, style = Flow.type.headline, color = c.textPrimary)
                                    Text(
                                        listOfNotNull("${work.size} × ${work.firstOrNull()?.reps ?: "-"}${if (work.any { it.isAmrap }) "+" else ""}", top?.display()).joinToString(" · "),
                                        style = Flow.type.caption, color = c.textSecondary,
                                    )
                                }
                            }
                            targets.getOrNull(i)?.let { PrTargetLine(it, Modifier.padding(start = 48.dp, top = 4.dp)) }
                        }
                    }
                }
            }
            Spacer(Modifier.height(FlowSpace.s16))
            FlowButton(
                "Quick workout", onQuick, Modifier.fillMaxWidth(), style = FlowButtonStyle.Primary, icon = Icons.Rounded.Add,
                height = FlowTargets.primary, color = androidx.compose.material3.MaterialTheme.colorScheme.tertiaryContainer,
            )
            Text(
                "Log anything, outside your program. Saved to your history; your program doesn't move.",
                style = Flow.type.caption, color = c.textSecondary, modifier = Modifier.padding(top = 6.dp),
            )
        }

        ui.gyms?.let { g ->
            Row(
                Modifier
                    .align(Alignment.TopEnd)
                    .statusBarsPadding()
                    .padding(top = FlowSpace.s24, end = FlowSpace.screenMargin)
                    .flowPressable(small = true) { gymSheet = true }
                    .glass(FlowRadius.pill, Glass.Thin)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.Place, null, tint = c.accent, modifier = Modifier.size(18.dp))
                Spacer(Modifier.size(6.dp))
                Text(g.gyms.firstOrNull { it.id == g.currentGymId }?.name ?: "Gym", style = Flow.type.label, color = c.textPrimary)
            }
        }

        FlowButton(
            text = if (ui.starting) "Starting…" else "Start workout",
            onClick = onStart,
            icon = Icons.Rounded.PlayArrow,
            height = FlowTargets.hero,
            enabled = ui.next != null && !ui.starting,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(horizontal = FlowSpace.screenMargin)
                .padding(bottom = bottomInset + FlowSpace.s16),
        )
    }

    if (daySheet) {
        ModalBottomSheet(onDismissRequest = { daySheet = false }, containerColor = c.surfaceSolid, shape = FlowRadius.sheet) {
            DayPicker(ui, onPick = { onPickDay(it); daySheet = false })
        }
    }

    if (gymSheet) {
        ModalBottomSheet(onDismissRequest = { gymSheet = false }, containerColor = c.glassThick, shape = FlowRadius.sheet) {
            Column(Modifier.padding(horizontal = FlowSpace.screenMargin).padding(bottom = FlowSpace.s32), verticalArrangement = Arrangement.spacedBy(FlowSpace.s8)) {
                Text("Where are you lifting?", style = Flow.type.titleMd, color = c.textPrimary)
                Text("Weights and plates are rounded to this gym's equipment.", style = Flow.type.body, color = c.textSecondary)
                Spacer(Modifier.height(FlowSpace.s8))
                ui.gyms?.gyms?.forEach { g ->
                    val on = g.id == ui.gyms?.currentGymId
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .height(FlowTargets.stepper)
                            .flowPressable { onSwitchGym(g.id); gymSheet = false }
                            .flowCard(FlowRadius.card, glow = if (on) c.accent else androidx.compose.ui.graphics.Color.Unspecified)
                            .padding(horizontal = FlowSpace.s20),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(g.name, style = Flow.type.headline, color = c.textPrimary)
                            Text("${g.equipmentCount} equipment", style = Flow.type.caption, color = c.textSecondary)
                        }
                        if (on) Icon(Icons.Rounded.Check, "Current gym", tint = c.accent)
                    }
                }
            }
        }
    }
}

/** Per entry: the record within reach on its top set, in [unit]. Weights step by the standard 2.5 kg / 5 lb. */
private fun prTargets(next: WorkoutDto, records: List<HistoryRecord>?, unit: WeightUnit): List<app.liftodroid.domain.PrTarget?> {
    val recs = records ?: return next.entries.map { null }
    val historyUnit = ProgressAnalytics.dominantUnit(recs) ?: unit
    val rounding = if (unit == WeightUnit.KG) 2.5 else 5.0
    return next.entries.map { e ->
        val top = PrTargets.topSet(e.sets.filterNot { it.isWarmup }, { s -> Weight.parse(s.weight)?.let { PlateCalculator.convert(it, unit, null) } }, { it.reps })
            ?: return@map null
        val progress = ProgressAnalytics.historyFor(recs, e.name, e.equipment, historyUnit).progress
        PrTargets.target(progress, top.first, top.second, nextUp = { PlateCalculator.step(it, null, rounding, up = true) })
    }
}

/** Every day of the program, grouped by week; the scheduled day and the one being previewed are marked. */
@Composable
private fun DayPicker(ui: DashboardUi, onPick: (ProgramDay) -> Unit) {
    val c = Flow.colors
    val days = ui.days
    androidx.compose.foundation.lazy.LazyColumn(
        contentPadding = androidx.compose.foundation.layout.PaddingValues(start = FlowSpace.screenMargin, end = FlowSpace.screenMargin, bottom = FlowSpace.s32),
        verticalArrangement = Arrangement.spacedBy(FlowSpace.s8),
    ) {
        item { Text("Pick a day", style = Flow.type.titleMd, color = c.textPrimary) }
        ui.dayMessage?.let { msg -> item { Text(msg, style = Flow.type.body, color = c.warning) } }
        if (days == null) item { Text("Loading your program…", style = Flow.type.body, color = c.textSecondary) }
        else {
            val multiWeek = days.map { it.week }.distinct().size > 1
            days.groupBy { it.week }.forEach { (week, inWeek) ->
                if (multiWeek) item(key = "w$week") {
                    Text((inWeek.first().weekName ?: "Week $week").uppercase(), style = Flow.type.caption, color = c.textSecondary, modifier = Modifier.padding(top = FlowSpace.s8))
                }
                inWeek.forEach { d ->
                    item(key = "d${d.day}") {
                        val scheduled = ui.scheduled?.dayData?.let { it.week == d.week && it.dayInWeek == d.dayInWeek } == true
                        val showing = ui.next?.dayData?.let { it.week == d.week && it.dayInWeek == d.dayInWeek } == true
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .height(FlowTargets.stepper)
                                .flowPressable { onPick(d) }
                                .flowCard(FlowRadius.card, glow = if (showing) c.accent else androidx.compose.ui.graphics.Color.Unspecified)
                                .padding(horizontal = FlowSpace.s20),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(d.name, style = Flow.type.headline, color = c.textPrimary)
                                Text("Week ${d.week} · Day ${d.dayInWeek}", style = Flow.type.caption, color = c.textSecondary)
                            }
                            if (scheduled) Text("Scheduled", style = Flow.type.label, color = c.accent)
                        }
                    }
                }
            }
        }
    }
}
