package app.liftodroid.ui.insights

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.EmojiEvents
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.liftodroid.domain.ExerciseBest
import app.liftodroid.domain.ProgressAnalytics
import app.liftodroid.domain.RecordEvent
import app.liftodroid.domain.RecordKind
import app.liftodroid.domain.Records
import app.liftodroid.domain.Trends
import app.liftodroid.domain.Weight
import app.liftodroid.domain.historyFor
import app.liftodroid.ui.components.FlowSegmented
import app.liftodroid.ui.components.FlowTonalIconButton
import app.liftodroid.ui.components.flowCard
import app.liftodroid.ui.components.flowPressable
import app.liftodroid.ui.theme.Flow
import app.liftodroid.ui.theme.FlowRadius
import app.liftodroid.ui.theme.FlowSpace
import app.liftodroid.ui.theme.LocalHazeState
import app.liftodroid.ui.workout.ExerciseHistorySheet
import app.liftodroid.ui.workout.ExerciseRef
import app.liftodroid.ui.workout.HistorySheetState
import dev.chrisbanes.haze.haze
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.WeekFields
import java.util.Locale

private enum class RecordsView { RECORDS, REPS, CALENDAR }

private val shortDate = DateTimeFormatter.ofPattern("d MMM yyyy").withZone(ZoneId.systemDefault())
private val monthTitle = DateTimeFormatter.ofPattern("MMMM yyyy")

@Composable
fun RecordsScreen(vm: InsightsViewModel, bottomInset: Dp) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    RecordsContent(ui, bottomInset)
}

/**
 * Records: what you've beaten and when, and your current best on every lift (tap one for its full history).
 * Calendar: which days you trained, streaks, and that day's workout on tap. All computed from history on the phone.
 */
