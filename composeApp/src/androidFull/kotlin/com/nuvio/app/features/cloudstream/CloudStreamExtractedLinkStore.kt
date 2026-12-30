package com.nuvio.app.features.cloudstream

import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.USER_AGENT
import com.nuvio.app.features.player.ProviderPlaybackTransport
import com.nuvio.app.features.profiles.ProfileRepository
import com.nuvio.app.features.streams.StreamItem
import com.nuvio.app.features.streams.cloudStreamAddonId

/** Bounded process-local native link metadata. Never retained across a profile
 * switch, persisted, or looked up by an ambiguous URL alone. */
internal object CloudStreamExtractedLinkStore {
    internal data class Entry(
        val link: ExtractorLink, val owner: String, val profile: Int,
        val apiName: String, val route: String, val at: Long,
    )
    private val entries = LinkedHashMap<Long, Entry>()
    private var sequence = 0L
    private const val TTL_MS = 30 * 60_000L
    private const val MAX_ENTRIES = 128

    @Synchronized
    fun put(link: ExtractorLink, owner: String, provider: MainAPI, routeApiName: String, route: String, profile: Int): Long? {
        if (profile != ProfileRepository.activeProfileId) return null
        val now = android.os.SystemClock.elapsedRealtime()
        entries.entries.removeAll { now - it.value.at > TTL_MS || it.value.profile != profile }
        val parsed = parseCloudStreamPlaybackUrl(link.url)
        val supplied = cloudStreamRequestHeaders(parsed.headers, link.headers, link.referer)
        val headers = if (supplied.keys.none { it.equals("User-Agent", true) }) supplied + ("User-Agent" to USER_AGENT) else supplied
        if (requiresProviderTransport(provider)) {
            ProviderPlaybackTransport.register(parsed.url, headers, owner, profile) {
                provider.getVideoInterceptor(link)
            }
        }
        val handle = ++sequence
        entries[handle] = Entry(link, owner, profile, routeApiName, route, now)
        while (entries.size > MAX_ENTRIES) entries.remove(entries.keys.first())
        return handle
    }

    fun requiresProviderTransport(provider: MainAPI): Boolean = runCatching {
        provider.javaClass.getMethod("getVideoInterceptor", ExtractorLink::class.java).declaringClass != MainAPI::class.java
    }.getOrDefault(false)

    @Synchronized
    fun get(stream: StreamItem): Entry? {
        val handle = stream.nativeActionHandle ?: return null
        val entry = entries[handle] ?: return null
        if (entry.profile != ProfileRepository.activeProfileId ||
            android.os.SystemClock.elapsedRealtime() - entry.at > TTL_MS) {
            entries.remove(handle)
            return null
        }
        if (stream.addonId != cloudStreamAddonId(entry.owner) ||
            stream.playableDirectUrl != parseCloudStreamPlaybackUrl(entry.link.url).url) return null
        return entry
    }

    @Synchronized fun clearOwner(owner: String) {
        entries.entries.removeAll { it.value.owner == owner }
    }
    @Synchronized fun clear() { entries.clear() }
}
