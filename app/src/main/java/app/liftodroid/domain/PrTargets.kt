package app.liftodroid.domain

/**
 * What it takes to set a record on a planned top set: the plan itself, more reps at the same weight, or more weight
 * for the same reps. "Record" means the same thing as on the Records tab and the summary: beating your best estimated
 * 1RM, or the heaviest weight for a rep count you've done before.
 */
data class PrTarget(
    /** The planned top set. */
    val weight: Weight,
    val reps: Int,
    /** Doing the plan as written already sets a record. */
    val planIsPr: Boolean,
    /** Fewest reps above [reps] at [weight] that set a record; null when none within reach. */
    val moreReps: Int?,
    /** Lightest loadable weight above [weight] for [reps] that sets a record; null when none within reach. */
    val moreWeight: Weight?,
    val bestE1rm: Weight?,
    /** Heaviest weight you've done for exactly [reps]. */
    val repBest: Weight?,
)

object PrTargets {

    private const val EPS = 1e-6
    private const val MAX_EXTRA_REPS = 15
    private const val MAX_WEIGHT_STEPS = 40

    /** Same rules as [Records.timeline]: only rep counts you've done before count as rep records. */
    fun isPr(
        progress: ExerciseProgress,
        weight: Weight,
        reps: Int,
        formula: Rm1Formula = Rm1Formula.EPLEY,
    ): Boolean {
        if (reps <= 0 || weight.value <= 0) return false
        val w = weight.to(progress.unit)
        val repBest = progress.repPrs[reps]
        if (repBest != null && w.value > repBest.to(progress.unit).value + EPS) return true
        val e1rm = LoggedSet(reps = reps, weight = w).e1rm(formula)?.value ?: return false
        val best = progress.bestE1rm?.value ?: return false
        return e1rm > best + EPS
    }

    /**
     * [nextUp] gives the next loadable weight above its argument (the steppers' rule, so suggestions are weights the
     * gym can actually load). Null when there's nothing to beat yet: the first time on a lift is a baseline.
     */
    fun target(
        progress: ExerciseProgress?,
        weight: Weight,
        reps: Int,
        nextUp: (Weight) -> Weight,
    ): PrTarget? = target(progress, weight, reps, Rm1Formula.EPLEY, nextUp)

    fun target(
        progress: ExerciseProgress?,
        weight: Weight,
        reps: Int,
        formula: Rm1Formula,
        nextUp: (Weight) -> Weight,
    ): PrTarget? {
        if (progress == null || reps <= 0 || weight.value <= 0) return null
        if (progress.e1rm.isEmpty() && progress.repPrs.isEmpty()) return null
        val moreReps = (reps + 1..reps + MAX_EXTRA_REPS).firstOrNull { isPr(progress, weight, it, formula) }
        var moreWeight: Weight? = null
        var probe = weight
        for (i in 0 until MAX_WEIGHT_STEPS) {
            val next = nextUp(probe)
            if (next.value <= probe.value + EPS) break
            probe = next
            if (isPr(progress, probe, reps, formula)) { moreWeight = probe; break }
        }
        return PrTarget(
            weight, reps, isPr(progress, weight, reps, formula), moreReps, moreWeight,
            progress.bestE1rm?.let { Weight(it.value, progress.unit) },
            progress.repPrs[reps],
        )
    }

    /** The heaviest planned work set (most reps on a tie): the one a record is most likely on. */
    fun <T> topSet(sets: List<T>, weight: (T) -> Weight?, reps: (T) -> Int?): Pair<Weight, Int>? =
        sets.mapNotNull { s -> val w = weight(s) ?: return@mapNotNull null; val r = reps(s) ?: return@mapNotNull null; if (w.value > 0 && r > 0) w to r else null }
            .maxWithOrNull(compareBy<Pair<Weight, Int>> { it.first.value }.thenBy { it.second })

    /** "105 kg × 5 or 100 kg × 7" (weight × reps, like the set chips). Null when no record is within reach. */
    fun describe(t: PrTarget): String? = when {
        t.planIsPr -> "${t.weight.display()} × ${t.reps} as planned is a record"
        else -> listOfNotNull(
            t.moreWeight?.let { "${it.display()} × ${t.reps}" },
            t.moreReps?.let { "${t.weight.display()} × $it" },
        ).takeIf { it.isNotEmpty() }?.joinToString(" or ")
    }
}
