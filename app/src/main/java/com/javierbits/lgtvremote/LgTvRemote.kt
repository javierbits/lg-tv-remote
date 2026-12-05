package com.javierbits.lgtvremote

import com.javierbits.lgtvremote.ui.RemoteActions
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlin.coroutines.cancellation.CancellationException
import okhttp3.ConnectionSpec
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.Proxy
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.URI
import java.security.cert.X509Certificate
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

enum class LinkState { Unlinked, Connecting, AwaitingPin, AwaitingApproval, Linked, Idle, Error }

data class RemoteState(
    val link: LinkState = LinkState.Unlinked,
    val ip: String? = null,
    val tvName: String? = null,
    val message: String? = null,
    val powerOn: Boolean? = null,
    val scanning: Boolean = false,
    val discovered: List<String> = emptyList(),
    val busy: Boolean = false,
    val paired: Boolean = false,
    val log: List<String> = emptyList(),
)

class LgTvException(message: String) : Exception(message)

/**
 * LG webOS "second screen" client.
 *
 * Newer firmware only accepts TLS (wss://<tv>:3001) and rejects the legacy signed manifest
 * ("403 Pairing rejected: blacklisted certificate detected"), so both are handled with the
 * same fallbacks LG's own ConnectSDK/aiowebostv use. Pairing uses PIN mode: the TV shows a
 * PIN, the user types it into the phone, and it is sent as `ssap://pairing/setPin`.
 * Buttons, pointer and scroll go over the raw-text pointer socket.
 */
