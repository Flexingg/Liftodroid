package app.liftodroid.wear.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.EventRepeat
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FitnessCenter
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.HealthAndSafety
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.TransformingLazyColumn
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberTransformingLazyColumnState
import androidx.wear.compose.material3.Button
import androidx.wear.compose.material3.ButtonDefaults
import androidx.wear.compose.material3.CircularProgressIndicator
import androidx.wear.compose.material3.EdgeButtonSize
import androidx.wear.compose.material3.FilledTonalButton
import androidx.wear.compose.material3.Icon
import androidx.wear.compose.material3.ListHeader
import androidx.wear.compose.material3.MaterialTheme
import androidx.wear.compose.material3.ScreenScaffold
import androidx.wear.compose.material3.SurfaceTransformation
import androidx.wear.compose.material3.SwitchButton
import androidx.wear.compose.material3.Text
import androidx.wear.compose.material3.lazy.rememberTransformationSpec
import androidx.wear.compose.material3.lazy.transformedHeight
import app.liftodroid.data.remote.WorkoutDto
import app.liftodroid.domain.ProgramDay
import app.liftodroid.domain.UnitPref
import app.liftodroid.ui.workout.SetFlow
import app.liftodroid.wear.R
import app.liftodroid.wear.data.WearPrefs
import app.liftodroid.wear.health.HealthExportStatus
import app.liftodroid.wear.session.FinishedSummary

/** Today's workout at a glance, and one press (or a double pinch) to start it. */
@Composable
fun UpNextScreen(
    state: UpNextUi,
    unitPref: UnitPref,
    onStart: () -> Unit,
    onChangeDay: () -> Unit,
    onSettings: () -> Unit,
    onRefresh: () -> Unit,
    phoneLinked: Boolean = false,
) {
    val list = rememberTransformingLazyColumnState()
    val spec = rememberTransformationSpec()
    val preview = state.preview
    ScreenScaffold(
        scrollState = list,
        edgeButton = {
            PinchEdgeButton(
                onClick = onStart, pinchLabel = "Start workout", enabled = preview != null,
                buttonSize = EdgeButtonSize.Medium,
            ) {
                Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(ButtonDefaults.SmallIconSize))
                Text("Start", modifier = Modifier.padding(start = 4.dp))
            }
        },
    ) { padding ->
        TransformingLazyColumn(state = list, contentPadding = padding, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            item {
                ListHeader(modifier = Modifier.transformedHeight(this, spec), transformation = SurfaceTransformation(spec)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        androidx.compose.foundation.Image(painterResource(R.drawable.ic_launcher_foreground), null, Modifier.size(22.dp))
                        Text(if (state.chosenDay != null) "Chosen day" else "Up next", modifier = Modifier.padding(start = 4.dp))
                    }
                }
            }
            if (phoneLinked) item {
                Row(Modifier.fillMaxWidth().transformedHeight(this, spec), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                    Pill("Phone connected", LiftoTones.Done, icon = Icons.Rounded.PhoneAndroid)
                }
            }
            when {
                preview == null && state.loading -> item { Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(32.dp)) } }
                preview == null -> item {
                    Message(
                        if (state.offline) Icons.Rounded.CloudOff else Icons.Rounded.FitnessCenter,
                        state.error ?: if (state.offline) "Offline and nothing cached yet" else "No program day found",
                    )
                }
                else -> {
                    item { DayHero(preview, Modifier.transformedHeight(this, spec)) }
                    val unit = unitPref.resolve(SetFlow.observedUnit(preview))
                    val targets = SetFlow.targets(preview, unit = unit)
                    items(targets.map { it.entryIndex }.distinct(), key = { it }) { idx ->
                        val sets = targets.filter { it.entryIndex == idx }
                        val work = sets.filterNot { it.isWarmup }
                        val line = work.firstOrNull()?.let { "${work.size} × " + targetLine(it).substringAfter("× ", targetLine(it)) + (it.weight?.takeIf { w -> w.value > 0 }?.let { w -> " · ${w.display()}" } ?: "") }
                        Column(
                            Modifier.fillMaxWidth().transformedHeight(this, spec).padding(horizontal = 6.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            CenterText(sets.first().exerciseName, MaterialTheme.typography.titleSmall, maxLines = 1)
                            line?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1) }
                        }
                    }
                }
            }
            if (state.offline && preview != null) item { Message(Icons.Rounded.CloudOff, "Offline · it'll sync later") }
            item {
                FilledTonalButton(
                    onClick = onChangeDay,
                    modifier = Modifier.fillMaxWidth().transformedHeight(this, spec),
                    transformation = SurfaceTransformation(spec),
                    icon = { Icon(Icons.Rounded.CalendarMonth, null) },
                    label = { Text("Change day") },
                )
            }
            item {
                Row(Modifier.fillMaxWidth().transformedHeight(this, spec), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilledTonalButton(onClick = onRefresh, modifier = Modifier.weight(1f), icon = { Icon(Icons.Rounded.Refresh, "Refresh") }, label = { })
                    FilledTonalButton(onClick = onSettings, modifier = Modifier.weight(1f), icon = { Icon(Icons.Rounded.Settings, "Settings") }, label = { })
                }
            }
        }
    }
}

