package app.liftodroid.domain.quest

import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.roundToInt

/**
 * One set as you did it: [reps] in one go on skill [node]. This log is the whole save file: XP, ranks, unlocks,
 * quests and streaks are all replayed from it, so undoing a set takes back exactly what it earned.
 *
 * [trial]: an attempt at a locked skill. Reaching its Bronze proves you can skip ahead (it unlocks, and the skills
 * before it count as passed). [gauntlet]: the start time of the unbroken multi-variation set it belongs to.
 * [imported]: your best from Liftosaur history, counted for ranks but earning no rep XP.
 */
@Serializable
data class QuestSet(
    val at: Long,
    val node: String,
    val reps: Int,
    val trial: Boolean = false,
    val gauntlet: Long? = null,
    val imported: Boolean = false,
)

/** Parts of the day. Doing a set in each one is the "grease the groove" habit the game pays for. */
enum class GrooveWindow(val label: String, val fromHour: Int) {
    MORNING("Morning", 4), MIDDAY("Midday", 11), AFTERNOON("Afternoon", 14), EVENING("Evening", 18);

    val untilHour: Int get() = entries.getOrNull(ordinal + 1)?.fromHour ?: 28

    companion object {
        fun at(hour: Int): GrooveWindow = entries.lastOrNull { hour >= it.fromHour } ?: EVENING
    }
}

enum class QuestKind { WINDOWS, REPS, BEST, VARIETY, GAUNTLET, TRIAL }

/** A daily quest: [progress] of [target], worth [reward] XP once done. */
data class DailyQuest(val kind: QuestKind, val title: String, val target: Int, val reward: Int, val node: String? = null, val progress: Int = 0) {
    val done: Boolean get() = progress >= target
}

enum class EventKind { LEVEL_UP, RANK_UP, UNLOCK, BEST, QUEST, FULL_DAY, STREAK, GAUNTLET }

/** Something worth celebrating. [at] is the set that caused it, so the screen can show what the last set earned. */
data class QuestEvent(val at: Long, val kind: EventKind, val title: String, val detail: String, val xp: Int = 0)

data class GauntletRun(val start: Long, val links: List<QuestSet>, val score: Int) {
    val distinct: Int get() = links.map { it.node }.distinct().size
    val reps: Int get() = links.sumOf { it.reps }
}

data class NodeState(val node: SkillNode, val best: Int, val rank: Rank, val unlocked: Boolean, val trialOpen: Boolean) {
    /** 0..1 towards the next rank, from [best]. */
    val toNext: Float
        get() {
            val next = rank.next ?: return 1f
            val from = node.threshold(rank)
            return ((best - from).toFloat() / (node.threshold(next) - from)).coerceIn(0f, 1f)
        }
}

data class TodayState(
    val date: LocalDate,
    val sets: List<QuestSet>,
    val windows: Set<GrooveWindow>,
    val reps: Int,
    val xp: Int,
    val quests: List<DailyQuest>,
)

data class QuestState(
    val xp: Int,
    val nodes: Map<String, NodeState>,
    val streak: Int,
    val longestStreak: Int,
    val today: TodayState,
    val bestGauntlet: GauntletRun?,
    val events: List<QuestEvent>,
    /** XP each set earned, for the log. */
    val setXp: Map<Long, Int>,
) {
    val level: Int get() = QuestEngine.levelFor(xp)
    val title: String get() = QuestEngine.titleFor(level)
    val levelFloor: Int get() = QuestEngine.xpToReach(level)
    val levelCeil: Int get() = QuestEngine.xpToReach(level + 1)
    val levelProgress: Float get() = (xp - levelFloor).toFloat() / (levelCeil - levelFloor)

    fun node(id: String): NodeState = nodes.getValue(id)

    /** Where you should be training: unlocked, not yet Gold, furthest along the tree. */
    val frontier: List<NodeState>
        get() = nodes.values.filter { it.unlocked && it.rank != Rank.GOLD }
            .sortedWith(compareByDescending<NodeState> { it.node.row }.thenByDescending { it.node.power })
            .ifEmpty { nodes.values.filter { it.unlocked }.sortedByDescending { it.node.power } }

    /** Skills unlocked so far, in tree order. */
    val unlocked: List<NodeState> get() = PushupTree.nodes.map { node(it.id) }.filter { it.unlocked }

    fun eventsFor(at: Long): List<QuestEvent> = events.filter { it.at == at }
}

