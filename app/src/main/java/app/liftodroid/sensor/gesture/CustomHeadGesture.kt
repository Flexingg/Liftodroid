package app.liftodroid.sensor.gesture

import app.liftodroid.sensor.engine.DynamicTimeWarping
import app.liftodroid.sensor.model.HeadMotionSample
import app.liftodroid.session.HeadphoneAction
import kotlinx.serialization.Serializable
import java.util.UUID
import kotlin.math.abs

/**
 * 6-channel gesture signature containing resampled, normalized curves and dynamic spans.
 */
data class GestureTemplateData(
    val pitchSeries: List<Float>,
    val yawSeries: List<Float>,
    val rollSeries: List<Float>,
    val accelXSeries: List<Float>,
    val accelYSeries: List<Float>,
    val accelZSeries: List<Float>,
    val pitchSpan: Float,
    val yawSpan: Float,
    val rollSpan: Float,
    val accelXSpan: Float,
    val accelYSpan: Float,
    val accelZSpan: Float,
    val durationMs: Long,
)

/**
 * A user-defined gesture template recorded from motion sensors (AirPods head motion or Garmin wrist motion).
 */
@Serializable
data class CustomHeadGesture(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val actionKey: String = HeadphoneAction.LOG_SET.key,
    val pitchSeries: List<Float> = emptyList(),
    val yawSeries: List<Float> = emptyList(),
    val rollSeries: List<Float> = emptyList(),
    val accelXSeries: List<Float> = emptyList(),
    val accelYSeries: List<Float> = emptyList(),
    val accelZSeries: List<Float> = emptyList(),
    val pitchSpan: Float = 0f,
    val yawSpan: Float = 0f,
    val rollSpan: Float = 0f,
    val accelXSpan: Float = 0f,
    val accelYSpan: Float = 0f,
    val accelZSpan: Float = 0f,
    val durationMs: Long = 1000L,
    val threshold: Float = 0.50f,
    val isEnabled: Boolean = true,
) {
    val action: HeadphoneAction get() = HeadphoneAction.fromKey(actionKey)

    companion object {
        const val TEMPLATE_LENGTH = 32

        /**
         * Normalizes a recorded list of raw motion samples into a 6-channel gesture signature.
         * Automatically trims leading and trailing stillness so the template captures the actual
         * gesture stroke without being diluted by stationary periods.
         */
        fun extractTemplate(
            samples: List<HeadMotionSample>,
            trimStillness: Boolean = true,
        ): GestureTemplateData {
            if (samples.isEmpty()) {
                val flat = List(TEMPLATE_LENGTH) { 0f }
                return GestureTemplateData(
                    pitchSeries = flat, yawSeries = flat, rollSeries = flat,
                    accelXSeries = flat, accelYSeries = flat, accelZSeries = flat,
                    pitchSpan = 0f, yawSpan = 0f, rollSpan = 0f,
                    accelXSpan = 0f, accelYSpan = 0f, accelZSpan = 0f,
                    durationMs = 0L
                )
            }

            var strokeSamples = samples
            if (trimStillness && samples.size >= 8) {
                val p0 = samples.first().pitchDeg
                val y0 = samples.first().yawDeg
                val r0 = samples.first().rollDeg
                val ax0 = samples.first().accelX
                val ay0 = samples.first().accelY
                val az0 = samples.first().accelZ

                fun energy(s: HeadMotionSample): Float {
                    val angleDev = (abs(s.pitchDeg - p0) + abs(s.yawDeg - y0) + abs(s.rollDeg - r0)) / 10f
                    val accelDev = (abs(s.accelX - ax0) + abs(s.accelY - ay0) + abs(s.accelZ - az0)) / 0.20f
                    return angleDev + accelDev
                }

                val maxEnergy = samples.maxOf { energy(it) }
                if (maxEnergy >= 1.0f) {
                    val threshold = maxOf(0.40f, maxEnergy * 0.18f)
                    val startIdx = samples.indexOfFirst { energy(it) >= threshold }.coerceAtLeast(0)
                    val endIdx = samples.indexOfLast { energy(it) >= threshold }.coerceAtLeast(startIdx)

                    val startTime = samples[startIdx].timestampMs - 120L
                    val endTime = samples[endIdx].timestampMs + 120L
                    val trimmed = samples.filter { it.timestampMs in startTime..endTime }
                    if (trimmed.size >= 6) {
                        strokeSamples = trimmed
                    }
                }
            }

            val duration = (strokeSamples.last().timestampMs - strokeSamples.first().timestampMs).coerceAtLeast(300L)

            val basePitch = strokeSamples.first().pitchDeg
            val baseYaw = strokeSamples.first().yawDeg
            val baseRoll = strokeSamples.first().rollDeg
            val baseAx = strokeSamples.first().accelX
            val baseAy = strokeSamples.first().accelY
            val baseAz = strokeSamples.first().accelZ

            val rawPitch = FloatArray(strokeSamples.size) { strokeSamples[it].pitchDeg - basePitch }
            val rawYaw = FloatArray(strokeSamples.size) { strokeSamples[it].yawDeg - baseYaw }
            val rawRoll = FloatArray(strokeSamples.size) { strokeSamples[it].rollDeg - baseRoll }
            val rawAx = FloatArray(strokeSamples.size) { strokeSamples[it].accelX - baseAx }
            val rawAy = FloatArray(strokeSamples.size) { strokeSamples[it].accelY - baseAy }
            val rawAz = FloatArray(strokeSamples.size) { strokeSamples[it].accelZ - baseAz }

            val pSpan = (rawPitch.maxOrNull() ?: 0f) - (rawPitch.minOrNull() ?: 0f)
            val ySpan = (rawYaw.maxOrNull() ?: 0f) - (rawYaw.minOrNull() ?: 0f)
            val rSpan = (rawRoll.maxOrNull() ?: 0f) - (rawRoll.minOrNull() ?: 0f)
            val axSpan = (rawAx.maxOrNull() ?: 0f) - (rawAx.minOrNull() ?: 0f)
            val aySpan = (rawAy.maxOrNull() ?: 0f) - (rawAy.minOrNull() ?: 0f)
            val azSpan = (rawAz.maxOrNull() ?: 0f) - (rawAz.minOrNull() ?: 0f)

            fun resampleAndNormalize(raw: FloatArray, span: Float, minSpan: Float): List<Float> {
                val resampled = DynamicTimeWarping.resample(raw, TEMPLATE_LENGTH)
                return if (span >= minSpan) {
                    DynamicTimeWarping.zNormalize(resampled).toList()
                } else {
                    List(TEMPLATE_LENGTH) { 0f }
                }
            }

            val normPitch = resampleAndNormalize(rawPitch, pSpan, 4f)
            val normYaw = resampleAndNormalize(rawYaw, ySpan, 4f)
            val normRoll = resampleAndNormalize(rawRoll, rSpan, 4f)
            val normAx = resampleAndNormalize(rawAx, axSpan, 0.08f)
            val normAy = resampleAndNormalize(rawAy, aySpan, 0.08f)
            val normAz = resampleAndNormalize(rawAz, azSpan, 0.08f)

            return GestureTemplateData(
                pitchSeries = normPitch,
                yawSeries = normYaw,
                rollSeries = normRoll,
                accelXSeries = normAx,
                accelYSeries = normAy,
                accelZSeries = normAz,
                pitchSpan = pSpan,
                yawSpan = ySpan,
                rollSpan = rSpan,
                accelXSpan = axSpan,
                accelYSpan = aySpan,
                accelZSpan = azSpan,
                durationMs = duration
            )
        }
    }
}