@Composable
private fun DayHero(w: WorkoutDto, modifier: Modifier) {
    val s = MaterialTheme.colorScheme
    Column(
        modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(s.primaryContainer).padding(horizontal = 14.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        CenterText(w.dayName ?: "Workout", MaterialTheme.typography.titleLarge, s.onPrimaryContainer)
        val week = w.dayData?.let { d -> listOfNotNull(d.week?.let { "Week $it" }, d.dayInWeek?.let { "Day $it" }).joinToString(" · ") }
        Text(
            listOfNotNull(w.programName, week?.ifEmpty { null }).joinToString(" · "),
            style = MaterialTheme.typography.labelSmall, color = s.onPrimaryContainer, maxLines = 2, textAlign = TextAlign.Center,
        )
        Text("${w.entries.size} exercises · ${w.entries.sumOf { it.sets.size }} sets", style = MaterialTheme.typography.labelSmall, color = s.onPrimaryContainer)
    }
}

@Composable
private fun Message(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String) {
    Column(Modifier.fillMaxWidth().padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        IconBadge(icon, Tone(MaterialTheme.colorScheme.surfaceContainerHigh, MaterialTheme.colorScheme.onSurface, MaterialTheme.colorScheme.onSurfaceVariant))
        CenterText(text, MaterialTheme.typography.bodySmall, MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 3)
    }
}

/** Every day of the program, read from its `# Week` / `## Day` headings. */
@Composable
fun DayPickerScreen(days: List<ProgramDay>?, onPick: (ProgramDay?) -> Unit) {
    val list = rememberTransformingLazyColumnState()
    val spec = rememberTransformationSpec()
    ScreenScaffold(scrollState = list) { padding ->
        TransformingLazyColumn(state = list, contentPadding = padding, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            item { ListHeader(Modifier.transformedHeight(this, spec), transformation = SurfaceTransformation(spec)) { Text("Pick a day") } }
            item {
                Button(
                    onClick = { onPick(null) }, modifier = Modifier.fillMaxWidth().transformedHeight(this, spec), transformation = SurfaceTransformation(spec),
                    icon = { Icon(Icons.Rounded.EventRepeat, null) }, label = { Text("Scheduled day") },
                )
            }
            if (days == null) item { CircularProgressIndicator(Modifier.size(28.dp)) }
            else items(days, key = { "${it.week}-${it.dayInWeek}" }) { d ->
                FilledTonalButton(
                    onClick = { onPick(d) }, modifier = Modifier.fillMaxWidth().transformedHeight(this, spec), transformation = SurfaceTransformation(spec),
                    label = { Text(d.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                    secondaryLabel = { Text(listOfNotNull(d.weekName ?: "Week ${d.week}", "Day ${d.dayInWeek}").joinToString(" · "), maxLines = 1) },
                )
            }
        }
    }
}

/** Confirm before finishing: says what happens to sets that weren't logged. Double pinch confirms. */
@Composable
fun FinishConfirmScreen(ui: WorkoutUi?, busy: Boolean, note: String = "", onAddNote: () -> Unit = {}, onConfirm: () -> Unit) {
    val skipped = ui?.let { it.targets.size - it.loggedSets } ?: 0
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxWidth().padding(top = 30.dp, start = 24.dp, end = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            CenterText("Finish workout?", MaterialTheme.typography.titleMedium)
            CenterText(
                if (skipped > 0) "$skipped unlogged sets will be skipped." else "Liftosaur runs your progression.",
                MaterialTheme.typography.bodySmall, MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2,
            )
            // A note for Liftosaur ("felt strong, left knee"): dictate it or type it.
            androidx.wear.compose.material3.FilledTonalButton(
                onClick = onAddNote,
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                icon = { Icon(Icons.Rounded.Mic, null) },
                label = { Text(if (note.isBlank()) "Add a note" else "Edit note", maxLines = 1) },
                secondaryLabel = note.takeIf { it.isNotBlank() }?.let { n -> { Text("“$n”", maxLines = 1, overflow = TextOverflow.Ellipsis) } },
            )
        }
        PinchEdgeButton(onClick = onConfirm, pinchLabel = "Finish workout", enabled = !busy, modifier = Modifier.align(Alignment.BottomCenter)) {
            if (busy) CircularProgressIndicator(Modifier.size(22.dp)) else {
                Icon(Icons.Rounded.Flag, null, Modifier.size(ButtonDefaults.SmallIconSize))
                Text("Finish", Modifier.padding(start = 4.dp))
            }
        }
    }
}

/** Destructive, so no gesture: only a deliberate tap discards. */
@Composable
fun DiscardConfirmScreen(onConfirm: () -> Unit) {
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxWidth().padding(top = 36.dp, start = 26.dp, end = 26.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            IconBadge(Icons.Rounded.Delete, Tone(MaterialTheme.colorScheme.errorContainer, MaterialTheme.colorScheme.onErrorContainer, MaterialTheme.colorScheme.error), size = 40.dp)
            CenterText("Discard workout?", MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 6.dp))
            CenterText("Nothing is saved to Liftosaur or Health Connect.", MaterialTheme.typography.bodySmall, MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 3)
        }
        PinchEdgeButton(
            onClick = onConfirm, pinchLabel = "Discard", pinchActive = false,
            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError),
            modifier = Modifier.align(Alignment.BottomCenter),
        ) { Text("Discard") }
    }
}

