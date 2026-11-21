package app.liftodroid.domain.barbell

import app.liftodroid.domain.LoadingProfile
import app.liftodroid.domain.PlateCalculator
import app.liftodroid.domain.Weight
import app.liftodroid.domain.WeightUnit
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.math.abs

/** One denomination the camera read on a plate. */
data class OcrMatch(val weight: Double, val score: Double, val text: String)

/**
 * What the Home Assistant barbell camera last read (`sensor.barbell_camera_weight` and its attributes). Times are
 * epoch milliseconds. [imagePath] is the annotated frame's path on Home Assistant (with its access token).
 */
data class BarbellReading(
    val weight: Weight?,
    val confidence: Double,
    val perSide: List<Double>,
    val perSideB: List<Double>?,
    val symmetric: Boolean?,
    val ocr: List<OcrMatch>,
    val needsConfirmation: Boolean,
    val status: String,
    val reasons: List<String>,
    val frameMs: Long?,
    val lastMotionMs: Long?,
    val setId: String?,
    val imagePath: String? = null,
) {
    companion object {
        /**
         * Parses a `GET /api/states/<entity>` body. Null when it isn't a barbell camera state at all (no
         * `unit` / `confidence` attributes): a wrong entity id must read as "not set up", not as a weight.
         */
        fun fromHaState(state: JsonObject, imagePath: String? = null): BarbellReading? {
            val a = state["attributes"] as? JsonObject ?: return null
            val unit = when (a.str("unit")?.lowercase()) {
                "lb" -> WeightUnit.LB
                "kg" -> WeightUnit.KG
                else -> return null
            }
            val confidence = a.num("confidence") ?: return null
            fun plates(key: String) = (a[key] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.doubleOrNull }
            return BarbellReading(
                weight = a.num("detected_weight")?.let { Weight(it, unit) },
                confidence = confidence,
                perSide = plates("per_side_breakdown").orEmpty(),
                perSideB = plates("per_side_b"),
                symmetric = (a["symmetric"] as? JsonPrimitive)?.booleanOrNull,
                ocr = (a["raw_ocr_matches"] as? JsonArray)?.mapNotNull { m ->
                    val o = m as? JsonObject ?: return@mapNotNull null
                    OcrMatch(o.num("weight") ?: return@mapNotNull null, o.num("score") ?: 0.0, o.str("text").orEmpty())
                }.orEmpty(),
                needsConfirmation = (a["needs_confirmation"] as? JsonPrimitive)?.booleanOrNull ?: true,
                status = a.str("status") ?: "unknown",
                reasons = (a["reasons"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty(),
                frameMs = a.num("frame_timestamp")?.let { (it * 1000).toLong() },
                lastMotionMs = a.num("last_motion_ts")?.let { (it * 1000).toLong() },
                setId = (a["context"] as? JsonObject)?.str("set_id"),
                imagePath = imagePath,
            )
        }

        private fun JsonObject.str(k: String): String? = (this[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull
        private fun JsonObject.num(k: String): Double? = (this[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.doubleOrNull
    }
}

/** The lifter's barbell-camera settings. [autoApplyConfidence] null = always ask, never apply by itself. */
data class BarbellSettings(
    val enabled: Boolean = false,
    val autoApplyConfidence: Double? = 0.8,
    val ttlSec: Int = 180,
)

/** What the set card should do with the camera's reading. */
sealed interface BarbellDecision {
    /** Not a barbell set, or the camera isn't set up. */
    data object Off : BarbellDecision

    /** Waiting for a reading of this set's bar (none yet, stale, or the bar moved since). */
    data class Watching(val why: String) : BarbellDecision

    /** Fresh, but the camera couldn't tell. Logging stays as planned. */
    data class Unreadable(val reading: BarbellReading, val why: String) : BarbellDecision

    /** The camera sees what was planned. */
    data class Agrees(val weight: Weight, val reading: BarbellReading) : BarbellDecision

    /** Sure enough to log the camera's weight without asking. */
    data class AutoApply(val weight: Weight, val planned: Weight?, val reading: BarbellReading) : BarbellDecision

    /** Sees something else and isn't sure (or something's off): one tap to use it, one to keep the plan. */
    data class Ask(val weight: Weight, val planned: Weight?, val reading: BarbellReading, val why: String) : BarbellDecision
}

/** Plain facts about the set on the card, as the camera needs them. */
data class BarbellSetContext(
    val setId: String,
    val exercise: String,
    val planned: Weight?,
    val profile: LoadingProfile?,
    /** Readings from frames before this (ms) belong to an earlier set's loading and are ignored. */
    val notBeforeMs: Long,
)

object BarbellPolicy {
    private const val EPS = 0.01

    fun decide(r: BarbellReading?, ctx: BarbellSetContext?, nowMs: Long, s: BarbellSettings): BarbellDecision {
        if (ctx == null || !s.enabled) return BarbellDecision.Off
        if (r == null || r.frameMs == null) return BarbellDecision.Watching("Waiting for the camera")
        if (r.frameMs < ctx.notBeforeMs) return BarbellDecision.Watching("Waiting for a look at this set's bar")
        if (nowMs - r.frameMs > s.ttlSec * 1000L) return BarbellDecision.Watching("Last look is too old")
        if (r.lastMotionMs != null && r.lastMotionMs > r.frameMs) return BarbellDecision.Watching("Bar moved; looking again")
        val w = r.weight ?: return BarbellDecision.Unreadable(r, r.reasons.firstOrNull() ?: "Couldn't read the bar")

        val planned = ctx.planned?.takeIf { it.value > 0 }
        if (planned != null && abs(planned.to(w.unit).value - w.value) < EPS) return BarbellDecision.Agrees(w, r)

        val loadable = ctx.profile?.let { PlateCalculator.breakdown(w, it).isExact } ?: true
        val threshold = s.autoApplyConfidence
        val why = when {
            r.symmetric == false -> r.reasons.firstOrNull { it.startsWith("Sides") } ?: "The two sides don't match"
            !loadable -> "Your plates can't make ${Weight.formatNumber(w.value)} ${w.unit.suffix}"
            threshold == null -> "Check before logging"
            r.confidence < threshold -> "Not sure (${(r.confidence * 100).toInt()}%)"
            r.needsConfirmation -> r.reasons.firstOrNull() ?: "Check before logging"
            else -> null
        }
        return if (why == null) BarbellDecision.AutoApply(w, planned, r) else BarbellDecision.Ask(w, planned, r, why)
    }
}
