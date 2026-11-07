package app.liftodroid.sensor.engine

import kotlin.math.max
import kotlin.math.min

/**
 * Summary of what the online learner adjusted based on user feedback.
 */
data class CalibrationReport(
    val previousThreshold: Float,
    val newThreshold: Float,
    val templateUpdated: Boolean,
    val message: String,
)

/**
 * On-device online learner that adapts rep detection thresholds and personal movement templates
 * based on the discrepancy between detected reps and actual user-confirmed reps.
 */
object OnlineRepCalibrator {

    /**
     * Calibrates the detector's exercise profile using ground-truth reps logged by the user.
     *
     * @param detector The [RepDetector] used during the set.
     * @param confirmedReps The ground-truth rep count entered by the lifter.
     * @return [CalibrationReport] summarizing the adaptation.
     */
    fun calibrate(
        detector: RepDetector,
        confirmedReps: Int,
    ): CalibrationReport {
        val evaluations = detector.evaluations
        val accepted = evaluations.filter { it.isValidRep }
        val rejected = evaluations.filter { !it.isValidRep && it.confidence > 0f }
        val predictedCount = accepted.size
        val profile = detector.profile
        val prevThreshold = profile.dynamicThreshold

        return when {
            // Perfect match: Reinforce!
            predictedCount == confirmedReps -> {
                var templateUpdated = false
                // If the user has no personal template yet, extract the highest confidence rep as the new baseline template
                if (detector.personalTemplate == null && accepted.isNotEmpty()) {
                    val bestRep = accepted.maxByOrNull { it.confidence }
                    if (bestRep != null) {
                        val samples = bestRep.candidate.samples
                        val series = when (profile.primaryAxis) {
                            PrimaryAxis.VERTICAL_ACCELERATION -> samples.map { it.verticalAccel }.toFloatArray()
                            PrimaryAxis.PITCH_ANGLE -> samples.map { it.pitchDeg }.toFloatArray()
                            PrimaryAxis.COMBINED_TRANSLATION -> samples.map { it.verticalAccel }.toFloatArray()
                        }
                        if (series.isNotEmpty()) {
                            val resampled = DynamicTimeWarping.resample(series, 50)
                            detector.personalTemplate = DynamicTimeWarping.zNormalize(resampled)
                            templateUpdated = true
                        }
                    }
                }
                CalibrationReport(
                    previousThreshold = prevThreshold,
                    newThreshold = prevThreshold,
                    templateUpdated = templateUpdated,
                    message = "Prediction matched ground truth ($confirmedReps reps). Model reinforced.",
                )
            }

            // Under-counting (User did more reps than detected)
            predictedCount < confirmedReps -> {
                // Find highest scoring rejected candidate (likely a fatiguing grinder or shallower rep)
                val bestCandidate = rejected.maxByOrNull { it.confidence }
                val newThreshold = if (bestCandidate != null) {
                    max(0.40f, bestCandidate.confidence - 0.02f)
                } else {
                    max(0.40f, prevThreshold - 0.05f)
                }
                profile.dynamicThreshold = newThreshold

                CalibrationReport(
                    previousThreshold = prevThreshold,
                    newThreshold = newThreshold,
                    templateUpdated = false,
                    message = "Detected $predictedCount < $confirmedReps actual. Lowered threshold from $prevThreshold to $newThreshold to capture grinder reps.",
                )
            }

            // Over-counting (Detected more reps than user did)
            else -> {
                // Find lowest scoring accepted candidate (likely bar bounce or walkout noise)
                val weakestAccepted = accepted.minByOrNull { it.confidence }
                val newThreshold = if (weakestAccepted != null) {
                    min(0.90f, weakestAccepted.confidence + 0.02f)
                } else {
                    min(0.90f, prevThreshold + 0.05f)
                }
                profile.dynamicThreshold = newThreshold

                CalibrationReport(
                    previousThreshold = prevThreshold,
                    newThreshold = newThreshold,
                    templateUpdated = false,
                    message = "Detected $predictedCount > $confirmedReps actual. Raised threshold from $prevThreshold to $newThreshold to filter false positives.",
                )
            }
        }
    }
}
