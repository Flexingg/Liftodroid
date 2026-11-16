package app.liftodroid.domain

import app.liftodroid.domain.quest.EventKind
import app.liftodroid.domain.quest.GrooveWindow
import app.liftodroid.domain.quest.PushupTree
import app.liftodroid.domain.quest.QuestEngine
import app.liftodroid.domain.quest.QuestRecord
import app.liftodroid.domain.quest.QuestSet
import app.liftodroid.domain.quest.Rank
import app.liftodroid.quest.QuestNudges
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

class QuestEngineTest {
    private val zone: ZoneId = ZoneOffset.UTC
    private val day: LocalDate = LocalDate.of(2026, 11, 16)
    private fun at(hour: Int, min: Int = 0, d: LocalDate = day) = d.atTime(hour, min).toInstant(ZoneOffset.UTC).toEpochMilli()
    private val evening = at(23)

    @Test fun `fresh start has only the wall open`() {
        val s = QuestEngine.replay(emptyList(), zone, at(9))
        assertEquals(1, s.level)
        assertEquals("Recruit", s.title)
        assertEquals(listOf("wall"), s.unlocked.map { it.node.id })
        assertEquals("wall", s.frontier.first().node.id)
        assertTrue(s.node("incline").trialOpen)
        assertFalse(s.node("knee").trialOpen)
        assertEquals("Train in 3 windows of the day", s.today.quests.first().title)
        assertEquals(3, s.today.quests.size)
    }

    @Test fun `silver on the wall unlocks the incline and pays out`() {
        val set = QuestSet(at(9), "wall", 25)
        val s = QuestEngine.replay(listOf(set), zone, evening)
        assertEquals(Rank.SILVER, s.node("wall").rank)
        assertTrue(s.node("incline").unlocked)
        val kinds = s.eventsFor(set.at).map { it.kind }
        assertEquals(2, kinds.count { it == EventKind.RANK_UP })
        assertTrue(EventKind.UNLOCK in kinds)
        // 25 reps × 1 XP × 1.5 first-in-window, + Bronze 100 + Silver 200 + unlock 100 (+ any quests it finished).
        assertEquals(38, s.setXp[set.at])
        assertTrue(s.xp >= 38 + 100 + 200 + 100)
        assertTrue(s.level >= 3)
    }

    @Test fun `only the first set in a window gets the bonus`() {
        val a = QuestSet(at(9), "wall", 10)
        val b = QuestSet(at(10), "wall", 10)
        val c = QuestSet(at(12), "wall", 10)
        val s = QuestEngine.replay(listOf(a, b, c), zone, evening)
        assertEquals(15, s.setXp[a.at])
        assertEquals(10, s.setXp[b.at])
        assertEquals(15, s.setXp[c.at])
        assertEquals(setOf(GrooveWindow.MORNING, GrooveWindow.MIDDAY), s.today.windows)
    }

    @Test fun `a passed trial skips ahead and counts the path as passed`() {
        val s = QuestEngine.replay(listOf(QuestSet(at(9), "pushup", 20, trial = true)), zone, evening)
        assertTrue(s.node("pushup").unlocked)
        assertEquals(Rank.SILVER, s.node("pushup").rank)
        for (id in listOf("wall", "incline", "knee")) assertEquals(id, Rank.SILVER, s.node(id).rank)
        assertTrue(s.node("wide").unlocked)
        assertTrue(s.node("decline").unlocked)
        assertTrue(s.node("pike").unlocked)
        assertFalse(s.node("planche").unlocked) // needs Gold
        assertTrue(s.node("planche").trialOpen)
    }

    @Test fun `a failed trial earns XP but unlocks nothing`() {
        val t = QuestSet(at(9), "incline", 3, trial = true)
        val s = QuestEngine.replay(listOf(t), zone, evening)
        assertFalse(s.node("incline").unlocked)
        assertEquals(0, s.node("incline").best)
        assertEquals(9, s.setXp[t.at]) // 3 × 2 × 1.5
    }

    @Test fun `undo is just replaying without the set`() {
        val sets = listOf(QuestSet(at(9), "wall", 25), QuestSet(at(12), "incline", 8))
        val with = QuestEngine.replay(sets, zone, evening)
        val without = QuestEngine.replay(sets.take(1), zone, evening)
        assertTrue(with.xp > without.xp)
        assertEquals(Rank.NONE, without.node("incline").rank)
        assertEquals(QuestEngine.replay(sets.take(1), zone, evening).xp, without.xp)
    }

    @Test fun `new best and rank thresholds`() {
        val sets = listOf(QuestSet(at(9), "wall", 12), QuestSet(at(12), "wall", 14))
        val s = QuestEngine.replay(sets, zone, evening)
        assertEquals(14, s.node("wall").best)
        assertNotNull(s.eventsFor(sets[1].at).firstOrNull { it.kind == EventKind.BEST })
        assertEquals((14 - 10) / 15f, s.node("wall").toNext, 0.001f)
    }

