package app.liftodroid.domain

import kotlin.math.abs

data class PlateCount(val weight: Weight, val num: Int)

/**
 * A gym equipment profile reduced to what plate math needs.
 * [plates] counts are the gym's whole inventory, across all [multiplier] loading sides,
 * matching `GET /gyms/:gymId/equipment/:id`.
 */
data class LoadingProfile(
    val bar: Weight,
    val multiplier: Int,
    val plates: List<PlateCount>,
    val isFixed: Boolean = false,
    val fixed: List<Weight> = emptyList(),
    /**
     * The unit the gym's plates are stamped in. Plate math runs in this unit and only the total is converted, so a
     * kg program in an lb gym loads real 45s and 25s instead of imaginary 20.41s.
     */
    val unit: WeightUnit = bar.unit,
)

data class PlateBreakdown(
    /** Plates to load on ONE side, heaviest first. */
    val perSide: List<PlateCount>,
    val achieved: Weight,
    val target: Weight,
) {
    val isExact: Boolean get() = abs((achieved - target).value) < 0.01
    val remainder: Weight get() = target - achieved
}

object PlateCalculator {

    /**
     * Greedy heaviest-first fill, bounded by the per-side inventory. Greedy is optimal for the
     * plate sets real gyms stock (each plate a multiple of the next smaller denomination, or close
     * to it). The server already resolves `plates` for prescribed sets; this runs only when the
     * lifter edits the weight on-device, so the visualizer never lags behind the steppers.
     */
    fun breakdown(target: Weight, profile: LoadingProfile): PlateBreakdown {
        val shown = target.unit
        val native = profile.unit
        val t = target.to(native).value
        if (profile.isFixed) {
            val best = profile.fixed.minByOrNull { abs(it.to(native).value - t) } ?: target
            return PlateBreakdown(emptyList(), best.to(shown), target)
        }
        val sides = profile.multiplier.coerceIn(1, 10)
        val bar = profile.bar.to(native).value
        var remainingPerSide = ((t - bar) / sides).coerceAtLeast(0.0)

        // Plates keep their own stamped weight for display; the arithmetic uses it in the gym's unit.
        val loaded = mutableListOf<PlateCount>()
        profile.plates
            .map { it.copy(num = it.num / sides) }
            .filter { it.num > 0 && it.weight.value > 0 }
            .sortedByDescending { it.weight.to(native).value }
            .forEach { plate ->
                val w = plate.weight.to(native).value
                val fit = minOf(plate.num, ((remainingPerSide + EPS) / w).toInt())
                if (fit > 0) {
                    loaded += PlateCount(plate.weight, fit)
                    remainingPerSide -= fit * w
                }
            }

        val perSideTotal = loaded.sumOf { it.weight.to(native).value * it.num }
        return PlateBreakdown(loaded, Weight(bar + perSideTotal * sides, native).to(shown), target)
    }

    /**
     * A prescribed weight in another unit, made loadable: 45 lb → 20.41 kg is useless on a bar, so snap to what the
     * gym can actually load (or, with no equipment info, to a 2.5 kg / 5 lb step). Zero (bodyweight) stays zero.
     */
    fun convert(w: Weight, to: WeightUnit, profile: LoadingProfile?): Weight {
        if (w.unit == to || w.value <= 0.0) return if (w.unit == to) w else Weight(0.0, to)
        val raw = w.to(to)
        if (profile != null) return breakdown(raw, profile).achieved
        val step = if (to == WeightUnit.KG) 2.5 else 5.0
        return Weight(kotlin.math.round(raw.value / step) * step, to)
    }

    /** Next loadable weight above/below [current], used by the +/- steppers. */
    fun step(current: Weight, profile: LoadingProfile?, rounding: Double, up: Boolean): Weight {
        val delta = if (up) rounding else -rounding
        val raw = Weight((current.value + delta).coerceAtLeast(0.0), current.unit)
        if (profile == null) return raw
        val loadable = breakdown(raw, profile).achieved
        // If the inventory can't express the step, keep walking until it changes, at most 20 tries.
        var probe = raw
        repeat(20) {
            val achieved = breakdown(probe, profile).achieved
            if (abs((achieved - current).value) > EPS) return achieved
            probe = Weight((probe.value + delta).coerceAtLeast(0.0), current.unit)
        }
        return loadable
    }

    private const val EPS = 1e-6
}
