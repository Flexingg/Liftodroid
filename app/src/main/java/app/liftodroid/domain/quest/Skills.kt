package app.liftodroid.domain.quest

/** Rank on a skill: earned by reps (or seconds, for a hold) in ONE unbroken set. */
enum class Rank(val label: String) {
    NONE("Untrained"), BRONZE("Bronze"), SILVER("Silver"), GOLD("Gold");

    val next: Rank? get() = entries.getOrNull(ordinal + 1)
}

/** One skill tree. Each grows from a single root skill. */
enum class Tree(val label: String, val goal: String) {
    PUSH("Push", "Push-ups: as many variations and reps in one set as you can."),
    PULL("Pull", "From hanging on to muscle-ups and the front lever."),
    LEGS("Legs", "From air squats to pistols, shrimps and Nordic curls."),
    CORE("Core", "From planks to dragon flags."),
    DIPS("Dips", "From the bench to ring dips."),
    BALANCE("Balance", "From the wall to a free handstand."),
}

/**
 * One skill. [liftosaur] is the built-in Liftosaur exercise its sets are saved as. Liftosaur rejects names it doesn't
 * know and its API can't create custom exercises, so a variation without a built-in of its own (wide, decline,
 * archer… push-ups) is saved as its parent exercise and named in the record's notes.
 *
 * [ranks] are the reps in one set (seconds, if [hold]) for Bronze, Silver and Gold. [power] is XP per rep (per 3 s of a
 * hold), roughly how hard it is. [requires] unlocks it: the parent skill at that rank. [col]/[row] place it on its
 * tree (5 columns). [branch] names the line it's on.
 */
data class SkillNode(
    val id: String,
    val tree: Tree,
    val name: String,
    val liftosaur: String,
    val branch: String,
    val ranks: List<Int>,
    val power: Int,
    val requires: Pair<String, Rank>?,
    val col: Int,
    val row: Int,
    val cue: String,
    val perSide: Boolean = false,
    val hold: Boolean = false,
) {
    fun threshold(rank: Rank): Int = if (rank == Rank.NONE) 0 else ranks[rank.ordinal - 1]

    fun rankFor(reps: Int): Rank = Rank.entries.last { it == Rank.NONE || reps >= threshold(it) }

    /** "12" or "45s". */
    fun amount(n: Int): String = if (hold) "${n}s" else "$n"

    /** "reps" or "seconds", for sentences. */
    val unit: String get() = if (hold) "seconds" else "reps"

    /** True when this skill is saved under a Liftosaur exercise named differently from it. */
    val savedAsParent: Boolean
        get() = !normal(liftosaur).equals(normal(name), ignoreCase = true)

    /** A YouTube search for a form tutorial. */
    val videoUrl: String
        get() = "https://www.youtube.com/results?search_query=" +
            java.net.URLEncoder.encode("how to do ${name.lowercase()} proper form tutorial", "UTF-8")

    private fun normal(s: String) = s.substringBefore(',').replace("-", " ").trim()
}

object Skills {
    private fun n(
        id: String, tree: Tree, name: String, liftosaur: String, branch: String, ranks: List<Int>, power: Int,
        requires: Pair<String, Rank>?, col: Int, row: Int, cue: String, perSide: Boolean = false, hold: Boolean = false,
    ) = SkillNode(id, tree, name, liftosaur, branch, ranks, power, requires, col, row, cue, perSide, hold)

    private val B = Rank.BRONZE
    private val S = Rank.SILVER
    private val G = Rank.GOLD

