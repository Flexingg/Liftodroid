package app.liftodroid.domain

enum class RestSource(val key: String) { PROGRAM("program"), CUSTOM("custom") }
enum class RestAlert(val key: String) { SOUND("sound"), VIBRATE("vibrate"), SILENT("silent") }

/** Settings → Rest timer. */
data class RestPrefs(
    /** PROGRAM: use the rest Liftosaur sends for each set (falling back to [defaultSec] or [warmupDefaultSec]). CUSTOM: always [defaultSec] / [warmupDefaultSec]. */
    val source: RestSource = RestSource.PROGRAM,
    val defaultSec: Int = 120,
    val warmupDefaultSec: Int = 90,
    /** Start the countdown as soon as a set is logged. Off: a "Start rest" button on the card does it. */
    val autoStart: Boolean = true,
    val alert: RestAlert = RestAlert.SOUND,
    /** 3-2-1 vibration ticks before the end. */
    val countdownTicks: Boolean = true,
) {
    /** How long to rest after a set whose program rest is [programSec]. */
    fun restFor(programSec: Int?, isWarmup: Boolean = false): Int {
        val fallback = if (isWarmup) warmupDefaultSec else defaultSec
        return when (source) {
            RestSource.PROGRAM -> if (programSec != null && programSec >= 0) programSec else fallback
            RestSource.CUSTOM -> fallback
        }
    }

    /** What logging a set should start right away, or null when auto-start is off or rest is 0. */
    fun autoRestFor(programSec: Int?, isWarmup: Boolean = false): Int? {
        if (!autoStart) return null
        return restFor(programSec, isWarmup).takeIf { it > 0 }
    }

    companion object {
        val CHOICES = listOf(60, 90, 120, 150, 180, 240, 300)
    }
}
