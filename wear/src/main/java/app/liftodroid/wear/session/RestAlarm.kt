package app.liftodroid.wear.session

import android.content.Context
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager

/** The watch's voice: you feel the rest ending without looking. */
class RestAlarm(context: Context) {
    private val vibrator: Vibrator = context.getSystemService(VibratorManager::class.java).defaultVibrator

    /** One short tick for each of the last three seconds. */
    fun tick() = vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK))

    /** Rest is over: long-short-long, hard to miss mid-conversation. */
    fun restOver() = vibrate(VibrationEffect.createWaveform(longArrayOf(0, 380, 120, 160, 120, 380), -1))

    /** Counting started (after the start delay): two quick firm taps, "go". */
    fun go() = vibrate(VibrationEffect.createWaveform(longArrayOf(0, 90, 80, 90), -1))

    /** A set was logged. */
    fun confirm() = vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK))

    /** A record set / workout finished. */
    fun celebrate() = vibrate(VibrationEffect.createWaveform(longArrayOf(0, 60, 60, 60, 60, 220), -1))

    private fun vibrate(e: VibrationEffect) = runCatching { vibrator.vibrate(e) }
}
