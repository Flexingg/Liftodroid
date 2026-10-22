package app.liftodroid.domain

/** The three launcher icons. Each has a matching splash animation; [alias] is its launcher entry in the manifest. */
enum class AppIcon(val key: String, val label: String, val blurb: String, val alias: String) {
    PLATE("plate", "Plate", "An iron plate. Splash: a drop ripples out and the plate spins into place.", ".IconPlate"),
    LIFT("lift", "Lift", "A barbell over a rising line. Splash: the bar loads up and presses.", ".IconLift"),
    FLOW("flow", "Flow", "The luminous rest ring. Splash: a comet sweeps round and blooms.", ".IconFlow");

    companion object {
        fun fromKey(key: String?): AppIcon = entries.firstOrNull { it.key == key } ?: PLATE
    }
}
