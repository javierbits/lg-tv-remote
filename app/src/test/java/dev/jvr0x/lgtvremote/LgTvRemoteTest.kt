package dev.jvr0x.lgtvremote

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
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Drives the client against a fake TV that speaks the LG second-screen protocol:
 * register -> PROMPT -> registered(client-key), then pointer socket + command requests.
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

    @Test
    fun pairsAndSendsRemoteCommands() = runBlocking {
        val pointerFrames = CopyOnWriteArrayList<String>()
        val requestedUris = CopyOnWriteArrayList<String>()
        val pointerOpen = CompletableDeferred<Unit>()
        val pointerClosed = CompletableDeferred<Unit>()
        val mainClosed = CompletableDeferred<Unit>()
        val turnedOff = java.util.concurrent.atomic.AtomicBoolean(false)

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
                        assertEquals("PROMPT", payload.getString("pairingType"))
                        assertTrue(payload.isNull("client-key"))
                        webSocket.send(
                            """{"type":"response","id":"register_0","payload":{"pairingType":"PROMPT"}}"""
                        )
                        webSocket.send(
                            """{"type":"registered","id":"register_0","payload":{"client-key":"client-key-123"}}"""
                        )
                    }

                    "request" -> {
                        val id = message.getLong("id")
                        val uri = message.getString("uri")
                        requestedUris += uri
                        val payload = when (uri) {
                            "ssap://com.webos.service.networkinput/getPointerInputSocket" ->
                                """{"returnValue":true,"socketPath":"ws://${server.hostName}:${server.port}/pointer"}"""
                            "ssap://system/getSystemInfo" ->
                                """{"returnValue":true,"modelName":"OLED55C1"}"""
                            "ssap://com.webos.service.connectionmanager/getStatus" ->
                                """{"returnValue":true,"wired":{"macAddress":"AA:BB:CC:DD:EE:FF"}}"""
                            "ssap://com.webos.service.tvpower/power/getPowerState" ->
                                """{"returnValue":true,"state":"Active"}"""
                            "ssap://system/turnOff" -> {
                                turnedOff.set(true)
                                """{"returnValue":true}"""
                            }
                            else -> """{"returnValue":true}"""
                        }
                        webSocket.send("""{"type":"response","id":$id,"payload":$payload}""")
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
            manifestJson = """{"forcePairing":false,"manifest":{"appVersion":"1.1","manifestVersion":1}}""",
            port = server.port,
        )

        try {
            client.pair(server.hostName)
            withTimeout(15_000) {
                client.state.first { it.link == LinkState.Linked }
            }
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
                while (!turnedOff.get()) delay(20)
            }
            assertTrue(requestedUris.contains("ssap://system/turnOff"))
        } finally {
            client.shutdown()
            runCatching { withTimeout(5_000) { mainClosed.await() } }
            runCatching { withTimeout(5_000) { pointerClosed.await() } }
            runCatching { server.shutdown() }
        }
    }
}
