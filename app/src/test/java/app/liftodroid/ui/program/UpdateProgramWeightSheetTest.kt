package app.liftodroid.ui.program

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.liftodroid.domain.ProgramWeightScaler
import app.liftodroid.domain.Weight
import app.liftodroid.domain.WeightUnit
import app.liftodroid.ui.theme.FlowTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class UpdateProgramWeightSheetTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val programText = """
        # Week 1
        ## Push
        Bench Press / 2x5 135lb, 1x5+ 150lb

        # Week 2
        ## Push
        Bench Press / 3x5 135lb
    """.trimIndent()

    @Test
    fun `renders grouped slots, week filter chips, and applies scaled edits`() {
        val slots = ProgramWeightScaler.planScale(
            programText = programText,
            exerciseName = "Bench Press",
            originalWeight = Weight(135.0, WeightUnit.LB),
            completedWeight = Weight(145.0, WeightUnit.LB),
        )
        var applied: Map<String, Weight>? = null

        compose.setContent {
            FlowTheme(dark = true, reduceTransparency = true) {
                UpdateProgramWeightContent(
                    exerciseName = "Bench Press",
                    originalWeight = Weight(135.0, WeightUnit.LB),
                    completedWeight = Weight(145.0, WeightUnit.LB),
                    slots = slots,
                    saving = false,
                    error = null,
                    onDismiss = {},
                    onApply = { applied = it },
                )
            }
        }

        compose.onNodeWithText("Update program weights").assertIsDisplayed()
        compose.onNodeWithText("Today you lifted 145 lb instead of 135 lb").assertIsDisplayed()
        compose.onNodeWithText("All weeks").assertIsDisplayed()
        compose.onNodeWithText("Week 1").assertIsDisplayed()
        compose.onNodeWithText("Week 2").assertIsDisplayed()

        compose.onNodeWithText("Apply to program").performClick()
        assertEquals(3, applied?.size)
        assertEquals(Weight(145.0, WeightUnit.LB), applied?.get(slots[0].id))
        assertEquals(Weight(160.0, WeightUnit.LB), applied?.get(slots[1].id))
        assertEquals(Weight(145.0, WeightUnit.LB), applied?.get(slots[2].id))
    }
}