object QuestEngine {
    const val WINDOW_BONUS = 1.5
    const val BEST_XP = 50
    const val UNLOCK_XP = 100
    const val FULL_DAY_XP = 150
    const val GAUNTLET_RECORD_XP = 100
    val STREAK_MILESTONES = listOf(3, 7, 14, 30, 60, 100, 200, 365)

    /** Total XP to reach [level]: 0, 100, 300, 600, 1000… (each level asks 100 more than the last). */
    fun xpToReach(level: Int): Int = 50 * (level - 1) * level

    fun levelFor(xp: Int): Int {
        var l = 1
        while (xpToReach(l + 1) <= xp) l++
        return l
    }

    private val titles = listOf(1 to "Recruit", 3 to "Squire", 6 to "Knight", 10 to "Vanguard", 15 to "Champion", 21 to "Warlord", 28 to "Legend", 36 to "Mythic")

    fun titleFor(level: Int): String = titles.last { level >= it.first }.second

    fun rankXp(rank: Rank): Int = 100 * rank.ordinal

    /** Score of one unbroken set across variations: reps weighted by difficulty, +25% per extra variation chained. */
    fun gauntletScore(links: List<QuestSet>): Int {
        val raw = links.sumOf { it.reps * (PushupTree[it.node]?.power ?: 1) }
        val distinct = links.map { it.node }.distinct().size
        return (raw * (1 + 0.25 * (distinct - 1).coerceAtLeast(0))).roundToInt()
    }

    /** Grease-the-groove: about half your best, so you can do it fresh many times a day. */
    fun suggestedReps(n: NodeState): Int = if (n.best > 0) (n.best * 0.5).roundToInt().coerceAtLeast(1) else n.node.ranks[0]

    fun replay(log: List<QuestSet>, zone: ZoneId, now: Long): QuestState {
        val sets = log.sortedBy { it.at }
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val r = Replay(zone)
        var currentDay: LocalDate? = null
        var dayQuests: List<DailyQuest> = emptyList()
        for ((i, s) in sets.withIndex()) {
            val day = Instant.ofEpochMilli(s.at).atZone(zone).toLocalDate()
            if (day != currentDay) {
                currentDay = day
                dayQuests = r.pickQuests(day)
                r.startDay(day, s.at)
            }
            r.apply(s)
            dayQuests = r.checkQuests(dayQuests, day, s.at)
            if (s.gauntlet != null && sets.getOrNull(i + 1)?.gauntlet != s.gauntlet) r.finishGauntlet(sets, s.gauntlet, s.at)
        }
        val todayQuests = if (currentDay == today) r.progress(dayQuests, today) else r.progress(r.pickQuests(today), today)
        val todaySets = sets.filter { Instant.ofEpochMilli(it.at).atZone(zone).toLocalDate() == today && !it.imported }
        return QuestState(
            xp = r.xp,
            nodes = r.nodeStates(),
            streak = r.streakEnding(today).takeIf { it > 0 } ?: r.streakEnding(today.minusDays(1)),
            longestStreak = r.longest,
            today = TodayState(
                today, todaySets,
                todaySets.map { windowOf(it.at, zone) }.toSet(),
                todaySets.sumOf { it.reps },
                r.xpByDay[today] ?: 0,
                todayQuests,
            ),
            bestGauntlet = r.bestGauntlet,
            events = r.events,
            setXp = r.setXp,
        )
    }

    fun windowOf(at: Long, zone: ZoneId): GrooveWindow = GrooveWindow.at(Instant.ofEpochMilli(at).atZone(zone).hour)

    /** Mutable replay state. Kept private: the outside world only ever sees the finished [QuestState]. */
    private class Replay(val zone: ZoneId) {
        var xp = 0
        val best = mutableMapOf<String, Int>()
        val proven = mutableMapOf<String, Rank>()
        val events = mutableListOf<QuestEvent>()
        val setXp = mutableMapOf<Long, Int>()
        val xpByDay = mutableMapOf<LocalDate, Int>()
        val activeDays = sortedSetOf<LocalDate>()
        var longest = 0
        var bestGauntlet: GauntletRun? = null
        private var day: LocalDate = LocalDate.MIN
        private val daySets = mutableListOf<QuestSet>()

