package com.javierbits.lgtvremote

/**
 * Persisted link with a TV. Implemented by [TvStore] on device, in memory in tests.
 */
interface TvLinkStore {
    var ip: String?
    var key: String?
    var mac: String?
    var name: String?

    fun save(ip: String, key: String)
    fun clear()
}
