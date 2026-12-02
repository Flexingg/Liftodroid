package app.liftodroid.wear.session

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import app.liftodroid.wearsync.CompanionLink
import app.liftodroid.wearsync.WristBatch
import app.liftodroid.wearsync.WristPaths
import app.liftodroid.wearsync.WristSample
import com.google.android.gms.wearable.Wearable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.math.PI

/**
 * Companion mode, phase C: the watch as the wrist sensor of the phone's rep counter. While the phone asks (every few
 * seconds while its counter runs), stream world-frame wrist motion (vertical acceleration, forearm pitch and roll,
 * the same signals the watch counts on itself) about five batches a second. Stops on its own when the asking stops.
 */
class WristStreamer(
    context: Context,
    private val scope: CoroutineScope,
    private val link: CompanionLink,
    private val health: ExerciseTracker,
) : SensorEventListener {
    private val app = context.applicationContext
    private val sm = app.getSystemService(SensorManager::class.java)
    private val accel = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val rotation = sm.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR) ?: sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
    private val rot = FloatArray(9)
    private val orient = FloatArray(3)
    private var hasRot = false
    private val pending = ConcurrentLinkedQueue<WristSample>()
    private var thread: HandlerThread? = null

    @Volatile private var subscribedUntil = 0L
    @Volatile private var node: String? = null
    private var job: Job? = null

    fun onSubscribe(fromNode: String) {
        node = fromNode
        subscribedUntil = System.currentTimeMillis() + WristPaths.SUBSCRIPTION_MS
        if (job?.isActive == true || accel == null || rotation == null) return
        job = scope.launch {
            start()
            try {
                while (isActive && System.currentTimeMillis() < subscribedUntil && link.enabledNow.value) {
                    delay(200)
                    val batch = ArrayList<WristSample>(16)
                    while (true) batch += pending.poll() ?: break
                    if (batch.isEmpty()) continue
                    val bytes = WristBatch(health.live.value.heartRate, batch).encode()
                    node?.let { n -> runCatching { Wearable.getMessageClient(app).sendMessage(n, WristPaths.SAMPLES, bytes).await() } }
                }
            } finally {
                stop()
            }
        }
    }

    private fun start() {
        val t = HandlerThread("wrist-stream").also { it.start() }
        thread = t
        hasRot = false
        pending.clear()
        val h = Handler(t.looper)
        sm.registerListener(this, accel, 20_000, 100_000, h)
        sm.registerListener(this, rotation, 20_000, 100_000, h)
    }

    private fun stop() {
        sm.unregisterListener(this)
        thread?.quitSafely(); thread = null
        pending.clear()
    }

    override fun onSensorChanged(e: SensorEvent) {
        when (e.sensor.type) {
            Sensor.TYPE_GAME_ROTATION_VECTOR, Sensor.TYPE_ROTATION_VECTOR -> {
                SensorManager.getRotationMatrixFromVector(rot, e.values)
                hasRot = true
            }
            Sensor.TYPE_ACCELEROMETER -> if (hasRot) {
                val t = System.currentTimeMillis() - (SystemClock.elapsedRealtimeNanos() - e.timestamp) / 1_000_000
                val vertG = (rot[6] * e.values[0] + rot[7] * e.values[1] + rot[8] * e.values[2]) / SensorManager.GRAVITY_EARTH
                SensorManager.getOrientation(rot, orient)
                pending += WristSample(t, vertG, (orient[1] * 180.0 / PI).toFloat(), (orient[2] * 180.0 / PI).toFloat())
                while (pending.size > 500) pending.poll() // the phone stopped reading: don't grow without bound
            }
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
}