/**
 * Real-time detector that compares sliding motion windows against user-defined gesture templates.
 */
class CustomGestureDetector(
    var gestures: List<CustomHeadGesture> = emptyList(),
    var cooldownMs: Long = 1200L,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val buffer = ArrayDeque<HeadMotionSample>()
    private var lastFireMs = Long.MIN_VALUE / 2
    private var lastEvaluatedMs = 0L

    fun reset() {
        buffer.clear()
        lastFireMs = Long.MIN_VALUE / 2
        lastEvaluatedMs = 0L
    }

    /**
     * Ingests a new sample. Returns the matched gesture if recognized, null otherwise.
     */
    fun process(sample: HeadMotionSample): CustomHeadGesture? {
        val t = sample.timestampMs
        buffer.addLast(sample)

        // Keep 2.5 seconds of motion history
        while (buffer.isNotEmpty() && buffer.first().timestampMs < t - 2500L) {
            buffer.removeFirst()
        }

        if (t - lastFireMs < cooldownMs) return null
        val activeGestures = gestures.filter { it.isEnabled }
        if (activeGestures.isEmpty()) return null

        // Evaluate every 100ms to conserve CPU
        if (t - lastEvaluatedMs < 100L) return null
        lastEvaluatedMs = t

        if (buffer.size < 8) return null

        for (g in activeGestures) {
            // Test candidate window sizes matching the gesture's expected duration
            val baseDur = if (g.durationMs in 300L..2200L) g.durationMs else 1000L
            val testDurations = listOf(
                (baseDur * 0.80f).toLong(),
                baseDur,
                (baseDur * 1.25f).toLong()
            )

            for (winMs in testDurations) {
                val window = buffer.filter { it.timestampMs >= t - winMs }
                if (window.size < 6) continue

                // 1. Stillness & Dynamic Range Guard:
                val cXSpan = window.maxOf { it.accelX } - window.minOf { it.accelX }
                val cYSpan = window.maxOf { it.accelY } - window.minOf { it.accelY }
                val cZSpan = window.maxOf { it.accelZ } - window.minOf { it.accelZ }
                val cPitchSpan = window.maxOf { it.pitchDeg } - window.minOf { it.pitchDeg }
                val cRollSpan = window.maxOf { it.rollDeg } - window.minOf { it.rollDeg }
                val cYawSpan = window.maxOf { it.yawDeg } - window.minOf { it.yawDeg }

                // If candidate window has practically no motion, stillness rejects immediately
                val totalCandMotion = cXSpan + cYSpan + cZSpan + (cPitchSpan + cRollSpan + cYawSpan) / 50f
                if (totalCandMotion < 0.20f) continue

                // Check amplitude consistency on major active axes
                if (g.accelXSpan > 0.30f && cXSpan < g.accelXSpan * 0.35f) continue
                if (g.accelYSpan > 0.30f && cYSpan < g.accelYSpan * 0.35f) continue
                if (g.accelZSpan > 0.30f && cZSpan < g.accelZSpan * 0.35f) continue
                if (g.pitchSpan > 12f && cPitchSpan < g.pitchSpan * 0.35f) continue
                if (g.rollSpan > 12f && cRollSpan < g.rollSpan * 0.35f) continue
                if (g.yawSpan > 12f && cYawSpan < g.yawSpan * 0.35f) continue

                // 2. Extract Candidate Template without trimming (sliding window already isolated the duration)
                val cand = CustomHeadGesture.extractTemplate(window, trimStillness = false)

                // 3. Match each channel separately:
                val dists = mutableListOf<Float>()

                fun checkChannel(candSeries: List<Float>, templSeries: List<Float>, templSpan: Float, minSpan: Float) {
                    if (templSpan >= minSpan && templSeries.isNotEmpty()) {
                        val d = DynamicTimeWarping.computeDistance(candSeries.toFloatArray(), templSeries.toFloatArray())
                        dists.add(d)
                    }
                }

                checkChannel(cand.pitchSeries, g.pitchSeries, g.pitchSpan, 6f)
                checkChannel(cand.yawSeries, g.yawSeries, g.yawSpan, 6f)
                checkChannel(cand.rollSeries, g.rollSeries, g.rollSpan, 6f)
                checkChannel(cand.accelXSeries, g.accelXSeries, g.accelXSpan, 0.15f)
                checkChannel(cand.accelYSeries, g.accelYSeries, g.accelYSpan, 0.15f)
                checkChannel(cand.accelZSeries, g.accelZSeries, g.accelZSpan, 0.15f)

                // If template had no active channels recorded with spans, use legacy fallback
                if (dists.isEmpty()) {
                    val dPitch = DynamicTimeWarping.computeDistance(cand.pitchSeries.toFloatArray(), g.pitchSeries.toFloatArray())
                    val dRoll = DynamicTimeWarping.computeDistance(cand.rollSeries.toFloatArray(), g.rollSeries.toFloatArray())
                    val dYaw = if (g.yawSeries.any { it != 0f }) DynamicTimeWarping.computeDistance(cand.yawSeries.toFloatArray(), g.yawSeries.toFloatArray()) else 0f
                    val activeLegacy = listOfNotNull(
                        if (g.pitchSeries.any { it != 0f }) dPitch else null,
                        if (g.yawSeries.any { it != 0f }) dYaw else null,
                        if (g.rollSeries.any { it != 0f }) dRoll else null
                    )
                    if (activeLegacy.isNotEmpty() && activeLegacy.average() < g.threshold) {
                        lastFireMs = t
                        buffer.clear()
                        return g
                    }
                    continue
                }

                val avgDist = dists.average().toFloat()
                val maxDist = dists.maxOrNull() ?: 1f

                // Strict criteria:
                // 1) Average distance across all active axes must be below threshold
                // 2) No active axis can have a bad mismatch (maxDist guard)
                if (avgDist < g.threshold && maxDist < g.threshold * 1.45f) {
                    lastFireMs = t
                    buffer.clear()
                    return g
                }
            }
        }

        return null
    }
}
