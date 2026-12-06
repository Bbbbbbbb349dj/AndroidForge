@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package com.nuvio.app.features.player

import androidx.media3.datasource.DataSpec
import java.security.MessageDigest

/** Authentication/query isolation only. Resource validator/version revalidation is a separate requirement. */
internal fun playbackCacheIdentity(dataSpec: DataSpec, defaultHeaders: Map<String, String>): String {
    val digest = MessageDigest.getInstance("SHA-256")
    fun field(value: String) {
        val bytes = value.toByteArray(Charsets.UTF_8)
        digest.update("${bytes.size}:".toByteArray(Charsets.US_ASCII))
        digest.update(bytes)
    }
    field("playback-cache-auth-v2")
    field(dataSpec.uri.toString()) // Query strings can identify both resource version and access context.
    field(dataSpec.key.orEmpty())
    val effective = linkedMapOf<String, String>()
    defaultHeaders.forEach { (key, value) -> effective[key.lowercase(java.util.Locale.ROOT)] = value }
    dataSpec.httpRequestHeaders.forEach { (key, value) -> effective[key.lowercase(java.util.Locale.ROOT)] = value }
    effective.toSortedMap().forEach { (key, value) ->
        if (key != "range") { field(key); field(value) }
    }
    // Persist only an opaque digest, never the signed URI or authorization material.
    return digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
}
