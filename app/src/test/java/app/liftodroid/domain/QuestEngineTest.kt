package app.liftodroid.domain

import app.liftodroid.domain.quest.EventKind
import app.liftodroid.domain.quest.Skills
import app.liftodroid.domain.quest.Tree
import app.liftodroid.domain.quest.QuestEngine
import app.liftodroid.domain.quest.QuestRecord
import app.liftodroid.domain.quest.QuestSet
import app.liftodroid.domain.quest.Rank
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

    @Test fun `fresh start opens the root of every tree`() {
        val s = QuestEngine.replay(emptyList(), zone, at(9))
        assertEquals(1, s.level)
        assertEquals("Recruit", s.title)
        assertEquals(listOf("wall"), s.unlocked(Tree.PUSH).map { it.node.id })
        assertEquals(Tree.entries.map { Skills.root(it).id }, s.nodes.values.filter { it.unlocked }.map { it.node.id })
        assertEquals("wall", s.frontier(Tree.PUSH).node.id)
        assertEquals("deadhang", s.frontier(Tree.PULL).node.id)
        assertTrue(s.node("incline").trialOpen)
        assertFalse(s.node("knee").trialOpen)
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
        // 25 reps × 1 XP, + Bronze 100 + Silver 200 + unlock 100 (+ any quests it finished).
        assertEquals(25, s.setXp[set.at])
        assertTrue(s.xp >= 25 + 100 + 200 + 100)
        assertTrue(s.level >= 3)
    }

    @Test fun `holds rank by seconds and earn XP per 3 seconds`() {
        val p = QuestSet(at(9), "plank", 65)
        val s = QuestEngine.replay(listOf(p), zone, evening)
        assertEquals(Rank.SILVER, s.node("plank").rank)
        assertEquals(22, s.setXp[p.at]) // 65 s × 1 / 3, rounded
        assertTrue(s.node("hollow").unlocked)
        assertTrue(s.node("sideplank").unlocked)
        assertEquals("65s", Skills.node("plank").amount(65))
        assertEquals(Tree.CORE, s.lastTree)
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
        assertEquals(6, s.setXp[t.at]) // 3 × 2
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
        assertEquals(run.size, s.gauntlets[Tree.PUSH]?.links?.size)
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

    @Test fun `every tree is well formed`() {
        assertEquals(Skills.nodes.size, Skills.nodes.map { it.id }.distinct().size)
        for (n in Skills.nodes) {
            n.requires?.let { (parent, _) ->
                assertNotNull(n.id, Skills[parent])
                assertEquals("${n.id} grows from its own tree", n.tree, Skills.node(parent).tree)
                assertTrue("${n.id} sits below its parent", n.row > Skills.node(parent).row)
            }
            assertEquals(3, n.ranks.size)
            assertTrue(n.id, n.ranks.zipWithNext().all { (a, b) -> a < b })
            assertTrue(n.id, n.col in 0 until Skills.COLS)
            assertTrue("${n.liftosaur} is a Liftosaur exercise", n.liftosaur in ExerciseCatalog.names)
        }
        for (t in Tree.entries) {
            val nodes = Skills.of(t)
            assertEquals(t.name, 1, nodes.count { it.requires == null })
            assertEquals(t.name, nodes.size, nodes.map { it.col to it.row }.distinct().size)
        }
    }

    @Test fun `video button searches YouTube for the skill`() {
        val url = Skills.node("pistol").videoUrl
        assertTrue(url, url.startsWith("https://www.youtube.com/results?search_query="))
        assertTrue(url, url.contains("pistol+squat"))
    }

    @Test fun `one Liftosaur record per day, variations named in the notes`() {
        val sets = listOf(
            QuestSet(at(9), "pushup", 10), QuestSet(at(12), "archer", 4), QuestSet(at(15), "diamond", 6), QuestSet(at(16), "plank", 60),
            QuestSet(at(8, d = day.minusDays(1)), "pushup", 99),
        )
        val text = QuestRecord.build(sets, day, zone, WeightUnit.KG)!!
        assertTrue(text, text.contains("dayName: \"Calisthenics Quest\""))
        assertTrue(text, text.contains("Plank / 1x1 0kg 60s"))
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
            Liftohistory.parse(3, "2026-10-03T10:00:00Z / exercises: {\n  Pull Up / 2x6 0kg\n  Plank / 1x1 0kg 75s\n  Squat / 5x5 100kg\n}"),
        )
        val imported = QuestRecord.importBests(recs)
        assertEquals(mapOf("pushup" to 12, "diamond" to 6, "pullup" to 6, "plank" to 75), imported.associate { it.node to it.reps })
        // A second import for the new trees leaves out what the first already counted.
        assertEquals(setOf("pullup", "plank"), QuestRecord.importBests(recs, Skills.of(Tree.PUSH).map { it.id }.toSet()).map { it.node }.toSet())
        val s = QuestEngine.replay(imported, zone, evening)
        // 12 push-ups is Bronze, but a proven Diamond (via Decline, which needs Push-up Silver) lifts it to Silver.
        assertEquals(Rank.SILVER, s.node("pushup").rank)
        assertTrue(s.node("diamond").unlocked)
        assertEquals(6, s.node("diamond").best)
        assertEquals(0, s.setXp.size) // imports earn rank XP, not rep XP
        assertTrue(s.today.sets.isEmpty())
    }
}
