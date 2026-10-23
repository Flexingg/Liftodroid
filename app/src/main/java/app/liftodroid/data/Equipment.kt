package app.liftodroid.data

import app.liftodroid.data.remote.EquipmentDto
import app.liftodroid.domain.LoadingProfile
import app.liftodroid.domain.PlateCount
import app.liftodroid.domain.Weight
import app.liftodroid.domain.WeightUnit
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** A run of loadable weights: `from` to `to` in steps of `step` (a dumbbell rack, a cable stack). */
data class WeightRange(val from: Double, val to: Double, val step: Double) {
    fun values(): List<Double> {
        if (step <= 0 || to < from) return listOf(from)
        val n = ((to - from) / step + 1e-6).toInt().coerceAtMost(500)
        return (0..n).map { from + it * step }
    }
}

/**
 * The part of an equipment's `setup` this app edits. Plate-loaded kit (barbell, EZ bar, trap bar, Smith, custom) is
 * [Plates]; dumbbells, kettlebells and weight stacks are [Ranges]; electric and band setups are [Other] and left
 * alone. All numbers are in [unit], exactly as Liftosaur stores them.
 */
sealed interface EquipmentSetup {
    val unit: WeightUnit

    /** [plates]: weight → how many you own in total, across all [sides]. */
    data class Plates(override val unit: WeightUnit, val base: Double, val sides: Int, val plates: List<Pair<Double, Int>>) : EquipmentSetup

    /** [type] "fixed" or "stack". [base] is weight always lifted with a stack; [values] are single extra weights. */
    data class Ranges(override val unit: WeightUnit, val type: String, val ranges: List<WeightRange>, val values: List<Double>, val base: Double?) : EquipmentSetup

    data class Other(override val unit: WeightUnit, val type: String) : EquipmentSetup
}

object Equipment {

    /**
     * What this equipment loads like. `setup` is what Liftosaur itself rounds with, so it wins; the older flat fields
     * are the fallback for accounts or kit that don't have one.
     */
    fun read(dto: EquipmentDto, fallbackUnit: WeightUnit): EquipmentSetup {
        dto.setup?.let { parseSetup(it) }?.let { return it }
        val plateWeights = dto.plates.mapNotNull { Weight.parse(it.weight) }
        val unit = dto.unit?.let(WeightUnit::fromSuffix)
            ?: plateWeights.groupingBy { it.unit }.eachCount().maxByOrNull { it.value }?.key
            ?: fallbackUnit
        if (dto.isFixed) {
            val fixed = dto.fixed.mapNotNull(Weight::parse).map { it.to(unit).value }
            return EquipmentSetup.Ranges(unit, "fixed", emptyList(), fixed, null)
        }
        val bar = Weight.parse(if (unit == WeightUnit.KG) dto.bar?.kg else dto.bar?.lb)?.to(unit)?.value
            ?: Weight.parse(dto.bar?.kg ?: dto.bar?.lb)?.to(unit)?.value ?: 0.0
        return EquipmentSetup.Plates(
            unit, bar, dto.multiplier,
            dto.plates.mapNotNull { p -> Weight.parse(p.weight)?.let { it.to(unit).value to p.num } },
        )
    }

