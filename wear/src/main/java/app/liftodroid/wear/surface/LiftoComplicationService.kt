package app.liftodroid.wear.surface

import android.app.PendingIntent
import android.content.Intent
import android.graphics.drawable.Icon
import androidx.wear.watchface.complications.data.ComplicationData
import androidx.wear.watchface.complications.data.ComplicationType
import androidx.wear.watchface.complications.data.CountDownTimeReference
import androidx.wear.watchface.complications.data.MonochromaticImage
import androidx.wear.watchface.complications.data.PlainComplicationText
import androidx.wear.watchface.complications.data.ShortTextComplicationData
import androidx.wear.watchface.complications.data.TimeDifferenceComplicationText
import androidx.wear.watchface.complications.data.TimeDifferenceStyle
import androidx.wear.watchface.complications.datasource.ComplicationRequest
import androidx.wear.watchface.complications.datasource.SuspendingComplicationDataSourceService
import app.liftodroid.wear.MainActivity
import app.liftodroid.wear.R
import java.time.Instant

/**
 * Watch-face complication: a live rest countdown while resting (the watch face counts it down itself), the set
 * you're on while lifting, and today's day otherwise. Tap opens the workout.
 */
class LiftoComplicationService : SuspendingComplicationDataSourceService() {

    override fun getPreviewData(type: ComplicationType): ComplicationData? =
        if (type != ComplicationType.SHORT_TEXT) null else short("1:30", "Rest", "Rest 1 minute 30", null)

    override suspend fun onComplicationRequest(request: ComplicationRequest): ComplicationData? {
        if (request.complicationType != ComplicationType.SHORT_TEXT) return null
        val tap = PendingIntent.getActivity(
            applicationContext, request.complicationInstanceId,
            Intent(applicationContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return when (val s = WearSurfaces.state(applicationContext)) {
            is SurfaceState.Resting -> ShortTextComplicationData.Builder(
                text = TimeDifferenceComplicationText.Builder(TimeDifferenceStyle.STOPWATCH, CountDownTimeReference(Instant.ofEpochMilli(s.endsAtMs))).build(),
                contentDescription = PlainComplicationText.Builder("Rest countdown").build(),
            ).setTitle(PlainComplicationText.Builder("Rest").build()).setMonochromaticImage(icon()).setTapAction(tap).build()
            is SurfaceState.Lifting -> short("${s.done + 1}/${s.total}", s.next?.exerciseName?.take(8) ?: "Done", "Set ${s.done + 1} of ${s.total}", tap)
            is SurfaceState.Idle -> short(s.next?.dayName?.take(7) ?: "Lift", "Next", "Next workout ${s.next?.dayName ?: ""}", tap)
            SurfaceState.NoKey -> short("Lift", "Setup", "LiftoDroid", tap)
        }
    }

    private fun short(text: String, title: String, desc: String, tap: PendingIntent?) =
        ShortTextComplicationData.Builder(PlainComplicationText.Builder(text).build(), PlainComplicationText.Builder(desc).build())
            .setTitle(PlainComplicationText.Builder(title).build())
            .setMonochromaticImage(icon())
            .setTapAction(tap)
            .build()

    private fun icon() = MonochromaticImage.Builder(Icon.createWithResource(this, R.drawable.ic_stat_liftodroid)).build()
}
