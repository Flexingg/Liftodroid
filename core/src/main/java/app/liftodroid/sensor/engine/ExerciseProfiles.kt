package app.liftodroid.sensor.engine

import app.liftodroid.sensor.model.SensorSourceType

/**
 * Where to start with an exercise before anything has been learned about it: which sensor is likely to move, which
 * signal on it, and which way a rep begins. These are first guesses only. The learner ([RepLearner]) overrides all
 * three, per exercise, from the sets you log.
 *
 * @param keywords lower-case fragments of exercise names this profile covers.
 * @param prefer the sensor that moves most on this kind of lift.
 * @param headAxis the signal to listen to on a head-worn sensor.
 * @param wristAxis the signal to listen to on a wrist-worn sensor.
 * @param firstDir -1 if a rep starts by going down (squat, bench), +1 if it starts by going up (deadlift, press),
 *   0 when it can't be said.
 * @param minActiveMs a rep moves for at least this long; anything quicker is a twitch or a step.
 */
data class ExerciseProfile(
    val name: String,
    val keywords: List<String>,
    val prefer: SensorSourceType,
    val headAxis: MotionAxis = MotionAxis.VERTICAL,
    val wristAxis: MotionAxis = MotionAxis.VERTICAL,
    val firstDir: Int = 0,
    val minActiveMs: Long = 450L,
) {
    fun axisFor(source: SensorSourceType): MotionAxis = if (source == SensorSourceType.AIRPODS) headAxis else wristAxis

    /** The first-guess signal, given which sensors are sending. */
    fun defaultChannel(live: Set<SensorSourceType>, pin: SensorSourceType? = null): ChannelId {
        val source = when {
            pin != null && pin in live -> pin
            prefer in live -> prefer
            live.isNotEmpty() -> live.first()
            else -> pin ?: prefer
        }
        return ChannelId(source, axisFor(source))
    }

    /** Which way a rep starts on [id]. Up and down only mean something on the vertical signal. */
    fun firstDirFor(id: ChannelId): Int = if (id.axis == MotionAxis.VERTICAL) firstDir else 0

    companion object {
        private val HEAD = SensorSourceType.AIRPODS
        private val WRIST = SensorSourceType.BLUETOOTH_LE

        /** Seated leg machines: neither the head nor the wrist travels much. Listen to whatever moves. */
        val LEG_MACHINE = ExerciseProfile(
            "Leg machine", listOf("leg press", "leg extension", "leg curl", "hamstring curl", "calf", "adductor", "abductor"),
            prefer = HEAD,
        )
        val SQUAT = ExerciseProfile(
            "Squat", listOf("squat", "lunge", "step-up", "step up", "goblet", "pistol"),
            prefer = HEAD, firstDir = -1, minActiveMs = 700L,
        )
        /** Hinges that start at the top: the head tips forward and comes back. */
        val HINGE_FROM_TOP = ExerciseProfile(
            "Hinge", listOf("romanian", "rdl", "good morning", "stiff", "back extension", "hyperextension"),
            prefer = HEAD, headAxis = MotionAxis.PITCH, firstDir = -1, minActiveMs = 700L,
        )
        val DEADLIFT = ExerciseProfile(
            "Deadlift", listOf("deadlift", "clean", "snatch", "hip thrust", "kettlebell swing", "pull-through"),
            prefer = HEAD, headAxis = MotionAxis.PITCH, firstDir = 1, minActiveMs = 600L,
        )
        /** Hanging from a bar: the hands stay put and the head travels. */
        val PULL_UP = ExerciseProfile(
            "Pull-up", listOf("pull-up", "pull up", "pullup", "chin-up", "chin up", "chinup", "muscle-up", "muscle up", "leg raise"),
            prefer = HEAD, firstDir = 1,
        )
        val DIP = ExerciseProfile("Dip", listOf("dip", "push-up", "push up", "pushup"), prefer = HEAD, firstDir = -1)
        val BENCH = ExerciseProfile(
            "Bench press", listOf("bench", "chest press", "floor press", "incline", "decline", "fly", "flye", "pec deck"),
            prefer = WRIST, firstDir = -1,
        )
        val PULLDOWN = ExerciseProfile("Pulldown", listOf("pulldown", "pull-down", "lat pull", "pushdown", "push-down"), prefer = WRIST, firstDir = -1)
        val OVERHEAD = ExerciseProfile(
            "Overhead press", listOf("overhead", "ohp", "shoulder press", "push press", "military", "arnold", "press", "jerk", "thruster"),
            prefer = WRIST, firstDir = 1,
        )
        val ROW = ExerciseProfile("Row", listOf("row", "face pull", "shrug", "upright"), prefer = WRIST, firstDir = 1)
        val ARM = ExerciseProfile(
            "Arm isolation", listOf("curl", "tricep", "extension", "raise", "kickback", "skull", "pullover"),
            prefer = WRIST, firstDir = 1,
        )
        val GENERIC = ExerciseProfile("Generic", emptyList(), prefer = HEAD)

        /** Most specific first: "leg press" is not a press, "Romanian deadlift" not a deadlift, "incline curl" not a bench. */
        private val ORDER = listOf(LEG_MACHINE, HINGE_FROM_TOP, DEADLIFT, SQUAT, PULL_UP, PULLDOWN, DIP, ARM, BENCH, ROW, OVERHEAD)

        fun forExercise(exerciseName: String): ExerciseProfile {
            val lower = exerciseName.lowercase()
            return ORDER.firstOrNull { p -> p.keywords.any { lower.contains(it) } } ?: GENERIC
        }
    }
}

/** How big a movement must be to count as a rep, as the lifter sets it. */
enum class RepSensitivity(val key: String, val label: String, val strictness: Float) {
    STRICT("strict", "Strict", 1.3f),
    NORMAL("normal", "Normal", 1.0f),
    LENIENT("lenient", "Lenient", 0.75f);

    companion object {
        fun fromKey(k: String?) = entries.firstOrNull { it.key == k } ?: NORMAL
    }
}
