package app.liftodroid.session

import app.liftodroid.data.remote.EntryDto
import app.liftodroid.data.remote.SetDto
import app.liftodroid.data.remote.WorkoutDto
import app.liftodroid.ui.workout.SetFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HeadphoneRemoteTest {

    @Test
    fun `action serialization maps keys accurately`() {
        assertEquals(HeadphoneAction.LOG_SET, HeadphoneAction.fromKey("log_set"))
        assertEquals(HeadphoneAction.SKIP_REST, HeadphoneAction.fromKey("skip_rest"))
        assertEquals(HeadphoneAction.ADD_30, HeadphoneAction.fromKey("add_30"))
        assertEquals(HeadphoneAction.SUB_15, HeadphoneAction.fromKey("sub_15"))
        assertEquals(HeadphoneAction.UNDO_LAST_SET, HeadphoneAction.fromKey("undo_set"))
        assertEquals(HeadphoneAction.NONE, HeadphoneAction.fromKey("none"))
        assertEquals(HeadphoneAction.LOG_OR_SKIP, HeadphoneAction.fromKey("unknown_key"))
    }

    @Test
    fun `prefs default to smart gym floor configuration`() {
        val prefs = HeadphonePrefs()
        assertTrue(prefs.enabled)
        assertTrue(prefs.librepodsSupport)
        assertTrue(prefs.pauseOnEarOut)
        assertEquals(HeadphoneAction.LOG_SET, prefs.liftingSingle)
        assertEquals(HeadphoneAction.UNDO_LAST_SET, prefs.liftingDouble)
        assertEquals(HeadphoneAction.SKIP_REST, prefs.restingSingle)
        assertEquals(HeadphoneAction.ADD_30, prefs.restingDouble)
        assertEquals(HeadphoneAction.SUB_15, prefs.restingTriple)
        assertEquals(HeadphoneAction.ADD_30, prefs.leftStemAction)
        assertEquals(HeadphoneAction.LOG_SET, prefs.rightStemAction)
    }

    @Test
    fun `phase aware action resolution differentiates resting vs lifting`() {
        val prefs = HeadphonePrefs()

        fun resolve(clicks: Int, isResting: Boolean): HeadphoneAction {
            return when (clicks) {
                1 -> if (isResting) prefs.restingSingle else prefs.liftingSingle
                2 -> if (isResting) prefs.restingDouble else prefs.liftingDouble
                3 -> if (isResting) prefs.restingTriple else HeadphoneAction.UNDO_LAST_SET
                else -> HeadphoneAction.NONE
            }
        }

        // Lifting phase
        assertEquals(HeadphoneAction.LOG_SET, resolve(1, isResting = false))
        assertEquals(HeadphoneAction.UNDO_LAST_SET, resolve(2, isResting = false))

        // Resting phase
        assertEquals(HeadphoneAction.SKIP_REST, resolve(1, isResting = true))
        assertEquals(HeadphoneAction.ADD_30, resolve(2, isResting = true))
        assertEquals(HeadphoneAction.SUB_15, resolve(3, isResting = true))
    }

    @Test
    fun `librepods side resolution handles independent ear stems`() {
        val prefs = HeadphonePrefs()

        fun resolveStem(side: String, clicks: Int): HeadphoneAction {
            return when {
                side.equals("left", ignoreCase = true) -> when (clicks) {
                    1 -> prefs.leftStemAction
                    2 -> HeadphoneAction.ADD_30
                    3 -> HeadphoneAction.SUB_15
                    else -> HeadphoneAction.NONE
                }
                side.equals("right", ignoreCase = true) -> when (clicks) {
                    1 -> prefs.rightStemAction
                    2 -> HeadphoneAction.UNDO_LAST_SET
                    else -> HeadphoneAction.NONE
                }
                else -> HeadphoneAction.NONE
            }
        }

        assertEquals(HeadphoneAction.ADD_30, resolveStem("left", 1))
        assertEquals(HeadphoneAction.LOG_SET, resolveStem("right", 1))
        assertEquals(HeadphoneAction.UNDO_LAST_SET, resolveStem("right", 2))
    }

    @Test
    fun `warmup sets are sequenced before work sets in execution order`() {
        val entry = EntryDto(
            entryId = "entry-1",
            exerciseId = "squat",
            name = "Barbell Squat",
            warmupSets = listOf(
                SetDto(setId = "w1", index = 0, isWarmup = true, reps = 5, weight = "135 lb"),
                SetDto(setId = "w2", index = 1, isWarmup = true, reps = 3, weight = "185 lb"),
            ),
            sets = listOf(
                SetDto(setId = "s1", index = 0, isWarmup = false, reps = 5, weight = "225 lb"),
                SetDto(setId = "s2", index = 1, isWarmup = false, reps = 5, weight = "225 lb"),
            ),
        )
        val workout = WorkoutDto(
            startTime = 1700000000000L,
            entries = listOf(entry),
        )
        val targets = SetFlow.targets(workout)
        val order = SetFlow.executionOrder(targets)

        assertEquals(4, order.size)
        // First set to complete should be warm-up set w1
        val next = order.firstOrNull { it.completed == null }
        assertEquals("w1", next?.setId)
        assertTrue(next?.isWarmup == true)
        assertEquals(5, next?.reps)
    }
}
