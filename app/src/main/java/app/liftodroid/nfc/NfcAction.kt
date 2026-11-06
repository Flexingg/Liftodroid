package app.liftodroid.nfc

import android.content.Intent
import android.net.Uri
import android.nfc.NdefMessage
import android.nfc.NdefRecord
import android.nfc.NfcAdapter
import android.os.Build

/**
 * Functional action triggered by scanning or writing an NFC tag on gym equipment.
 */
sealed interface NfcAction {
    /** Logs the current active target set. */
    data object LogSet : NfcAction

    /** Skips the rest timer countdown immediately. */
    data object SkipRest : NfcAction

    /** Adjusts the active rest timer by [deltaSec] (e.g. +30s, +60s, -15s). */
    data class AdjustRest(val deltaSec: Int) : NfcAction

    /** Switches active gym equipment profile (e.g. "Home Gym", "Powerlifting Gym"). */
    data class SwitchGym(val gymProfile: String) : NfcAction

    /** Quick-starts or resumes a workout. */
    data class StartWorkout(val dayName: String? = null) : NfcAction

    /** Jumps to or starts a specific exercise by name. */
    data class StartExercise(val exerciseName: String) : NfcAction

    /**
     * Encodes this action into a standard URI:
     * `liftodroid://nfc?action=<action>&<params>`
     */
    fun toUri(): Uri {
        val builder = Uri.Builder()
            .scheme(SCHEME)
            .authority(AUTHORITY)

        when (this) {
            is LogSet -> builder.appendQueryParameter(PARAM_ACTION, ACTION_LOG_SET)
            is SkipRest -> builder.appendQueryParameter(PARAM_ACTION, ACTION_SKIP_REST)
            is AdjustRest -> builder.appendQueryParameter(PARAM_ACTION, ACTION_ADJUST_REST)
                .appendQueryParameter(PARAM_DELTA, deltaSec.toString())
            is SwitchGym -> builder.appendQueryParameter(PARAM_ACTION, ACTION_SWITCH_GYM)
                .appendQueryParameter(PARAM_GYM, gymProfile)
            is StartWorkout -> {
                builder.appendQueryParameter(PARAM_ACTION, ACTION_START_WORKOUT)
                if (dayName != null) builder.appendQueryParameter(PARAM_DAY, dayName)
            }
            is StartExercise -> builder.appendQueryParameter(PARAM_ACTION, ACTION_START_EXERCISE)
                .appendQueryParameter(PARAM_EXERCISE, exerciseName)
        }
        return builder.build()
    }

    /**
     * Wraps the URI record in a standard NDEF message for tag writing.
     */
    fun toNdefMessage(): NdefMessage = NdefMessage(arrayOf(NdefRecord.createUri(toUri())))

    companion object {
        const val SCHEME = "liftodroid"
        const val AUTHORITY = "nfc"

        const val PARAM_ACTION = "action"
        const val PARAM_DELTA = "delta"
        const val PARAM_GYM = "gym"
        const val PARAM_DAY = "day"
        const val PARAM_EXERCISE = "exercise"

        const val ACTION_LOG_SET = "log_set"
        const val ACTION_SKIP_REST = "skip_rest"
        const val ACTION_ADJUST_REST = "adjust_rest"
        const val ACTION_SWITCH_GYM = "switch_gym"
        const val ACTION_START_WORKOUT = "start_workout"
        const val ACTION_START_EXERCISE = "start_exercise"

        fun fromUri(uri: Uri): NfcAction? {
            if (uri.scheme != SCHEME || uri.authority != AUTHORITY) return null
            val action = uri.getQueryParameter(PARAM_ACTION) ?: return null
            return when (action) {
                ACTION_LOG_SET -> LogSet
                ACTION_SKIP_REST -> SkipRest
                ACTION_ADJUST_REST -> {
                    val delta = uri.getQueryParameter(PARAM_DELTA)?.toIntOrNull() ?: 30
                    AdjustRest(delta)
                }
                ACTION_SWITCH_GYM -> {
                    val gym = uri.getQueryParameter(PARAM_GYM) ?: return null
                    SwitchGym(gym)
                }
                ACTION_START_WORKOUT -> StartWorkout(uri.getQueryParameter(PARAM_DAY))
                ACTION_START_EXERCISE -> {
                    val ex = uri.getQueryParameter(PARAM_EXERCISE) ?: return null
                    StartExercise(ex)
                }
                else -> null
            }
        }

        fun fromIntent(intent: Intent): NfcAction? {
            val data = intent.data
            if (data != null && data.scheme == SCHEME) {
                val parsed = fromUri(data)
                if (parsed != null) return parsed
            }

            val rawMsgs = if (Build.VERSION.SDK_INT >= 33) {
                intent.getParcelableArrayExtra(NfcAdapter.EXTRA_NDEF_MESSAGES, NdefMessage::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableArrayExtra(NfcAdapter.EXTRA_NDEF_MESSAGES)
            }
            val msg = rawMsgs?.firstOrNull() as? NdefMessage ?: return null
            for (record in msg.records) {
                val uri = record.toUri()
                if (uri != null) {
                    val parsed = fromUri(uri)
                    if (parsed != null) return parsed
                }
            }
            return null
        }
    }
}