@Composable
fun RecordsContent(ui: InsightsUi, bottomInset: Dp, today: LocalDate = LocalDate.now()) {
    val c = Flow.colors
    var view by rememberSaveable { mutableStateOf(RecordsView.RECORDS) }
    var month by remember { mutableStateOf(YearMonth.from(today)) }
    var selectedDay by remember { mutableStateOf<LocalDate?>(null) }
    var sheetFor by remember { mutableStateOf<ExerciseBest?>(null) }
    var repLift by rememberSaveable { mutableStateOf<String?>(null) }

    val timeline = remember(ui.records, ui.unit) { Records.timeline(ui.records, ui.unit) }
    val bests = remember(ui.records, ui.unit) { Records.currentBests(ui.records, ui.unit) }
    val byDay = remember(ui.records) { Records.byDay(ui.records) }

    LazyColumn(
        Modifier.fillMaxSize().background(c.bgBase).haze(LocalHazeState.current),
        contentPadding = PaddingValues(
            start = FlowSpace.screenMargin, end = FlowSpace.screenMargin,
            top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + FlowSpace.s24,
            bottom = bottomInset + FlowSpace.s24,
        ),
        verticalArrangement = Arrangement.spacedBy(FlowSpace.s12),
    ) {
        item { Text("Records", style = Flow.type.titleLg, color = c.textPrimary) }
        item { FlowSegmented(listOf(RecordsView.RECORDS to "Records", RecordsView.REPS to "Rep table", RecordsView.CALENDAR to "Calendar"), view, { view = it }) }
        if (ui.loading) item { Text("Loading your history…", style = Flow.type.body, color = c.textSecondary) }

        when (view) {
            RecordsView.RECORDS -> {
                item {
                    val thisMonth = timeline.count { YearMonth.from(it.date.atZone(ZoneId.systemDefault())) == YearMonth.from(today) }
                    val thisYear = timeline.count { it.date.atZone(ZoneId.systemDefault()).year == today.year }
                    Row(horizontalArrangement = Arrangement.spacedBy(FlowSpace.s8)) {
                        Tile("This month", thisMonth.toString(), Modifier.weight(1f), highlight = thisMonth > 0)
                        Tile("This year", thisYear.toString(), Modifier.weight(1f))
                        Tile("All time", timeline.size.toString(), Modifier.weight(1f))
                    }
                }
                item { Text("Recent records", style = Flow.type.headline, color = c.textPrimary, modifier = Modifier.padding(top = FlowSpace.s8)) }
                if (timeline.isEmpty() && !ui.loading) item {
                    Text("Beat a weight or rep count you've done before and it shows up here.", style = Flow.type.body, color = c.textSecondary)
                }
                items(timeline.take(30), key = { "${it.date}-${it.exercise}-${it.kind}-${it.reps}" }) { RecordRow(it) }
                item { Text("Current bests", style = Flow.type.headline, color = c.textPrimary, modifier = Modifier.padding(top = FlowSpace.s8)) }
                items(bests, key = { "best-${it.name}-${it.equipment}" }) { b -> BestRow(b) { sheetFor = b } }
            }
            RecordsView.REPS -> {
                val lift = repLift ?: ui.exercises.firstOrNull()
                if (lift == null && !ui.loading) item {
                    Text("Log a workout and your rep records show up here.", style = Flow.type.body, color = c.textSecondary)
                }
                if (lift != null) {
                    item { LiftChips(ui.exercises, lift, { repLift = it }, max = 20) }
                    item {
                        val rows = remember(ui.records, lift, ui.unit) { Trends.repTable(ui.records, lift, ui.unit) }
                        RepTableCard(rows, ui.unit)
                    }
                }
            }
            RecordsView.CALENDAR -> {
                item {
                    val days = byDay.keys
                    val inMonth = byDay.filterKeys { YearMonth.from(it) == month }.values.sumOf { it.size }
                    Row(horizontalArrangement = Arrangement.spacedBy(FlowSpace.s8)) {
                        Tile(month.month.getDisplayName(TextStyle.SHORT, Locale.getDefault()), inMonth.toString(), Modifier.weight(1f))
                        Tile("Week streak", Records.weekStreak(days, today).toString(), Modifier.weight(1f), highlight = Records.weekStreak(days, today) > 0)
                        Tile(today.year.toString(), byDay.filterKeys { it.year == today.year }.values.sumOf { it.size }.toString(), Modifier.weight(1f))
                    }
                }
                item {
                    MonthGrid(month, today, byDay.keys, selectedDay, onMonth = { month = it; selectedDay = null }, onSelect = { selectedDay = it })
                }
                selectedDay?.let { d ->
                    val workouts = byDay[d].orEmpty()
                    item { Text(d.format(DateTimeFormatter.ofPattern("EEEE d MMMM")), style = Flow.type.headline, color = c.textPrimary) }
                    items(workouts, key = { "day-${it.id}" }) { HistoryCard(it) }
                }
            }
        }
    }

    sheetFor?.let { b ->
        val h = remember(b, ui.records, ui.unit) { ProgressAnalytics.historyFor(ui.records, b.name, b.equipment, ui.unit) }
        ExerciseHistorySheet(HistorySheetState(ExerciseRef(b.name, b.equipment, null), h)) { sheetFor = null }
    }
}

@Composable
private fun Tile(label: String, value: String, modifier: Modifier, highlight: Boolean = false) {
    val c = Flow.colors
    Column(modifier.flowCard(FlowRadius.card, glow = if (highlight) c.record else Color.Unspecified).padding(FlowSpace.s12)) {
        Text(label.uppercase(), style = Flow.type.caption, color = c.textSecondary, maxLines = 1)
        Text(value, style = Flow.type.titleMd, color = if (highlight) c.record else c.textPrimary)
    }
}

@Composable
private fun RecordRow(e: RecordEvent) {
    val c = Flow.colors
    Row(Modifier.fillMaxWidth().flowCard(FlowRadius.card).padding(FlowSpace.s16), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Rounded.EmojiEvents, null, tint = c.record)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(e.exercise, style = Flow.type.bodyLg, color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                when (e.kind) {
                    RecordKind.E1RM -> "Estimated 1RM ${Weight.formatNumber1(e.value.value)} ${e.value.unit.suffix}"
                    RecordKind.REPS -> "${e.reps} reps at ${e.value.display()}"
                },
                style = Flow.type.label, color = c.record,
            )
            Text(shortDate.format(e.date), style = Flow.type.caption, color = c.textSecondary)
        }
        Text("+${Weight.formatNumber1(e.value.value - e.previous.value)} ${e.value.unit.suffix}", style = Flow.type.label, color = c.textSecondary)
    }
}

