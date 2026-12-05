package com.javierbits.lgtvremote

import android.app.Application
import android.content.Context
import android.net.wifi.WifiManager
import androidx.lifecycle.AndroidViewModel
import kotlinx.coroutines.flow.StateFlow

class RemoteViewModel(application: Application) : AndroidViewModel(application) {
    private val manifest = application.assets.open("lg_manifest.json")
        .bufferedReader()
        .use { it.readText() }

    val service = LgTvRemote(
        store = TvStore(application),
        manifestJson = manifest,
        multicastLock = { acquireMulticastLock(application) },
    )

    val state: StateFlow<RemoteState> = service.state

    init {
        service.note("Android ${android.os.Build.VERSION.RELEASE} (API ${android.os.Build.VERSION.SDK_INT})")
    }

    override fun onCleared() {
        service.shutdown()
    }
}

private fun acquireMulticastLock(context: Context): AutoCloseable? {
    val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        ?: return null
    val lock = wifi.createMulticastLock("lg-tv-remote").apply {
        setReferenceCounted(false)
        acquire()
    }
    return AutoCloseable { runCatching { lock.release() } }
}
