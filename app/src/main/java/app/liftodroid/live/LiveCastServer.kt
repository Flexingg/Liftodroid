package app.liftodroid.live

import android.content.Context
import app.liftodroid.data.WorkoutRepository
import app.liftodroid.data.local.SettingsStore
import app.liftodroid.ui.workout.SetFlow
import app.liftodroid.wear.LiveTelemetry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom

/**
 * "Show on another screen": a tiny web server on the phone that serves the Live view to anything with a browser on
 * the same Wi-Fi (or the phone's hotspot): a smart TV, a tablet on the rack, a laptop. Read-only, and every request
 * for data needs the key in the link, so others on a shared gym network can't look in. It runs until it's turned off
 * or the workout ends, with the phone in your pocket, and keeps the watch streaming meanwhile.
 */
class LiveCastServer(
    private val context: Context,
    private val repo: WorkoutRepository,
    private val telemetry: LiveTelemetry,
    private val settings: SettingsStore,
    private val address: () -> String? = ::localAddress,
) {
    data class Running(val url: String, val port: Int)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _running = MutableStateFlow<Running?>(null)
    val running: StateFlow<Running?> = _running
    private var socket: ServerSocket? = null
    private var jobs: List<Job> = emptyList()
    private var key: String = ""
    private val json = Json { encodeDefaults = true }

    @Synchronized
    fun start(): Running? {
        _running.value?.let { return it }
        val ip = address() ?: return null
        val server = PORTS.firstNotNullOfOrNull { p ->
            runCatching { ServerSocket().apply { reuseAddress = true; bind(InetSocketAddress(p)) } }.getOrNull()
        } ?: return null
        socket = server
        key = newKey()
        val r = Running("http://$ip:${server.localPort}/?k=$key", server.localPort)
        _running.value = r
        holdAwake(true)
        jobs = listOf(
            scope.launch { while (!server.isClosed) { val c = runCatching { server.accept() }.getOrNull() ?: break; scope.launch { serve(c) } } },
            scope.launch { telemetry.keepSubscribed() },
            // The workout is over: so is the show.
            scope.launch { repo.active.filter { it == null }.first(); stop() },
        )
        return r
    }

    @Synchronized
    fun stop() {
        jobs.forEach { it.cancel() }
        jobs = emptyList()
        runCatching { socket?.close() }
        socket = null
        _running.value = null
        holdAwake(false)
    }

    private var wifiLock: android.net.wifi.WifiManager.WifiLock? = null
    private var wakeLock: android.os.PowerManager.WakeLock? = null

    /** With the phone in a pocket and its screen off, keep Wi-Fi up and the CPU answering, while sharing only. */
    @Suppress("DEPRECATION")
    private fun holdAwake(on: Boolean) {
        runCatching {
            if (on) {
                val wm = context.applicationContext.getSystemService(android.net.wifi.WifiManager::class.java)
                val mode = if (android.os.Build.VERSION.SDK_INT >= 29) android.net.wifi.WifiManager.WIFI_MODE_FULL_LOW_LATENCY else android.net.wifi.WifiManager.WIFI_MODE_FULL_HIGH_PERF
                wifiLock = wm?.createWifiLock(mode, "liftodroid:live-share")?.apply { setReferenceCounted(false); acquire() }
                val pm = context.getSystemService(android.os.PowerManager::class.java)
                // Bounded: a forgotten share can't hold the phone awake for more than three hours.
                wakeLock = pm?.newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "liftodroid:live-share")?.apply { setReferenceCounted(false); acquire(3 * 60 * 60_000L) }
            } else {
                wifiLock?.takeIf { it.isHeld }?.release(); wifiLock = null
                wakeLock?.takeIf { it.isHeld }?.release(); wakeLock = null
            }
        }
    }

    private fun serve(c: Socket) = c.use { s ->
        s.soTimeout = 5_000
        s.tcpNoDelay = true
        val reader = BufferedReader(InputStreamReader(s.getInputStream()))
        val line = runCatching { reader.readLine() }.getOrNull() ?: return
        // Read the rest of the request (the headers) before answering: closing a socket with unread input makes the
        // OS reset the connection, and the browser can throw away the answer it was reading.
        runCatching { while (true) { val h = reader.readLine() ?: break; if (h.isEmpty()) break } }
        val path = line.split(' ').getOrNull(1) ?: "/"
        val (route, query) = path.substringBefore('?') to path.substringAfter('?', "")
        val ok = query.split('&').any { it == "k=$key" }
        val (status, type, body) = runCatching {
            when {
                route == "/" -> Triple("200 OK", "text/html; charset=utf-8", page())
                route == "/state" && ok -> Triple("200 OK", "application/json", state().toByteArray())
                route == "/state" -> Triple("403 Forbidden", "text/plain", "Open the link shown on the phone.".toByteArray())
                else -> Triple("404 Not Found", "text/plain", "Not found".toByteArray())
            }
        }.getOrElse { e -> Triple("500 Internal Server Error", "text/plain", "The phone couldn't read the workout: ${e.message ?: e.javaClass.simpleName}".toByteArray()) }
        val out = s.getOutputStream()
        out.write(("HTTP/1.1 $status\r\nContent-Type: $type\r\nContent-Length: ${body.size}\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n").toByteArray())
        out.write(body)
        out.flush()
        runCatching { s.shutdownOutput() }
        Unit
    }

    private fun page(): ByteArray = context.assets.open("live.html").use { it.readBytes() }

    private fun state(): String = runBlocking {
        val prefs = settings.prefs.first()
        val active = repo.active.first()
        val unit = prefs.unitPref.resolve(active?.workout?.let(SetFlow::observedUnit))
        json.encodeToString(Board.serializer(), Board.build(active, telemetry.data.value, prefs.maxHeartRate, unit))
    }

    private fun newKey(): String {
        val alphabet = "abcdefghjkmnpqrstuvwxyz23456789"
        val r = SecureRandom()
        return (1..8).map { alphabet[r.nextInt(alphabet.length)] }.joinToString("")
    }

    companion object {
        val PORTS = listOf(8765, 8766, 8767, 0)

        /** This phone's address on the local network (Wi-Fi, or its own hotspot), IPv4. */
        fun localAddress(): String? = runCatching {
            NetworkInterface.getNetworkInterfaces().toList()
                .filter { it.isUp && !it.isLoopback }
                .sortedBy { n -> listOf("wlan", "ap", "swlan", "eth").indexOfFirst { n.name.startsWith(it) }.let { if (it < 0) 99 else it } }
                .flatMap { n -> n.inetAddresses.toList() }
                .filterIsInstance<Inet4Address>()
                .firstOrNull { it.isSiteLocalAddress }?.hostAddress
        }.getOrNull()
    }
}
