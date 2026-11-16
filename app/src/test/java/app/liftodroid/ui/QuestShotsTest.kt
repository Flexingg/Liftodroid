package app.liftodroid.ui

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import app.liftodroid.data.QuestSave
import app.liftodroid.domain.quest.QuestEngine
import app.liftodroid.domain.quest.QuestSet
import app.liftodroid.ui.quest.Celebration
import app.liftodroid.ui.quest.QuestActions
import app.liftodroid.ui.quest.QuestContent
import app.liftodroid.ui.quest.QuestLocal
import app.liftodroid.ui.quest.QuestUi
import app.liftodroid.ui.theme.FlowTheme
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate
import java.time.ZoneId

/** Renders the Calisthenics Quest screen to build/outputs/roborazzi (only when run with -Proborazzi.test.record=true). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h2400dp-xxhdpi")
class QuestShotsTest {
    @get:Rule val compose = createComposeRule()

    private val zone = ZoneId.systemDefault()
    private val today = LocalDate.now(zone)
    private fun at(h: Int, m: Int = 0, back: Long = 0) = today.minusDays(back).atTime(h, m).atZone(zone).toInstant().toEpochMilli()

    private val log = listOf(
        QuestSet(at(9, back = 3), "pushup", 22, trial = true),
        QuestSet(at(19, back = 2), "decline", 8),
        QuestSet(at(8, back = 1), "pushup", 16),
        QuestSet(at(13, back = 1), "pike", 6),
        QuestSet(at(8, 15), "pushup", 11),
        QuestSet(at(11, 30), "wide", 9),
        QuestSet(at(10, back = 1), "pullup", 6, trial = true),
        QuestSet(at(10, 5), "plank", 70),
        QuestSet(at(10, 20), "airsquat", 35),
    )

    private fun shot(name: String, dark: Boolean, local: QuestLocal = QuestLocal(), tree: String = "PUSH") {
        val now = at(12, 10)
        val state = QuestEngine.replay(log, zone, now)
        compose.setContent {
            FlowTheme(dark = dark, reduceTransparency = true) {
                QuestContent(QuestUi(state, QuestSave(sets = log, focusByTree = mapOf("PUSH" to "pushup"), tree = tree), local, now), QuestActions())
            }
        }
        compose.onRoot().captureRoboImage("build/outputs/roborazzi/$name.png")
    }

    @Test fun questDark() = shot("quest-dark", true)
    @Test fun questLight() = shot("quest-light", false)
    @Test fun pull() = shot("quest-pull", true, tree = "PULL")
    @Test fun core() = shot("quest-core", false, tree = "CORE")
    @Test fun gauntlet() = shot("quest-gauntlet", true, QuestLocal(gauntlet = listOf("decline" to 6, "pushup" to 10, "knee" to 12)))
    @Test fun celebrate() {
        val state = QuestEngine.replay(log, zone, at(12, 10))
        shot("quest-celebrate", true, QuestLocal(celebration = Celebration("Level ${state.level}", state.events.takeLast(3), 340)))
    }
}