    @Test fun `gauntlet scores chained variations`() {
        val links = listOf(QuestSet(1, "diamond", 5, gauntlet = 1), QuestSet(2, "pushup", 10, gauntlet = 1))
        assertEquals(63, QuestEngine.gauntletScore(links)) // (5×4 + 10×3) × 1.25
        val opened = QuestSet(at(8), "pushup", 30, trial = true) // Gold: opens most of the tree
        val run = listOf(QuestSet(at(9), "decline", 6, gauntlet = at(9)), QuestSet(at(9) + 1, "pushup", 12, gauntlet = at(9)))
        val s = QuestEngine.replay(listOf(opened) + run, zone, evening)
        assertEquals(run.size, s.bestGauntlet?.links?.size)
        assertTrue(s.events.any { it.kind == EventKind.GAUNTLET })
    }

    @Test fun `streaks count consecutive days and survive until tonight`() {
        val sets = (0..2).map { QuestSet(at(9, d = day.minusDays(2L - it)), "wall", 10) }
        val s = QuestEngine.replay(sets, zone, at(20))
        assertEquals(3, s.streak)
        assertTrue(s.events.any { it.kind == EventKind.STREAK && it.title == "3-day streak" })
        // Tomorrow, before the first set, the streak is still alive.
        assertEquals(3, QuestEngine.replay(sets, zone, at(8, d = day.plusDays(1))).streak)
        assertEquals(0, QuestEngine.replay(sets, zone, at(8, d = day.plusDays(2))).streak)
    }

    @Test fun `levels follow the curve`() {
        assertEquals(1, QuestEngine.levelFor(99))
        assertEquals(2, QuestEngine.levelFor(100))
        assertEquals(3, QuestEngine.levelFor(300))
        assertEquals(4, QuestEngine.levelFor(600))
    }

    @Test fun `the tree is well formed`() {
        for (n in PushupTree.nodes) {
            n.requires?.let { assertNotNull(n.id, PushupTree[it.first]) }
            assertEquals(3, n.ranks.size)
            assertTrue(n.id, n.ranks.zipWithNext().all { (a, b) -> a < b })
            assertTrue(n.id, n.col in 0 until PushupTree.COLS)
            assertTrue("${n.liftosaur} is a Liftosaur exercise", n.liftosaur in ExerciseCatalog.names)
        }
        assertEquals(PushupTree.nodes.size, PushupTree.nodes.map { it.col to it.row }.distinct().size)
    }

    @Test fun `one Liftosaur record per day, variations named in the notes`() {
        val sets = listOf(
            QuestSet(at(9), "pushup", 10), QuestSet(at(12), "archer", 4), QuestSet(at(15), "diamond", 6),
            QuestSet(at(8, d = day.minusDays(1)), "pushup", 99),
        )
        val text = QuestRecord.build(sets, day, zone, WeightUnit.KG)!!
        assertTrue(text, text.contains("dayName: \"Pushup Quest\""))
        assertTrue(text, text.contains("Push Up / 2x10 0kg, 1x4 0kg") || text.contains("Push Up / 1x10 0kg, 1x4 0kg"))
        assertTrue(text, text.contains("Diamond Push Up / 1x6 0kg"))
        assertTrue(text, text.contains("// Archer Push-up (as Push Up): 4"))
        assertFalse(text, text.contains("99"))
        assertTrue(text, text.lines().first { !it.startsWith("//") }.startsWith("2026-11-16T09:00:00Z"))
        assertNull(QuestRecord.build(sets, day.plusDays(1), zone, WeightUnit.KG))
    }

    @Test fun `history import seeds bests but not quest records`() {
        val recs = listOf(
            Liftohistory.parse(1, "2026-10-01T10:00:00Z / exercises: {\n  Push Up / 3x12 0kg\n  Diamond Push Up / 1x6 0kg\n}"),
            Liftohistory.parse(2, "2026-10-02T10:00:00Z / dayName: \"Pushup Quest\" / exercises: {\n  Push Up / 1x40 0kg\n}"),
        )
        val imported = QuestRecord.importBests(recs)
        assertEquals(mapOf("pushup" to 12, "diamond" to 6), imported.associate { it.node to it.reps })
        val s = QuestEngine.replay(imported, zone, evening)
        // 12 push-ups is Bronze, but a proven Diamond (via Decline, which needs Push-up Silver) lifts it to Silver.
        assertEquals(Rank.SILVER, s.node("pushup").rank)
        assertTrue(s.node("diamond").unlocked)
        assertEquals(6, s.node("diamond").best)
        assertEquals(0, s.setXp.size) // imports earn rank XP, not rep XP
        assertTrue(s.today.sets.isEmpty())
    }

    @Test fun `reminders go out once per open window, in waking hours`() {
        val empty = QuestEngine.replay(emptyList(), zone, at(12))
        assertEquals("2026-11-16/MIDDAY", QuestNudges.due(empty, null, null, at(12), zone))
        assertNull(QuestNudges.due(empty, null, "2026-11-16/MIDDAY", at(12, 30), zone))
        assertNull(QuestNudges.due(empty, null, null, at(23), zone))
        assertNull(QuestNudges.due(empty, null, null, at(6), zone))
        assertNull(QuestNudges.due(empty, at(11, 45), null, at(12, 30), zone)) // trained recently
        val trained = QuestEngine.replay(listOf(QuestSet(at(11, 10), "wall", 10)), zone, at(13))
        assertNull(QuestNudges.due(trained, at(11, 10), null, at(13), zone))
    }
}
