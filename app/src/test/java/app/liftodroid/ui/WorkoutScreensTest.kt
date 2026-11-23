package app.liftodroid.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import app.liftodroid.data.ActiveWorkout
import app.liftodroid.data.DrainResult
import app.liftodroid.data.remote.CompletedSet
import app.liftodroid.data.remote.EntryDto
import app.liftodroid.data.remote.SetDto
import app.liftodroid.data.remote.WorkoutDto
import app.liftodroid.domain.Liftohistory
import app.liftodroid.domain.ProgressAnalytics
import app.liftodroid.domain.RestAlert
import app.liftodroid.domain.RestPrefs
import app.liftodroid.domain.RestSource
import app.liftodroid.domain.UnitPref
import app.liftodroid.domain.WeightUnit
import app.liftodroid.domain.historyFor
import app.liftodroid.ui.settings.SettingsContent
import app.liftodroid.ui.theme.FlowTheme
import app.liftodroid.ui.theme.LocalShowExerciseImages
import app.liftodroid.ui.workout.ActiveSetFlowCard
import app.liftodroid.ui.workout.AddKind
import app.liftodroid.ui.workout.ExerciseHistorySheet
import app.liftodroid.ui.workout.SetDraft
import app.liftodroid.ui.workout.SetFlowEvent
import app.liftodroid.ui.workout.SetFlowState
import app.liftodroid.ui.workout.ExerciseRef
import app.liftodroid.ui.workout.HistorySheetState
import app.liftodroid.ui.workout.LocalPhase
import app.liftodroid.ui.workout.SetFlow
import app.liftodroid.ui.workout.WorkoutActions
import app.liftodroid.ui.workout.WorkoutContent
import app.liftodroid.ui.workout.WorkoutUi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class WorkoutScreensTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun set(id: String, done: Boolean = false) =
        SetDto(setId = id, index = 0, reps = 5, weight = "100kg", timer = 120, completed = if (done) CompletedSet(reps = 5, weight = "100kg") else null)

    // Two entries sharing an entryId + name would have collided as list keys before: keep that case covered.
    private val workout = WorkoutDto(
        programName = "GZCLP", dayName = "A1", startTime = System.currentTimeMillis() - 600_000,
        entries = listOf(
            EntryDto("squat", "squat", "barbell", "Squat", imageUrl = "/externalimages/exercises/single/small/squat_barbell_single_small.png", sets = listOf(set("a1", done = true), set("a2"), set("a3"))),
            EntryDto("bench", "bench_press", "barbell", "Bench Press", sets = listOf(set("b1"), set("b2"))),
            EntryDto("bench", "bench_press", "barbell", "Bench Press", sets = listOf(set("c1"))),
        ),
    )

    private fun ui(): WorkoutUi {
        val active = ActiveWorkout(workout, true, 0, emptySet(), 0, 0, false)
        val flow = SetFlow.resolve(workout, emptySet(), 0, 0, LocalPhase.Idle, null, false, System.currentTimeMillis())
        return WorkoutUi(active, flow, SetFlow.targets(workout), emptyMap(), DrainResult.Done)
    }

    private val noop = WorkoutActions({}, {}, {}, {}, {}, {}, {}, {})

    /** The real screen, blur ON, with images ON: draws the list (a Haze source), the slim header and the card. */
    @Test fun workoutScreenDrawsWithBlurAndImages() {
        compose.setContent { FlowTheme(dark = true, reduceTransparency = false) { WorkoutContent(ui(), noop) } }
        compose.drawFrame()
        compose.onNodeWithText("A1", substring = true).assertExists() // slim header is there
        compose.onAllNodesWithText("Squat", useUnmergedTree = true).assertCountEquals(2) // list card + active set card
    }

    @Test fun theHistoryButtonOnAnExerciseAsksForItsHistory() {
        var asked: ExerciseRef? = null
        compose.setContent {
            FlowTheme(dark = true, reduceTransparency = true) {
                WorkoutContent(ui(), WorkoutActions({}, {}, {}, {}, { asked = it }, {}, {}, {}))
            }
        }
        compose.onNodeWithContentDescription("Squat history").performClick()
        assertEquals(ExerciseRef("Squat", "barbell", "/externalimages/exercises/single/small/squat_barbell_single_small.png"), asked)
    }

    @Test fun onlyTheCurrentExerciseIsExpandedAndTappingARowExpandsIt() {
        compose.setContent { FlowTheme(dark = true, reduceTransparency = true) { WorkoutContent(ui(), noop) } }
        // Squat (current) shows its set chips; Bench Press is a compact row with no chips yet.
        compose.onNodeWithContentDescription("Set 2, 5 reps at 100").assertExists()
        assertEquals(0, compose.onAllNodesWithContentDescription("Set 1, 5 reps at 100").fetchSemanticsNodes().size)
        compose.onNodeWithContentDescription("Bench Press, 0 of 2 sets done. Expand", substring = true).performClick()
        assertTrue(compose.onAllNodesWithContentDescription("Set 1, 5 reps at 100").fetchSemanticsNodes().isNotEmpty())
    }

    @Test fun tappingAnExerciseImageOpensItFullScreen() {
        compose.setContent { FlowTheme(dark = true, reduceTransparency = true) { WorkoutContent(ui(), noop) } }
        compose.onAllNodesWithContentDescription("Squat")[0].performClick()
        compose.onNodeWithContentDescription("Close").assertExists()
        compose.onNodeWithContentDescription("Close").performClick()
        assertEquals(0, compose.onAllNodesWithContentDescription("Close").fetchSemanticsNodes().size)
    }

    @Test fun settingsTogglesReportTheirNewValue() {
        var images = true
        var transparency = false
        compose.setContent {
            FlowTheme(dark = true, reduceTransparency = true) {
                SettingsContent(images, transparency, UnitPref.AUTO, {}, { images = it }, { transparency = it }, {}, 80.dp)
            }
        }
        compose.onNodeWithText("Display & integrations").performScrollTo().performClick()
        compose.onNodeWithText("Exercise images").performScrollTo().performClick()
        compose.onNodeWithText("Reduce transparency").performScrollTo().performClick()
        assertEquals(false, images)
        assertEquals(true, transparency)
        compose.onNodeWithText("Account & about").performScrollTo().performClick()
        compose.onNodeWithText("Disconnect").performScrollTo().performClick()
        compose.onNodeWithText("Disconnect from Liftosaur?").assertIsDisplayed()
    }

    @Test fun historySheetShowsRealStatsAndSessions() {
        val records = listOf(
            Liftohistory.parse(1, "2026-01-01T10:00:00Z / dayName: \"A\" / exercises: {\n  Squat, Barbell / 3x5 100kg\n}"),
            Liftohistory.parse(2, "2026-01-08T10:00:00Z / dayName: \"B\" / exercises: {\n  Squat, Barbell / 3x5 105kg, 1x8 90kg\n}"),
        )
        val h = ProgressAnalytics.historyFor(records, "Squat", "barbell", WeightUnit.KG)
        compose.setContent {
            FlowTheme(dark = true, reduceTransparency = true) {
                CompositionLocalProvider(LocalShowExerciseImages provides false) {
                    ExerciseHistorySheet(HistorySheetState(ExerciseRef("Squat", "barbell", null), h)) {}
                }
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("BEST E1RM").assertExists()
        // LazyColumn only composes what's visible, so scroll the sessions into view first.
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("3×5 @ 105 kg, 8 @ 90 kg")) // newest session, sets grouped
        compose.onNodeWithText("3×5 @ 105 kg, 8 @ 90 kg").assertExists()
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("3×5 @ 100 kg"))
        compose.onNodeWithText("3×5 @ 100 kg").assertExists()
        assertTrue(h.sessions.size == 2)
    }

    @Test fun historySheetExplainsAnEmptyHistory() {
        compose.setContent {
            FlowTheme(dark = true, reduceTransparency = true) {
                ExerciseHistorySheet(HistorySheetState(ExerciseRef("Deadlift", "barbell", null), ProgressAnalytics.historyFor(emptyList(), "Deadlift", "barbell", WeightUnit.KG))) {}
            }
        }
        compose.waitForIdle()
        compose.onNodeWithText("No past sessions", substring = true).assertExists()
    }

    private fun lbTarget() = SetFlow.targets(
        WorkoutDto(startTime = 1, entries = listOf(EntryDto("squat", "squat", "barbell", "Squat", sets = listOf(SetDto(setId = "a", index = 0, reps = 5, weight = "135lb", timer = 120))))),
    ).single()

    @Test fun typingAWeightEmitsExactlyThatWeightAndStepperStillWorks() {
        val events = mutableListOf<SetFlowEvent>()
        val t = lbTarget()
        compose.setContent {
            FlowTheme(dark = true, reduceTransparency = true) {
                ActiveSetFlowCard(SetFlowState.Logging(t, SetDraft.from(t)), null, { events += it })
            }
        }
        // The up/down buttons are still there...
        compose.onNodeWithContentDescription("Increase Weight").performClick()
        assertTrue(events.contains(SetFlowEvent.WeightStep(up = true)))
        // ...and the number can be typed instead.
        compose.onNodeWithText("135 lb").performClick()
        compose.onNodeWithContentDescription("Type Weight").performTextReplacement("137.5")
        compose.onNodeWithContentDescription("Type Weight").performImeAction()
        assertTrue("got $events", events.contains(SetFlowEvent.SetWeight(137.5)))
    }

    @Test fun typingRepsEmitsTheCount() {
        val events = mutableListOf<SetFlowEvent>()
        val t = lbTarget()
        compose.setContent {
            FlowTheme(dark = true, reduceTransparency = true) {
                ActiveSetFlowCard(SetFlowState.Logging(t, SetDraft.from(t)), null, { events += it })
            }
        }
        compose.onNodeWithText("5").performClick()
        compose.onNodeWithContentDescription("Type Reps").performTextReplacement("12")
        compose.onNodeWithContentDescription("Type Reps").performImeAction()
        assertTrue("got $events", events.contains(SetFlowEvent.SetReps(12)))
    }

    @Test fun finishingEarlyAsksFirstAndPassesNotes() {
        var finished: String? = "unset"
        compose.setContent {
            FlowTheme(dark = true, reduceTransparency = true) {
                WorkoutContent(ui(), WorkoutActions({}, {}, {}, {}, {}, {}, {}, { finished = it }))
            }
        }
        compose.onNodeWithContentDescription("Finish workout early").performClick()      // the button on the set card
        compose.onNodeWithText("Finish workout?").assertExists()
        compose.onNodeWithText("1 of 6 sets logged", substring = true).assertExists()     // honest about what's skipped
        compose.onNodeWithText("Notes (optional)").performTextInput("felt heavy")
        compose.onNodeWithTag("finish-confirm").performClick()
        assertEquals("felt heavy", finished)
    }

    @Test fun cancellingTheFinishDialogKeepsTheWorkoutGoing() {
        var finished = false
        compose.setContent {
            FlowTheme(dark = true, reduceTransparency = true) {
                WorkoutContent(ui(), WorkoutActions({}, {}, {}, {}, {}, {}, {}, { finished = true }))
            }
        }
        compose.onNodeWithContentDescription("Finish workout early").performClick()
        compose.onNodeWithText("Keep lifting").performClick()
        compose.onNodeWithText("Finish workout?").assertDoesNotExist()
        assertEquals(false, finished)
    }

    /** Regression: the list reserved room for the card using a height measured inside the padding that lifts the
     *  card above the nav bar, so the last exercises were stuck underneath it. */
    @Test fun theLastExerciseCanBeScrolledAboveTheSetCard() {
        val many = WorkoutDto(
            startTime = System.currentTimeMillis(),
            entries = (1..14).map { EntryDto("e$it", "ex$it", "barbell", "Exercise $it", sets = listOf(set("s${it}a"), set("s${it}b"))) },
        )
        val active = ActiveWorkout(many, true, 0, emptySet(), 0, 0, false)
        val flow = SetFlow.resolve(many, emptySet(), 0, 0, LocalPhase.Idle, null, false, System.currentTimeMillis())
        val ui = WorkoutUi(active, flow, SetFlow.targets(many), emptyMap(), DrainResult.Done)
        compose.setContent { FlowTheme(dark = true, reduceTransparency = true) { WorkoutContent(ui, noop, bottomInset = 104.dp) } }

        compose.onNode(hasScrollAction()).performScrollToIndex(14) // header + 14 exercises: the very end of the list
        compose.waitForIdle()
        val lastBottom = compose.onNodeWithContentDescription("Exercise 14, 0 of 2 sets done", substring = true).getBoundsInRoot().bottom
        // "Exercise history" is the button on the set card itself (the list rows say "<name> history").
        val cardTop = compose.onNodeWithContentDescription("Exercise history").getBoundsInRoot().top
        assertTrue("last exercise ends at $lastBottom but the card starts at $cardTop", lastBottom <= cardTop)
    }

    @Test fun theListScrollsToTheExerciseYouAreOn() {
        // Exercises 1..11 are finished, so exercise 12 is current: it must be brought on screen, not left below the fold.
        val many = WorkoutDto(
            startTime = System.currentTimeMillis(),
            entries = (1..14).map { i ->
                EntryDto("e$i", "ex$i", "barbell", "Exercise $i", sets = listOf(set("s${i}a", done = i <= 11), set("s${i}b", done = i <= 11)))
            },
        )
        val active = ActiveWorkout(many, true, 0, emptySet(), 0, 0, false)
        val flow = SetFlow.resolve(many, emptySet(), 0, 0, LocalPhase.Idle, null, false, System.currentTimeMillis())
        compose.setContent { FlowTheme(dark = true, reduceTransparency = true) { WorkoutContent(WorkoutUi(active, flow, SetFlow.targets(many), emptyMap(), DrainResult.Done), noop, bottomInset = 104.dp) } }
        compose.mainClock.advanceTimeBy(2_000)
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Exercise 12, 0 of 2 sets done", substring = true).assertIsDisplayed()
    }

    @Test fun addButtonsAskForTheRightExerciseAndKind() {
        val asked = mutableListOf<Pair<Int, AddKind>>()
        compose.setContent {
            FlowTheme(dark = true, reduceTransparency = true) {
                WorkoutContent(ui(), WorkoutActions({}, {}, {}, {}, {}, {}, {}, {}, onAdd = { i, k -> asked += i to k }))
            }
        }
        compose.onNodeWithContentDescription("Add a set to Squat").performClick()
        compose.onNodeWithContentDescription("Add a warm-up set to Squat").performClick()
        assertEquals(listOf(0 to AddKind.SET, 0 to AddKind.WARMUP), asked)
    }

    @Test fun restSettingsReportTheirChoices() {
        var rest = RestPrefs()
        compose.setContent {
            FlowTheme(dark = true, reduceTransparency = true) {
                SettingsContent(true, false, UnitPref.AUTO, {}, {}, {}, {}, 80.dp, rest = rest, onRest = { rest = it })
            }
        }
        compose.onNodeWithText("Rest timer").performScrollTo().performClick()
        compose.onNodeWithText("Always mine").performScrollTo().performClick()
        assertEquals(RestSource.CUSTOM, rest.source)
        compose.onNodeWithText("3:00").performScrollTo().performClick()
        assertEquals(180, rest.defaultSec)
        compose.onNodeWithText("Vibrate").performScrollTo().performClick()
        assertEquals(RestAlert.VIBRATE, rest.alert)
    }

    @Test fun barbellQuickToggleTurnsCameraOffAndOnWithoutOpeningSubscreen() {
        var barbellOn = true
        var opened = false
        compose.setContent {
            FlowTheme(dark = true, reduceTransparency = true) {
                SettingsContent(
                    true, false, UnitPref.AUTO, {}, {}, {}, {}, 80.dp,
                    onOpenBarbell = { opened = true },
                    barbellConfigured = true,
                    barbellEnabled = barbellOn,
                    onBarbellEnabled = { barbellOn = it },
                )
            }
        }
        compose.onNodeWithText("Barbell camera").performScrollTo()
        compose.onAllNodes(androidx.compose.ui.test.isToggleable())[0].performClick()
        assertEquals(false, barbellOn)
        assertEquals(false, opened)
    }

    @Test fun withAutoStartOffTheReadyCardOffersStartRest() {
        val events = mutableListOf<SetFlowEvent>()
        val t = lbTarget()
        compose.setContent {
            FlowTheme(dark = true, reduceTransparency = true) { ActiveSetFlowCard(SetFlowState.Ready(t), null, { events += it }, manualRest = true) }
        }
        compose.onNodeWithContentDescription("Start rest").performClick()
        assertEquals(listOf<SetFlowEvent>(SetFlowEvent.StartRest), events)
    }

    private val recordsUi = app.liftodroid.ui.insights.InsightsUi(
        loading = false,
        records = listOf(
            Liftohistory.parse(1, "2026-01-05T10:00:00Z / dayName: \"A1\" / exercises: {\n  Squat, Barbell / 3x5 100kg\n}"),
            Liftohistory.parse(2, "2026-01-12T10:00:00Z / dayName: \"A2\" / exercises: {\n  Squat, Barbell / 3x5 105kg\n}"),
        ),
        unit = WeightUnit.KG,
    )

    @Test fun recordsTabListsBeatenRecordsAndBestsOpenTheirHistory() {
        compose.setContent { FlowTheme(dark = true, reduceTransparency = true) { app.liftodroid.ui.insights.RecordsContent(recordsUi, 80.dp, today = java.time.LocalDate.parse("2026-01-20")) } }
        compose.onNodeWithText("5 reps at 105 kg").assertExists()
        compose.onNode(hasScrollAction()).performScrollToNode(hasContentDescription("Squat: best estimated 1RM", substring = true))
        compose.onNodeWithContentDescription("Squat: best estimated 1RM", substring = true).performClick()
        compose.onNodeWithText("BEST E1RM").assertExists() // the exercise history sheet
    }

    @Test fun calendarShowsTheWorkoutForATappedDay() {
        compose.setContent { FlowTheme(dark = true, reduceTransparency = true) { app.liftodroid.ui.insights.RecordsContent(recordsUi, 80.dp, today = java.time.LocalDate.parse("2026-01-20")) } }
        compose.onNodeWithText("Calendar").performClick()
        compose.onNodeWithContentDescription("12, trained").performClick()
        compose.onNode(hasScrollAction()).performScrollToNode(hasText("A2"))
        compose.onNodeWithText("A2").assertExists()
    }
}
