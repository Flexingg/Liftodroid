package app.liftodroid.domain.quest

/** Rank on a skill: earned by reps in ONE unbroken set. */
enum class Rank(val label: String) {
    NONE("Untrained"), BRONZE("Bronze"), SILVER("Silver"), GOLD("Gold");

    val next: Rank? get() = entries.getOrNull(ordinal + 1)
}

enum class Branch(val label: String) {
    FOUNDATION("Foundation"),
    STRENGTH("Strength"),
    REACH("Reach"),
    LEAN("Lean"),
    PRESS("Overhead"),
    POWER("Power"),
}

/**
 * One skill in the tree. [liftosaur] is the built-in Liftosaur exercise its sets are saved as. Liftosaur rejects names
 * it doesn't know and its API can't create custom exercises, so variations without a built-in of their own (wide,
 * decline, archer…) are saved as their parent exercise and named in the record's notes.
 *
 * [ranks] are the reps in one set for Bronze, Silver and Gold. [power] is XP per rep, roughly how hard one rep is.
 * [requires] unlocks it: the parent skill at that rank. [col]/[row] place it on the tree (5 columns).
 */
data class SkillNode(
    val id: String,
    val name: String,
    val liftosaur: String,
    val branch: Branch,
    val ranks: List<Int>,
    val power: Int,
    val requires: Pair<String, Rank>?,
    val col: Int,
    val row: Int,
    val cue: String,
    val perSide: Boolean = false,
) {
    fun threshold(rank: Rank): Int = if (rank == Rank.NONE) 0 else ranks[rank.ordinal - 1]

    fun rankFor(reps: Int): Rank = Rank.entries.last { it == Rank.NONE || reps >= threshold(it) }

    /** True when this variation is saved under a different Liftosaur exercise's name. */
    val savedAsParent: Boolean get() = !liftosaur.equals(name.replace("-", " "), ignoreCase = true)
}

object PushupTree {
    val nodes: List<SkillNode> = listOf(
        SkillNode(
            "wall", "Wall Push-up", "Wall Push Up", Branch.FOUNDATION, listOf(10, 25, 40), 1, null, 2, 0,
            "Hands on the wall at chest height, body in one line. Chest to the wall, push away.",
        ),
        SkillNode(
            "incline", "Incline Push-up", "Incline Push Up", Branch.FOUNDATION, listOf(8, 20, 30), 2, "wall" to Rank.SILVER, 2, 1,
            "Hands on a bench, table or counter. The lower the surface, the harder it gets.",
        ),
        SkillNode(
            "knee", "Knee Push-up", "Knee Push Up", Branch.FOUNDATION, listOf(8, 15, 25), 2, "incline" to Rank.SILVER, 2, 2,
            "Knees down, hips in line with shoulders, not piked. Chest all the way to the floor.",
        ),
        SkillNode(
            "pushup", "Push-up", "Push Up", Branch.FOUNDATION, listOf(5, 15, 30), 3, "knee" to Rank.SILVER, 2, 3,
            "Glutes tight, elbows about 45° from your body. Chest touches, arms lock out. That's one.",
        ),
        // Reach: wide → archer → one-arm
        SkillNode(
            "wide", "Wide Push-up", "Push Up", Branch.REACH, listOf(8, 15, 25), 3, "pushup" to Rank.BRONZE, 0, 4,
            "Hands a forearm's length wider than your shoulders. Lower until your chest is between them.",
        ),
        SkillNode(
            "archer", "Archer Push-up", "Push Up", Branch.REACH, listOf(3, 6, 10), 6, "wide" to Rank.SILVER, 0, 5,
            "Very wide hands. Shift down onto one arm while the other stays straight. Count each side.", perSide = true,
        ),
        SkillNode(
            "onearm", "One-arm Push-up", "Push Up", Branch.REACH, listOf(1, 3, 6), 10, "archer" to Rank.GOLD, 0, 6,
            "Feet wide, free hand behind your back. Rotate as little as you can. Count each side.", perSide = true,
        ),
        // Strength: decline → diamond
        SkillNode(
            "decline", "Decline Push-up", "Push Up", Branch.STRENGTH, listOf(5, 12, 20), 4, "pushup" to Rank.SILVER, 1, 4,
            "Feet up on a chair or step. Keep your hips from sagging as you lower.",
        ),
        SkillNode(
            "diamond", "Diamond Push-up", "Diamond Push Up", Branch.STRENGTH, listOf(5, 12, 20), 4, "decline" to Rank.BRONZE, 1, 5,
            "Thumbs and index fingers touch under your chest. Elbows brush your ribs.",
        ),
        // Lean
        SkillNode(
            "planche", "Pseudo Planche Push-up", "Pseudo Planche Push Up", Branch.LEAN, listOf(3, 8, 15), 6, "pushup" to Rank.GOLD, 2, 4,
            "Fingers turned out, hands by your hips, shoulders leaning past your hands the whole set.",
        ),
        // Overhead: pike → elevated pike → handstand push-up
        SkillNode(
            "pike", "Pike Push-up", "Pike Push Up", Branch.PRESS, listOf(5, 10, 15), 4, "pushup" to Rank.SILVER, 3, 4,
            "Hips high, an upside-down V. Lower the top of your head to a spot just in front of your hands.",
        ),
        SkillNode(
            "elevpike", "Elevated Pike Push-up", "Pike Push Up", Branch.PRESS, listOf(5, 10, 15), 5, "pike" to Rank.SILVER, 3, 5,
            "Feet on a box so your hips stack over your shoulders. Head forward of your hands at the bottom.",
        ),
        SkillNode(
            "hspu", "Wall Handstand Push-up", "Handstand Push Up", Branch.PRESS, listOf(1, 5, 10), 8, "elevpike" to Rank.GOLD, 3, 6,
            "Kick up to the wall. Lower under control until your head touches, press back to locked arms.",
        ),
        // Power
        SkillNode(
            "clap", "Clap Push-up", "Push Up", Branch.POWER, listOf(3, 8, 15), 5, "pushup" to Rank.GOLD, 4, 4,
            "Explode up hard enough for your hands to leave the floor, clap, land soft with bent elbows.",
        ),
    )

    private val byId = nodes.associateBy { it.id }

    operator fun get(id: String): SkillNode? = byId[id]

    fun node(id: String): SkillNode = byId.getValue(id)

    /** Children that unlock from [id]. */
    fun children(id: String): List<SkillNode> = nodes.filter { it.requires?.first == id }

    /** Every skill you must pass through to reach [id], root first (not including [id]). */
    fun ancestors(id: String): List<SkillNode> {
        val out = ArrayDeque<SkillNode>()
        var cur = byId[id]?.requires?.first
        while (cur != null) {
            val n = byId.getValue(cur)
            out.addFirst(n)
            cur = n.requires?.first
        }
        return out.toList()
    }

    val rows: Int get() = nodes.maxOf { it.row } + 1
    const val COLS = 5
}