    val nodes: List<SkillNode> = listOf(
        // ---------------------------------------------------------------- push (ids kept: they're in existing saves)
        n("wall", Tree.PUSH, "Wall Push-up", "Wall Push Up", "Foundation", listOf(10, 25, 40), 1, null, 2, 0,
            "Hands on the wall at chest height, body in one line. Chest to the wall, push away."),
        n("incline", Tree.PUSH, "Incline Push-up", "Incline Push Up", "Foundation", listOf(8, 20, 30), 2, "wall" to S, 2, 1,
            "Hands on a bench, table or counter. The lower the surface, the harder it gets."),
        n("knee", Tree.PUSH, "Knee Push-up", "Knee Push Up", "Foundation", listOf(8, 15, 25), 2, "incline" to S, 2, 2,
            "Knees down, hips in line with shoulders, not piked. Chest all the way to the floor."),
        n("pushup", Tree.PUSH, "Push-up", "Push Up", "Foundation", listOf(5, 15, 30), 3, "knee" to S, 2, 3,
            "Glutes tight, elbows about 45° from your body. Chest touches, arms lock out. That's one."),
        n("wide", Tree.PUSH, "Wide Push-up", "Push Up", "Reach", listOf(8, 15, 25), 3, "pushup" to B, 0, 4,
            "Hands a forearm's length wider than your shoulders. Lower until your chest is between them."),
        n("archer", Tree.PUSH, "Archer Push-up", "Push Up", "Reach", listOf(3, 6, 10), 6, "wide" to S, 0, 5,
            "Very wide hands. Shift down onto one arm while the other stays straight. Count each side.", perSide = true),
        n("onearm", Tree.PUSH, "One-arm Push-up", "Push Up", "Reach", listOf(1, 3, 6), 10, "archer" to G, 0, 6,
            "Feet wide, free hand behind your back. Rotate as little as you can. Count each side.", perSide = true),
        n("decline", Tree.PUSH, "Decline Push-up", "Push Up", "Strength", listOf(5, 12, 20), 4, "pushup" to S, 1, 4,
            "Feet up on a chair or step. Keep your hips from sagging as you lower."),
        n("diamond", Tree.PUSH, "Diamond Push-up", "Diamond Push Up", "Strength", listOf(5, 12, 20), 4, "decline" to B, 1, 5,
            "Thumbs and index fingers touch under your chest. Elbows brush your ribs."),
        n("planche", Tree.PUSH, "Pseudo Planche Push-up", "Pseudo Planche Push Up", "Lean", listOf(3, 8, 15), 6, "pushup" to G, 2, 4,
            "Fingers turned out, hands by your hips, shoulders leaning past your hands the whole set."),
        n("pike", Tree.PUSH, "Pike Push-up", "Pike Push Up", "Overhead", listOf(5, 10, 15), 4, "pushup" to S, 3, 4,
            "Hips high, an upside-down V. Lower the top of your head to a spot just in front of your hands."),
        n("elevpike", Tree.PUSH, "Elevated Pike Push-up", "Pike Push Up", "Overhead", listOf(5, 10, 15), 5, "pike" to S, 3, 5,
            "Feet on a box so your hips stack over your shoulders. Head forward of your hands at the bottom."),
        n("hspu", Tree.PUSH, "Wall Handstand Push-up", "Handstand Push Up", "Overhead", listOf(1, 5, 10), 8, "elevpike" to G, 3, 6,
            "Kick up to the wall. Lower under control until your head touches, press back to locked arms."),
        n("clap", Tree.PUSH, "Clap Push-up", "Push Up", "Power", listOf(3, 8, 15), 5, "pushup" to G, 4, 4,
            "Explode up hard enough for your hands to leave the floor, clap, land soft with bent elbows."),

        // ---------------------------------------------------------------- pull
        n("deadhang", Tree.PULL, "Dead Hang", "Dead Hang", "Foundation", listOf(20, 45, 60), 1, null, 2, 0,
            "Full grip on the bar, arms straight, shoulders relaxed up by your ears. Just hang on.", hold = true),
        n("invrow", Tree.PULL, "Inverted Row", "Inverted Row", "Row", listOf(5, 12, 20), 2, "deadhang" to B, 0, 1,
            "Under a low bar or table edge, body straight, heels down. Pull your chest to the bar."),
        n("scap", Tree.PULL, "Scapular Pull-up", "Scapular Pull Up", "Foundation", listOf(5, 10, 15), 1, "deadhang" to B, 2, 1,
            "From a dead hang, arms straight, pull your shoulder blades down and back so you rise an inch. Lower slowly."),
        n("tucklever", Tree.PULL, "Tuck Front Lever Row", "Tuck Front Lever Row", "Lever", listOf(3, 8, 12), 6, "invrow" to G, 0, 2,
            "Hang, tuck knees to chest and tip back until your back is flat to the floor. Row from there."),
        n("negpull", Tree.PULL, "Negative Pull-up", "Negative Pull Up", "Foundation", listOf(3, 6, 10), 4, "scap" to S, 2, 2,
            "Jump or step to chin over the bar, then lower as slowly as you can, 3–5 seconds, to straight arms."),
        n("frontlever", Tree.PULL, "Front Lever Row", "Front Lever Row", "Lever", listOf(1, 5, 8), 10, "tucklever" to G, 0, 3,
            "Body straight and level under the bar, arms straight. Row your hips to the bar without bending."),
        n("pullup", Tree.PULL, "Pull-up", "Pull Up", "Foundation", listOf(1, 8, 15), 5, "negpull" to S, 2, 3,
            "Overhand grip, dead hang to chin over the bar. No kipping; straight arms at the bottom every rep."),
        n("chinup", Tree.PULL, "Chin-up", "Chin Up", "Foundation", listOf(1, 8, 15), 5, "negpull" to S, 3, 3,
            "Palms facing you, shoulder width. Pull until your chin clears the bar, lower all the way."),
        n("widepull", Tree.PULL, "Wide Pull-up", "Wide Pull Up", "Reach", listOf(3, 8, 12), 6, "pullup" to S, 1, 4,
            "Hands well outside your shoulders. Pull your chest toward the bar, elbows driving down."),
        n("archerpull", Tree.PULL, "Archer Pull-up", "Archer Pull Up", "Reach", listOf(2, 5, 8), 8, "pullup" to G, 2, 4,
            "Wide grip; pull toward one hand while the other arm straightens along the bar. Count each side.", perSide = true),
        n("muscleup", Tree.PULL, "Muscle-up", "Muscle Up", "Power", listOf(1, 3, 6), 12, "pullup" to G, 3, 4,
            "An explosive pull to your waist, lean over the bar, then press out to straight arms on top."),

        // ---------------------------------------------------------------- legs
        n("airsquat", Tree.LEGS, "Air Squat", "Squat, Bodyweight", "Foundation", listOf(15, 30, 50), 1, null, 2, 0,
            "Feet shoulder width, sit between your heels until hips are below knees, chest up, stand tall."),
        n("bridge", Tree.LEGS, "Glute Bridge", "Glute Bridge", "Hinge", listOf(15, 25, 40), 1, "airsquat" to B, 0, 1,
            "On your back, feet flat near your hips. Drive through your heels until knees, hips and shoulders line up."),
        n("lunge", Tree.LEGS, "Reverse Lunge", "Reverse Lunge, Bodyweight", "Single leg", listOf(8, 15, 25), 2, "airsquat" to B, 1, 1,
            "Step back, lower until the back knee nearly touches, push through the front heel to stand. Count each side.", perSide = true),
        n("jumpsquat", Tree.LEGS, "Jump Squat", "Jump Squat, Bodyweight", "Power", listOf(8, 15, 25), 2, "airsquat" to S, 3, 1,
            "Squat, then jump as high as you can. Land soft and go straight into the next rep."),
        n("singlebridge", Tree.LEGS, "Single-leg Bridge", "Single Leg Bridge", "Hinge", listOf(8, 15, 25), 2, "bridge" to S, 0, 2,
            "A glute bridge on one foot, the other leg straight in line. Keep your hips level. Count each side.", perSide = true),
        n("bulgarian", Tree.LEGS, "Bulgarian Split Squat", "Bulgarian Split Squat, Bodyweight", "Single leg", listOf(6, 12, 20), 3, "lunge" to S, 1, 2,
            "Back foot up on a bench, front foot far enough out that your shin stays near vertical. Count each side.", perSide = true),
        n("sissy", Tree.LEGS, "Sissy Squat", "Sissy Squat", "Power", listOf(5, 10, 15), 4, "jumpsquat" to S, 3, 2,
            "Up on your toes, lean back and let your knees travel forward; keep knees-hips-shoulders in one line."),
        n("nordic", Tree.LEGS, "Nordic Curl", "Nordic Curl", "Hinge", listOf(1, 4, 8), 8, "singlebridge" to G, 0, 3,
            "Kneel with heels anchored. Lower your straight body forward as slowly as you can; catch with your hands."),
        n("shrimp", Tree.LEGS, "Shrimp Squat", "Shrimp Squat", "Single leg", listOf(2, 6, 10), 6, "bulgarian" to S, 1, 3,
            "Hold the back foot behind you, lower until that knee touches the floor, stand on one leg. Count each side.", perSide = true),
        n("pistol", Tree.LEGS, "Pistol Squat", "Pistol Squat", "Single leg", listOf(1, 5, 10), 7, "bulgarian" to S, 2, 3,
            "One leg straight out in front, squat all the way down on the other and stand back up. Count each side.", perSide = true),

        // ---------------------------------------------------------------- core
        n("plank", Tree.CORE, "Plank", "Plank", "Foundation", listOf(30, 60, 120), 1, null, 2, 0,
            "Forearms down, body one straight line, squeeze glutes and brace like someone's about to poke you.", hold = true),
        n("hollow", Tree.CORE, "Hollow Body Hold", "Hollow Body Hold", "Foundation", listOf(15, 30, 60), 2, "plank" to B, 2, 1,
            "On your back, lower back pressed into the floor, arms and legs straight and just off the ground.", hold = true),
        n("sideplank", Tree.CORE, "Side Plank", "Side Plank", "Obliques", listOf(20, 45, 60), 1, "plank" to B, 3, 1,
            "On one forearm, feet stacked, hips high so your body is a straight line. Time each side.", perSide = true, hold = true),
        n("kneeraise", Tree.CORE, "Hanging Knee Raise", "Hanging Knee Raise", "Hanging", listOf(5, 12, 20), 2, "hollow" to B, 1, 2,
            "Dead hang, then curl your knees up to your chest without swinging. Lower under control."),
        n("vup", Tree.CORE, "V-up", "V Up", "Foundation", listOf(8, 15, 25), 2, "hollow" to S, 2, 2,
            "From a hollow position, fold up so hands meet feet over your hips, then lower back to hollow."),
        n("copenhagen", Tree.CORE, "Copenhagen Plank", "Copenhagen Plank", "Obliques", listOf(10, 20, 40), 3, "sideplank" to S, 3, 2,
            "Side plank with your top leg on a bench and the bottom leg lifted. Time each side.", perSide = true, hold = true),
        n("legraise", Tree.CORE, "Hanging Leg Raise", "Hanging Leg Raise", "Hanging", listOf(5, 10, 15), 4, "kneeraise" to S, 1, 3,
            "Dead hang, legs straight, raise them to hip height or higher. No swinging."),
        n("abwheel", Tree.CORE, "Ab Wheel Rollout", "Ab Wheel", "Foundation", listOf(5, 10, 20), 4, "vup" to S, 2, 3,
            "From your knees, roll out as far as you can without your lower back sagging, then pull back."),
        n("t2e", Tree.CORE, "Knees to Elbows", "Knees to Elbows", "Hanging", listOf(5, 10, 15), 5, "legraise" to S, 1, 4,
            "From a hang, curl all the way until your knees touch your elbows."),
        n("dragonflag", Tree.CORE, "Dragon Flag", "Dragon Flag", "Foundation", listOf(1, 5, 8), 10, "abwheel" to G, 2, 4,
            "Lying on a bench, grip behind your head, lift your straight body to vertical and lower it in one piece."),

        // ---------------------------------------------------------------- dips
        n("benchdip", Tree.DIPS, "Bench Dip", "Bench Dip", "Foundation", listOf(10, 20, 30), 1, null, 2, 0,
            "Hands on a bench behind you, legs out. Lower until elbows hit 90°, press up. Shoulders down."),
        n("negdip", Tree.DIPS, "Negative Dip", "Negative Dip", "Foundation", listOf(3, 6, 10), 3, "benchdip" to S, 2, 1,
            "Start on top of parallel bars, arms locked. Lower as slowly as you can until shoulders pass elbows."),
        n("dip", Tree.DIPS, "Parallel Bar Dip", "Chest Dip", "Foundation", listOf(3, 10, 20), 4, "negdip" to S, 2, 2,
            "On parallel bars, lean slightly forward, lower until shoulders pass your elbows, press to lockout."),
        n("tricepsdip", Tree.DIPS, "Upright Triceps Dip", "Triceps Dip", "Strength", listOf(5, 12, 20), 4, "dip" to S, 1, 3,
            "Torso upright, elbows straight back. Full depth, full lockout."),
        n("ringdip", Tree.DIPS, "Ring Dip", "Ring Dip", "Rings", listOf(1, 6, 12), 7, "dip" to G, 3, 3,
            "On rings, keep them close to your body and turn them out at the top. Slow and steady."),

        // ---------------------------------------------------------------- balance
        n("wallhs", Tree.BALANCE, "Wall Handstand", "Wall Handstand", "Foundation", listOf(20, 45, 60), 2, null, 2, 0,
            "Walk your feet up the wall, chest facing it, hands a palm-length away. Push the floor away, body straight.", hold = true),
        n("crow", Tree.BALANCE, "Crow Pose", "Crow Pose", "Arm balance", listOf(5, 15, 30), 2, "wallhs" to B, 1, 1,
            "Squat, hands flat, knees on the backs of your upper arms. Lean forward until your feet float.", hold = true),
        n("handstand", Tree.BALANCE, "Freestanding Handstand", "Handstand", "Foundation", listOf(3, 10, 30), 6, "wallhs" to G, 2, 2,
            "Kick up away from the wall. Balance with your fingers; stack wrists, shoulders and hips.", hold = true),
    )

    private val byId = nodes.associateBy { it.id }

    operator fun get(id: String): SkillNode? = byId[id]

    fun node(id: String): SkillNode = byId.getValue(id)

    fun of(tree: Tree): List<SkillNode> = nodes.filter { it.tree == tree }

    fun root(tree: Tree): SkillNode = nodes.first { it.tree == tree && it.requires == null }

    /** Children that unlock from [id]. */
    fun children(id: String): List<SkillNode> = nodes.filter { it.requires?.first == id }

    fun rows(tree: Tree): Int = of(tree).maxOf { it.row } + 1

    const val COLS = 5
}
