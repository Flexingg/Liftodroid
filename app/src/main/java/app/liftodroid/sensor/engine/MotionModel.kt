package app.liftodroid.sensor.engine

import app.liftodroid.sensor.model.SensorSourceType
import kotlinx.serialization.Serializable
import kotlin.math.abs

/** What has been learned about one signal on one lift. */
@Serializable
data class ChannelModel(
    /** Typical size of a rep's swing on this signal (the axis' unit); 0 until a set has matched. */
    val amp: Float = 0f,
    /** Typical time from one rep to the next. */
    val periodMs: Float = 0f,
    /** Which way a rep starts on this signal: -1, +1, or 0 for not known yet. */
    val firstDir: Int = 0,
    /** A rep must be at least this share of [amp]. */
    val frac: Float = RepTuning.DEFAULT_FRAC,
    /** How reliably this signal, as it was tuned at the time, has counted what you logged, 0..1 (recent sets weigh more). */
    val score: Float = 0f,
    /** Sets this signal's settings were learned from (those it could be made to agree with). */
    val sets: Int = 0,
)

/** One logged set: what the counter said, and what you said. */
@Serializable
data class SetOutcome(
    val atMs: Long,
    val detected: Int,
    val confirmed: Int,
    /** [ChannelId.key] of the signal that did the counting. */
    val channel: String,
)

/**
 * Everything learned about counting one exercise: which sensor and signal to listen to, how big and how fast your
 * reps are on it, and how the counter has been doing.
 */
@Serializable
data class ExerciseMotionModel(
    /** The exercise name as the program spells it. */
    val name: String,
    val channels: Map<String, ChannelModel> = emptyMap(),
    /** [ChannelId.key] of the signal the counter uses, once one has earned it. */
    val active: String? = null,
    /** [SensorSourceType.id] if you chose the sensor yourself: learning then stays on that sensor. */
    val pinnedSource: String? = null,
    val history: List<SetOutcome> = emptyList(),
    val totalSets: Int = 0,
) {
    val activeChannel: ChannelId? get() = ChannelId.fromKey(active)
    val pinned: SensorSourceType? get() = SensorSourceType.entries.firstOrNull { it.id == pinnedSource }

    /** Share of the last few sets counted exactly right, in percent; null before there are three. */
    val accuracyPct: Int?
        get() {
            val recent = history.takeLast(RECENT)
            if (recent.size < 3) return null
            return recent.count { it.detected == it.confirmed } * 100 / recent.size
        }

    /** Average miss over the last few sets, in reps. */
    val meanError: Float
        get() {
            val recent = history.takeLast(RECENT)
            if (recent.isEmpty()) return 0f
            return recent.sumOf { abs(it.detected - it.confirmed) }.toFloat() / recent.size
        }

    val stage: LearnStage
        get() = when {
            totalSets == 0 -> LearnStage.NEW
            totalSets < 3 || accuracyPct == null -> LearnStage.LEARNING
            accuracyPct!! >= 80 -> LearnStage.TUNED
            else -> LearnStage.LEARNING
        }

    companion object {
        const val RECENT = 10
        const val KEEP = 30
        fun key(exercise: String) = exercise.lowercase().trim()
    }
}

enum class LearnStage(val label: String) {
    NEW("Not trained yet"),
    LEARNING("Learning"),
    TUNED("Tuned"),
}

/** The turning points of one set, per signal and per stretch of counting. */
typealias SetRecording = Map<ChannelId, List<List<TurningPoint>>>

data class LearnResult(
    val model: ExerciseMotionModel,
    /** One line for the lifter. */
    val message: String,
    /** The signal now in charge. */
    val channel: ChannelId?,
    /** True when the counter's settings changed (as opposed to being confirmed). */
    val retuned: Boolean,
)

/**
 * Learns from the reps you actually logged.
 *
 * Every signal of every sensor is recorded during a set as a handful of turning points. When the set is logged, the
 * learner does two things with each signal. It checks whether the signal, as it was set up going in, would have
 * counted what you logged: that is its reliability, and the most reliable signal does the counting next time. And it
 * replays the signal with other settings (which way a rep starts, how big it must be) to find the nearest ones that
 * do count the set right, and keeps those along with your typical rep size and rhythm. So the counter moves to the
 * wrist for curls and to the head's tilt for hinges without being told, and tightens up as sets go by.
 */
object RepLearner {
    /** How far, and in what steps, the size a rep must reach is searched either side of the current setting. */
    private const val FRAC_STEP = 0.05f
    private const val FRAC_MIN = 0.20f
    private const val FRAC_MAX = 0.85f
    private const val SCORE_GAIN = 0.25f
    /** A new signal must be this much better before it takes over: no flapping between two that are close. */
    private const val SWITCH_MARGIN = 0.08f
    private const val FIT_BONUS = 0.04f

    private class Fit(val dir: Int, val frac: Float, val reps: List<RepSpan>, val cost: Float)

