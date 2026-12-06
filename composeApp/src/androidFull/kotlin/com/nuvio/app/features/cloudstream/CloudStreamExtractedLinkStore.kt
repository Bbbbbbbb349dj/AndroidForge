package com.nuvio.app.features.cloudstream

import com.lagradost.cloudstream3.utils.ExtractorLink

/** Preserve engine-only metadata (DRM, playlist slices, per-audio headers and interceptor source)
 * across the shared StreamItem adapter. Bounded and short lived: this is not a URL refresh cache.
 * Metadata stays scoped to source credentials; discovery does not select a separate player.
 */
internal object CloudStreamExtractedLinkStore {
    private data class Entry(val link: ExtractorLink, val at: Long)
    private data class Key(val url: String, val headers: Map<String, String>)
    private fun key(url: String, headers: Map<String, String>) = Key(url,
        com.nuvio.app.features.player.sanitizePlaybackHeaders(headers).mapKeys { it.key.lowercase() })
    private val entries = LinkedHashMap<Key, Entry>()
    @Synchronized fun put(link: ExtractorLink) {
        val now = android.os.SystemClock.elapsedRealtime()
        entries.entries.removeAll { now - it.value.at > 30 * 60_000L }
        val parsed = parseCloudStreamPlaybackUrl(link.url)
        val identity = key(parsed.url, cloudStreamRequestHeaders(parsed.headers, link.headers, link.referer))
        entries.remove(identity)
        entries[identity] = Entry(link, now)
        while (entries.size > 128) entries.remove(entries.keys.first())
    }
    @Synchronized fun get(url: String, headers: Map<String, String>): ExtractorLink? {
        val identity = key(url, headers)
        val entry = entries[identity] ?: return null
        if (android.os.SystemClock.elapsedRealtime() - entry.at > 30 * 60_000L) {
            entries.remove(identity)
            return null
        }
        return entry.link
    }
}