@Composable
fun SummaryScreen(s: FinishedSummary, liftosaurSaved: Boolean, onDone: () -> Unit) {
    val list = rememberTransformingLazyColumnState()
    val spec = rememberTransformationSpec()
    ScreenScaffold(
        scrollState = list,
        edgeButton = {
            PinchEdgeButton(onClick = onDone, pinchLabel = "Done", buttonSize = EdgeButtonSize.Small) {
                Icon(Icons.Rounded.CheckCircle, "Done", Modifier.size(ButtonDefaults.SmallIconSize))
            }
        },
    ) { padding ->
        TransformingLazyColumn(state = list, contentPadding = padding, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            item {
                Column(Modifier.fillMaxWidth().transformedHeight(this, spec), horizontalAlignment = Alignment.CenterHorizontally) {
                    IconBadge(Icons.Rounded.CheckCircle, LiftoTones.Done, size = 40.dp)
                    CenterText(s.dayName ?: "Workout done", MaterialTheme.typography.titleMedium)
                    Text(Fmt.elapsed(s.durationMs), style = MaterialTheme.typography.numeralSmall)
                }
            }
            item {
                Row(Modifier.fillMaxWidth().transformedHeight(this, spec), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SummaryTile("${s.sets}", "sets", Modifier.weight(1f))
                    SummaryTile("${s.reps}", "reps", Modifier.weight(1f))
                    SummaryTile(s.volume?.let { Fmt.num(Math.round(it.value).toDouble()) } ?: "0", s.volume?.unit?.suffix ?: "vol", Modifier.weight(1f))
                }
            }
            if (s.avgHr != null || s.kcal != null) item {
                Row(Modifier.fillMaxWidth().transformedHeight(this, spec), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SummaryTile(s.avgHr?.toString() ?: "--", "avg bpm", Modifier.weight(1f), LiftoTones.Heart)
                    SummaryTile(s.maxHr?.toString() ?: "--", "max bpm", Modifier.weight(1f), LiftoTones.Heart)
                    SummaryTile(s.kcal?.toString() ?: "--", "kcal", Modifier.weight(1f), LiftoTones.Warmup)
                }
            }
            item {
                StatusRow(
                    Icons.Rounded.FitnessCenter,
                    if (liftosaurSaved) "Saved to Liftosaur" else "Liftosaur: syncs when online",
                    Modifier.transformedHeight(this, spec),
                )
            }
            item {
                StatusRow(
                    if (s.health == HealthExportStatus.SENT_TO_PHONE) Icons.Rounded.PhoneAndroid else Icons.Rounded.Favorite,
                    s.health.label,
                    Modifier.transformedHeight(this, spec),
                )
            }
        }
    }
}