@Composable
private fun BestRow(b: ExerciseBest, onOpen: () -> Unit) {
    val c = Flow.colors
    Row(
        Modifier.fillMaxWidth().flowPressable(onClick = onOpen).flowCard(FlowRadius.card).padding(FlowSpace.s16)
            .semantics { contentDescription = "${b.name}: best estimated 1RM ${Weight.formatNumber1(b.bestE1rm.value)} ${b.bestE1rm.unit.suffix}. Open history" },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(b.name, style = Flow.type.bodyLg, color = c.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("${b.sessions} sessions · best on ${shortDate.format(b.at)}", style = Flow.type.caption, color = c.textSecondary)
        }
        Text("${Weight.formatNumber1(b.bestE1rm.value)} ${b.bestE1rm.unit.suffix}", style = Flow.type.headline, color = c.textPrimary)
        Icon(Icons.Rounded.ChevronRight, null, tint = c.textTertiary)
    }
}

/** A month: workout days filled, today ringed, tap a workout day to see it. */
@Composable
private fun MonthGrid(
    month: YearMonth,
    today: LocalDate,
    workoutDays: Set<LocalDate>,
    selected: LocalDate?,
    onMonth: (YearMonth) -> Unit,
    onSelect: (LocalDate) -> Unit,
) {
    val c = Flow.colors
    val firstDow = WeekFields.of(Locale.getDefault()).firstDayOfWeek
    Column(Modifier.fillMaxWidth().flowCard(FlowRadius.card).padding(FlowSpace.s12)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            FlowTonalIconButton(Icons.Rounded.ChevronLeft, "Previous month", { onMonth(month.minusMonths(1)) })
            Text(month.format(monthTitle), style = Flow.type.headline, color = c.textPrimary, textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
            FlowTonalIconButton(Icons.Rounded.ChevronRight, "Next month", { onMonth(month.plusMonths(1)) })
        }
        Spacer(Modifier.size(FlowSpace.s8))
        Row {
            (0 until 7).forEach { i ->
                Text(
                    firstDow.plus(i.toLong()).getDisplayName(TextStyle.NARROW, Locale.getDefault()),
                    style = Flow.type.caption, color = c.textSecondary, textAlign = TextAlign.Center, modifier = Modifier.weight(1f),
                )
            }
        }
        val lead = (month.atDay(1).dayOfWeek.value - firstDow.value + 7) % 7
        val cells = List(lead) { null } + (1..month.lengthOfMonth()).map { month.atDay(it) }
        cells.chunked(7).forEach { week ->
            Row {
                (0 until 7).forEach { i ->
                    val d = week.getOrNull(i)
                    Box(Modifier.weight(1f).aspectRatio(1f).padding(3.dp), contentAlignment = Alignment.Center) {
                        if (d != null) {
                            val trained = d in workoutDays
                            val isSelected = d == selected
                            Box(
                                Modifier
                                    .fillMaxSize()
                                    .clip(CircleShape)
                                    .background(
                                        when {
                                            isSelected -> c.accent
                                            trained -> c.accent.copy(alpha = 0.35f)
                                            else -> Color.Transparent
                                        },
                                    )
                                    .then(if (d == today) Modifier.border(2.dp, c.accent, CircleShape) else Modifier)
                                    .then(if (trained) Modifier.clickable(onClickLabel = "Show workout") { onSelect(d) } else Modifier)
                                    .semantics { contentDescription = "${d.dayOfMonth}${if (trained) ", trained" else ""}${if (d == today) ", today" else ""}" },
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    d.dayOfMonth.toString(), style = Flow.type.label,
                                    color = when { isSelected -> c.onAccent; trained -> c.textPrimary; else -> c.textSecondary },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