        fun rank(id: String): Rank {
            val n = PushupTree.node(id)
            val byReps = n.rankFor(best[id] ?: 0)
            val p = proven[id] ?: Rank.NONE
            return if (p > byReps) p else byReps
        }

        fun unlocked(id: String): Boolean {
            val req = PushupTree.node(id).requires ?: return true
            return unlocked(req.first) && rank(req.first) >= req.second
        }

        fun nodeStates(): Map<String, NodeState> = PushupTree.nodes.associate { n ->
            val open = unlocked(n.id)
            n.id to NodeState(n, best[n.id] ?: 0, rank(n.id), open, !open && n.requires?.let { unlocked(it.first) } == true)
        }

        private fun gain(amount: Int, at: Long) {
            if (amount <= 0) return
            val before = levelFor(xp)
            xp += amount
            val d = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()
            xpByDay[d] = (xpByDay[d] ?: 0) + amount
            val after = levelFor(xp)
            if (after > before) events += QuestEvent(at, EventKind.LEVEL_UP, "Level $after", "You're a ${titleFor(after)} now.")
        }

        private fun award(at: Long, kind: EventKind, title: String, detail: String, amount: Int) {
            events += QuestEvent(at, kind, title, detail, amount)
            gain(amount, at)
        }

        fun startDay(d: LocalDate, at: Long) {
            day = d
            daySets.clear()
        }

        fun apply(s: QuestSet) {
            val node = PushupTree[s.node] ?: return
            val unlockedBefore = PushupTree.nodes.filter { unlocked(it.id) }.map { it.id }.toSet()
            val ranksBefore = PushupTree.nodes.associate { it.id to rank(it.id) }
            val wasOpen = node.id in unlockedBefore

            // A locked skill only counts through a trial that reaches Bronze; then the path to it counts as passed.
            val counts = wasOpen || (s.trial || s.imported) && s.reps >= node.ranks[0]
            if (counts && !wasOpen) prove(node)

            var earned = 0
            if (!s.imported) {
                val firstInWindow = daySets.none { !it.imported && windowOf(it.at, zone) == windowOf(s.at, zone) }
                earned = s.reps * node.power
                if (firstInWindow) earned = (earned * WINDOW_BONUS).roundToInt()
                if (!activeDays.contains(day)) {
                    activeDays += day
                    val streak = streakEnding(day)
                    longest = maxOf(longest, streak)
                    if (streak in STREAK_MILESTONES) {
                        events += QuestEvent(s.at, EventKind.STREAK, "$streak-day streak", "You've trained $streak days running.", streak * 10)
                        earned += streak * 10
                    }
                }
                daySets += s
                setXp[s.at] = earned
                gain(earned, s.at)
                val lit = daySets.filter { !it.imported }.map { windowOf(it.at, zone) }.toSet()
                if (lit.size == GrooveWindow.entries.size && firstInWindow) {
                    award(s.at, EventKind.FULL_DAY, "Full day", "A set in every window today.", FULL_DAY_XP)
                }
            }

            if (counts) {
                val prev = best[node.id] ?: 0
                if (s.reps > prev) {
                    best[node.id] = s.reps
                    if (prev > 0 && !s.imported) award(s.at, EventKind.BEST, "New best", "${node.name}: ${s.reps} in one set (was $prev).", BEST_XP)
                }
            }
            for (n in PushupTree.nodes) {
                val before = ranksBefore.getValue(n.id)
                val after = rank(n.id)
                if (after > before) {
                    for (r in Rank.entries.filter { it > before && it <= after }) {
                        award(s.at, EventKind.RANK_UP, "${r.label}: ${n.name}", rankDetail(n, r), rankXp(r))
                    }
                }
                if (n.id !in unlockedBefore && unlocked(n.id)) {
                    award(s.at, EventKind.UNLOCK, "Unlocked ${n.name}", n.cue, UNLOCK_XP)
                }
            }
        }

        private fun rankDetail(n: SkillNode, r: Rank): String =
            if (best[n.id] ?: 0 >= n.threshold(r)) "${n.threshold(r)} in one set." else "Passed on the way to a harder skill."