class LgTvRemote(
    private val store: TvLinkStore,
    private val manifestJson: String,
    private val wsPort: Int = 3000,
    private val wssPort: Int = 3001,
    private var preferWss: Boolean = true,
    private val multicastLock: () -> AutoCloseable? = { null },
) : RemoteActions {

    private val trustAllCertificates = object : X509TrustManager {
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }

    private val tlsContext = SSLContext.getInstance("TLS").apply {
        init(null, arrayOf<TrustManager>(trustAllCertificates), null)
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val http = OkHttpClient.Builder()
        .sslSocketFactory(tlsContext.socketFactory, trustAllCertificates)
        .hostnameVerifier { _, _ -> true }
        // LAN only: never route the TV through a Wi-Fi proxy/VPN proxy.
        .proxy(Proxy.NO_PROXY)
        // webOS TVs ship an embedded TLS stack; accept its older ciphers too.
        .connectionSpecs(listOf(ConnectionSpec.COMPATIBLE_TLS, ConnectionSpec.CLEARTEXT))
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()

    private val _state = MutableStateFlow(
        RemoteState(
            link = if (store.ip != null && store.key != null) LinkState.Connecting else LinkState.Unlinked,
            ip = store.ip,
            tvName = store.name,
            paired = store.key != null,
        )
    )
    val state: StateFlow<RemoteState> = _state.asStateFlow()

    @Volatile private var mainSocket: WebSocket? = null
    @Volatile private var pointerSocket: WebSocket? = null
    @Volatile private var pairingSignal: CompletableDeferred<String>? = null
    private val pending = ConcurrentHashMap<Long, CompletableDeferred<JSONObject>>()
    private val seq = AtomicLong(10)
    private var connectJob: Job? = null

    /** Whether the TV accepted the signed manifest on the last connect. */
    @Volatile private var signedManifest = true

    init {
        if (store.ip != null && store.key != null) reconnect()
    }

    fun note(text: String) = logLine(text)

    private fun logLine(text: String) {
        val stamp = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        val line = "$stamp $text".take(220)
        _state.update { it.copy(log = (it.log + line).takeLast(40)) }
    }

    // ---------------------------------------------------------------- linking

    override fun pair(address: String) {
        val ip = normalizeHost(address)
        logLine("pair $address -> $ip")
        if (ip.isEmpty()) {
            _state.update { it.copy(link = LinkState.Error, message = "Enter the TV address") }
            return
        }
        connectJob?.cancel()
        connectJob = scope.launch {
            try {
                closeSockets()
                attach(ip, null, 180_000)
            } catch (e: TimeoutCancellationException) {
                closeSockets()
                _state.update { it.copy(link = LinkState.Error, message = "The TV did not answer in time") }
            } catch (e: CancellationException) {
                closeSockets()
                _state.update { it.copy(link = LinkState.Unlinked, message = null, paired = store.key != null) }
                throw e
            } catch (e: Exception) {
                closeSockets()
                _state.update { it.copy(link = LinkState.Error, message = e.message ?: "Pairing failed") }
            }
        }
    }

    override fun reconnect() {
        val ip = store.ip
        val key = store.key
        if (ip == null) {
            _state.update { it.copy(link = LinkState.Unlinked) }
            return
        }
        if (key == null) {
            // Never finished pairing on this phone; run the PIN flow again.
            pair(ip)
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

    /** The TV showed a PIN; the user typed it. */
    override fun submitPin(pin: String) {
        val code = pin.filter { it.isDigit() }
        if (code.isEmpty()) return
        logLine("setPin ${code.length} digits")
        _state.update { it.copy(link = LinkState.Connecting, message = "Checking the PIN…") }
        scope.launch {
            try {
                val response = request(
                    "ssap://pairing/setPin",
                    JSONObject().put("pin", code),
                    timeoutMs = 10_000,
                )
                logLine("setPin answer: ${response.optString("type")} ${response.optString("error")}")
                if (response.optString("type") == "error" && _state.value.link != LinkState.Linked) {
                    _state.update {
                        it.copy(
                            link = LinkState.AwaitingPin,
                            message = response.optString("error").ifBlank { "The TV rejected that PIN" },
                        )
                    }
                }
            } catch (e: Exception) {
                logLine("setPin failed: ${e::class.simpleName}: ${e.message}")
                if (_state.value.link != LinkState.Linked) {
                    _state.update {
                        it.copy(
                            link = LinkState.AwaitingPin,
                            message = "The TV did not answer — try the PIN again",
                        )
                    }
                }
            }
        }
    }

    override fun cancelPairing() {
        connectJob?.cancel()
        closeSockets()
        _state.update { it.copy(link = LinkState.Unlinked, message = null) }
    }

    override fun forget() {
        connectJob?.cancel()
        closeSockets()
        store.clear()
        _state.value = RemoteState(link = LinkState.Unlinked, paired = false)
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

        logLine(if (key == null) "pairing (no key)" else "reconnect with stored key")
        val (socket, clientKey) = connectAndRegister(ip, key, timeoutMs)
        logLine("registered, key stored")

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
                paired = true,
            )
        }
    }

    private suspend fun connectAndRegister(ip: String, key: String?, timeoutMs: Long): Pair<WebSocket, String> {
        val wss = "wss://$ip:$wssPort"
        val plain = "ws://$ip:$wsPort"
        val candidates = if (preferWss) listOf(wss, plain) else listOf(plain, wss)
        val failures = mutableListOf<String>()
        for (url in candidates) {
            val label = url.substringBefore("://")
            logLine("connecting $url")
            val socket = try {
                openSocket(url)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logLine("$label failed: ${e::class.simpleName}: ${e.message}")
                failures += "$label: ${e.message ?: e::class.simpleName}"
                continue
            }
            logLine("websocket open ($label)")
            try {
                val clientKey = register(socket, key, timeoutMs)
                preferWss = url.startsWith("wss://")
                return socket to clientKey
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                socket.cancel()
                if (mainSocket === socket) mainSocket = null
                throw LgTvException("$label: ${e.message ?: e::class.simpleName}")
            }
        }
        throw LgTvException(
            if (failures.isEmpty()) "Could not reach the TV" else failures.joinToString(" | ")
        )
    }

    private suspend fun openSocket(url: String): WebSocket {
        val opened = CompletableDeferred<Unit>()
        val socket = http.newWebSocket(
            Request.Builder().url(url).build(),
            object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    if (!opened.isCompleted) opened.complete(Unit)
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    handleMessage(webSocket, text)
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    logLine("ws failure: ${t::class.simpleName}: ${t.message}")
                    val reason = t.message ?: "Connection failed"
                    if (!opened.isCompleted) {
                        opened.completeExceptionally(LgTvException(reason))
                    } else if (webSocket === mainSocket) {
                        mainSocket = null
                        handleSocketGone()
                    }
                    pairingSignal?.let { if (!it.isCompleted) it.completeExceptionally(LgTvException(reason)) }
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    if (!opened.isCompleted) {
                        opened.completeExceptionally(LgTvException("Connection closed"))
                    } else if (webSocket === mainSocket) {
                        mainSocket = null
                        handleSocketGone()
                    }
                    pairingSignal?.let { if (!it.isCompleted) it.completeExceptionally(LgTvException("Connection closed")) }
                }
            },
        )
        mainSocket = socket
        return try {
            withTimeout(7_000) { opened.await() }
            socket
        } catch (e: TimeoutCancellationException) {
            socket.cancel()
            if (mainSocket === socket) mainSocket = null
            throw LgTvException("Timed out connecting to the TV")
        } catch (e: Exception) {
            if (mainSocket === socket) mainSocket = null
            throw e
        }
    }

    /**
     * Sends the register manifest. The signed one is tried first (needed for WRITE_SETTINGS),
     * then the unsigned manifest when the TV rejects the legacy certificate.
     */
    private suspend fun register(socket: WebSocket, key: String?, timeoutMs: Long): String {
        var signed = signedManifest
        var retried = false
        var busyRetries = 0
        while (true) {
            val signal = CompletableDeferred<String>()
            pairingSignal = signal
            logLine(if (signed) "register signed manifest" else "register unsigned manifest")
            if (!socket.send(registrationMessage(key, signed))) {
                throw LgTvException("Not connected to the TV")
            }
            try {
                val clientKey = withTimeout(timeoutMs) { signal.await() }
                if (clientKey.isEmpty()) throw LgTvException("The TV did not return a client key")
                signedManifest = signed
                return clientKey
            } catch (e: TimeoutCancellationException) {
                throw LgTvException("Timed out waiting for the TV — enter the PIN on the phone or accept the prompt")
            } catch (e: LgTvException) {
                val reason = e.message ?: ""
                if (!retried && signed) {
                    retried = true
                    signed = false
                    continue
                }
                // Another pairing dialog from a previous attempt can still be open on the TV.
                if (reason.contains("already in progress", ignoreCase = true) && busyRetries < 4) {
                    busyRetries++
                    logLine("TV busy pairing, retry $busyRetries")
                    kotlinx.coroutines.delay(1_500)
                    continue
                }
                if (signed) signedManifest = true
                throw e
            }
        }
    }

    private fun registrationMessage(clientKey: String?, signed: Boolean): String {
        val payload = JSONObject(manifestJson)
        if (!signed) {
            val manifest = payload.optJSONObject("manifest")
            if (manifest != null) {
                manifest.remove("signatures")
                val permissions = sortedSetOf<String>()
                fun collect(array: JSONArray?) {
                    if (array == null) return
                    for (i in 0 until array.length()) {
                        val value = array.optString(i)
                        if (value.isNotEmpty()) permissions.add(value)
                    }
                }
                collect(manifest.optJSONArray("permissions"))
                collect(manifest.optJSONObject("signed")?.optJSONArray("permissions"))
                manifest.remove("signed")
                manifest.put("permissions", JSONArray(permissions.toList()))
                payload.put("manifest", manifest)
            }
        }
        payload.put("pairingType", if (clientKey.isNullOrEmpty()) "PIN" else "PROMPT")
        payload.put("client-key", if (clientKey.isNullOrEmpty()) JSONObject.NULL else clientKey)
        return JSONObject()
            .put("type", "register")
            .put("id", "register_0")
            .put("payload", payload)
            .toString()
    }

    private fun handleMessage(webSocket: WebSocket, text: String) {
        if (webSocket !== mainSocket) return
        val json = try {
            JSONObject(text)
        } catch (_: Exception) {
            return
        }
        when (json.optString("type")) {
            "registered" -> {
                logLine("registered message")
                val newKey = json.optJSONObject("payload")?.optString("client-key").orEmpty()
                if (newKey.isNotEmpty()) store.key = newKey
                pairingSignal?.let { if (!it.isCompleted) it.complete(newKey) }
            }

            "response" -> {
                when (json.optJSONObject("payload")?.optString("pairingType")) {
                    "PIN" -> {
                        logLine("TV asks for a PIN")
                        _state.update {
                            it.copy(
                                link = LinkState.AwaitingPin,
                                message = "Enter the PIN shown on the TV",
                            )
                        }
                    }
                    "PROMPT" -> {
                        logLine("TV asks for PROMPT acceptance")
                        _state.update {
                            it.copy(
                                link = LinkState.AwaitingApproval,
                                message = "Accept the pairing request on your TV",
                            )
                        }
                    }
                }
                val id = json.optLong("id", -1L)
                pending.remove(id)?.complete(json)
            }

            "error" -> {
                val error = json.optString("error", "The TV returned an error")
                logLine("TV error: $error")
                val id = json.opt("id")
                if (id !is Number) {
                    pairingSignal?.let { if (!it.isCompleted) it.completeExceptionally(LgTvException(error)) }
                } else {
                    pending.remove(id.toLong())?.complete(json)
                }
            }
        }
    }

    private suspend fun openPointer() {
        val response = request("ssap://com.webos.service.networkinput/getPointerInputSocket")
        logLine("pointer socket requested")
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
        logLine("pointer socket ready")
    }

    private suspend fun request(
        uri: String,
        payload: JSONObject? = null,
        timeoutMs: Long = 6_000,
    ): JSONObject {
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
            withTimeout(timeoutMs) { answer.await() }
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

    override fun press(name: String) = sendPointer("type:button\nname:$name\n\n")

    override fun movePointer(dx: Int, dy: Int) {
        if (dx == 0 && dy == 0) return
        sendPointer("type:move\ndx:$dx\ndy:$dy\ndown:0\n\n")
    }

    override fun click() = sendPointer("type:click\n\n")

    override fun insertText(text: String) {
        if (text.isEmpty() || _state.value.link != LinkState.Linked) return
        runCatching {
            command(
                "ssap://com.webos.service.ime/insertText",
                JSONObject().put("text", text).put("replace", false),
            )
        }.onFailure { logLine("insertText failed: ${it.message}") }
    }

    override fun deleteCharacters(count: Int) {
        if (count <= 0 || _state.value.link != LinkState.Linked) return
        repeat(count.coerceAtMost(80)) {
            runCatching { command("ssap://com.webos.service.ime/deleteCharacters") }
                .onFailure { logLine("delete failed: ${it.message}") }
        }
    }

    override fun sendEnterKey() {
        if (_state.value.link != LinkState.Linked) return
        runCatching { command("ssap://com.webos.service.ime/sendEnterKey") }
            .onFailure { logLine("enter failed: ${it.message}") }
    }

    override fun scroll(steps: Int) {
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

    override fun togglePower() {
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
                        wakePowerOn()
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

    /** webOS ignores `system/turnOn` on current firmware, the magic packet is what wakes the panel. */
    private fun wakePowerOn() {
        store.mac?.let { wakeOnLan(it) }
        runCatching { command("ssap://system/turnOn") }
        _state.update { it.copy(powerOn = true) }
    }

    private fun command(uri: String, payload: JSONObject? = null) {
        val socket = mainSocket ?: throw LgTvException("Not connected to the TV")
        val id = seq.getAndIncrement()
        socket.send(
            JSONObject()
                .put("id", id)
                .put("type", "request")
                .put("uri", if (uri.startsWith("ssap://")) uri else "ssap://$uri")
                .put("payload", payload ?: JSONObject())
                .toString()
        )
    }

    private fun wakeAndReconnect(ip: String, key: String) {
        scope.launch {
            repeat(5) {
                if (_state.value.link == LinkState.Linked) return@launch
                kotlinx.coroutines.delay(2_000)
                try {
                    attach(ip, key, 4_000)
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

    override fun discover() {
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
