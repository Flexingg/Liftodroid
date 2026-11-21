package app.liftodroid.domain

import app.liftodroid.domain.barbell.BarbellDecision
import app.liftodroid.domain.barbell.BarbellPolicy
import app.liftodroid.domain.barbell.BarbellReading
import app.liftodroid.domain.barbell.BarbellSetContext
import app.liftodroid.domain.barbell.BarbellSettings
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BarbellPolicyTest {
    /** Published by the Home Assistant worker itself (homeassistant/liftodroid_barbell), on a synthetic frame. */
    private val fixture: JsonObject =
        Json.parseToJsonElement(javaClass.classLoader!!.getResource("barbell_state.json")!!.readText()).jsonObject

    private val lb = WeightUnit.LB
    private fun w(v: Double, u: WeightUnit = lb) = Weight(v, u)
    private val gym = LoadingProfile(
        bar = w(45.0), multiplier = 2,
        plates = listOf(45.0 to 6, 25.0 to 2, 10.0 to 2, 5.0 to 2, 2.5 to 2).map { (p, n) -> PlateCount(w(p), n) },
    )
    private val frameMs = 1_700_000_100_500L
    private fun ctx(planned: Double? = 225.0, notBefore: Long = frameMs - 60_000) =
        BarbellSetContext("set-7", "Squat", planned?.let { w(it) }, gym, notBefore)
    private val on = BarbellSettings(enabled = true, autoApplyConfidence = 0.8, ttlSec = 180)
    private val now = frameMs + 5_000

    private fun reading(change: (JsonObject) -> JsonObject = { it }): BarbellReading {
        val attrs = fixture["attributes"]!!.jsonObject
        return BarbellReading.fromHaState(JsonObject(fixture + ("attributes" to change(attrs))))!!
    }

    private fun JsonObject.with(vararg kv: Pair<String, Any?>): JsonObject = JsonObject(this + kv.associate { (k, v) ->
        k to when (v) {
            null -> kotlinx.serialization.json.JsonNull
            is Number -> JsonPrimitive(v)
            is Boolean -> JsonPrimitive(v)
            is String -> JsonPrimitive(v)
            else -> error("unsupported")
        }
    })

    @Test fun `parses what the worker publishes`() {
        val r = reading()
        assertEquals(w(245.0), r.weight)
        assertEquals(0.937, r.confidence, 1e-9)
        assertEquals(listOf(45.0, 45.0, 10.0), r.perSide)
        assertEquals(frameMs, r.frameMs)
        assertEquals(1_700_000_098_000L, r.lastMotionMs)
        assertEquals("set-7", r.setId)
        assertEquals("ok", r.status)
        assertTrue(!r.needsConfirmation)
    }

    @Test fun `a state that isn't the barbell camera's is not a weight`() {
        val other = buildJsonObject { put("state", "21.5"); put("attributes", buildJsonObject { put("unit_of_measurement", "°C") }) }
        assertNull(BarbellReading.fromHaState(other))
    }

    @Test fun `sure and different is applied by itself`() {
        val d = BarbellPolicy.decide(reading(), ctx(), now, on)
        assertTrue(d.toString(), d is BarbellDecision.AutoApply)
        assertEquals(w(245.0), (d as BarbellDecision.AutoApply).weight)
        assertEquals(w(225.0), d.planned)
    }

    @Test fun `seeing the plan is a quiet agreement`() {
        val d = BarbellPolicy.decide(reading { it.with("detected_weight" to 225.0) }, ctx(), now, on)
        assertTrue(d is BarbellDecision.Agrees)
    }

    @Test fun `the plan in kilos agrees with the bar in pounds`() {
        val d = BarbellPolicy.decide(reading(), ctx(planned = null).copy(planned = w(245.0).to(WeightUnit.KG)), now, on)
        assertTrue(d.toString(), d is BarbellDecision.Agrees)
    }

    @Test fun `not sure enough asks`() {
        val d = BarbellPolicy.decide(reading { it.with("confidence" to 0.62) }, ctx(), now, on)
        assertTrue(d is BarbellDecision.Ask)
        assertEquals("Not sure (62%)", (d as BarbellDecision.Ask).why)
    }

    @Test fun `always-ask never applies by itself`() {
        assertTrue(BarbellPolicy.decide(reading(), ctx(), now, on.copy(autoApplyConfidence = null)) is BarbellDecision.Ask)
    }

    @Test fun `uneven sides ask, whatever the confidence`() {
        val d = BarbellPolicy.decide(reading { it.with("symmetric" to false, "needs_confirmation" to true) }, ctx(), now, on)
        assertTrue(d is BarbellDecision.Ask)
        assertTrue((d as BarbellDecision.Ask).why.contains("sides", ignoreCase = true))
    }

    @Test fun `a weight your plates can't make asks`() {
        val d = BarbellPolicy.decide(reading { it.with("detected_weight" to 237.5) }, ctx(), now, on)
        assertEquals("Your plates can't make 237.5 lb", (d as BarbellDecision.Ask).why)
    }

    @Test fun `the worker asking for confirmation is respected`() {
        val d = BarbellPolicy.decide(reading { it.with("needs_confirmation" to true) }, ctx(), now, on)
        assertTrue(d is BarbellDecision.Ask)
    }

    @Test fun `stale readings are never used`() {
        // From before the last set was logged: that was the last set's bar.
        assertTrue(BarbellPolicy.decide(reading(), ctx(notBefore = frameMs + 1), now, on) is BarbellDecision.Watching)
        // Older than the time-to-live.
        assertTrue(BarbellPolicy.decide(reading(), ctx(), frameMs + 181_000, on) is BarbellDecision.Watching)
        // The bar moved after the frame was taken: a new look is coming.
        assertTrue(BarbellPolicy.decide(reading { it.with("last_motion_ts" to 1_700_000_101.0) }, ctx(), now, on) is BarbellDecision.Watching)
        assertTrue(BarbellPolicy.decide(null, ctx(), now, on) is BarbellDecision.Watching)
    }

    @Test fun `unreadable is shown, not guessed`() {
        val d = BarbellPolicy.decide(reading { it.with("detected_weight" to null, "status" to "no_evidence") }, ctx(), now, on)
        assertTrue(d is BarbellDecision.Unreadable)
    }

    @Test fun `off when disabled or not a barbell set`() {
        assertEquals(BarbellDecision.Off, BarbellPolicy.decide(reading(), ctx(), now, on.copy(enabled = false)))
        assertEquals(BarbellDecision.Off, BarbellPolicy.decide(reading(), null, now, on))
    }
}