    fun parseSetup(s: JsonObject): EquipmentSetup? {
        val unit = WeightUnit.fromSuffix(s.str("unit") ?: return null) ?: return null
        return when (val type = s.str("type")) {
            "plates" -> EquipmentSetup.Plates(
                unit, s.num("base") ?: 0.0, s.int("sides") ?: 2,
                (s["plates"] as? JsonArray).orEmpty().mapNotNull { p ->
                    val o = p as? JsonObject ?: return@mapNotNull null
                    val w = o.num("weight") ?: return@mapNotNull null
                    w to (o.int("num") ?: 0)
                },
            )
            "fixed", "stack" -> EquipmentSetup.Ranges(
                unit, type, ranges(s["ranges"]),
                (s["values"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.doubleOrNull },
                s.num("base"),
            )
            "electric" -> {
                val min = s.num("min") ?: 0.0
                EquipmentSetup.Ranges(unit, "electric", listOf(WeightRange(min, s.num("max") ?: min, s.num("step") ?: 1.0)), emptyList(), null)
            }
            null -> null
            else -> EquipmentSetup.Other(unit, type)
        }
    }

    /** Plate math for this equipment. Null when it isn't something you load to a weight (bands). */
    fun profile(setup: EquipmentSetup): LoadingProfile? = when (setup) {
        is EquipmentSetup.Plates -> LoadingProfile(
            bar = Weight(setup.base, setup.unit),
            multiplier = setup.sides.coerceIn(1, 10),
            plates = setup.plates.filter { it.first > 0 && it.second > 0 }.map { (w, n) -> PlateCount(Weight(w, setup.unit), n) },
            unit = setup.unit,
        )
        is EquipmentSetup.Ranges -> {
            val base = if (setup.type == "stack") setup.base ?: 0.0 else 0.0
            val all = (setup.ranges.flatMap { it.values() } + setup.values).map { it + base }.distinct().sorted()
            if (all.isEmpty()) null
            else LoadingProfile(Weight(0.0, setup.unit), 1, emptyList(), isFixed = true, fixed = all.map { Weight(it, setup.unit) }, unit = setup.unit)
        }
        is EquipmentSetup.Other -> null
    }

    /**
     * The `setup` to send back: [original] with only the fields this app edits replaced, so anything it doesn't know
     * about (horns, warm-up plates, pull ratio, rounding…) survives.
     */
    fun toSetupJson(edit: EquipmentSetup, original: JsonObject?): JsonObject = buildJsonObject {
        val keep = original.orEmpty()
        val replaced = when (edit) {
            is EquipmentSetup.Plates -> setOf("type", "unit", "base", "sides", "plates")
            is EquipmentSetup.Ranges -> setOf("type", "unit", "ranges", "values", "base", "min", "max", "step")
            is EquipmentSetup.Other -> emptySet()
        }
        keep.forEach { (k, v) -> if (k !in replaced) put(k, v) }
        when (edit) {
            is EquipmentSetup.Plates -> {
                put("type", "plates"); put("unit", edit.unit.suffix); put("base", edit.base); put("sides", edit.sides)
                put("plates", buildJsonArray {
                    edit.plates.filter { it.first > 0 }.sortedByDescending { it.first }.forEach { (w, n) ->
                        add(buildJsonObject { put("weight", w); put("num", n) })
                    }
                })
            }
            is EquipmentSetup.Ranges -> if (edit.type == "electric") {
                val r = edit.ranges.firstOrNull() ?: WeightRange(0.0, 0.0, 1.0)
                put("type", "electric"); put("unit", edit.unit.suffix); put("min", r.from); put("max", r.to); put("step", r.step)
            } else {
                put("type", edit.type); put("unit", edit.unit.suffix)
                put("ranges", buildJsonArray { edit.ranges.forEach { r -> add(buildJsonObject { put("from", r.from); put("to", r.to); put("step", r.step) }) } })
                put("values", buildJsonArray { edit.values.sorted().forEach { add(JsonPrimitive(it)) } })
                if (edit.type == "stack") edit.base?.let { put("base", it) }
            }
            is EquipmentSetup.Other -> keep.forEach { (k, v) -> put(k, v) }
        }
    }

    /** One line for a list: "Bar 20 kg · 2 sides · 25, 20, 15, 10, 5, 2.5, 1.25". */
    fun summary(setup: EquipmentSetup): String = when (setup) {
        is EquipmentSetup.Plates -> listOf(
            "Bar ${Weight.formatNumber(setup.base)} ${setup.unit.suffix}",
            if (setup.sides == 2) null else "${setup.sides} ${if (setup.sides == 1) "side" else "sides"}",
            setup.plates.filter { it.second > 0 }.sortedByDescending { it.first }.joinToString(", ") { Weight.formatNumber(it.first) }.ifEmpty { "no plates" },
        ).filterNotNull().joinToString(" · ")
        is EquipmentSetup.Ranges -> {
            val all = (setup.ranges.flatMap { it.values() } + setup.values)
            if (all.isEmpty()) "No weights set" else "${Weight.formatNumber(all.min())}–${Weight.formatNumber(all.max())} ${setup.unit.suffix} · ${all.distinct().size} weights"
        }
        is EquipmentSetup.Other -> "${setup.type.replaceFirstChar(Char::uppercase)}: edit in Liftosaur"
    }

    private fun ranges(e: JsonElement?): List<WeightRange> = (e as? JsonArray).orEmpty().mapNotNull { r ->
        val o = r as? JsonObject ?: return@mapNotNull null
        WeightRange(o.num("from") ?: return@mapNotNull null, o.num("to") ?: return@mapNotNull null, o.num("step") ?: 1.0)
    }

    private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.num(k: String) = (this[k] as? JsonPrimitive)?.doubleOrNull
    private fun JsonObject.int(k: String) = (this[k] as? JsonPrimitive)?.intOrNull ?: num(k)?.toInt()
    private fun JsonObject?.orEmpty() = this ?: JsonObject(emptyMap())
}
