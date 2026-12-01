package app.liftodroid.sensor.model

/**
 * Which sensor listens for the start and stop gestures. On the head a nod is pitch and a shake is yaw; on the wrist
 * a nod is a flick of the hand (pitch) and a shake is a twist of the forearm (roll).
 */
enum class GestureSensor(val key: String, val label: String, val sources: Set<SensorSourceType>) {
    HEAD("head", "AirPods", setOf(SensorSourceType.AIRPODS)),
    WRIST("wrist", "Watch", setOf(SensorSourceType.BLUETOOTH_LE)),
    EITHER("either", "Either", setOf(SensorSourceType.AIRPODS, SensorSourceType.BLUETOOTH_LE));

    fun listensTo(source: SensorSourceType): Boolean = source in sources

    companion object {
        fun fromKey(k: String?) = entries.firstOrNull { it.key == k } ?: HEAD
    }
}

/**
 * Which sensor counts reps. [AUTO] lets the counter choose per lift (and learn from logged sets); the others hold
 * every lift to one sensor unless that lift was pinned to the other by hand.
 */
enum class CountSensor(val key: String, val label: String, val source: SensorSourceType?) {
    AUTO("auto", "Auto", null),
    HEAD("head", "AirPods", SensorSourceType.AIRPODS),
    WRIST("wrist", "Watch", SensorSourceType.BLUETOOTH_LE);

    companion object {
        fun fromKey(k: String?) = entries.firstOrNull { it.key == k } ?: AUTO
    }
}
