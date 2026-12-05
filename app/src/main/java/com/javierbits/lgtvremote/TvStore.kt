package com.javierbits.lgtvremote

import android.content.Context

/**
 * Persisted link with one TV: address, paired client key, model name and MAC (for wake-on-LAN).
 */
class TvStore(context: Context) : TvLinkStore {
    private val prefs = context.applicationContext
        .getSharedPreferences("lg_tv_remote", Context.MODE_PRIVATE)

    override var ip: String?
        get() = prefs.getString("ip", null)
        set(value) = prefs.edit().putString("ip", value).apply()

    override var key: String?
        get() = prefs.getString("key", null)
        set(value) = prefs.edit().putString("key", value).apply()

    override var mac: String?
        get() = prefs.getString("mac", null)
        set(value) = prefs.edit().putString("mac", value).apply()

    override var name: String?
        get() = prefs.getString("name", null)
        set(value) = prefs.edit().putString("name", value).apply()

    override fun save(ip: String, key: String) {
        prefs.edit().putString("ip", ip).putString("key", key).apply()
    }

    override fun clear() {
        prefs.edit().remove("ip").remove("key").remove("mac").remove("name").apply()
    }
}