@Composable
private fun SummaryTile(value: String, label: String, modifier: Modifier, tone: Tone? = null) {
    val t = tone ?: Tone(MaterialTheme.colorScheme.surfaceContainer, MaterialTheme.colorScheme.onSurface, MaterialTheme.colorScheme.primary)
    Column(modifier.clip(RoundedCornerShape(18.dp)).background(t.container).padding(vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(value, style = MaterialTheme.typography.titleMedium, color = t.content, maxLines = 1)
        Text(label, style = MaterialTheme.typography.labelSmall, color = t.content, maxLines = 1)
    }
}

@Composable
private fun StatusRow(icon: androidx.compose.ui.graphics.vector.ImageVector, text: String, modifier: Modifier) {
    Row(modifier.fillMaxWidth().padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Icon(icon, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary)
        Text(text, style = MaterialTheme.typography.labelMedium, maxLines = 2)
    }
}

/** Pick 0–15 seconds with the crown or the − / + buttons. */
@Composable
fun SecondsScreen(title: String, explain: String, value: Int, onChange: (Int) -> Unit, onDone: () -> Unit) {
    Box(Modifier.fillMaxSize().crownSteps(active = true) { onChange((value + it).coerceIn(0, 15)) }) {
        Column(Modifier.fillMaxWidth().padding(top = 30.dp, start = 22.dp, end = 22.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            CenterText(title, MaterialTheme.typography.titleMedium)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                androidx.wear.compose.material3.FilledTonalIconButton(onClick = { onChange((value - 1).coerceIn(0, 15)) }) {
                    Icon(androidx.compose.material.icons.Icons.Rounded.Remove, "Less")
                }
                Text("$value s", style = MaterialTheme.typography.numeralMedium, color = MaterialTheme.colorScheme.primary)
                androidx.wear.compose.material3.FilledTonalIconButton(onClick = { onChange((value + 1).coerceIn(0, 15)) }) {
                    Icon(androidx.compose.material.icons.Icons.Rounded.Add, "More")
                }
            }
            CenterText(explain, MaterialTheme.typography.bodySmall, MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 3)
        }
        PinchEdgeButton(onClick = onDone, pinchLabel = "Done", buttonSize = EdgeButtonSize.Small, modifier = Modifier.align(Alignment.BottomCenter)) {
            Icon(Icons.Rounded.CheckCircle, "Done", Modifier.size(ButtonDefaults.SmallIconSize))
        }
    }
}

/** First run: the key arrives from the phone app by itself; typing it on the watch is the fallback. */
@Composable
fun SetupScreen(status: String?, onTypeKey: () -> Unit) {
    val list = rememberTransformingLazyColumnState()
    val spec = rememberTransformationSpec()
    ScreenScaffold(scrollState = list) { padding ->
        TransformingLazyColumn(state = list, contentPadding = padding, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            item {
                Column(Modifier.fillMaxWidth().transformedHeight(this, spec), horizontalAlignment = Alignment.CenterHorizontally) {
                    androidx.compose.foundation.Image(painterResource(R.drawable.ic_launcher_foreground), null, Modifier.size(56.dp))
                    CenterText("Connect Liftosaur", MaterialTheme.typography.titleMedium)
                }
            }
            item {
                CenterText(
                    "Open LiftoDroid on your phone and your key arrives here by itself. Or type your API key (Liftosaur → Settings → API).",
                    MaterialTheme.typography.bodySmall, MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 6,
                    modifier = Modifier.transformedHeight(this, spec),
                )
            }
            status?.let { item { CenterText(it, MaterialTheme.typography.labelMedium, MaterialTheme.colorScheme.error) } }
            item {
                Button(
                    onClick = onTypeKey, modifier = Modifier.fillMaxWidth().transformedHeight(this, spec), transformation = SurfaceTransformation(spec),
                    icon = { Icon(Icons.Rounded.Keyboard, null) }, label = { Text("Type API key") },
                )
            }
        }
    }
}

@Composable
fun SettingsScreen(
    p: WearPrefs,
    onUnits: (UnitPref) -> Unit,
    onAutoRest: (Boolean) -> Unit,
    onHaptics: (Boolean) -> Unit,
    onHealth: (Boolean) -> Unit,
    onSignOut: () -> Unit,
    version: String,
    onRepCounting: (Boolean) -> Unit = {},
    onBatterySaver: (Boolean) -> Unit = {},
    onPinchMode: (app.liftodroid.wear.data.PinchMode) -> Unit = {},
    onStartDelay: () -> Unit = {},
    onStopTrim: () -> Unit = {},
) {
    val list = rememberTransformingLazyColumnState()
    val spec = rememberTransformationSpec()
    ScreenScaffold(scrollState = list) { padding ->
        TransformingLazyColumn(state = list, contentPadding = padding, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            item { ListHeader(Modifier.transformedHeight(this, spec), transformation = SurfaceTransformation(spec)) { Text("Settings") } }
            item {
                val nextUnit = UnitPref.entries[(p.unitPref.ordinal + 1) % UnitPref.entries.size]
                FilledTonalButton(
                    onClick = { onUnits(nextUnit) }, modifier = Modifier.fillMaxWidth().transformedHeight(this, spec), transformation = SurfaceTransformation(spec),
                    label = { Text("Units") }, secondaryLabel = { Text(when (p.unitPref) { UnitPref.AUTO -> "Auto (as programmed)"; UnitPref.KG -> "kg"; UnitPref.LB -> "lb" }) },
                )
            }
            item {
                SwitchButton(
                    checked = p.autoRest, onCheckedChange = onAutoRest, modifier = Modifier.fillMaxWidth().transformedHeight(this, spec), transformation = SurfaceTransformation(spec),
                    label = { Text("Auto rest timer") }, secondaryLabel = { Text("Starts when a set is logged") },
                )
            }
            item {
                SwitchButton(
                    checked = p.restHaptics, onCheckedChange = onHaptics, modifier = Modifier.fillMaxWidth().transformedHeight(this, spec), transformation = SurfaceTransformation(spec),
                    label = { Text("Rest buzz") }, secondaryLabel = { Text("3-2-1 and end of rest") },
                )
            }
            item {
                SwitchButton(
                    checked = p.healthTracking, onCheckedChange = onHealth, modifier = Modifier.fillMaxWidth().transformedHeight(this, spec), transformation = SurfaceTransformation(spec),
                    icon = { Icon(Icons.Rounded.HealthAndSafety, null) },
                    label = { Text("Heart rate & Health Connect") },
                )
            }
            item {
                SwitchButton(
                    checked = p.repCounting, onCheckedChange = onRepCounting, modifier = Modifier.fillMaxWidth().transformedHeight(this, spec), transformation = SurfaceTransformation(spec),
                    label = { Text("Rep counting") }, secondaryLabel = { Text("Counts reps & bar speed from your wrist") },
                )
            }
            item {
                val startStop = p.pinchMode == app.liftodroid.wear.data.PinchMode.START_STOP
                FilledTonalButton(
                    onClick = { onPinchMode(if (startStop) app.liftodroid.wear.data.PinchMode.NEXT else app.liftodroid.wear.data.PinchMode.START_STOP) },
                    modifier = Modifier.fillMaxWidth().transformedHeight(this, spec), transformation = SurfaceTransformation(spec),
                    label = { Text("Double pinch") },
                    secondaryLabel = { Text(if (startStop) "Start / stop set, then log" else "Next set / skip rest", maxLines = 2) },
                )
            }
            if (p.pinchMode == app.liftodroid.wear.data.PinchMode.START_STOP) {
                item {
                    FilledTonalButton(
                        onClick = onStartDelay, modifier = Modifier.fillMaxWidth().transformedHeight(this, spec), transformation = SurfaceTransformation(spec),
                        label = { Text("Start delay") }, secondaryLabel = { Text("${p.startDelaySec} s after the pinch") },
                    )
                }
                item {
                    FilledTonalButton(
                        onClick = onStopTrim, modifier = Modifier.fillMaxWidth().transformedHeight(this, spec), transformation = SurfaceTransformation(spec),
                        label = { Text("Trim at stop") }, secondaryLabel = { Text("Drop the last ${p.stopTrimSec} s") },
                    )
                }
            }
            item {
                SwitchButton(
                    checked = p.batterySaver, onCheckedChange = onBatterySaver, modifier = Modifier.fillMaxWidth().transformedHeight(this, spec), transformation = SurfaceTransformation(spec),
                    label = { Text("Battery saver") }, secondaryLabel = { Text("Batched sensors, calmer screen") },
                )
            }
            item {
                FilledTonalButton(
                    onClick = onSignOut, modifier = Modifier.fillMaxWidth().transformedHeight(this, spec), transformation = SurfaceTransformation(spec),
                    label = { Text("Remove API key") }, secondaryLabel = { Text(if (p.keySource == "phone") "From your phone" else "Typed on watch") },
                )
            }
            item { CenterText("LiftoDroid $version", MaterialTheme.typography.labelSmall, MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}
