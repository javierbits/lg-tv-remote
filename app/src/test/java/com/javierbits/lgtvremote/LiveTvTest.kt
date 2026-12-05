package com.javierbits.lgtvremote

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Test
import java.io.File

/**
 * Opt-in check against a real TV: `LG_TV_IP=192.168.1.20 ./gradlew :app:testDebugUnitTest`.
 * Skips when the variable is absent. Pairing leaves a PIN prompt on the TV and cancels.
 */
class LiveTvTest {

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
    fun reachesPinPrompt() = runBlocking {
        val ip = System.getenv("LG_TV_IP")
        if (ip.isNullOrBlank()) {
            println("LG_TV_IP not set, skipping live TV check")
            return@runBlocking
        }
        val manifest = File("src/main/assets/lg_manifest.json").readText()
        val client = LgTvRemote(MemoryStore(), manifest)
        println("LIVE: pairing with $ip")
        try {
            client.pair(ip)
            withTimeout(20_000) {
                var last = LinkState.Unlinked
                while (last != LinkState.AwaitingPin && last != LinkState.Error && last != LinkState.AwaitingApproval) {
                    last = client.state.value.link
                    if (last != LinkState.Unlinked) {
                        println("LIVE state: $last / ${client.state.value.message}")
                    }
                    delay(100)
                }
            }
            println("LIVE final: ${client.state.value}")
            if (client.state.value.link == LinkState.AwaitingPin) {
                val pin = System.getenv("LG_TV_PIN") ?: "000000"
                println("LIVE submitting pin $pin")
                client.submitPin(pin)
                delay(4_000)
                println("LIVE after pin: ${client.state.value}")
            }
        } finally {
            client.cancelPairing()
            client.shutdown()
        }
    }
}