        /** A trial reached Bronze on a locked skill: every skill on the path to it now counts as passed. */
        private fun prove(node: SkillNode) {
            var req = node.requires
            while (req != null) {
                val (id, needed) = req
                if ((proven[id] ?: Rank.NONE) < needed) proven[id] = needed
                req = PushupTree.node(id).requires
            }
        }

        fun streakEnding(d: LocalDate): Int {
            var n = 0
            var cur = d
            while (activeDays.contains(cur)) { n++; cur = cur.minusDays(1) }
            return n
        }

        fun finishGauntlet(all: List<QuestSet>, id: Long, at: Long) {
            val links = all.filter { it.gauntlet == id }
            val run = GauntletRun(id, links, gauntletScore(links))
            val prev = bestGauntlet
            if (prev == null || run.score > prev.score) {
                bestGauntlet = run
                if (links.size >= 2) {
                    award(at, EventKind.GAUNTLET, "Gauntlet record: ${run.score}", links.joinToString(" → ") { "${PushupTree.node(it.node).name} ${it.reps}" }, GAUNTLET_RECORD_XP)
                }
            }
        }

        // ---- daily quests

        fun pickQuests(d: LocalDate): List<DailyQuest> {
            val states = nodeStates()
            val open = states.values.filter { it.unlocked }
            val focus = states.values.filter { it.unlocked && it.rank != Rank.GOLD }
                .maxWithOrNull(compareBy<NodeState> { it.node.row }.thenBy { it.node.power })
                ?: open.maxBy { it.node.power }
            val seed = d.toEpochDay()
            val pool = buildList {
                val repsTarget = (((focus.best.coerceAtLeast(focus.node.ranks[0])) * 3 + 4) / 5 * 5).coerceIn(20, 300)
                add(DailyQuest(QuestKind.REPS, "Rack up $repsTarget reps today", repsTarget, 100))
                val beat = focus.best + 1
                add(DailyQuest(QuestKind.BEST, "Hit $beat ${focus.node.name.lowercase()}s in one set", beat, 150, focus.node.id))
                if (open.size >= 2) add(DailyQuest(QuestKind.VARIETY, "Train ${minOf(3, open.size)} different skills", minOf(3, open.size), 100))
                if (open.size >= 2) add(DailyQuest(QuestKind.GAUNTLET, "Chain a ${minOf(3, open.size)}-skill Gauntlet", minOf(3, open.size), 150))
                states.values.firstOrNull { it.trialOpen }?.let { t ->
                    add(DailyQuest(QuestKind.TRIAL, "Pass the ${t.node.name} trial (${t.node.ranks[0]} reps)", 1, 200, t.node.id))
                }
            }
            val picked = pool.sortedBy { (it.kind.ordinal * 7919L + seed * 104729L).mod(97L) }.take(2)
            return listOf(DailyQuest(QuestKind.WINDOWS, "Train in 3 windows of the day", 3, 120)) + picked
        }

        fun progress(qs: List<DailyQuest>, d: LocalDate): List<DailyQuest> {
            val todays = if (d == day) daySets.filter { !it.imported } else emptyList()
            return qs.map { q ->
                val p = when (q.kind) {
                    QuestKind.WINDOWS -> todays.map { windowOf(it.at, zone) }.distinct().size
                    QuestKind.REPS -> todays.sumOf { it.reps }
                    QuestKind.BEST -> todays.filter { it.node == q.node }.maxOfOrNull { it.reps } ?: 0
                    QuestKind.VARIETY -> todays.map { it.node }.distinct().size
                    QuestKind.GAUNTLET -> todays.filter { it.gauntlet != null }.groupBy { it.gauntlet }.values.maxOfOrNull { l -> l.map { it.node }.distinct().size } ?: 0
                    QuestKind.TRIAL -> if (q.node != null && unlocked(q.node) && todays.any { it.node == q.node && it.trial }) 1 else 0
                }
                q.copy(progress = minOf(p, q.target))
            }
        }

        fun checkQuests(qs: List<DailyQuest>, d: LocalDate, at: Long): List<DailyQuest> {
            val updated = progress(qs, d)
            updated.forEachIndexed { i, q ->
                if (q.done && !qs[i].done) award(at, EventKind.QUEST, "Quest complete", q.title, q.reward)
            }
            return updated
        }
    }
}
