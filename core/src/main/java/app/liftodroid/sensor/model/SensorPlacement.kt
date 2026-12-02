package app.liftodroid.sensor.model

/**
 * Body location or limb where a motion sensor is mounted.
 */
enum class BodyLocation(
    val id: String,
    val label: String,
    val description: String,
) {
    EARS("ears", "Ears (Head)", "AirPods or Smart Earbuds"),
    WRIST("wrist", "Wrist", "Smartwatch or Wrist Band"),
    ANKLE("ankle", "Ankle", "Ankle Tracker or Foot Pod"),
    BARBELL("barbell", "Barbell / Machine", "Linear Position Tracker / Barbell Sensor");

    companion object {
        fun fromId(id: String?): BodyLocation =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: EARS
    }
}

/**
 * Hardware modality or connection type for a motion sensor.
 */
enum class SensorSourceType(
    val id: String,
    val label: String,
) {
    AIRPODS("airpods", "AirPods (Apple AACP)"),
    PHONE_IMU("phone", "Phone Internal Accelerometer"),
    BLUETOOTH_LE("ble", "Watch on the wrist (Garmin or Wear OS)");

    companion object {
        fun fromId(id: String?): SensorSourceType =
            entries.firstOrNull { it.id.equals(id, ignoreCase = true) } ?: AIRPODS
    }
}

/**
 * Profile of a registered or detected motion sensor.
 */
data class RegisteredSensor(
    val id: String,
    val name: String,
    val type: SensorSourceType,
    val location: BodyLocation,
    val isEnabled: Boolean = true,
)

/**
 * Exercise category rule determining which sensor body locations should be monitored or ignored.
 */
data class ExerciseSensorRule(
    val categoryName: String,
    val keywords: List<String>,
    val allowedLocations: Set<BodyLocation>,
) {
    fun matches(exerciseName: String): Boolean {
        val lower = exerciseName.lowercase()
        return keywords.any { lower.contains(it) }
    }

    companion object {
        val DEFAULT_RULES = listOf(
            ExerciseSensorRule(
                categoryName = "Squats & Leg Press",
                keywords = listOf("squat", "leg press", "hack squat", "front squat", "goblet", "lunge"),
                allowedLocations = setOf(BodyLocation.EARS, BodyLocation.ANKLE),
            ),
            ExerciseSensorRule(
                categoryName = "Presses & Upper Push",
                keywords = listOf("bench", "overhead press", "ohp", "push press", "incline", "shoulder press"),
                allowedLocations = setOf(BodyLocation.WRIST, BodyLocation.BARBELL),
            ),
            ExerciseSensorRule(
                categoryName = "Deadlifts & Hinges",
                keywords = listOf("deadlift", "rdl", "good morning", "hip hinge", "snatch", "clean"),
                allowedLocations = setOf(BodyLocation.EARS, BodyLocation.BARBELL, BodyLocation.WRIST),
            ),
            ExerciseSensorRule(
                categoryName = "Pulls & Dips",
                keywords = listOf("pull-up", "chin-up", "lat pull", "dip", "row"),
                allowedLocations = setOf(BodyLocation.EARS, BodyLocation.WRIST),
            ),
            ExerciseSensorRule(
                categoryName = "Arm Isolation",
                keywords = listOf("curl", "tricep", "extension", "pushdown", "lateral raise"),
                allowedLocations = setOf(BodyLocation.WRIST),
            ),
        )

        /**
         * Resolves the allowed sensor locations for a specific exercise name.
         * If no specific category matches, all sensor locations are allowed by default.
         */
        fun allowedLocationsFor(exerciseName: String, customRules: List<ExerciseSensorRule> = DEFAULT_RULES): Set<BodyLocation> {
            val matchingRule = customRules.firstOrNull { it.matches(exerciseName) }
            return matchingRule?.allowedLocations ?: BodyLocation.entries.toSet()
        }
    }
}
