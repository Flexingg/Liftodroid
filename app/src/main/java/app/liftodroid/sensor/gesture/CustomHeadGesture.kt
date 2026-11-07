package app.liftodroid.sensor.gesture

import app.liftodroid.sensor.engine.DynamicTimeWarping
import app.liftodroid.sensor.model.HeadMotionSample
import app.liftodroid.session.HeadphoneAction
import kotlinx.serialization.Serializable
import java.util.UUID
import kotlin.math.abs

/**
 * A user-defined head gesture template recorded from motion sensors.
 */
@Serializable
data class CustomHeadGesture(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val actionKey: String = HeadphoneAction.LOG_SET.key,
    val pitchSeries: List<Float>,
    val yawSeries: List<Float>,
    val rollSeries: List<Float> = emptyList(),
    val threshold: Float = 0.60f,
    val isEnabled: Boolean = true,
) {
    val action: HeadphoneAction get() = HeadphoneAction.fromKey(actionKey)

    companion object {
        const val TEMPLATE_LENGTH = 32

        /**
         * Normalizes a recorded list of raw motion samples into a 32-sample gesture signature.
         */
        fun extractTemplate(samples: List<HeadMotionSample>): Triple<List<Float>, List<Float>, List<Float>> {
            if (samples.isEmpty()) {
                val flat = List(TEMPLATE_LENGTH) { 0f }
                return Triple(flat, flat, flat)
            }

            // Calculate angle deltas from baseline (first sample)
            val basePitch = samples.first().pitchDeg
            val baseYaw = samples.first().yawDeg
            val baseRoll = samples.first().rollDeg

            val rawPitch = FloatArray(samples.size) { samples[it].pitchDeg - basePitch }
            val rawYaw = FloatArray(samples.size) { samples[it].yawDeg - baseYaw }
            val rawRoll = FloatArray(samples.size) { samples[it].rollDeg - baseRoll }

            val resampledPitch = DynamicTimeWarping.resample(rawPitch, TEMPLATE_LENGTH)
            val resampledYaw = DynamicTimeWarping.resample(rawYaw, TEMPLATE_LENGTH)
            val resampledRoll = DynamicTimeWarping.resample(rawRoll, TEMPLATE_LENGTH)

            val normPitch = DynamicTimeWarping.zNormalize(resampledPitch).toList()
            val normYaw = DynamicTimeWarping.zNormalize(resampledYaw).toList()
            val normRoll = DynamicTimeWarping.zNormalize(resampledRoll).toList()

            return Triple(normPitch, normYaw, normRoll)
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

        // Keep 1.8 seconds of motion history
        while (buffer.isNotEmpty() && buffer.first().timestampMs < t - 1800L) {
            buffer.removeFirst()
        }

        if (t - lastFireMs < cooldownMs) return null
        if (gestures.isEmpty()) return null

        // Evaluate every 120ms to conserve CPU
        if (t - lastEvaluatedMs < 120L) return null
        lastEvaluatedMs = t

        if (buffer.size < 12) return null

        // Try candidate windows (e.g. 0.8s, 1.2s, 1.5s)
        val candidateWindows = listOf(800L, 1200L, 1500L)
        val activeGestures = gestures.filter { it.isEnabled }
        if (activeGestures.isEmpty()) return null

        for (windowMs in candidateWindows) {
            val windowSamples = buffer.filter { it.timestampMs >= t - windowMs }
            if (windowSamples.size < 8) continue

            // Check if there was noticeable angular movement in this window
            val maxPitch = windowSamples.maxOf { it.pitchDeg }
            val minPitch = windowSamples.minOf { it.pitchDeg }
            val maxYaw = windowSamples.maxOf { it.yawDeg }
            val minYaw = windowSamples.minOf { it.yawDeg }
            val maxRoll = windowSamples.maxOf { it.rollDeg }
            val minRoll = windowSamples.minOf { it.rollDeg }

            val totalSwing = (maxPitch - minPitch) + (maxYaw - minYaw) + (maxRoll - minRoll)
            if (totalSwing < 10f) continue // Too stationary to be a deliberate gesture

            val (pPitch, pYaw, pRoll) = CustomHeadGesture.extractTemplate(windowSamples)
            val pPitchArr = pPitch.toFloatArray()
            val pYawArr = pYaw.toFloatArray()
            val pRollArr = pRoll.toFloatArray()

            for (g in activeGestures) {
                val gPitchArr = g.pitchSeries.toFloatArray()
                val gYawArr = g.yawSeries.toFloatArray()
                val gRollArr = g.rollSeries.toFloatArray()

                val dPitch = DynamicTimeWarping.computeDistance(pPitchArr, gPitchArr)
                val dYaw = DynamicTimeWarping.computeDistance(pYawArr, gYawArr)
                val dRoll = if (gRollArr.isNotEmpty() && pRollArr.isNotEmpty()) {
                    DynamicTimeWarping.computeDistance(pRollArr, gRollArr)
                } else {
                    0f
                }

                // Weighted multi-axis DTW score
                val totalDist = 0.45f * dPitch + 0.45f * dYaw + 0.10f * dRoll
                if (totalDist < g.threshold) {
                    lastFireMs = t
                    buffer.clear()
                    return g
                }
            }
        }

        return null
    }
}
