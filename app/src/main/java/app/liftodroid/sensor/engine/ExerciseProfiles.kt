package app.liftodroid.sensor.engine

/**
 * Primary movement axis or sensor modality for tracking an exercise.
 */
enum class PrimaryAxis {
    VERTICAL_ACCELERATION,
    PITCH_ANGLE,
    COMBINED_TRANSLATION,
}

/**
 * Biomechanical constraints and detection parameters for a specific exercise.
 *
 * @param exercisePattern Substrings or regex to match exercise names (e.g. "squat", "deadlift").
 * @param primaryAxis Which motion channel provides the cleanest signal.
 * @param minRepDurationMs Minimum allowable duration for a complete rep (filters out twitches / foot steps).
 * @param maxRepDurationMs Maximum allowable duration before a rep candidate times out.
 * @param minPeakProminence Minimum amplitude threshold required to trigger an inflection point.
 * @param maxYawVariance Maximum permissible lateral head rotation (filters out looking around / nodding).
 * @param defaultConfidenceThreshold Base acceptance score (0.0 to 1.0) before calibrator adaptation.
 */
data class ExerciseProfile(
    val name: String,
    val exercisePattern: List<String>,
    val primaryAxis: PrimaryAxis,
    val minRepDurationMs: Long = 850L,
    val maxRepDurationMs: Long = 5500L,
    val minPeakProminence: Float = 0.25f,
    val maxYawVariance: Float = 25f,
    var dynamicThreshold: Float = 0.65f,
) {
    companion object {
        val SQUAT = ExerciseProfile(
            name = "Squat",
            exercisePattern = listOf("squat", "leg press", "hack squat", "front squat", "goblet"),
            primaryAxis = PrimaryAxis.VERTICAL_ACCELERATION,
            minRepDurationMs = 900L,
            maxRepDurationMs = 5000L,
            minPeakProminence = 0.30f,
            maxYawVariance = 20f,
            dynamicThreshold = 0.65f,
        )

        val HINGE = ExerciseProfile(
            name = "Hinge / Deadlift",
            exercisePattern = listOf("deadlift", "rdl", "good morning", "hip hinge", "snatch"),
            primaryAxis = PrimaryAxis.PITCH_ANGLE,
            minRepDurationMs = 1000L,
            maxRepDurationMs = 6000L,
            minPeakProminence = 0.35f, // corresponds to ~35 deg pitch deflection
            maxYawVariance = 22f,
            dynamicThreshold = 0.60f,
        )

        val PULL_UP = ExerciseProfile(
            name = "Pull-up / Dip",
            exercisePattern = listOf("pull-up", "chin-up", "lat pull", "dip"),
            primaryAxis = PrimaryAxis.COMBINED_TRANSLATION,
            minRepDurationMs = 800L,
            maxRepDurationMs = 4500L,
            minPeakProminence = 0.25f,
            maxYawVariance = 25f,
            dynamicThreshold = 0.65f,
        )

        val PRESS = ExerciseProfile(
            name = "Overhead / Shoulder Press",
            exercisePattern = listOf("press", "ohp", "overhead", "shoulder press", "push press", "bench", "incline"),
            primaryAxis = PrimaryAxis.VERTICAL_ACCELERATION,
            minRepDurationMs = 750L,
            maxRepDurationMs = 5000L,
            minPeakProminence = 0.22f,
            maxYawVariance = 30f,
            dynamicThreshold = 0.60f,
        )

        val ARM_ISOLATION = ExerciseProfile(
            name = "Arm Isolation",
            exercisePattern = listOf("curl", "tricep", "extension", "lateral raise", "pushdown"),
            primaryAxis = PrimaryAxis.VERTICAL_ACCELERATION,
            minRepDurationMs = 700L,
            maxRepDurationMs = 4500L,
            minPeakProminence = 0.20f,
            maxYawVariance = 30f,
            dynamicThreshold = 0.60f,
        )

        val GENERIC_HEAD = ExerciseProfile(
            name = "Generic Motion Tracked",
            exercisePattern = emptyList(),
            primaryAxis = PrimaryAxis.VERTICAL_ACCELERATION,
            minRepDurationMs = 800L,
            maxRepDurationMs = 5500L,
            minPeakProminence = 0.25f,
            maxYawVariance = 30f,
            dynamicThreshold = 0.60f,
        )

        fun forExercise(exerciseName: String): ExerciseProfile {
            val lower = exerciseName.lowercase()
            return when {
                PRESS.exercisePattern.any { lower.contains(it) } -> PRESS.copy()
                ARM_ISOLATION.exercisePattern.any { lower.contains(it) } -> ARM_ISOLATION.copy()
                SQUAT.exercisePattern.any { lower.contains(it) } -> SQUAT.copy()
                HINGE.exercisePattern.any { lower.contains(it) } -> HINGE.copy()
                PULL_UP.exercisePattern.any { lower.contains(it) } -> PULL_UP.copy()
                else -> GENERIC_HEAD.copy()
            }
        }
    }
}
