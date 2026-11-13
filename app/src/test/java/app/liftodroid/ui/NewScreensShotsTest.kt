package app.liftodroid.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.outlined.FitnessCenter
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Insights
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.FitnessCenter
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Insights
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.unit.dp
import app.liftodroid.data.ActiveWorkout
import app.liftodroid.data.DrainResult
import app.liftodroid.data.remote.CompletedSet
import app.liftodroid.data.remote.EntryDto
import app.liftodroid.data.remote.SetDto
import app.liftodroid.data.remote.WorkoutDto
import app.liftodroid.domain.HistoryRecord
import app.liftodroid.domain.Liftohistory
import app.liftodroid.domain.ProgressAnalytics
import app.liftodroid.domain.UnitPref
import app.liftodroid.domain.WeightUnit
import app.liftodroid.domain.historyFor
import app.liftodroid.ui.insights.HistoryContent
import app.liftodroid.ui.insights.InsightsUi
import app.liftodroid.ui.settings.SettingsContent
import app.liftodroid.ui.theme.FlowTheme
import app.liftodroid.ui.theme.LocalShowExerciseImages
import app.liftodroid.ui.workout.ExerciseHistoryContent
import app.liftodroid.ui.workout.ExerciseRef
import app.liftodroid.ui.workout.HistorySheetState
import app.liftodroid.ui.workout.LocalPhase
import app.liftodroid.ui.workout.SetFlow
import app.liftodroid.ui.workout.WorkoutActions
import app.liftodroid.ui.workout.WorkoutContent
import app.liftodroid.ui.workout.WorkoutUi
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Renders the new screens to build/outputs/roborazzi (only when run with -Proborazzi.test.record=true). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class NewScreensShotsTest {
    @get:Rule val compose = createComposeRule()

    private fun set(id: String, done: Boolean = false) =
        SetDto(setId = id, index = 0, reps = 5, weight = "100kg", timer = 120, completed = if (done) CompletedSet(reps = 5, weight = "100kg") else null)

    private val workout = WorkoutDto(
        programName = "GZCLP", dayName = "A1", startTime = System.currentTimeMillis() - 600_000,
        entries = listOf(
            EntryDto("squat", "squat", "barbell", "Squat", imageUrl = "/x/squat.png", sets = listOf(set("a1", true), set("a2"), set("a3"), set("a4"))),
            EntryDto("bench", "bench_press", "barbell", "Bench Press", imageUrl = "/x/bench.png", sets = listOf(set("b1"), set("b2"), set("b3"))),
            EntryDto("row", "bent_over_row", "barbell", "Bent Over Row", sets = listOf(set("c1"), set("c2"))),
        ),
    )

    @Test fun workout() {
        val active = ActiveWorkout(workout, true, 0, emptySet(), 0, 0, false)
        val flow = SetFlow.resolve(workout, emptySet(), 0, 0, LocalPhase.Idle, null, false, System.currentTimeMillis())
        compose.setContent {
            FlowTheme(dark = true, reduceTransparency = true) {
                CompositionLocalProvider(LocalShowExerciseImages provides false) {
                    WorkoutContent(WorkoutUi(active, flow, SetFlow.targets(workout), emptyMap(), DrainResult.Done), WorkoutActions({}, {}, {}, {}, {}, {}, {}, {}))
                }
            }
        }
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/workout-slim.png")
    }

    private fun trainedModels(): List<app.liftodroid.sensor.engine.ExerciseMotionModel> {
        val head = app.liftodroid.sensor.model.SensorSourceType.AIRPODS
        val wrist = app.liftodroid.sensor.model.SensorSourceType.BLUETOOTH_LE
        fun id(s: app.liftodroid.sensor.model.SensorSourceType, a: app.liftodroid.sensor.engine.MotionAxis) = app.liftodroid.sensor.engine.ChannelId(s, a)
        val V = app.liftodroid.sensor.engine.MotionAxis.VERTICAL
        val P = app.liftodroid.sensor.engine.MotionAxis.PITCH
        val R = app.liftodroid.sensor.engine.MotionAxis.ROLL
        fun cm(amp: Float, period: Float, dir: Int, score: Float, sets: Int, frac: Float = 0.45f) =
            app.liftodroid.sensor.engine.ChannelModel(amp, period, dir, frac, score, sets)
        fun hist(key: String, vararg pairs: Pair<Int, Int>) = pairs.mapIndexed { i, (d, c) -> app.liftodroid.sensor.engine.SetOutcome(1_000L * i, d, c, key) }
        return listOf(
            app.liftodroid.sensor.engine.ExerciseMotionModel(
                "Squat",
                channels = mapOf(
                    id(head, P).key to cm(27f, 3100f, 0, 0.93f, 14),
                    id(wrist, V).key to cm(1.32f, 3100f, -1, 0.88f, 9),
                    id(head, V).key to cm(1.05f, 3000f, -1, 0.41f, 11, frac = 0.55f),
                    id(wrist, R).key to cm(0f, 0f, 0, 0.0f, 0),
                ),
                active = id(head, P).key,
                history = hist(id(head, P).key, 5 to 5, 4 to 5, 5 to 5, 5 to 5, 6 to 5, 5 to 5, 5 to 5, 5 to 5, 5 to 5, 5 to 5, 3 to 3, 5 to 5, 5 to 5, 5 to 5),
                totalSets = 14,
            ),
            app.liftodroid.sensor.engine.ExerciseMotionModel(
                "Bench Press",
                channels = mapOf(id(wrist, V).key to cm(0.96f, 2600f, -1, 0.74f, 6), id(head, V).key to cm(0f, 0f, -1, 0f, 0)),
                active = id(wrist, V).key, pinnedSource = wrist.id,
                history = hist(id(wrist, V).key, 6 to 8, 8 to 8, 8 to 8, 7 to 8, 8 to 8, 8 to 8),
                totalSets = 6,
            ),
            app.liftodroid.sensor.engine.ExerciseMotionModel(
                "Bicep Curl",
                channels = mapOf(id(wrist, V).key to cm(0.8f, 2200f, 1, 0.2f, 1)),
                active = id(wrist, V).key,
                history = hist(id(wrist, V).key, 0 to 10),
                totalSets = 1,
            ),
        )
    }

    /** The head from the front, turned each way, nodding and tilted: it has to read as a head from every side. */
    @Test fun head3D() {
        val src = app.liftodroid.sensor.model.SensorSourceType.AIRPODS
        fun posed(pitch: Float, yaw: Float, roll: Float) = app.liftodroid.sensor.engine.MotionPose(src).apply {
            feed(app.liftodroid.sensor.model.HeadMotionSample(0L, 0f, 0f, 0f, source = src))
            feed(app.liftodroid.sensor.model.HeadMotionSample(40L, pitch, yaw, roll, source = src))
        }
        val poses = listOf(posed(0f, 0f, 0f), posed(0f, 55f, 0f), posed(0f, -70f, 0f), posed(-25f, -20f, 0f), posed(20f, 25f, 12f), posed(0f, 150f, 0f))
        compose.mainClock.autoAdvance = false
        compose.setContent {
            FlowTheme(dark = true, reduceTransparency = true) {
                androidx.compose.foundation.layout.Column(Modifier.background(app.liftodroid.ui.theme.Flow.colors.bgBase).padding(8.dp), verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
                    for (row in poses.chunked(2)) androidx.compose.foundation.layout.Row(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
                        for (p in row) app.liftodroid.ui.sensor.MotionView3D(p, Modifier.weight(1f).height(280.dp))
                    }
                }
            }
        }
        compose.mainClock.advanceTimeBy(100)
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/head-3d.png")
    }

    @Test fun head3DLarge() {
        val src = app.liftodroid.sensor.model.SensorSourceType.AIRPODS
        val pose = app.liftodroid.sensor.engine.MotionPose(src).apply {
            feed(app.liftodroid.sensor.model.HeadMotionSample(0L, 0f, 0f, 0f, source = src))
            feed(app.liftodroid.sensor.model.HeadMotionSample(40L, -5f, 60f, 0f, source = src))
        }
        compose.mainClock.autoAdvance = false
        compose.setContent {
            FlowTheme(dark = true, reduceTransparency = true) {
                androidx.compose.foundation.layout.Box(Modifier.background(app.liftodroid.ui.theme.Flow.colors.bgBase).padding(8.dp)) {
                    app.liftodroid.ui.sensor.MotionView3D(pose, Modifier.fillMaxWidth().height(560.dp))
                }
            }
        }
        compose.mainClock.advanceTimeBy(100)
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/head-3d-large.png")
    }

    /** Each sensor drawn in 3D part-way through a movement, so the trail shows. */
    @Test fun motion3D() {
        fun posed(src: app.liftodroid.sensor.model.SensorSourceType, f: (Int) -> app.liftodroid.sensor.model.HeadMotionSample) =
            app.liftodroid.sensor.engine.MotionPose(src).apply { for (i in 0 until 60) feed(f(i)) }
        val k = { i: Int -> kotlin.math.sin(i / 59f * Math.PI.toFloat()) }
        val head = posed(app.liftodroid.sensor.model.SensorSourceType.AIRPODS) { i ->
            app.liftodroid.sensor.model.HeadMotionSample(i * 40L, pitchDeg = -10f * k(i), yawDeg = 35f * kotlin.math.sin(i / 59f * 2 * Math.PI.toFloat()), rollDeg = 0f, verticalAccel = -0.2f * k(i), source = app.liftodroid.sensor.model.SensorSourceType.AIRPODS)
        }
        val wrist = posed(app.liftodroid.sensor.model.SensorSourceType.BLUETOOTH_LE) { i ->
            app.liftodroid.sensor.model.HeadMotionSample(i * 40L, pitchDeg = 50f * k(i), yawDeg = 0f, rollDeg = -20f * k(i), verticalAccel = 0.3f, source = app.liftodroid.sensor.model.SensorSourceType.BLUETOOTH_LE)
        }
        val phone = posed(app.liftodroid.sensor.model.SensorSourceType.PHONE_IMU) { i ->
            app.liftodroid.sensor.model.HeadMotionSample(i * 40L, pitchDeg = 60f - 30f * k(i), yawDeg = 40f * k(i), rollDeg = 25f * k(i), source = app.liftodroid.sensor.model.SensorSourceType.PHONE_IMU)
        }
        compose.mainClock.autoAdvance = false
        compose.setContent {
            FlowTheme(dark = true, reduceTransparency = true) {
                androidx.compose.foundation.layout.Column(
                    Modifier.background(app.liftodroid.ui.theme.Flow.colors.bgBase).padding(16.dp),
                    verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp),
                ) {
                    app.liftodroid.ui.sensor.MotionView3D(head, Modifier.fillMaxWidth().height(250.dp), badge = "Shake recognised")
                    app.liftodroid.ui.sensor.MotionView3D(wrist, Modifier.fillMaxWidth().height(250.dp))
                    app.liftodroid.ui.sensor.MotionView3D(phone, Modifier.fillMaxWidth().height(250.dp))
                }
            }
        }
        compose.mainClock.advanceTimeBy(100)
        compose.onNodeWithContentDescription("Head (AirPods) moving live in 3D").assertExists()
        compose.onNodeWithText("Shake recognised").assertExists()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/motion-3d.png")
    }

    @Test fun trainingData() {
        compose.setContent {
            FlowTheme(dark = true, reduceTransparency = true) {
                app.liftodroid.ui.sensor.TrainingDataContent(trainedModels(), { _, _ -> }, {}, {}, {})
            }
        }
        compose.onNodeWithText("Squat").assertExists()
        compose.onNodeWithText("Counts on head tilt").assertExists()
        compose.onNodeWithText("Counts on wrist up/down (your choice)").assertExists()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/training-data.png")
        compose.onNodeWithText("Squat").performClick()
        compose.onNodeWithText("Sensor for this lift").assertExists()
        compose.onNodeWithText("Head tilt · counting").assertExists()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/training-data-open.png")
    }

    @Test fun trainingDataEmpty() {
        compose.setContent { FlowTheme(dark = false, reduceTransparency = true) { app.liftodroid.ui.sensor.TrainingDataContent(emptyList(), { _, _ -> }, {}, {}, {}) } }
        compose.onNodeWithText("Nothing learned yet").assertExists()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/training-data-empty.png")
    }

    @Test fun trainingSummaryLine() {
        org.junit.Assert.assertEquals("3 lifts · 21 sets learned", app.liftodroid.ui.sensor.trainingSummary(trainedModels()))
        org.junit.Assert.assertEquals("Nothing learned yet. Log a tracked set and it starts.", app.liftodroid.ui.sensor.trainingSummary(emptyList()))
    }

    @Test fun motionSettings() {
        compose.setContent {
            FlowTheme(dark = true, reduceTransparency = true) {
                SettingsContent(
                    true, false, UnitPref.LB, {}, {}, {}, {}, 80.dp,
                    headphone = app.liftodroid.session.HeadphonePrefs(airpodsMotionTracking = true),
                    trainingSummary = "3 lifts · 21 sets learned",
                )
            }
        }
        compose.onNodeWithText("Rep sensitivity").performScrollTo()
        compose.onNodeWithText("Learn from the sets I log").assertExists()
        compose.onNodeWithText("3 lifts · 21 sets learned").assertExists()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/settings-motion.png")
    }

    @Test fun settings() {
        compose.setContent { FlowTheme(dark = true, reduceTransparency = true) { SettingsContent(true, false, UnitPref.LB, {}, {}, {}, {}, 80.dp) } }
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/settings.png")
    }

    private val records: List<HistoryRecord> = listOf(
        Liftohistory.parse(1, "2026-01-01T10:00:00Z / program: \"GZCLP\" / dayName: \"A1\" / duration: 3300s / exercises: {\n  Squat, Barbell / 3x5 100kg @8 / warmup: 1x5 60kg\n  Bench Press, Barbell / 3x8 60kg\n}"),
        Liftohistory.parse(2, "2026-01-08T10:00:00Z / program: \"GZCLP\" / dayName: \"A2\" / exercises: {\n  Squat, Barbell / 3x5 105kg, 1x8 90kg\n}"),
        Liftohistory.parse(3, "2026-01-15T10:00:00Z / program: \"GZCLP\" / dayName: \"A1\" / exercises: {\n  Squat, Barbell / 3x5 107.5kg, 1x1 125kg\n}"),
        Liftohistory.parse(4, "something the parser can't read\nsecond line of raw text"),
    )

    @Test fun historyTab() {
        compose.setContent {
            FlowTheme(dark = true, reduceTransparency = true) { HistoryContent(InsightsUi(false, records.reversed()), 80.dp) }
        }
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/history-tab.png")
    }

    @Test fun exerciseSheetContent() {
        val h = ProgressAnalytics.historyFor(records, "Squat", "barbell", WeightUnit.KG)
        compose.setContent {
            FlowTheme(dark = true, reduceTransparency = true) {
                CompositionLocalProvider(LocalShowExerciseImages provides false) {
                    Box(Modifier.fillMaxSize().background(app.liftodroid.ui.theme.Flow.colors.surfaceSolid)) {
                        ExerciseHistoryContent(HistorySheetState(ExerciseRef("Squat", "barbell", null), h))
                    }
                }
            }
        }
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/exercise-sheet.png")
    }

    @Test fun workoutWithIsland() {
        val active = ActiveWorkout(workout, true, 0, emptySet(), 0, 0, false)
        val flow = SetFlow.resolve(workout, emptySet(), 0, 0, LocalPhase.Idle, null, false, System.currentTimeMillis())
        compose.setContent {
            FlowTheme(dark = true, reduceTransparency = true) {
                CompositionLocalProvider(LocalShowExerciseImages provides false) {
                    Box(Modifier.fillMaxSize()) {
                        WorkoutContent(WorkoutUi(active, flow, SetFlow.targets(workout), emptyMap(), DrainResult.Done), WorkoutActions({}, {}, {}, {}, {}, {}, {}, {}), bottomInset = 104.dp)
                        app.liftodroid.ui.shell.FloatingIsland(
                            listOf(
                                app.liftodroid.ui.shell.IslandTab("Workout", androidx.compose.material.icons.Icons.Outlined.FitnessCenter, androidx.compose.material.icons.Icons.Rounded.FitnessCenter),
                                app.liftodroid.ui.shell.IslandTab("History", androidx.compose.material.icons.Icons.Outlined.History, androidx.compose.material.icons.Icons.Rounded.History),
                                app.liftodroid.ui.shell.IslandTab("Progress", androidx.compose.material.icons.Icons.Outlined.Insights, androidx.compose.material.icons.Icons.Rounded.Insights),
                                app.liftodroid.ui.shell.IslandTab("Settings", androidx.compose.material.icons.Icons.Outlined.Settings, androidx.compose.material.icons.Icons.Rounded.Settings),
                            ),
                            selected = 0, onSelect = {},
                            modifier = Modifier.align(androidx.compose.ui.Alignment.BottomCenter).padding(horizontal = 24.dp, vertical = 12.dp).fillMaxWidth(),
                        )
                    }
                }
            }
        }
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/workout-with-island.png")
    }

    @Test fun summary() {
        val w = WorkoutDto(
            startTime = 1_700_000_000_000, dayName = "A1", programName = "GZCLP",
            entries = listOf(
                EntryDto("squat", "squat", "barbell", "Squat", sets = (1..3).map { SetDto(setId = "s$it", index = it, reps = 5, weight = "110kg", completed = CompletedSet(reps = 5, weight = "110kg")) }),
                EntryDto("bench", "bench", "barbell", "Bench Press", sets = (1..3).map { SetDto(setId = "b$it", index = it, reps = 8, weight = "60kg", completed = CompletedSet(reps = 8, weight = "60kg")) }),
            ),
        )
        val sm = app.liftodroid.ui.workout.Summaries.build(
            SetFlow.targets(w), listOf(app.liftodroid.data.ExtraWarmup(0, "Squat", 5, "60kg")), records, WeightUnit.KG, "A1", "GZCLP",
            w.startTime, w.startTime + 52 * 60_000, "felt strong",
        )
        compose.setContent {
            FlowTheme(dark = true, reduceTransparency = true) {
                app.liftodroid.ui.workout.SummaryScreen(sm, app.liftodroid.data.remote.FinishedWorkoutDto(1, w.startTime, nextDay = app.liftodroid.data.remote.NextDayDto(2, 1, 2, "A2"))) {}
            }
        }
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/summary.png")
    }

    private val records2 = listOf(
        Liftohistory.parse(10, "2026-10-01T10:00:00Z / dayName: \"A1\" / exercises: {\n  Squat, Barbell / 3x5 100kg\n  Bench Press, Barbell / 3x8 60kg\n}"),
        Liftohistory.parse(11, "2026-10-06T10:00:00Z / dayName: \"A2\" / exercises: {\n  Squat, Barbell / 3x5 105kg\n  Bench Press, Barbell / 3x8 62.5kg\n}"),
        Liftohistory.parse(12, "2026-10-13T10:00:00Z / dayName: \"A1\" / exercises: {\n  Squat, Barbell / 3x5 107.5kg, 1x3 115kg\n}"),
        Liftohistory.parse(13, "2026-10-15T10:00:00Z / dayName: \"A2\" / exercises: {\n  Bench Press, Barbell / 3x8 65kg\n}"),
        Liftohistory.parse(14, "2026-10-20T10:00:00Z / dayName: \"A1\" / exercises: {\n  Squat, Barbell / 3x5 110kg\n}"),
    )

    @Test fun recordsTab() {
        compose.setContent { FlowTheme(dark = true, reduceTransparency = true) { app.liftodroid.ui.insights.RecordsContent(app.liftodroid.ui.insights.InsightsUi(false, records2, unit = WeightUnit.KG), 80.dp, java.time.LocalDate.parse("2026-10-21")) } }
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/records.png")
    }

    @Test fun calendarTab() {
        compose.setContent { FlowTheme(dark = true, reduceTransparency = true) { app.liftodroid.ui.insights.RecordsContent(app.liftodroid.ui.insights.InsightsUi(false, records2, unit = WeightUnit.KG), 80.dp, java.time.LocalDate.parse("2026-10-21")) } }
        compose.onNodeWithText("Calendar").performClick()
        compose.onNodeWithContentDescription("13, trained").performClick()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/calendar.png")
    }

    @Test fun supersetWorkoutWithAddButtons() {
        fun e(id: String, name: String, ss: String?, done: Int) = EntryDto(
            id, id, "barbell", name, superset = ss?.let { kotlinx.serialization.json.JsonPrimitive(it) },
            sets = (1..3).map { SetDto(setId = "$id$it", index = it, reps = 8, weight = "60kg", completed = if (it <= done) CompletedSet(reps = 8, weight = "60kg") else null) },
        )
        val w = WorkoutDto(startTime = System.currentTimeMillis() - 1_200_000, dayName = "Upper", programName = "PPL",
            entries = listOf(e("squat", "Squat", null, 3), e("bench", "Bench Press", "x", 1), e("row", "Bent Over Row", "x", 1), e("curl", "Bicep Curl", null, 0)))
        val active = ActiveWorkout(w, true, 0, emptySet(), 0, 0, false)
        val flow = SetFlow.resolve(w, emptySet(), 0, 0, LocalPhase.Idle, null, false, System.currentTimeMillis())
        compose.setContent {
            FlowTheme(dark = true, reduceTransparency = true) {
                CompositionLocalProvider(LocalShowExerciseImages provides false) {
                    WorkoutContent(
                        WorkoutUi(active, flow, SetFlow.targets(w), emptyMap(), DrainResult.Done, extraWarmups = listOf(app.liftodroid.data.ExtraWarmup(1, "Bench Press", 10, "20kg"))),
                        WorkoutActions({}, {}, {}, {}, {}, {}, {}, {}),
                    )
                }
            }
        }
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/superset.png")
    }

    @Test fun upNextWithDayPicker() {
        val next = WorkoutDto(programId = "p", programName = "GZCLP", dayName = "A2", dayData = app.liftodroid.data.remote.DayData(2, 1, 2), startTime = 1,
            entries = listOf(EntryDto("squat", "squat", "barbell", "Squat", sets = listOf(SetDto(setId = "a", index = 0, reps = 5, weight = "100kg")))))
        val scheduled = next.copy(dayName = "A1", dayData = app.liftodroid.data.remote.DayData(1, 1, 1))
        compose.setContent {
            FlowTheme(dark = true, reduceTransparency = true) {
                app.liftodroid.ui.dashboard.DashboardContent(app.liftodroid.ui.dashboard.DashboardUi(next = next, loading = false, scheduled = scheduled), {}, {}, 104.dp)
            }
        }
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/upnext-changed-day.png")
    }

    private val prHistory = listOf(
        Liftohistory.parse(1, "2026-10-01T10:00:00Z / exercises: {\n  Squat, Barbell / 3x5 95kg\n  Bench Press, Barbell / 3x5 70kg\n}"),
        Liftohistory.parse(2, "2026-10-08T10:00:00Z / exercises: {\n  Squat, Barbell / 3x5 100kg\n  Bench Press, Barbell / 3x5 72.5kg\n}"),
    )

    @Test fun workoutWithPrTargets() {
        val active = ActiveWorkout(workout, true, 0, emptySet(), 0, 0, false)
        val flow = SetFlow.resolve(workout, emptySet(), 0, 0, LocalPhase.Idle, null, false, System.currentTimeMillis())
        val progress = workout.entries.mapIndexed { i, e -> i to ProgressAnalytics.historyFor(prHistory, e.name, e.equipment, WeightUnit.KG).progress }.toMap()
        compose.setContent {
            FlowTheme(dark = true, reduceTransparency = true) {
                CompositionLocalProvider(LocalShowExerciseImages provides false) {
                    WorkoutContent(
                        WorkoutUi(active, flow, SetFlow.targets(workout), emptyMap(), DrainResult.Done, prProgress = progress),
                        WorkoutActions({}, {}, {}, {}, {}, {}, {}, {}),
                    )
                }
            }
        }
        compose.onNodeWithText("Record: 102.5 kg × 5 or 100 kg × 6").assertExists()
        compose.onNodeWithText("Record if you hit this").assertDoesNotExist()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/pr-targets-workout.png")
    }

    @Test fun upNextWithPrTargets() {
        val next = WorkoutDto(programId = "p", programName = "GZCLP", dayName = "A1", dayData = app.liftodroid.data.remote.DayData(1, 1, 1), startTime = 1,
            entries = listOf(
                EntryDto("squat", "squat", "barbell", "Squat", sets = (0..2).map { SetDto(setId = "s$it", index = it, reps = 5, weight = "100kg") }),
                EntryDto("bench", "bench_press", "barbell", "Bench Press", sets = (0..2).map { SetDto(setId = "b$it", index = it, reps = 5, weight = "75kg") }),
                EntryDto("dl", "deadlift", "barbell", "Deadlift", sets = listOf(SetDto(setId = "d", index = 0, reps = 5, weight = "120kg"))),
            ))
        compose.setContent {
            FlowTheme(dark = true, reduceTransparency = true) {
                app.liftodroid.ui.dashboard.DashboardContent(app.liftodroid.ui.dashboard.DashboardUi(next = next, loading = false, scheduled = next, records = prHistory), {}, {}, 104.dp)
            }
        }
        compose.onNodeWithText("2 records within reach today").assertExists()
        compose.onNodeWithText("75 kg × 5 as planned is a record").assertExists()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/pr-targets-upnext.png")
    }

    @Test fun setCardTagsARecord() {
        val active = ActiveWorkout(workout, true, 0, emptySet(), 0, 0, false)
        val flow = SetFlow.resolve(workout, emptySet(), 0, 0, LocalPhase.Idle, null, false, System.currentTimeMillis())
        // Best squat five was 95 kg, so today's 100 × 5 is a record.
        val progress = mapOf(0 to ProgressAnalytics.historyFor(prHistory.take(1), "Squat", "barbell", WeightUnit.KG).progress)
        compose.setContent {
            FlowTheme(dark = true, reduceTransparency = true) {
                WorkoutContent(WorkoutUi(active, flow, SetFlow.targets(workout), emptyMap(), DrainResult.Done, prProgress = progress), WorkoutActions({}, {}, {}, {}, {}, {}, {}, {}))
            }
        }
        compose.onNodeWithText("Record if you hit this").assertExists()
        compose.onNodeWithText("100 kg × 5 as planned is a record").assertExists()
    }

    private val trendHistory = (0 until 10).map { i ->
        val day = java.time.LocalDate.now().minusDays(3L * i)
        Liftohistory.parse(i.toLong(), "${day}T10:00:00Z / exercises: {\n  Squat, Barbell / 3x5 ${100 - i * 2.5}kg / warmup: 1x5 60kg\n  Bench Press, Barbell / 3x8 ${60 - i}kg\n  Bent Over Row, Barbell / 1x10 50kg\n}")
    }

    @Test fun adhocLogging() {
        val w = app.liftodroid.domain.AdhocWorkout(
            System.currentTimeMillis() - 900_000, exercises = listOf(
                app.liftodroid.domain.AdhocExercise("Squat, Barbell", listOf(app.liftodroid.domain.AdhocSet(5, "60kg", true), app.liftodroid.domain.AdhocSet(5, "100kg"), app.liftodroid.domain.AdhocSet(5, "100kg"))),
                app.liftodroid.domain.AdhocExercise("Bench Press, Dumbbell"),
            ),
            restEndsAt = System.currentTimeMillis() + 75_000, restTotalSec = 120,
        )
        val bar = app.liftodroid.domain.LoadingProfile(
            bar = app.liftodroid.domain.Weight(20.0, WeightUnit.KG), multiplier = 2,
            plates = listOf(20.0, 10.0, 5.0, 2.5, 1.25).map { app.liftodroid.domain.PlateCount(app.liftodroid.domain.Weight(it, WeightUnit.KG), 8) },
            isFixed = false,
        )
        val ui = app.liftodroid.ui.adhoc.AdhocUi(w, WeightUnit.KG, 0, app.liftodroid.ui.adhoc.AdhocDraft(5, app.liftodroid.domain.Weight(102.5, WeightUnit.KG)), records = trendHistory, barbell = bar)
        var logged = 0
        compose.setContent {
            FlowTheme(dark = true, reduceTransparency = true) {
                app.liftodroid.ui.adhoc.AdhocContent(ui, app.liftodroid.ui.adhoc.AdhocActions(onLog = { logged++ }), now = System.currentTimeMillis())
            }
        }
        compose.onNodeWithText("Record if you hit this").assertExists() // 102.5 × 5 beats the 100 kg five
        compose.onNodeWithText("1:15 · Skip").assertExists()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/adhoc.png")
        compose.onNodeWithTag("adhoc-log").performClick()
        org.junit.Assert.assertEquals(1, logged)
    }

    @Test fun adhocPicker() {
        val w = app.liftodroid.domain.AdhocWorkout(System.currentTimeMillis())
        var picked: String? = null
        compose.setContent {
            FlowTheme(dark = true, reduceTransparency = true) {
                app.liftodroid.ui.adhoc.AdhocContent(app.liftodroid.ui.adhoc.AdhocUi(w, records = trendHistory), app.liftodroid.ui.adhoc.AdhocActions(onAdd = { picked = it }), now = 0)
            }
        }
        compose.onNodeWithText("YOUR LIFTS").assertExists()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/adhoc-picker.png")
        compose.onNodeWithTag("exercise-search").performTextInput("bench dumb")
        compose.onNodeWithText("Bench Press, Dumbbell").performClick()
        org.junit.Assert.assertEquals("Bench Press, Dumbbell", picked)
    }

    @Test fun progressTrends() {
        compose.setContent {
            FlowTheme(dark = true, reduceTransparency = true) {
                app.liftodroid.ui.insights.ProgressContent(InsightsUi(loading = false, records = trendHistory, exercises = ProgressAnalytics.exerciseLabels(trendHistory)), 0.dp)
            }
        }
        compose.onNodeWithText("Weekly tonnage").assertExists()
        compose.onNodeWithText("Tonnage by lift").assertExists()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/progress-trends.png")
    }

    @Test fun repTableTab() {
        compose.setContent {
            FlowTheme(dark = true, reduceTransparency = true) {
                app.liftodroid.ui.insights.RecordsContent(InsightsUi(loading = false, records = trendHistory, exercises = ProgressAnalytics.exerciseLabels(trendHistory)), 0.dp)
            }
        }
        compose.onNodeWithText("Rep table").performClick()
        compose.onNodeWithText("Rep records").assertExists()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/rep-table.png")
    }

    @Test fun platesPerSideInTheList() {
        val plated = workout.copy(entries = workout.entries.map { e ->
            e.copy(sets = e.sets.map { it.copy(plates = listOf(app.liftodroid.data.remote.PlateDto("20kg", 4)) /* Liftosaur counts both sides: 100 kg = bar + 2×20 each side */) })
        })
        val active = ActiveWorkout(plated, true, 0, emptySet(), 0, 0, false)
        val flow = SetFlow.resolve(plated, emptySet(), 0, 0, LocalPhase.Idle, null, false, System.currentTimeMillis())
        compose.setContent {
            FlowTheme(dark = true, reduceTransparency = true) {
                CompositionLocalProvider(LocalShowExerciseImages provides false) {
                    WorkoutContent(WorkoutUi(active, flow, SetFlow.targets(plated), emptyMap(), DrainResult.Done), WorkoutActions({}, {}, {}, {}, {}, {}, {}, {}))
                }
            }
        }
        compose.onNodeWithText("PLATES PER SIDE").assertExists()
        compose.onNodeWithContentDescription("100 kg: per side 2 of 20 kg").assertExists()
        compose.onNodeWithContentDescription("Plates per side: 2 of 20 kg").assertExists()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/plates-list.png")
    }

    @Test fun tapADoneSetToEditIt() {
        val active = ActiveWorkout(workout, true, 0, emptySet(), 0, 0, false)
        val flow = SetFlow.resolve(workout, emptySet(), 0, 0, LocalPhase.Idle, null, false, System.currentTimeMillis())
        var edited: String? = null
        compose.setContent {
            FlowTheme(dark = true, reduceTransparency = true) {
                WorkoutContent(WorkoutUi(active, flow, SetFlow.targets(workout), emptyMap(), DrainResult.Done), WorkoutActions({}, {}, {}, {}, {}, {}, {}, {}, onEdit = { edited = it }))
            }
        }
        compose.onNodeWithContentDescription("Set 1, 5 reps at 100, done. Tap to edit, long-press to undo").performClick()
        org.junit.Assert.assertEquals("a1", edited)
    }

    @Test fun editingCardSaysUpdate() {
        val active = ActiveWorkout(workout, true, 0, emptySet(), 0, 0, false)
        val done = SetFlow.targets(workout).first { it.setId == "a1" }
        val flow = SetFlow.resolve(workout, emptySet(), 0, 0, LocalPhase.Logging("a1", app.liftodroid.ui.workout.SetDraft.from(done)), null, false, System.currentTimeMillis())
        org.junit.Assert.assertTrue((flow as app.liftodroid.ui.workout.SetFlowState.Logging).editing)
        compose.setContent {
            FlowTheme(dark = true, reduceTransparency = true) {
                WorkoutContent(WorkoutUi(active, flow, SetFlow.targets(workout), emptyMap(), DrainResult.Done), WorkoutActions({}, {}, {}, {}, {}, {}, {}, {}))
            }
        }
        compose.onNodeWithText("Update set").assertExists()
        compose.onNodeWithText("Editing a logged set: saving updates it").assertExists()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/edit-set.png")
    }

    @Test fun setCardFoldsAndUnfolds() {
        val active = ActiveWorkout(workout, true, 0, emptySet(), System.currentTimeMillis() + 83_000, 120, false)
        val flow = SetFlow.resolve(workout, emptySet(), active.restEndsAtMs, 120, LocalPhase.Idle, null, false, System.currentTimeMillis())
        compose.mainClock.autoAdvance = false // the rest countdown redraws every frame, so Compose never idles by itself
        compose.setContent {
            FlowTheme(dark = true, reduceTransparency = true) {
                CompositionLocalProvider(LocalShowExerciseImages provides false) {
                    WorkoutContent(WorkoutUi(active, flow, SetFlow.targets(workout), emptyMap(), DrainResult.Done), WorkoutActions({}, {}, {}, {}, {}, {}, {}, {}))
                }
            }
        }
        compose.mainClock.advanceTimeBy(100)
        compose.onNodeWithText("Lift").assertExists() // full rest card
        compose.onNodeWithContentDescription("Collapse the set card").performClick()
        compose.mainClock.advanceTimeBy(1000)
        compose.onNodeWithText("Lift").assertDoesNotExist()
        compose.onNodeWithContentDescription("Skip rest").assertExists()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/card-folded.png")
        compose.onNodeWithContentDescription("Expand the set card").performClick()
        compose.mainClock.advanceTimeBy(1000)
        compose.onNodeWithText("Lift").assertExists()
    }

    @Test fun adhocEditASet() {
        val w = app.liftodroid.domain.AdhocWorkout(
            System.currentTimeMillis(), exercises = listOf(app.liftodroid.domain.AdhocExercise("Squat, Barbell", listOf(app.liftodroid.domain.AdhocSet(5, "100kg"), app.liftodroid.domain.AdhocSet(5, "100kg")))),
        )
        var edit: Pair<Int, Int>? = null
        val ui = app.liftodroid.ui.adhoc.AdhocUi(w, WeightUnit.KG, 0, app.liftodroid.ui.adhoc.AdhocDraft(5, app.liftodroid.domain.Weight(100.0, WeightUnit.KG)))
        compose.setContent {
            FlowTheme(dark = true, reduceTransparency = true) {
                app.liftodroid.ui.adhoc.AdhocContent(ui, app.liftodroid.ui.adhoc.AdhocActions(onEditSet = { e, s -> edit = e to s }), now = 0)
            }
        }
        compose.onAllNodesWithContentDescription("Set, 5 reps at 100. Tap to edit, long-press to delete")[1].performClick()
        org.junit.Assert.assertEquals(0 to 1, edit)
    }

    @Test fun adhocEditingSaysUpdate() {
        val w = app.liftodroid.domain.AdhocWorkout(
            System.currentTimeMillis(), exercises = listOf(app.liftodroid.domain.AdhocExercise("Squat, Barbell", listOf(app.liftodroid.domain.AdhocSet(5, "100kg"), app.liftodroid.domain.AdhocSet(5, "100kg")))),
        )
        val ui = app.liftodroid.ui.adhoc.AdhocUi(w, WeightUnit.KG, 0, app.liftodroid.ui.adhoc.AdhocDraft(5, app.liftodroid.domain.Weight(100.0, WeightUnit.KG)), editing = 1)
        compose.setContent {
            FlowTheme(dark = true, reduceTransparency = true) {
                app.liftodroid.ui.adhoc.AdhocContent(ui, app.liftodroid.ui.adhoc.AdhocActions(), now = 0)
            }
        }
        compose.onNodeWithText("Update set").assertExists()
        compose.onNodeWithText("Editing set 2: saving updates it").assertExists()
    }

    @Test fun historyCardOpensForEditing() {
        var edited: HistoryRecord? = null
        val rec = Liftohistory.parse(1, "2026-10-01T10:00:00Z / dayName: \"A1\" / exercises: {\n  Squat, Barbell / 3x5 100kg\n}")
        compose.setContent {
            FlowTheme(dark = true, reduceTransparency = true) {
                HistoryContent(InsightsUi(loading = false, records = listOf(rec)), 0.dp, onEdit = { edited = it })
            }
        }
        compose.onNodeWithText("A1").performClick()
        compose.onNodeWithText("Edit or add sets").performClick()
        org.junit.Assert.assertEquals(1L, edited?.id)
    }

    @Test fun adhocInEditMode() {
        val w = app.liftodroid.domain.AdhocWorkout(
            System.currentTimeMillis(), "A1", listOf(app.liftodroid.domain.AdhocExercise("Squat, Barbell", listOf(app.liftodroid.domain.AdhocSet(5, "100kg")), source = 1)),
            editOf = 1, original = "x", recordDate = 1_759_312_800_000,
        )
        compose.setContent {
            FlowTheme(dark = true, reduceTransparency = true) {
                app.liftodroid.ui.adhoc.AdhocContent(app.liftodroid.ui.adhoc.AdhocUi(w, WeightUnit.KG, 0, app.liftodroid.ui.adhoc.AdhocDraft(5, app.liftodroid.domain.Weight(100.0, WeightUnit.KG))), app.liftodroid.ui.adhoc.AdhocActions(), now = 0)
            }
        }
        compose.onNodeWithText("Save").assertExists()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/edit-history.png")
    }

    @Test fun equipmentEditor() {
        val dto = app.liftodroid.data.remote.EquipmentDto(
            id = "barbell", name = "Barbell",
            setup = app.liftodroid.data.remote.LiftosaurApi.LiftoJson.parseToJsonElement(
                """{"type":"plates","unit":"lb","base":45,"sides":2,"plates":[{"weight":45,"num":8},{"weight":25,"num":4},{"weight":10,"num":4},{"weight":5,"num":4},{"weight":2.5,"num":4}]}""",
            ) as kotlinx.serialization.json.JsonObject,
        )
        val db = app.liftodroid.data.remote.EquipmentDto(id = "dumbbell", name = "Dumbbell", setup = app.liftodroid.data.remote.LiftosaurApi.LiftoJson.parseToJsonElement(
            """{"type":"fixed","unit":"lb","ranges":[{"from":5,"to":100,"step":5}],"values":[]}""") as kotlinx.serialization.json.JsonObject)
        val items = listOf(dto, db).map { app.liftodroid.ui.settings.EquipmentItem(it, app.liftodroid.data.Equipment.read(it, WeightUnit.KG)) }
        var saved: app.liftodroid.data.EquipmentSetup? = null
        compose.setContent {
            FlowTheme(dark = true, reduceTransparency = true) {
                app.liftodroid.ui.settings.EquipmentScreen(
                    app.liftodroid.ui.settings.EquipmentUi(loading = false, gymId = "g1", gymName = "Home", items = items),
                    onSave = { _, e -> saved = e; true }, onClose = {},
                )
            }
        }
        compose.onNodeWithText("Dumbbell").assertExists()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/equipment-list.png")
        compose.onNodeWithText("Barbell").performClick()
        compose.onNodeWithContentDescription("More 25 lb plates").performClick()
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/equipment-edit.png")
        compose.onNodeWithTag("equipment-save").performScrollTo().performClick()
        compose.waitForIdle()
        val p = saved as app.liftodroid.data.EquipmentSetup.Plates
        org.junit.Assert.assertEquals(WeightUnit.LB, p.unit)
        org.junit.Assert.assertEquals(25.0 to 5, p.plates[1])
    }
}