    fun learn(
        model: ExerciseMotionModel,
        recording: SetRecording,
        used: ChannelId?,
        detected: Int,
        confirmed: Int,
        strictness: Float,
        defaultDir: (ChannelId) -> Int,
        nowMs: Long,
    ): LearnResult {
        val pin = model.pinned
        val channels = HashMap(model.channels)
        val fits = HashMap<ChannelId, Fit>()

        for ((id, segments) in recording) {
            if (segments.all { it.size < 3 }) continue
            val cm = channels[id.key] ?: ChannelModel(firstDir = defaultDir(id))
            val curDir = if (cm.firstDir != 0) cm.firstDir else defaultDir(id)

            // Reliability is earned by prediction, not by hindsight: would this signal, set up as it was before
            // this set, have counted it right? (Almost any signal can be made to fit one set after the fact.)
            val predicted = RepMath.detect(segments, id.axis, RepTuning(curDir, cm.frac, cm.amp.takeIf { it > 0f }, strictness))
            val credit = when (abs(predicted.size - confirmed)) {
                0 -> 0.6f + 0.4f * RepMath.regularity(predicted)
                1 -> 0.2f
                else -> 0f
            }
            val score = cm.score * (1f - SCORE_GAIN) + SCORE_GAIN * credit

            val fit = bestFit(segments, id.axis, cm, curDir, confirmed, strictness)
            channels[id.key] = if (fit != null) {
                fits[id] = fit
                val amp = RepMath.median(fit.reps.map { it.amp })
                val period = RepMath.period(fit.reps)
                cm.copy(
                    amp = if (cm.amp <= 0f) amp else 0.7f * cm.amp + 0.3f * amp,
                    periodMs = if (cm.periodMs <= 0f || period <= 0f) maxOf(cm.periodMs, period) else 0.7f * cm.periodMs + 0.3f * period,
                    firstDir = fit.dir,
                    frac = fit.frac,
                    score = score,
                    sets = cm.sets + 1,
                )
            } else {
                cm.copy(score = score)
            }
        }

        // The signal that counted and can't be made to fit: lean it the right way for next time.
        var nudged = false
        if (used != null && used !in fits && detected != confirmed) {
            channels[used.key]?.let { cm ->
                val step = if (detected < confirmed) -0.07f else 0.07f
                channels[used.key] = cm.copy(frac = (cm.frac + step).coerceIn(FRAC_MIN, FRAC_MAX))
                nudged = true
            }
        }

        // The most reliable signal counts next time. One that can at least be made to fit this set beats one that
        // can't, when neither has a record yet.
        val current = model.activeChannel ?: used
        val eligible = channels.keys.mapNotNull(ChannelId::fromKey).filter { pin == null || it.source == pin }
        fun rank(id: ChannelId) = (channels[id.key]?.score ?: 0f) + (if (id == current) SWITCH_MARGIN else 0f) + (if (id in fits) FIT_BONUS else 0f)
        val best = eligible.maxByOrNull(::rank)
        val next = best?.takeIf { rank(it) > (if (it == current) SWITCH_MARGIN else 0f) } ?: model.activeChannel

        val outcome = SetOutcome(nowMs, detected, confirmed, (used ?: next)?.key.orEmpty())
        val updated = model.copy(
            channels = channels,
            active = next?.key,
            history = (model.history + outcome).takeLast(ExerciseMotionModel.KEEP),
            totalSets = model.totalSets + 1,
        )

        val switched = next != null && used != null && next != used
        val usedFit = used?.let { fits[it] }
        val message = when {
            detected == confirmed && usedFit != null -> "Counted all $confirmed. ${trained(updated)}"
            detected == confirmed -> "Counted all $confirmed."
            switched && next in fits -> "Counted $detected, you did $confirmed. Switching to ${describe(next!!)}, which saw all $confirmed."
            usedFit != null -> "Counted $detected, you did $confirmed. Retuned: the same set now counts $confirmed."
            nudged -> "Counted $detected, you did $confirmed. Made the counter ${if (detected < confirmed) "more forgiving" else "stricter"} for this lift."
            else -> "Counted $detected, you did $confirmed. Noted."
        }
        return LearnResult(updated, message, next, retuned = detected != confirmed || switched)
    }

    /** The settings closest to the current ones under which this signal counts exactly [confirmed]. */
    private fun bestFit(
        segments: List<List<TurningPoint>>,
        axis: MotionAxis,
        cm: ChannelModel,
        curDir: Int,
        confirmed: Int,
        strictness: Float,
    ): Fit? {
        val learned = cm.amp.takeIf { it > 0f }
        val dirs = if (curDir != 0) intArrayOf(curDir, -curDir) else intArrayOf(-1, 1)
        // The current setting first, then outwards from it: the smallest change that explains the set wins.
        val fracs = buildList {
            add(cm.frac)
            var k = 1
            while (cm.frac - k * FRAC_STEP >= FRAC_MIN - 1e-4f || cm.frac + k * FRAC_STEP <= FRAC_MAX + 1e-4f) {
                if (cm.frac + k * FRAC_STEP <= FRAC_MAX + 1e-4f) add(cm.frac + k * FRAC_STEP)
                if (cm.frac - k * FRAC_STEP >= FRAC_MIN - 1e-4f) add(cm.frac - k * FRAC_STEP)
                k++
            }
        }
        var best: Fit? = null
        for (dir in dirs) for (frac in fracs) {
            val reps = RepMath.detect(segments, axis, RepTuning(dir, frac, learned, strictness))
            if (reps.size != confirmed) continue
            val cost = (if (dir != curDir && curDir != 0) 1f else 0f) + abs(frac - cm.frac)
            if (best == null || cost < best.cost) best = Fit(dir, frac, reps, cost)
        }
        return best
    }

    private fun trained(m: ExerciseMotionModel): String = when (m.stage) {
        LearnStage.TUNED -> "Tuned on ${m.totalSets} sets."
        else -> if (m.totalSets == 1) "First set learned." else "${m.totalSets} sets learned."
    }

    fun describe(id: ChannelId): String = "${sourceWord(id.source)} ${id.axis.label}"

    fun sourceWord(s: SensorSourceType): String = when (s) {
        SensorSourceType.AIRPODS -> "head"
        SensorSourceType.BLUETOOTH_LE -> "wrist"
        SensorSourceType.PHONE_IMU -> "phone"
    }
}
