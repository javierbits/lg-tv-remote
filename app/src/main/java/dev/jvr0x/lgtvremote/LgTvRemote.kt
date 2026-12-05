package dev.jvr0x.lgtvremote

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancel
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.net.URI
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.roundToInt

enum class LinkState { Unlinked, Connecting, AwaitingApproval, Linked, Idle, Error }

data class RemoteState(
    val link: LinkState = LinkState.Unlinked,
    val ip: String? = null,
    val tvName: String? = null,
    val message: String? = null,
    val powerOn: Boolean? = null,
    val scanning: Boolean = false,
    val discovered: List<String> = emptyList(),
    val busy: Boolean = false,
)

class LgTvException(message: String) : Exception(message)

/**
 * Minimal LG webOS "second screen" client.
 *
 * Pairing: open ws://<tv>:3000, send a signed `register` manifest, the TV shows a prompt and
 * answers `registered` with a client key that is reused for every later connection.
 * Buttons, pointer and scroll go over the raw-text pointer socket returned by
 * `ssap://com.webos.service.networkinput/getPointerInputSocket`.
 */
class LgTvRemote(
    private val store: TvLinkStore,
    private val manifestJson: String,
    private val port: Int = 3000,
    private val multicastLock: () -> AutoCloseable? = { null },
) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val http = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()

    private val _state = MutableStateFlow(
        RemoteState(
            link = if (store.ip != null && store.key != null) LinkState.Connecting else LinkState.Unlinked,
            ip = store.ip,
            tvName = store.name,
        )
    )
    val state: StateFlow<RemoteState> = _state.asStateFlow()

    @Volatile private var mainSocket: WebSocket? = null
    @Volatile private var pointerSocket: WebSocket? = null
    @Volatile private var pairingSignal: CompletableDeferred<String>? = null
    private val pending = ConcurrentHashMap<Long, CompletableDeferred<JSONObject>>()
    private val seq = AtomicLong(10)
    private var connectJob: Job? = null

    init {
        if (store.ip != null && store.key != null) reconnect()
    }

    // ---------------------------------------------------------------- linking

    fun pair(address: String) {
        val ip = normalizeHost(address)
        if (ip.isEmpty()) {
            _state.update { it.copy(link = LinkState.Error, message = "Enter the TV address") }
            return
        }
        connectJob?.cancel()
        connectJob = scope.launch {
            try {
                closeSockets()
                attach(ip, null, 120_000)
            } catch (e: TimeoutCancellationException) {
                closeSockets()
                _state.update { it.copy(link = LinkState.Error, message = "The TV did not answer in time") }
            } catch (e: CancellationException) {
                closeSockets()
                _state.update { it.copy(link = LinkState.Unlinked, message = null) }
                throw e
            } catch (e: Exception) {
                closeSockets()
                _state.update { it.copy(link = LinkState.Error, message = e.message ?: "Pairing failed") }
            }
        }
    }

    fun reconnect() {
        val ip = store.ip
        val key = store.key
        if (ip == null || key == null) {
            _state.update { it.copy(link = LinkState.Unlinked) }
            return
        }
        connectJob?.cancel()
        connectJob = scope.launch {
            try {
                closeSockets()
                attach(ip, key, 10_000)
            } catch (e: TimeoutCancellationException) {
                closeSockets()
                _state.update { it.copy(link = LinkState.Error, message = "The TV did not answer in time") }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                closeSockets()
                _state.update { it.copy(link = LinkState.Error, message = e.message ?: "Connection failed") }
            }
        }
    }

    fun cancelPairing() {
        connectJob?.cancel()
        closeSockets()
        _state.update { it.copy(link = LinkState.Unlinked, message = null) }
    }

    fun forget() {
        connectJob?.cancel()
        closeSockets()
        store.clear()
        _state.value = RemoteState(link = LinkState.Unlinked)
    }

    fun shutdown() {
        connectJob?.cancel()
        closeSockets()
        scope.cancel()
    }

    /** Accepts "192.168.1.20", "http://192.168.1.20:3001/" or a hostname. */
    private fun normalizeHost(raw: String): String {
        var host = raw.trim()
            .removePrefix("ws://")
            .removePrefix("wss://")
            .removePrefix("http://")
            .removePrefix("https://")
        host = host.substringBefore('/').substringBefore('?')
        if (host.count { it == ':' } == 1) host = host.substringBefore(':')
        return host
    }

    private fun handleSocketGone() {
        failPending("Connection closed")
        val current = _state.value
        if (current.link == LinkState.Linked) {
            if (current.powerOn == false) {
                _state.update { it.copy(link = LinkState.Idle, message = null) }
            } else {
                _state.update { it.copy(link = LinkState.Error, message = "Connection lost") }
            }
        }
    }

    private suspend fun attach(ip: String, key: String?, timeoutMs: Long) {
        _state.update {
            it.copy(
                link = LinkState.Connecting,
                ip = ip,
                message = if (key == null) "Connecting to $ip" else "Reconnecting to $ip",
                powerOn = null,
            )
        }

        val signal = CompletableDeferred<String>()
        pairingSignal = signal
        val socket = http.newWebSocket(
            Request.Builder().url("ws://$ip:$port").build(),
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    webSocket.send(registrationMessage(key))
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    handleMessage(webSocket, text)
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    if (webSocket === mainSocket) {
                        mainSocket = null
                        handleSocketGone()
                    }
                    if (!signal.isCompleted) {
                        signal.completeExceptionally(LgTvException(t.message ?: "Connection failed"))
                    }
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    if (webSocket === mainSocket) {
                        mainSocket = null
                        handleSocketGone()
                    }
                    if (!signal.isCompleted) {
                        signal.completeExceptionally(LgTvException("Connection closed"))
                    }
                }
            },
        )
        mainSocket = socket

        val clientKey = try {
            withTimeout(timeoutMs) { signal.await() }
        } catch (e: TimeoutCancellationException) {
            socket.cancel()
            throw LgTvException("The TV did not answer. Check the IP and that the TV is on.")
        }
        if (clientKey.isEmpty()) {
            socket.cancel()
            throw LgTvException("The TV rejected the pairing request")
        }

        store.save(ip, clientKey)
        openPointer()

        val model = fetchModel()
        if (model != null) store.name = model
        fetchMac()
        val powerOn = queryPowerOn()

        _state.update {
            it.copy(
                link = LinkState.Linked,
                ip = ip,
                tvName = model ?: store.name,
                message = null,
                powerOn = powerOn,
            )
        }
    }

    private fun registrationMessage(clientKey: String?): String {
        val payload = JSONObject(manifestJson)
        payload.put("pairingType", "PROMPT")
        payload.put("client-key", if (clientKey.isNullOrEmpty()) JSONObject.NULL else clientKey)
        return JSONObject()
            .put("type", "register")
            .put("id", "register_0")
            .put("payload", payload)
            .toString()
    }

    private fun handleMessage(webSocket: WebSocket, text: String) {
        val json = try {
            JSONObject(text)
        } catch (_: Exception) {
            return
        }
        when (json.optString("type")) {
            "registered" -> {
                val newKey = json.optJSONObject("payload")?.optString("client-key").orEmpty()
                if (newKey.isNotEmpty()) store.key = newKey
                pairingSignal?.let { if (!it.isCompleted) it.complete(newKey) }
            }

            "response" -> {
                if (json.optJSONObject("payload")?.optString("pairingType") == "PROMPT") {
                    _state.update {
                        it.copy(
                            link = LinkState.AwaitingApproval,
                            message = "Accept the pairing request on your TV",
                        )
                    }
                }
                val id = json.optLong("id", -1L)
                pending.remove(id)?.complete(json)
            }

            "error" -> {
                val error = json.optString("error", "The TV returned an error")
                pairingSignal?.let { if (!it.isCompleted) it.completeExceptionally(LgTvException(error)) }
                val id = json.optLong("id", -1L)
                pending.remove(id)?.complete(json)
            }
        }
    }

    private suspend fun openPointer() {
        val response = request("ssap://com.webos.service.networkinput/getPointerInputSocket")
        val path = response.optJSONObject("payload")?.optString("socketPath").orEmpty()
        if (path.isEmpty()) throw LgTvException("The TV did not expose a pointer socket")

        http.newWebSocket(
            Request.Builder().url(path).build(),
            object : WebSocketListener() {
                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    if (webSocket === pointerSocket) pointerSocket = null
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    if (webSocket === pointerSocket) pointerSocket = null
                }
            },
        ).also { pointerSocket = it }
    }

    private suspend fun request(uri: String, payload: JSONObject? = null): JSONObject {
        val socket = mainSocket ?: throw LgTvException("Not connected to the TV")
        val id = seq.getAndIncrement()
        val answer = CompletableDeferred<JSONObject>()
        pending[id] = answer
        val message = JSONObject()
            .put("id", id)
            .put("type", "request")
            .put("uri", if (uri.startsWith("ssap://")) uri else "ssap://$uri")
            .put("payload", payload ?: JSONObject())
        if (!socket.send(message.toString())) {
            pending.remove(id)
            throw LgTvException("Not connected to the TV")
        }
        return try {
            withTimeout(6_000) { answer.await() }
        } finally {
            pending.remove(id)
        }
    }

    private suspend fun fetchModel(): String? {
        return try {
            request("ssap://system/getSystemInfo")
                .optJSONObject("payload")
                ?.optString("modelName")
                ?.takeIf { it.isNotBlank() }
        } catch (_: Exception) {
            null
        }
    }

    private suspend fun fetchMac() {
        if (store.mac != null) return
        try {
            val response = request("ssap://com.webos.service.connectionmanager/getStatus")
            val mac = MacPattern.find(response.toString())?.groupValues?.getOrNull(1)
            if (mac != null) store.mac = mac.uppercase()
        } catch (_: Exception) {
            // Not every model exposes the connection manager; wake-on-LAN then stays unavailable.
        }
    }

    private suspend fun queryPowerOn(): Boolean? {
        return try {
            val response = request("ssap://com.webos.service.tvpower/power/getPowerState")
            val state = response.optJSONObject("payload")?.optString("state")
            when {
                state.isNullOrEmpty() -> null
                state.equals("Active", ignoreCase = true) -> true
                else -> false
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun failPending(reason: String) {
        val snapshot = pending.toMap()
        pending.clear()
        snapshot.forEach { (_, deferred) ->
            if (!deferred.isCompleted) deferred.completeExceptionally(LgTvException(reason))
        }
    }

    private fun closeSockets() {
        mainSocket?.close(1000, "bye")
        mainSocket = null
        pointerSocket?.close(1000, "bye")
        pointerSocket = null
        pairingSignal = null
        failPending("Disconnected")
    }

    // ------------------------------------------------------------- controls

    fun press(name: String) = sendPointer("type:button\nname:$name\n\n")

    fun movePointer(dx: Int, dy: Int) {
        if (dx == 0 && dy == 0) return
        sendPointer("type:move\ndx:$dx\ndy:$dy\ndown:0\n\n")
    }

    fun click() = sendPointer("type:click\n\n")

    fun scroll(steps: Int) {
        if (steps == 0) return
        sendPointer("type:scroll\ndx:0\ndy:$steps\n\n")
    }

    private fun sendPointer(payload: String) {
        val socket = pointerSocket
        if (socket != null) {
            socket.send(payload)
            return
        }
        if (_state.value.link != LinkState.Linked) return
        scope.launch {
            try {
                if (pointerSocket == null) openPointer()
                pointerSocket?.send(payload)
            } catch (e: Exception) {
                _state.update { it.copy(message = e.message ?: "Input failed") }
            }
        }
    }

    fun togglePower() {
        scope.launch {
            if (_state.value.busy) return@launch
            _state.update { it.copy(busy = true, message = null) }
            try {
                if (_state.value.link != LinkState.Linked) {
                    val ip = store.ip
                    val key = store.key
                    if (ip != null && key != null) {
                        try {
                            attach(ip, key, 6_000)
                        } catch (_: Exception) {
                            // TV is off or asleep; fall through to wake-on-LAN.
                        }
                    }
                }

                if (_state.value.link == LinkState.Linked) {
                    if (queryPowerOn() == true) {
                        // webOS usually closes the socket while shutting down; do not wait for an answer.
                        command("ssap://system/turnOff")
                        _state.update { it.copy(powerOn = false) }
                    } else {
                        request("ssap://system/turnOn")
                        _state.update { it.copy(powerOn = true) }
                    }
                } else {
                    val mac = store.mac
                    val ip = store.ip
                    val key = store.key
                    if (mac != null && ip != null && key != null) {
                        wakeOnLan(mac)
                        _state.update { it.copy(powerOn = true, message = "Waking the TV over the network") }
                        wakeAndReconnect(ip, key)
                    } else {
                        _state.update { it.copy(message = "TV is unreachable and its MAC address is unknown") }
                    }
                }
            } catch (e: Exception) {
                _state.update { it.copy(link = LinkState.Error, message = e.message ?: "Power command failed") }
            } finally {
                _state.update { it.copy(busy = false) }
            }
        }
    }

    private fun command(uri: String) {
        val socket = mainSocket ?: throw LgTvException("Not connected to the TV")
        val id = seq.getAndIncrement()
        socket.send(
            JSONObject()
                .put("id", id)
                .put("type", "request")
                .put("uri", if (uri.startsWith("ssap://")) uri else "ssap://$uri")
                .put("payload", JSONObject())
                .toString()
        )
    }

    private fun wakeAndReconnect(ip: String, key: String) {
        scope.launch {
            repeat(5) {
                if (_state.value.link == LinkState.Linked) return@launch
                kotlinx.coroutines.delay(2_000)
                try {
                    attach(ip, key, 3_000)
                    return@launch
                } catch (_: Exception) {
                    // Keep waiting for the TV to boot.
                }
            }
            _state.update {
                it.copy(
                    link = LinkState.Idle,
                    message = "TV did not wake — enable its network standby (Mobile TV On) setting",
                )
            }
        }
    }

    // ------------------------------------------------------------ discovery

    fun discover() {
        if (_state.value.scanning) return
        scope.launch {
            _state.update { it.copy(scanning = true, discovered = emptyList()) }
            val found = LinkedHashSet<String>()
            val lock = runCatching { multicastLock() }.getOrNull()
            try {
                DatagramSocket().use { socket ->
                    socket.broadcast = true
                    socket.soTimeout = 400
                    val group = InetAddress.getByName("239.255.255.250")
                    val query = (
                        "M-SEARCH * HTTP/1.1\r\n" +
                            "HOST: 239.255.255.250:1900\r\n" +
                            "MAN: \"ssdp:discover\"\r\n" +
                            "MX: 1\r\n" +
                            "ST: urn:lge-com:service:webos-second-screen:1\r\n\r\n"
                        ).toByteArray()
                    val deadline = System.currentTimeMillis() + 5_000
                    var nextQuery = 0L
                    val buffer = ByteArray(4096)
                    while (System.currentTimeMillis() < deadline) {
                        val now = System.currentTimeMillis()
                        if (now >= nextQuery) {
                            socket.send(DatagramPacket(query, query.size, group, 1900))
                            nextQuery = now + 1_500
                        }
                        val packet = DatagramPacket(buffer, buffer.size)
                        try {
                            socket.receive(packet)
                        } catch (_: java.io.IOException) {
                            continue
                        }
                        val response = String(packet.data, 0, packet.length)
                        val lower = response.lowercase()
                        if (!lower.contains("webos") && !lower.contains("lge")) continue
                        val location = response.lineSequence()
                            .firstOrNull { it.substringBefore(':').equals("LOCATION", ignoreCase = true) }
                            ?.substringAfter(':')
                            ?.trim()
                        val host = location?.let { runCatching { URI(it).host }.getOrNull() }
                        if (!host.isNullOrBlank()) {
                            if (found.add(host)) {
                                _state.update { it.copy(discovered = found.toList()) }
                            }
                        }
                    }
                }
            } catch (_: Exception) {
                // Discovery is best effort; manual entry stays available.
            } finally {
                runCatching { lock?.close() }
                _state.update { it.copy(scanning = false, discovered = found.toList()) }
            }
        }
    }

    private fun wakeOnLan(mac: String) {
        val hex = mac.split(':', '-')
        if (hex.size != 6) return
        val address = hex.mapNotNull { it.toIntOrNull(16)?.toByte() }
        if (address.size != 6) return
        val packet = ByteArray(6 + 16 * 6)
        for (i in 0 until 6) packet[i] = 0xFF.toByte()
        for (repeat in 0 until 16) {
            for (i in 0 until 6) packet[6 + repeat * 6 + i] = address[i]
        }
        runCatching {
            DatagramSocket().use { socket ->
                socket.broadcast = true
                listOf(9, 7).forEach { port ->
                    socket.send(DatagramPacket(packet, packet.size, InetAddress.getByName("255.255.255.255"), port))
                }
            }
        }
    }

    companion object {
        private val MacPattern = Regex("\"macAddress\"\\s*:\\s*\"([0-9A-Fa-f]{2}(?:[:-][0-9A-Fa-f]{2}){5})\"")
    }
}
