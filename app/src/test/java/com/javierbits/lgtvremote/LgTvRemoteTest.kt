package com.javierbits.lgtvremote

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Drives the client against a fake TV that behaves like current firmware:
 * the signed manifest is rejected as blacklisted, the unsigned one gets a PIN prompt,
 * `ssap://pairing/setPin` completes the pairing, then the pointer socket is used.
 */
class LgTvRemoteTest {

    private class MemoryStore : TvLinkStore {
        override var ip: String? = null
        override var key: String? = null
        override var mac: String? = null
        override var name: String? = null

        override fun save(ip: String, key: String) {
            this.ip = ip
            this.key = key
        }

        override fun clear() {
            ip = null
            key = null
            mac = null
            name = null
        }
    }

    private val manifest = """
        {"forcePairing":false,"manifest":{"appVersion":"1.1","manifestVersion":1,
        "permissions":["CONTROL_POWER","CONTROL_MOUSE_AND_KEYBOARD"],
        "signatures":[{"signature":"dGVzdA==","signatureVersion":1}],
        "signed":{"appId":"com.lge.test","permissions":["WRITE_SETTINGS","CONTROL_POWER"],"vendorId":"com.lge"}}}
    """.trimIndent()

    @Test
    fun pairsWithPinAndSendsRemoteCommands() = runBlocking {
        val pointerFrames = CopyOnWriteArrayList<String>()
        val requestedUris = CopyOnWriteArrayList<String>()
        val pointerOpen = CompletableDeferred<Unit>()
        val pointerClosed = CompletableDeferred<Unit>()
        val mainClosed = CompletableDeferred<Unit>()
        val signedRejected = AtomicBoolean(false)
        val unsignedAccepted = AtomicBoolean(false)
        val pinAccepted = AtomicBoolean(false)

        val server = MockWebServer()

        val pointerListener = object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                pointerOpen.complete(Unit)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                pointerFrames += text
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (!pointerClosed.isCompleted) pointerClosed.complete(Unit)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (!pointerClosed.isCompleted) pointerClosed.complete(Unit)
            }
        }

        val mainListener = object : WebSocketListener() {
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (!mainClosed.isCompleted) mainClosed.complete(Unit)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (!mainClosed.isCompleted) mainClosed.complete(Unit)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                val message = JSONObject(text)
                when (message.optString("type")) {
                    "register" -> {
                        val payload = message.getJSONObject("payload")
                        val manifest = payload.getJSONObject("manifest")
                        assertTrue(payload.isNull("client-key"))
                        if (manifest.has("signatures")) {
                            signedRejected.set(true)
                            webSocket.send(
                                """{"type":"error","id":"register_0","error":"403 Pairing rejected: blacklisted certificate detected","payload":{}}"""
                            )
                        } else {
                            // Older firmware rejects the unsigned manifest; this one needs it.
                            unsignedAccepted.set(true)
                            assertFalse(manifest.has("signed"))
                            assertEquals("PIN", payload.getString("pairingType"))
                            val permissions = manifest.getJSONArray("permissions")
                            val names = (0 until permissions.length()).map { permissions.getString(it) }
                            assertTrue(names.contains("WRITE_SETTINGS"))
                            assertTrue(names.contains("CONTROL_MOUSE_AND_KEYBOARD"))
                            webSocket.send(
                                """{"type":"response","id":"register_0","payload":{"pairingType":"PIN","returnValue":true}}"""
                            )
                        }
                    }

                    "request" -> {
                        val id = message.getLong("id")
                        val uri = message.getString("uri")
                        requestedUris += uri
                        val payload = when (uri) {
                            "ssap://pairing/setPin" -> {
                                if (message.getJSONObject("payload").getString("pin") == "4242") {
                                    pinAccepted.set(true)
                                    webSocket.send(
                                        """{"type":"registered","id":"register_0","payload":{"client-key":"client-key-123"}}"""
                                    )
                                    null
                                } else {
                                    """{"type":"error","id":$id,"error":"invalid pin","payload":{}}"""
                                }
                            }
                            "ssap://com.webos.service.networkinput/getPointerInputSocket" ->
                                """{"returnValue":true,"socketPath":"ws://${server.hostName}:${server.port}/pointer"}"""
                            "ssap://system/getSystemInfo" ->
                                """{"returnValue":true,"modelName":"OLED55C1"}"""
                            "ssap://com.webos.service.connectionmanager/getStatus" ->
                                """{"returnValue":true,"wired":{"macAddress":"AA:BB:CC:DD:EE:FF"}}"""
                            "ssap://com.webos.service.tvpower/power/getPowerState" ->
                                """{"returnValue":true,"state":"Active"}"""
                            "ssap://system/turnOff" -> """{"returnValue":true}"""
                            else -> """{"returnValue":true}"""
                        }
                        if (payload != null) {
                            webSocket.send("""{"type":"response","id":$id,"payload":$payload}""")
                        }
                    }
                }
            }
        }

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                if (request.path?.startsWith("/pointer") == true) {
                    MockResponse().withWebSocketUpgrade(pointerListener)
                } else {
                    MockResponse().withWebSocketUpgrade(mainListener)
                }
        }
        server.start()

        val store = MemoryStore()
        val client = LgTvRemote(
            store = store,
            manifestJson = manifest,
            wsPort = server.port,
            wssPort = server.port,
            preferWss = false,
        )

        try {
            client.pair(server.hostName)
            withTimeout(15_000) {
                client.state.first { it.link == LinkState.AwaitingPin }
            }
            assertTrue(signedRejected.get())
            assertTrue(unsignedAccepted.get())

            client.submitPin("4242")
            withTimeout(15_000) {
                client.state.first { it.link == LinkState.Linked }
            }
            assertTrue(pinAccepted.get())
            assertEquals("client-key-123", store.key)
            assertEquals(server.hostName, store.ip)
            assertEquals("OLED55C1", store.name)
            assertEquals("AA:BB:CC:DD:EE:FF", store.mac)

            withTimeout(5_000) { pointerOpen.await() }
            client.press("ENTER")
            client.click()
            client.movePointer(12, -7)
            client.scroll(-2)
            withTimeout(5_000) {
                while (pointerFrames.size < 4) delay(20)
            }
            assertEquals(
                listOf(
                    "type:button\nname:ENTER\n\n",
                    "type:click\n\n",
                    "type:move\ndx:12\ndy:-7\ndown:0\n\n",
                    "type:scroll\ndx:0\ndy:-2\n\n",
                ),
                pointerFrames.toList(),
            )

            client.togglePower()
            withTimeout(5_000) {
                while (!requestedUris.contains("ssap://system/turnOff")) delay(20)
            }
        } finally {
            client.shutdown()
            runCatching { withTimeout(5_000) { mainClosed.await() } }
            runCatching { withTimeout(5_000) { pointerClosed.await() } }
            runCatching { server.shutdown() }
        }
    }
}
