package app.liftodroid.data

import app.liftodroid.data.remote.HomeAssistantClient
import app.liftodroid.domain.LoadingProfile
import app.liftodroid.domain.Weight
import app.liftodroid.domain.barbell.BarbellDecision
import app.liftodroid.domain.barbell.BarbellPolicy
import app.liftodroid.domain.barbell.BarbellReading
import app.liftodroid.domain.barbell.BarbellSetContext
import app.liftodroid.domain.barbell.BarbellSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/** What the set card shows about the camera. [choice] is the lifter's answer to an [BarbellDecision.Ask]. */
data class BarbellUi(
    val decision: BarbellDecision = BarbellDecision.Off,
    val setId: String? = null,
    val choice: Choice? = null,
    val imageUrl: String? = null,
    /** Home Assistant couldn't be reached (shown small; the set still logs as planned). */
    val offline: Boolean = false,
) {
    enum class Choice { USE_CAMERA, KEEP_PLANNED }
}

/**
 * Hands-free barbell weight. While a barbell set is on the card, arms the Home Assistant barbell camera with the set
 * (planned weight, bar and plates from Liftosaur's equipment) and polls its reading every couple of seconds; nothing
 * runs between workouts or on other lifts. [BarbellPolicy] decides what the reading means for this set; logging asks
 * [weightFor] which weight to use, the same way it asks the rep tracker for counted reps.
 */
class BarbellCamera(
    private val ha: HomeAssistantClient,
    private val settings: Flow<Pair<BarbellSettings, String>>,
    private val scope: CoroutineScope,
    private val now: () -> Long = System::currentTimeMillis,
    private val pollMs: Long = 2_000,
) {
    private val _ui = MutableStateFlow(BarbellUi())
    val ui: StateFlow<BarbellUi> = _ui.asStateFlow()

    private val lock = Mutex()
    private var ctx: BarbellSetContext? = null
    private var reading: BarbellReading? = null
    private var job: Job? = null
    private var lastArmMs = 0L
    private var armedFor: String? = null
    /** When the last set was logged: plates loaded after it belong to the next set. */
    private var lastLoggedMs = 0L

    private var lastFrameMsForImage: Long? = null
    private var cachedImageUrl: String? = null

    /**
     * The set on the card, or null (no workout, resting, not a barbell lift). Call on every change; it's cheap when
     * nothing changed.
     */
    fun setContext(setId: String?, exercise: String?, planned: Weight?, profile: LoadingProfile?, isBarbell: Boolean) {
        scope.launch {
            var shouldDisarm = false
            lock.withLock {
                val next = if (setId != null && exercise != null && isBarbell) {
                    BarbellSetContext(setId, exercise, planned, profile, notBeforeMs = lastLoggedMs)
                } else null
                if (next?.setId == ctx?.setId && next?.planned == ctx?.planned) return@withLock
                if (next?.setId != ctx?.setId) _ui.value = _ui.value.copy(choice = null)
                ctx = next
                if (next == null) {
                    job?.cancel(); job = null
                    shouldDisarm = armedFor != null
                    armedFor = null
                    publishUi(settings.first().first, offline = false)
                } else if (job?.isActive != true) {
                    job = scope.launch { loop() }
                }
            }
            if (shouldDisarm) runCatching { ha.publish(TOPIC_DISARM, "") }
        }
    }

    /** A set was just logged: readings from before now describe its bar, not the next one's. */
    fun onSetLogged() {
        lastLoggedMs = now()
    }

    /** The weight to log for [setId] instead of the planned one, or null to log as planned. */
    fun weightFor(setId: String): Weight? {
        val u = _ui.value
        if (u.setId != setId) return null
        return when (val d = u.decision) {
            is BarbellDecision.AutoApply -> d.weight.takeIf { u.choice != BarbellUi.Choice.KEEP_PLANNED }
            is BarbellDecision.Ask -> d.weight.takeIf { u.choice == BarbellUi.Choice.USE_CAMERA }
            else -> null
        }
    }

    fun choose(c: BarbellUi.Choice) {
        _ui.value = _ui.value.copy(choice = c)
    }

    /** Ask the camera to look now (the "Read now" button, or after the lifter re-racks). */
    fun readNow() = scope.launch { runCatching { ha.publish(TOPIC_DETECT, "") } }

    private suspend fun loop() {
        var failStreak = 0
        while (scope.isActive) {
            val c = lock.withLock { ctx } ?: return
            val (s, entity) = settings.first()
            var offline = false
            if (s.enabled) {
                try {
                    if (armedFor != c.setId || now() - lastArmMs > REARM_MS) arm(c)
                    val state = ha.state(entity)
                    val parsed = state?.let { BarbellReading.fromHaState(it, cachedImageUrl) }
                    if (parsed != null && (parsed.frameMs != lastFrameMsForImage || cachedImageUrl == null)) {
                        cachedImageUrl = imagePathFor(entity)
                        lastFrameMsForImage = parsed.frameMs
                    }
                    reading = parsed?.copy(imagePath = cachedImageUrl)
                    failStreak = 0
                } catch (e: Exception) {
                    if (e is kotlinx.coroutines.CancellationException) throw e
                    offline = true
                    failStreak = (failStreak + 1).coerceAtMost(4)
                }
            }
            lock.withLock { publishUi(s, offline) }
            val waitMs = if (offline && failStreak >= 2) pollMs * 3 else pollMs
            delay(waitMs)
        }
    }

    private suspend fun imagePathFor(sensor: String): String? {
        // The annotated frame lives on the image entity next to the weight sensor.
        val image = "image." + sensor.substringAfter('.').removeSuffix("_weight") + "_last_reading"
        val pic = runCatching { (ha.state(image)?.get("attributes") as? JsonObject)?.get("entity_picture") as? JsonPrimitive }.getOrNull()
        return pic?.contentOrNull?.let { ha.absolute(it) }
    }

    private suspend fun arm(c: BarbellSetContext) {
        val p = c.profile
        val unit = p?.unit ?: c.planned?.unit
        val body = buildJsonObject {
            put("set_id", c.setId)
            put("exercise", c.exercise)
            put("ttl_s", (ARM_TTL_MS / 1000).toInt())
            if (unit != null) put("unit", unit.suffix)
            c.planned?.takeIf { it.value > 0 }?.let { w -> put("expected", if (unit != null) w.to(unit).value else w.value) }
            if (p != null && !p.isFixed) {
                put("bar", p.bar.to(p.unit).value)
                putJsonArray("plates") {
                    p.plates.forEach { pc -> addJsonObject { put("weight", pc.weight.to(p.unit).value); put("count", pc.num) } }
                }
            }
        }
        ha.publish(TOPIC_ARM, body.toString())
        armedFor = c.setId
        lastArmMs = now()
    }

    private fun publishUi(s: BarbellSettings, offline: Boolean) {
        val c = ctx
        val d = BarbellPolicy.decide(reading, c, now(), s)
        val next = _ui.value.copy(decision = d, setId = c?.setId, imageUrl = reading?.imagePath, offline = offline)
        if (next != _ui.value) _ui.value = next
    }

    companion object {
        const val TOPIC_ARM = "liftodroid/barbell/cmd/arm"
        const val TOPIC_DISARM = "liftodroid/barbell/cmd/disarm"
        const val TOPIC_DETECT = "liftodroid/barbell/cmd/detect"
        /** The worker disarms itself after this, so a phone that goes away never leaves the camera streaming. */
        const val ARM_TTL_MS = 20 * 60_000L
        private const val REARM_MS = 10 * 60_000L
    }
}
