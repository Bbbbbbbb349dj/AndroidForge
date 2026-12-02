package com.nuvio.app.features.cloudstream

import com.lagradost.cloudstream3.utils.ExtractorLink

/** Preserve engine-only metadata (DRM, playlist slices, per-audio headers and interceptor source)
 * across the shared StreamItem adapter. Bounded and short lived: this is not a URL refresh cache.
 * The active CS3IPlayer retains its own link after lookup.
 */
internal object CloudStreamExtractedLinkStore {
    private data class Entry(val link: ExtractorLink, val at: Long)
    private val entries = LinkedHashMap<String, Entry>()
    @Synchronized fun put(link: ExtractorLink) {
        val now = android.os.SystemClock.elapsedRealtime()
        entries.entries.removeAll { now - it.value.at > 30 * 60_000L }
        entries.remove(link.url.substringBefore('|'))
        entries[link.url.substringBefore('|')] = Entry(link, now)
        while (entries.size > 128) entries.remove(entries.keys.first())
    }
    @Synchronized fun get(url: String): ExtractorLink? {
        val entry = entries[url] ?: return null
        if (android.os.SystemClock.elapsedRealtime() - entry.at > 30 * 60_000L) {
            entries.remove(url)
            return null
        }
        return entry.link
    }
}
