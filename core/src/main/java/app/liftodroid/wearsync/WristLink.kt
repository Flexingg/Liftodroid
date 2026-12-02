package app.liftodroid.wearsync

import app.liftodroid.sensor.engine.ChannelModel
import app.liftodroid.sensor.engine.ExerciseMotionModel
import app.liftodroid.sensor.model.SensorSourceType
import kotlinx.coroutines.tasks.await
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Companion mode, phase C: the watch as the phone rep counter's wrist sensor. While the phone's counter runs it asks
 * for motion ([SUBSCRIBE], every few seconds); the watch answers with a [WristBatch] about five times a second.
 */
object WristPaths {
    const val SAMPLES = "/liftodroid/wrist"
    const val SUBSCRIBE = "/liftodroid/wrist-sub"
    /** What the counter learned about a lift (JSON [ExerciseMotionModel]), shared so both devices count it alike. */
    const val MODEL = "/liftodroid/model"
    /** The watch stops this long after the last request. */
    const val SUBSCRIPTION_MS = 12_000L
    const val RESUBSCRIBE_MS = 5_000L

    private val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
    fun encodeModel(m: ExerciseMotionModel): ByteArray = json.encodeToString(ExerciseMotionModel.serializer(), m).toByteArray()
    fun decodeModel(b: ByteArray): ExerciseMotionModel? = runCatching { json.decodeFromString(ExerciseMotionModel.serializer(), b.decodeToString()) }.getOrNull()

    /** Send [data] on [path] to every reachable device advertising [capability]. */
    suspend fun sendTo(context: android.content.Context, capability: String, path: String, data: ByteArray) {
        runCatching {
            val nodes = com.google.android.gms.wearable.Wearable.getCapabilityClient(context)
                .getCapability(capability, com.google.android.gms.wearable.CapabilityClient.FILTER_REACHABLE)
                .await().nodes
            nodes.forEach { com.google.android.gms.wearable.Wearable.getMessageClient(context).sendMessage(it.id, path, data).await() }
        }
    }
}

/** One wrist sample, already in the world frame: vertical acceleration in g (1 g offset is fine), pitch and roll in degrees. */
data class WristSample(val t: Long, val vertG: Float, val pitchDeg: Float, val rollDeg: Float)

/** A batch of wrist samples plus the latest heart rate. Compact binary: 14 bytes a sample. */
data class WristBatch(val heartRate: Int?, val samples: List<WristSample>) {
    fun encode(): ByteArray {
        val base = samples.firstOrNull()?.t ?: 0L
        val b = ByteBuffer.allocate(HEADER + samples.size * PER).order(ByteOrder.LITTLE_ENDIAN)
        b.put(VERSION)
        b.putShort((heartRate ?: -1).coerceIn(-1, Short.MAX_VALUE.toInt()).toShort())
        b.putLong(base)
        b.putShort(samples.size.coerceAtMost(Short.MAX_VALUE.toInt()).toShort())
        samples.take(Short.MAX_VALUE.toInt()).forEach { s ->
            b.putShort((s.t - base).coerceIn(0L, 65_535L).toInt().toShort())
            b.putFloat(s.vertG); b.putFloat(s.pitchDeg); b.putFloat(s.rollDeg)
        }
        return b.array()
    }

    companion object {
        private const val VERSION: Byte = 1
        private const val HEADER = 1 + 2 + 8 + 2
        /** Time offset from the first sample (ms, unsigned 16 bit), then three floats. */
        private const val PER = 2 + 12

        fun decode(bytes: ByteArray): WristBatch? = runCatching {
            val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            if (b.get() != VERSION) return null
            val hr = b.getShort().toInt().takeIf { it > 0 }
            val base = b.getLong()
            val n = b.getShort().toInt()
            WristBatch(hr, List(n) { WristSample(base + (b.getShort().toInt() and 0xFFFF), b.getFloat(), b.getFloat(), b.getFloat()) })
        }.getOrNull()
    }
}

/**
 * Sharing what the counter learned between phone and watch. Only the wrist's channels travel (the watch has no
 * head sensor); for each one the side that has seen more sets wins. Each side keeps its own choice of channel,
 * pinned sensor and history, unless it had nothing for the lift yet.
 */
object MotionModelSync {
    private val WRIST = SensorSourceType.BLUETOOTH_LE.id + ":"

    fun wristOnly(m: ExerciseMotionModel): ExerciseMotionModel? {
        val ch = m.channels.filterKeys { it.startsWith(WRIST) }
        if (ch.isEmpty()) return null
        return m.copy(channels = ch, active = m.active?.takeIf { it.startsWith(WRIST) }, history = emptyList())
    }

    /** [mine] updated with [theirs]'s better-trained wrist channels; null when nothing changes. */
    fun merge(mine: ExerciseMotionModel?, theirs: ExerciseMotionModel): ExerciseMotionModel? {
        val incoming = wristOnly(theirs) ?: return null
        if (mine == null) return incoming.copy(history = emptyList())
        val merged = mine.channels.toMutableMap()
        var changed = false
        incoming.channels.forEach { (k, c: ChannelModel) ->
            val have = merged[k]
            if (have == null || c.sets > have.sets) { merged[k] = c; changed = true }
        }
        val active = mine.active ?: incoming.active
        if (!changed && active == mine.active) return null
        return mine.copy(channels = merged, active = active, totalSets = maxOf(mine.totalSets, incoming.totalSets))
    }
}
