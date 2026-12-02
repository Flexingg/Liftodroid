package app.liftodroid.wear

import android.content.Context
import app.liftodroid.sensor.engine.ExerciseMotionModel
import app.liftodroid.sensor.model.HeadMotionSample
import app.liftodroid.sensor.model.SensorSourceType
import app.liftodroid.wearsync.CompanionLink
import app.liftodroid.wearsync.CompanionPaths
import app.liftodroid.wearsync.MotionModelSync
import app.liftodroid.wearsync.WristBatch
import app.liftodroid.wearsync.WristPaths
import com.google.android.gms.wearable.MessageClient
import com.google.android.gms.wearable.Wearable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Companion mode, phase C: the LiftoDroid watch as the rep counter's wrist sensor (the same lane a Garmin feeds).
 * While [stream] is collected the watch is asked for motion every few seconds; it answers with world-frame wrist
 * samples and its heart rate. The stream ends by itself when companion mode is off or the watch goes out of reach.
 */
class WatchWrist(private val context: Context, private val link: CompanionLink, private val scope: CoroutineScope) {
    private val _heartRate = MutableStateFlow<Int?>(null)
    /** The watch's heart rate while it's streaming (null once it stops). */
    val heartRate: StateFlow<Int?> = _heartRate

    /** When the last wrist sample arrived (phone clock), to prefer the watch over a Garmin in the same lane. */
    @Volatile var lastSampleAt = 0L
        private set

    fun available(): Boolean = link.enabledNow.value && link.connected.value

    fun streaming(now: Long = System.currentTimeMillis()): Boolean = now - lastSampleAt < 1_500

    fun stream(): Flow<HeadMotionSample> = callbackFlow {
        val listener = MessageClient.OnMessageReceivedListener { e ->
            if (e.path != WristPaths.SAMPLES) return@OnMessageReceivedListener
            val batch = WristBatch.decode(e.data) ?: return@OnMessageReceivedListener
            val now = System.currentTimeMillis()
            lastSampleAt = now
            _heartRate.value = batch.heartRate
            // Both clocks are network time; if they're wildly apart, line the batch up with arrival instead.
            val shift = batch.samples.lastOrNull()?.let { if (abs(now - it.t) > 5_000) now - it.t else 0L } ?: 0L
            batch.samples.forEach { s ->
                trySend(HeadMotionSample(
                    timestampMs = s.t + shift, pitchDeg = s.pitchDeg, yawDeg = 0f, rollDeg = s.rollDeg,
                    verticalAccel = s.vertG, source = SensorSourceType.BLUETOOTH_LE,
                ))
            }
        }
        val client = Wearable.getMessageClient(context)
        client.addListener(listener)
        launch {
            while (isActive && available()) {
                WristPaths.sendTo(context, CompanionPaths.WATCH_CAPABILITY, WristPaths.SUBSCRIBE, ByteArray(0))
                delay(WristPaths.RESUBSCRIBE_MS)
            }
            close() // companion off or watch gone: let the caller try other sensors
        }
        awaitClose {
            client.removeListener(listener)
            _heartRate.value = null
        }
    }

    /** Share what the phone learned about a lift's wrist channels with the watch. */
    fun share(model: ExerciseMotionModel) {
        val wrist = MotionModelSync.wristOnly(model) ?: return
        if (!available()) return
        scope.launch { WristPaths.sendTo(context, CompanionPaths.WATCH_CAPABILITY, WristPaths.MODEL, WristPaths.encodeModel(wrist)) }
    }
}
