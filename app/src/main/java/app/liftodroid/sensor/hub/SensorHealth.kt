package app.liftodroid.sensor.hub

import app.liftodroid.sensor.model.CountSensor
import app.liftodroid.sensor.model.GestureSensor

/** A device paired with the phone, as far as the sensor screens care. */
data class PairedDevice(val address: String, val name: String, val isAudio: Boolean, val connected: Boolean) {
    /** Earbuds or headphones: by Bluetooth class, or by a name like "AirPods", "Buds", "Beats". */
    val looksLikeEarbuds: Boolean
        get() = isAudio || EARBUD_WORDS.any { name.lowercase().contains(it) }

    val looksLikeAirPods: Boolean get() = name.lowercase().contains("airpod")

    private companion object {
        val EARBUD_WORDS = listOf("airpod", "pods", "buds", "beats", "earbud", "headphone")
    }
}

object HeadDevices {
    /** The paired devices that could be the head sensor, AirPods and connected ones first. */
    fun candidates(paired: List<PairedDevice>): List<PairedDevice> =
        paired.filter { it.looksLikeEarbuds }
            .sortedWith(compareByDescending<PairedDevice> { it.looksLikeAirPods }.thenByDescending { it.connected }.thenBy { it.name.lowercase() })

    /**
     * The earbuds to stream head motion from: the ones the lifter chose if they're still paired; otherwise connected
     * AirPods, any AirPods, connected earbuds, any earbuds. Null when nothing paired looks like earbuds.
     */
    fun pick(paired: List<PairedDevice>, preferred: String?): PairedDevice? {
        paired.firstOrNull { it.address == preferred }?.let { return it }
        val c = candidates(paired)
        return c.firstOrNull { it.looksLikeAirPods && it.connected }
            ?: c.firstOrNull { it.looksLikeAirPods }
            ?: c.firstOrNull { it.connected }
            ?: c.firstOrNull()
    }
}

enum class WatchLink { NONE_SAVED, DISCONNECTED, CONNECTING, CONNECTED, ERROR }

/** One-tap fixes the sensor screen can offer. */
enum class SensorFix(val label: String) {
    TURN_ON_BLUETOOTH("Turn on"),
    ALLOW_BLUETOOTH("Allow"),
    TURN_ON_TRACKING("Turn on"),
    PAIR_EARBUDS("Pair"),
    CHOOSE_EARBUDS("Choose"),
    CONNECT_EARBUDS("Connect"),
    FIND_WATCH("Find watch"),
    RECONNECT_WATCH("Reconnect"),
}

/** One line of the "not picking up?" checklist. [fix] is null when it's fine, or nothing in the app can fix it. */
data class SensorCheck(val title: String, val ok: Boolean, val detail: String, val fix: SensorFix? = null)

data class SensorSnapshot(
    val bluetoothOn: Boolean,
    val permission: Boolean,
    val trackingOn: Boolean,
    /** The earbuds the head sensor will use (chosen or found), if any. */
    val head: PairedDevice?,
    val headCandidates: Int,
    val headChosen: Boolean,
    val watch: WatchLink,
    val watchName: String?,
    val watchError: String? = null,
    val gestures: GestureSensor = GestureSensor.HEAD,
    val counting: CountSensor = CountSensor.AUTO,
)

/** Works out, in order, what stands between the lifter and a working sensor, and what to tap to fix it. */
object SensorHealth {
    fun checklist(s: SensorSnapshot): List<SensorCheck> = buildList {
        add(SensorCheck("Bluetooth", s.bluetoothOn, if (s.bluetoothOn) "On." else "Bluetooth is off, so no sensor can connect.", SensorFix.TURN_ON_BLUETOOTH.takeUnless { s.bluetoothOn }))
        add(
            SensorCheck(
                "Bluetooth permission", s.permission,
                if (s.permission) "Allowed." else "LiftoDroid needs \"Nearby devices\" permission to talk to your AirPods and watch.",
                SensorFix.ALLOW_BLUETOOTH.takeUnless { s.permission },
            ),
        )
        add(
            SensorCheck(
                "Motion tracking", s.trackingOn,
                if (s.trackingOn) "On: sensors connect when a workout starts." else "Rep counting with sensors is switched off.",
                SensorFix.TURN_ON_TRACKING.takeUnless { s.trackingOn },
            ),
        )
        val wantHead = s.gestures != GestureSensor.WRIST || s.counting != CountSensor.WRIST
        val wantWatch = s.gestures != GestureSensor.HEAD || s.counting == CountSensor.WRIST
        if (wantHead || s.head != null) add(headCheck(s, required = wantHead && s.watch != WatchLink.CONNECTED))
        if (wantWatch || s.watch != WatchLink.NONE_SAVED) add(watchCheck(s))
    }

    private fun headCheck(s: SensorSnapshot, required: Boolean): SensorCheck {
        val h = s.head
        return when {
            h == null && s.headCandidates == 0 -> SensorCheck(
                "AirPods", !required,
                "No earbuds are paired with this phone. Pair them in Bluetooth settings (AirPods: open the case, hold the button on the back until the light flashes white).",
                SensorFix.PAIR_EARBUDS,
            )
            h == null -> SensorCheck("AirPods", false, "Choose which paired earbuds to use.", SensorFix.CHOOSE_EARBUDS)
            !h.connected -> SensorCheck(
                "AirPods", false,
                "${h.name} ${if (s.headChosen) "(your choice)" else "(found)"} is paired but not connected. Put them in your ears, or connect them in Bluetooth settings.",
                SensorFix.CONNECT_EARBUDS,
            )
            else -> SensorCheck("AirPods", true, "${h.name} is connected." + if (!h.looksLikeAirPods) " Head motion only streams from AirPods with motion sensors (3rd gen, Pro, Max)." else "")
        }
    }

    private fun watchCheck(s: SensorSnapshot): SensorCheck {
        val name = s.watchName ?: "your watch"
        return when (s.watch) {
            WatchLink.NONE_SAVED -> SensorCheck("Garmin watch", false, "No watch set up yet. Find it nearby to connect.", SensorFix.FIND_WATCH)
            WatchLink.CONNECTED -> SensorCheck("Garmin watch", true, "$name is connected.")
            WatchLink.CONNECTING -> SensorCheck("Garmin watch", false, "Connecting to $name…")
            WatchLink.DISCONNECTED -> SensorCheck(
                "Garmin watch", false,
                "$name isn't connected. Keep it close and awake; if Garmin Connect is syncing, let it finish.",
                SensorFix.RECONNECT_WATCH,
            )
            WatchLink.ERROR -> SensorCheck(
                "Garmin watch", false,
                "${s.watchError ?: "The connection failed."} Try reconnecting; if it keeps failing, find the watch again.",
                SensorFix.RECONNECT_WATCH,
            )
        }
    }

    /** A sentence about what the chosen roles need that isn't there. Null when they're covered. */
    fun roleWarning(s: SensorSnapshot): String? {
        val watchSet = s.watch != WatchLink.NONE_SAVED
        return when {
            s.gestures == GestureSensor.WRIST && !watchSet -> "Gestures are set to the watch, but no watch is set up."
            s.counting == CountSensor.WRIST && !watchSet -> "Reps are set to count on the watch, but no watch is set up."
            s.gestures == GestureSensor.HEAD && s.head == null -> "Gestures are set to the AirPods, but no earbuds are paired."
            s.counting == CountSensor.HEAD && s.head == null -> "Reps are set to count on the AirPods, but no earbuds are paired."
            else -> null
        }
    }
}
