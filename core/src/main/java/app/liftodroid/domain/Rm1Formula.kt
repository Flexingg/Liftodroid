package app.liftodroid.domain

import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * 1RM estimation formula, matching Liftosaur's `I1RMFormula` / `Weight_rpeMultiplier`
 * in `src/models/weight.ts` and `src/models/rm1Formula.ts`.
 */
enum class Rm1Formula(val key: String, val label: String, val description: String) {
    RTS("rts", "RTS (Tuchscherer)", "OpenPowerlifting / Mike Tuchscherer RPE chart"),
    EPLEY("epley", "Epley", "Classic linear 1RM formula: weight × (1 + reps / 30)"),
    BRZYCKI("brzycki", "Brzycki", "Steeper drop-off at higher reps: 36 / (37 − reps)"),
    LOMBARDI("lombardi", "Lombardi", "Power-law curve: weight × reps^0.1");

    companion object {
        private const val MAX_RPE_REPS = 30
        private const val BRZYCKI_MAX_REPS = 30.0
        private const val RTS_CHART_EDGE = 16.0
        private const val RTS_INTERSECTION = 2.92
        private val PREVIEW_REPS = listOf(5, 10, 15)

        fun fromKey(key: String?): Rm1Formula =
            entries.firstOrNull { it.key == key } ?: RTS

        /** Fraction of 1RM for [reps] at [rpe] under [formula]. */
        fun rpeMultiplier(
            reps: Int,
            rpe: Double = 10.0,
            formula: Rm1Formula = RTS,
        ): Double {
            val clampedReps = reps.coerceIn(1, MAX_RPE_REPS)
            val clampedRpe = rpe.coerceIn(1.0, 10.0)
            if (clampedReps == 1 && clampedRpe >= 10.0) return 1.0
            val repsToFailure = clampedReps + (10.0 - clampedRpe)
            return when (formula) {
                RTS -> rtsMultiplier(clampedReps, clampedRpe)
                EPLEY -> 1.0 / (1.0 + repsToFailure / 30.0)
                BRZYCKI -> (37.0 - minOf(repsToFailure, BRZYCKI_MAX_REPS)) / 36.0
                LOMBARDI -> repsToFailure.pow(-0.1)
            }
        }

        private fun rtsMultiplier(reps: Int, rpe: Double): Double {
            val x = 10.0 - rpe + (reps - 1)
            return if (x >= RTS_CHART_EDGE) {
                rtsChartFit(RTS_CHART_EDGE) * ((30.0 + RTS_CHART_EDGE + 1.0) / (30.0 + x + 1.0))
            } else {
                rtsChartFit(x)
            }
        }

        private fun rtsChartFit(x: Double): Double =
            if (x <= RTS_INTERSECTION) {
                (0.347619 * x * x - 4.60714 * x + 99.9667) / 100.0
            } else {
                (-2.64249 * x + 97.0955) / 100.0
            }

        /** Estimated 1RM for [weight] lifted for [reps] at [rpe], or `null` if inputs are out of range. */
        fun estimate1Rm(
            weight: Double,
            reps: Int,
            rpe: Double = 10.0,
            formula: Rm1Formula = RTS,
        ): Double? {
            if (weight <= 0.0 || reps <= 0 || reps > MAX_RPE_REPS) return null
            if (reps == 1 && rpe >= 10.0) return weight
            return weight / rpeMultiplier(reps, rpe, formula)
        }

        /** Estimated working weight for [reps] at [rpe] given a [oneRepMax]. */
        fun estimateWeightFor(
            oneRepMax: Double,
            reps: Int,
            rpe: Double = 10.0,
            formula: Rm1Formula = RTS,
        ): Double = oneRepMax * rpeMultiplier(reps, rpe, formula)

        /** Compact preview matching Liftosaur's settings subtitle: `"5 reps: 86% · 10 reps: 74% · 15 reps: 61%"`. */
        fun previewText(formula: Rm1Formula): String =
            PREVIEW_REPS.joinToString(" · ") { reps ->
                val pct = (rpeMultiplier(reps, 10.0, formula) * 100.0).roundToInt()
                "$reps reps: $pct%"
            }
    }
}
