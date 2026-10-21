package app.liftodroid.domain

enum class RestSource(val key: String) { PROGRAM("program"), CUSTOM("custom") }
enum class RestAlert(val key: String) { SOUND("sound"), VIBRATE("vibrate"), SILENT("silent") }

/** Settings → Rest timer. */
data class RestPrefs(
    /** PROGRAM: use the rest Liftosaur sends for each set (falling back to [defaultSec]). CUSTOM: always [defaultSec]. */
    val source: RestSource = RestSource.PROGRAM,
    val defaultSec: Int = 120,
    /** Start the countdown as soon as a set is logged. Off: a "Start rest" button on the card does it. */
    val autoStart: Boolean = true,
    val alert: RestAlert = RestAlert.SOUND,
    /** 3-2-1 vibration ticks before the end. */
    val countdownTicks: Boolean = true,
) {
    /** How long to rest after a set whose program rest is [programSec]. */
    fun restFor(programSec: Int?): Int = when (source) {
        RestSource.PROGRAM -> programSec?.takeIf { it > 0 } ?: defaultSec
        RestSource.CUSTOM -> defaultSec
    }

    /** What logging a set should start right away, or null when auto-start is off. */
    fun autoRestFor(programSec: Int?): Int? = if (autoStart) restFor(programSec) else null

    companion object {
        val CHOICES = listOf(60, 90, 120, 150, 180, 240, 300)
    }
}
