package app.liftodroid.wearsync

import android.content.Context
import app.liftodroid.data.ActiveWorkout
import app.liftodroid.data.WorkoutRepository
import app.liftodroid.data.remote.FinishedWorkoutDto
import com.google.android.gms.wearable.CapabilityClient
import com.google.android.gms.wearable.DataItem
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await

/**
 * The live link between the phone and watch apps (companion mode). One instance per app.
 *
 *  - Publishes this device's own live workout ([LiveState]) whenever it changes, for the other device to mirror.
 *  - Mirrors the other device's workout into this device's repository, which then forwards taps on it to the
 *    owner ([WorkoutRepository.remote] = [send]).
 *  - Knows whether the other device is reachable, which decides who buzzes for rest ([shouldBuzzHere]).
 *
 * The listener services of each app hand it Data Layer events ([onDataItem], [onMessage]).
 */
class CompanionLink(
    private val context: Context,
    private val repo: WorkoutRepository,
    private val scope: CoroutineScope,
    val role: String,
    private val enabled: Flow<Boolean>,
    private val buzz: Flow<BuzzOn>,
) {
    private val peerRole = if (role == CompanionPaths.ROLE_PHONE) CompanionPaths.ROLE_WATCH else CompanionPaths.ROLE_PHONE
    private val peerCapability = if (role == CompanionPaths.ROLE_PHONE) CompanionPaths.WATCH_CAPABILITY else WearPaths.PHONE_CAPABILITY

    @Volatile private var on = false
    @Volatile private var buzzOn = BuzzOn.WATCH
    @Volatile private var peerNodes: Set<String> = emptySet()
    @Volatile private var lastPublished: Long? = null

    private val _connected = MutableStateFlow(false)
    /** Companion mode is on and the other device is reachable right now. */
    val connected: StateFlow<Boolean> = _connected

    private val _enabledNow = MutableStateFlow(false)
    val enabledNow: StateFlow<Boolean> = _enabledNow

    private val _remoteEnded = MutableSharedFlow<Pair<ActiveWorkout, FinishedWorkoutDto?>>(extraBufferCapacity = 4)
    /** A workout this device was mirroring ended on its owner (with the server's summary if it was finished). */
    val remoteEnded: SharedFlow<Pair<ActiveWorkout, FinishedWorkoutDto?>> = _remoteEnded

    private val _remoteStarted = MutableSharedFlow<LiveState>(extraBufferCapacity = 4)
    /** The other device started a workout this device now mirrors (for a "follow it here" notification). */
    val remoteStarted: SharedFlow<LiveState> = _remoteStarted

    fun start() {
        repo.remote = app.liftodroid.data.RemoteDriver { cmd -> send(cmd) }
        scope.launch {
            combine(enabled, buzz) { e, b -> e to b }.distinctUntilChanged().collect { (e, b) ->
                on = e
                _enabledNow.value = e
                buzzOn = b
                refreshPeers()
                if (!e) repo.releaseMirror()
                else pull()
            }
        }
        scope.launch {
            combine(repo.active, enabled) { a, e -> a to e }.collect { (a, e) -> if (e) publish(a) }
        }
        runCatching {
            Wearable.getCapabilityClient(context).addListener({ info ->
                peerNodes = info.nodes.map { it.id }.toSet()
                _connected.value = on && peerNodes.isNotEmpty()
            }, peerCapability)
        }
        scope.launch { while (true) { refreshPeers(); delay(60_000) } }
    }

    /** True when this device should buzz for rest: always when apart, else per the phone's setting. */
    fun shouldBuzzHere(): Boolean = !_connected.value || buzzOn.includes(role)

    suspend fun refreshPeers() {
        peerNodes = runCatching {
            Wearable.getCapabilityClient(context).getCapability(peerCapability, CapabilityClient.FILTER_REACHABLE).await().nodes.map { it.id }.toSet()
        }.getOrDefault(emptySet())
        _connected.value = on && peerNodes.isNotEmpty()
    }

    /** Send a tap on a mirrored workout to its owner. */
    suspend fun send(cmd: CompanionCommand): Boolean {
        if (!on) return false
        if (peerNodes.isEmpty()) refreshPeers()
        val bytes = CompanionCommand.encode(cmd)
        var ok = false
        for (n in peerNodes) {
            ok = runCatching { Wearable.getMessageClient(context).sendMessage(n, CompanionPaths.CMD, bytes).await(); true }.getOrDefault(false) || ok
        }
        return ok
    }

    private suspend fun publish(a: ActiveWorkout?) {
        if (a?.mirrored == true) return // not ours: the owner publishes it
        val state = if (a == null) {
            val ended = lastPublished ?: return
            lastPublished = null
            LiveState(owner = role, active = false, endedStartTime = ended, finished = repo.finished.value?.takeIf { it.startTime == ended }, sentAtMs = System.currentTimeMillis())
        } else {
            lastPublished = a.workout.startTime
            LiveState(
                owner = role, active = true, workout = a.workout, restEndsAtMs = a.restEndsAtMs, restTotalSec = a.restTotalSec,
                finishing = a.finishing, sentAtMs = System.currentTimeMillis(),
            )
        }
        runCatching {
            val req = PutDataMapRequest.create(CompanionPaths.LIVE_PREFIX + role).apply {
                dataMap.putString(CompanionPaths.KEY_STATE, CompanionPaths.json.encodeToString(LiveState.serializer(), state))
            }.asPutDataRequest().setUrgent()
            Wearable.getDataClient(context).putDataItem(req).await()
        }
    }

    /** Read the other device's current live item (on start, or when companion mode turns on). */
    suspend fun pull() {
        runCatching {
            val buf = Wearable.getDataClient(context).dataItems.await()
            try {
                buf.filter { it.uri.path == CompanionPaths.LIVE_PREFIX + peerRole }.map { it.freeze() }
            } finally {
                buf.release()
            }
        }.getOrNull()?.forEach { onDataItem(it) }
    }

    /** A Data Layer item changed (from either app's listener service). */
    suspend fun onDataItem(item: DataItem) {
        if (item.uri.path != CompanionPaths.LIVE_PREFIX + peerRole || !on) return
        val raw = DataMapItem.fromDataItem(item).dataMap.getString(CompanionPaths.KEY_STATE) ?: return
        val state = runCatching { CompanionPaths.json.decodeFromString(LiveState.serializer(), raw) }.getOrNull() ?: return
        if (state.active) {
            val wasMirroring = repo.active.firstOrNull()?.mirrored == true
            repo.adoptMirror(state)
            if (!wasMirroring) _remoteStarted.tryEmit(state)
        } else {
            repo.endMirror(state.endedStartTime, state.finished)?.let { _remoteEnded.tryEmit(it to state.finished) }
        }
    }

    /** A Data Layer message arrived. */
    suspend fun onMessage(path: String, data: ByteArray) {
        if (path != CompanionPaths.CMD || !on) return
        CompanionCommand.decode(data)?.let { repo.applyRemote(it) }
    }
}
