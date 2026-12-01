package app.liftodroid.wear.ui

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Shader
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.wear.compose.material3.AppScaffold
import app.liftodroid.data.ActiveWorkout
import app.liftodroid.data.DrainResult
import app.liftodroid.data.remote.CompletedSet
import app.liftodroid.data.remote.DayData
import app.liftodroid.data.remote.EntryDto
import app.liftodroid.data.remote.PlateDto
import app.liftodroid.data.remote.SetDto
import app.liftodroid.data.remote.WorkoutDto
import app.liftodroid.domain.ProgramDay
import app.liftodroid.domain.UnitPref
import app.liftodroid.domain.Weight
import app.liftodroid.domain.WeightUnit
import app.liftodroid.domain.historyFor
import app.liftodroid.ui.workout.LocalPhase
import app.liftodroid.ui.workout.SetDraft
import app.liftodroid.ui.workout.SetFlow
import app.liftodroid.wear.data.WearPrefs
import app.liftodroid.wear.health.HealthExportStatus
import app.liftodroid.wear.session.FinishedSummary
import app.liftodroid.wear.session.LiveHealth
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * Every watch screen rendered on a round 227dp display (Pixel Watch class). Each test checks the key content; with
 * -Pwear.screenshots=/abs/dir it also saves a circular PNG.
 */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w227dp-h227dp-round-watch-xhdpi")
class WearScreensRenderTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val now = 1_764_000_000_000L

    private fun s(id: String, i: Int, reps: Int, w: String?, warm: Boolean = false, done: CompletedSet? = null, plates: List<PlateDto>? = null, timer: Int? = 180, hold: Int? = null, rpe: Boolean = false) =
        SetDto(setId = id, index = i, isWarmup = warm, reps = reps, weight = w, plates = plates, timer = timer, setTimer = hold, completed = done, logRpe = rpe, rpe = if (rpe) 8.0 else null)

    private val plates225 = listOf(PlateDto("45lb", 4))
    private val workout = WorkoutDto(
        programName = "GZCLP", dayName = "Day 2 · Heavy", dayData = DayData(day = 2, week = 1, dayInWeek = 2), startTime = now - 32 * 60_000,
        entries = listOf(
            EntryDto(
                entryId = "e1", exerciseId = "squat", equipment = "barbell", name = "Squat",
                warmupSets = listOf(s("wa", 0, 5, "135lb", warm = true, done = CompletedSet(5, weight = "135lb"))),
                sets = listOf(
                    s("aa", 0, 5, "225lb", done = CompletedSet(5, weight = "225lb"), plates = plates225),
                    s("ab", 1, 5, "225lb", plates = plates225),
                    s("ac", 2, 5, "225lb", plates = plates225),
                ),
            ),
            EntryDto(entryId = "e2", exerciseId = "benchPress", equipment = "barbell", name = "Bench Press", sets = listOf(s("ba", 0, 8, "155lb", rpe = true), s("bb", 1, 8, "155lb", rpe = true))),
            EntryDto(entryId = "e3", exerciseId = "plank", name = "Plank", sets = listOf(s("pa", 0, 1, null, hold = 60))),
        ),
    )

    private fun ui(w: WorkoutDto = workout, restEndsAt: Long = 0, phase: LocalPhase = LocalPhase.Idle, focusSet: String? = null, focus: Field = Field.Reps): WorkoutUi {
        val a = ActiveWorkout(w, startConfirmed = true, queuedWrites = 0, pendingRewriteSetIds = emptySet(), restEndsAtMs = restEndsAt, restTotalSec = 180, finishing = false)
        val unit = WeightUnit.LB
        val targets = SetFlow.targets(w, unit = unit)
        val flow = SetFlow.resolve(w, emptySet(), restEndsAt, 180, phase, focusSet, false, now, unit)
        val t = targets.firstOrNull { it.setId == (focusSet ?: (phase as? LocalPhase.Logging)?.setId) } ?: SetFlow.executionOrder(targets).firstOrNull { it.completed == null } ?: targets.last()
        return WorkoutUi(a, flow, targets, SetFlow.executionOrder(targets), unit, (phase as? LocalPhase.Logging)?.draft ?: SetDraft.from(t), focus)
    }

    private val noActions = SetPageActions({}, {}, {}, {}, {}, {}, {})
    private val health = LiveHealth(tracking = true, heartRate = 128, kcal = 212.0)

    private fun render(name: String, content: @Composable () -> Unit) {
        compose.setContent {
            androidx.compose.runtime.CompositionLocalProvider(LocalNow provides { now }) { LiftoWearTheme { AppScaffold { content() } } }
        }
        compose.mainClock.advanceTimeBy(2_000)
        compose.waitForIdle()
        save(name)
    }

    private fun saveScrolledToEnd(name: String) {
        repeat(4) { compose.onRoot().performTouchInput { swipeUp() } }
        compose.mainClock.advanceTimeBy(2_000)
        compose.waitForIdle()
        save(name)
    }

    private fun save(name: String) {
        val dir = System.getProperty("wear.screenshots") ?: return
        val root = compose.activity.window.decorView
        val bmp = Bitmap.createBitmap(root.width.coerceAtLeast(1), root.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bmp))
        val round = Bitmap.createBitmap(bmp.width, bmp.height, Bitmap.Config.ARGB_8888)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = BitmapShader(bmp, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP) }
        Canvas(round).drawCircle(bmp.width / 2f, bmp.height / 2f, minOf(bmp.width, bmp.height) / 2f, paint)
        File(dir).mkdirs()
        File(dir, "$name.png").outputStream().use { round.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun setCard() {
        render("1_set") { SetPage(ui(), { 128 }, active = true, ambient = false, actions = noActions) }
        compose.onNodeWithText("Squat").assertExists()
        compose.onNodeWithText("Set 2 of 3").assertExists()
        compose.onNodeWithText("225").assertExists()
        compose.onNodeWithText("Done").assertExists()
    }

    @Test fun setCardWeightSelected() {
        render("2_set_weight") { SetPage(ui(focus = Field.Weight), { 128 }, active = true, ambient = false, actions = noActions) }
        compose.onNodeWithText("lb").assertExists()
    }

    @Test fun setCardWithRpe() {
        val w = workout.copy(entries = workout.entries.mapIndexed { i, e -> if (i == 0) e.copy(sets = e.sets.map { it.copy(completed = CompletedSet(5, weight = "225lb")) }) else e })
        render("3_set_rpe") { SetPage(ui(w), { 131 }, active = true, ambient = false, actions = noActions) }
        compose.onNodeWithText("Bench Press").assertExists()
        compose.onNodeWithText("RPE").assertExists()
    }

    @Test fun rest() {
        render("4_rest") { SetPage(ui(restEndsAt = now + 107_000), { 142 }, active = true, ambient = false, actions = noActions) }
        compose.onNodeWithText("REST").assertExists()
        compose.onNodeWithText("1:47").assertExists()
    }

    @Test fun restAmbient() {
        render("5_rest_ambient") { SetPage(ui(restEndsAt = now + 107_000), { 142 }, active = true, ambient = true, actions = noActions) }
        compose.onNodeWithText("REST").assertExists()
    }

    @Test fun hold() {
        val w = workout.copy(entries = workout.entries.map { e -> e.copy(sets = e.sets.map { if (it.setTimer == null) it.copy(completed = CompletedSet(it.reps, weight = it.weight)) else it }) })
        render("6_hold") { SetPage(ui(w, phase = LocalPhase.Holding("pa", now - 41_000)), { 118 }, active = true, ambient = false, actions = noActions) }
        compose.onNodeWithText("Plank").assertExists()
        compose.onNodeWithText("0:41").assertExists()
    }

    @Test fun complete() {
        val w = workout.copy(entries = workout.entries.map { e -> e.copy(sets = e.sets.map { it.copy(completed = CompletedSet(it.reps, weight = it.weight, setTimer = it.setTimer)) }) })
        render("7_complete") { SetPage(ui(w), { 110 }, active = true, ambient = false, actions = noActions) }
        compose.onNodeWithText("Finish").assertExists()
    }

    @Test fun pager() {
        render("8_pager_controls") {
            WorkoutPager(ui(), { health }, DrainResult.Done, false, 0, noActions, {}, {}, {}, {}, {}, {})
        }
        compose.onNodeWithText("Done").assertExists()
    }

    @Test fun exerciseList() {
        render("9_exercise") { ExerciseScreen(ui(), 0, {}, {}, {}) }
        compose.onNodeWithText("Squat").assertExists()
        compose.onAllNodesWithText("225 lb × 5")[0].assertExists()
    }

    @Test fun upNext() {
        render("10_up_next") {
            UpNextScreen(UpNextUi(loading = false, preview = workout), UnitPref.AUTO, {}, {}, {}, {})
        }
        compose.onNodeWithText("Day 2 · Heavy").assertExists()
        saveScrolledToEnd("11_up_next_end")
        compose.onNodeWithText("Start").assertExists()
    }

    @Test fun days() {
        render("12_days") { DayPickerScreen(listOf(ProgramDay(1, null, 1, 1, "Day 1 · Light"), ProgramDay(1, null, 2, 2, "Day 2 · Heavy")), {}) }
        compose.onNodeWithText("Day 1 · Light").assertExists()
    }

    @Test fun finishConfirm() {
        render("13_finish") { FinishConfirmScreen(ui(), busy = false) {} }
        compose.onNodeWithText("Finish workout?").assertExists()
    }

    @Test fun summary() {
        render("14_summary") {
            SummaryScreen(
                FinishedSummary(now - 3_000_000, now, "Day 2 · Heavy", "GZCLP", 9, 52, Weight(8930.0, WeightUnit.LB), 124, 161, 386, HealthExportStatus.SENT_TO_PHONE),
                liftosaurSaved = true, onDone = {},
            )
        }
        compose.onNodeWithText("Day 2 · Heavy").assertExists()
        saveScrolledToEnd("15_summary_end")
        compose.onNodeWithText("Sent to phone for Health Connect").assertExists()
    }

    @Test fun setup() {
        render("16_setup") { SetupScreen(null) {} }
        compose.onNodeWithText("Connect Liftosaur").assertExists()
    }

    @Test fun settings() {
        render("17_settings") { SettingsScreen(WearPrefs(hasApiKey = true, keySource = "phone"), {}, {}, {}, {}, {}, "1.0.0") }
        compose.onNodeWithText("Settings").assertExists()
        saveScrolledToEnd("17b_settings_end")
        compose.onNodeWithText("Battery saver").assertExists()
    }

    @Test fun setCardCountingReps() {
        val reps = app.liftodroid.wear.session.RepUi(tracking = true, setId = "ab", count = 4, speeds = listOf(0.52f, 0.50f, 0.44f, 0.39f), lossPct = 25)
        render("18_set_counting") { SetPage(ui(), { 131 }, active = true, ambient = false, actions = noActions, reps = { reps }) }
        compose.onNodeWithText("0.39 m/s −25%").assertExists()
    }

    @Test fun restWithLastTime() {
        val actions = SetPageActions({}, {}, {}, {}, {}, {}, {}, lastTime = { "Last time 220 lb × 5, 5, 5" })
        render("19_rest_last_time") { SetPage(ui(restEndsAt = now + 95_000), { 140 }, active = true, ambient = false, actions = actions) }
        compose.onNodeWithText("Last time 220 lb × 5, 5, 5").assertExists()
    }

    @Test fun history() {
        val recs = listOf(
            app.liftodroid.domain.Liftohistory.parse(1, "2026-11-28T10:00:00Z / program: \"GZCLP\" / dayName: \"Day 2\" / week: 1 / dayInWeek: 2 / exercises: {\n  Squat, Barbell / 3x5 220lb\n}"),
            app.liftodroid.domain.Liftohistory.parse(2, "2026-11-21T10:00:00Z / program: \"GZCLP\" / dayName: \"Day 2\" / week: 1 / dayInWeek: 2 / exercises: {\n  Squat, Barbell / 3x5 215lb\n}"),
        )
        val h = with(app.liftodroid.domain.ProgressAnalytics) { historyFor(recs, "Squat", "barbell", WeightUnit.LB) }
        render("20_history") { ExerciseHistoryScreen("Squat", h.takeUnless { it.isEmpty }, loading = false) }
        compose.onNodeWithText("Squat").assertExists()
    }

    @Test fun finishWithNote() {
        render("21_finish_note") { FinishConfirmScreen(ui(), busy = false, note = "Felt strong, left knee ok", onAddNote = {}) {} }
        compose.onNodeWithText("Edit note").assertExists()
    }

    @Test fun startStopMode() {
        compose.setContent {
            androidx.compose.runtime.CompositionLocalProvider(LocalNow provides { now }, LocalStartStopPinch provides true) {
                LiftoWearTheme { AppScaffold { SetPage(ui(), { 128 }, active = true, ambient = false, actions = noActions) } }
            }
        }
        compose.mainClock.advanceTimeBy(2_000)
        compose.onNodeWithText("Pinch to start counting").assertExists()
        save("22_set_start_stop")
    }

    @Test fun startStopSettings() {
        render("23_settings_pinch") {
            SettingsScreen(WearPrefs(hasApiKey = true, pinchMode = app.liftodroid.wear.data.PinchMode.START_STOP, startDelaySec = 5), {}, {}, {}, {}, {}, "1.0.0")
        }
        saveScrolledToEnd("23b_settings_pinch_end")
        compose.onNodeWithText("Start delay").assertExists()
        compose.onNodeWithText("5 s after the pinch").assertExists()
    }

    @Test fun secondsPicker() {
        render("24_seconds") { SecondsScreen("Start delay", "After the start pinch, counting waits this long.", 3, {}) {} }
        compose.onNodeWithText("3 s").assertExists()
    }
}
