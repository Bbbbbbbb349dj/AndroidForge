package com.nuvio.app.features.player

import android.os.SystemClock
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import com.nuvio.app.features.profiles.ProfileRepository

/** Optional extension-provided interceptor, scoped to a single extracted media identity. */
internal object ProviderPlaybackTransport {
    private data class Key(val profile: Int, val url: String, val headers: Map<String, String>)
    private data class Entry(val owner: String, val created: Long, val interceptor: Interceptor?)
    private val entries = LinkedHashMap<Key, Entry>()
    private const val MAX_ENTRIES = 128
    private const val TTL_MS = 30 * 60_000L

    private fun key(url: String, headers: Map<String, String>, profile: Int) =
        Key(profile, url, sanitizePlaybackHeaders(headers).mapKeys { it.key.lowercase() })

    @Synchronized
    fun register(url: String, headers: Map<String, String>, owner: String, profile: Int, factory: () -> Interceptor?) {
        if (profile != ProfileRepository.activeProfileId) return
        val origin = url.toHttpUrlOrNull() ?: return
        val now = SystemClock.elapsedRealtime()
        entries.entries.removeAll { now - it.value.created > TTL_MS || it.key.profile != profile }
        val identity = key(url, headers, profile)
        val previous = entries.remove(identity)
        if (previous != null && previous.owner != owner) {
            // Two providers returned indistinguishable links: do not apply either one's private transport.
            entries[identity] = Entry("", now, null)
        } else {
            val interceptor by lazy(LazyThreadSafetyMode.SYNCHRONIZED) { factory() }
            entries[identity] = Entry(owner, now, Interceptor { chain ->
                val target = chain.request().url
                // Never use this provider's interceptor for unrelated origins or loopback/local files.
                if (ProfileRepository.activeProfileId == profile && target.scheme == origin.scheme && target.host == origin.host && target.port == origin.port) {
                    try {
                        interceptor?.intercept(chain) ?: chain.proceed(chain.request())
                    } catch (error: LinkageError) {
                        throw java.io.IOException("Extension playback API is incompatible", error)
                    } catch (error: RuntimeException) {
                        throw java.io.IOException("Extension playback interceptor failed", error)
                    }
                } else chain.proceed(chain.request())
            })
        }
        while (entries.size > MAX_ENTRIES) entries.remove(entries.keys.first())
    }

    @Synchronized
    fun find(url: String, headers: Map<String, String>): Interceptor? {
        val identity = key(url, headers, ProfileRepository.activeProfileId)
        val entry = entries[identity] ?: return null
        if (SystemClock.elapsedRealtime() - entry.created > TTL_MS) {
            entries.remove(identity)
            return null
        }
        return entry.interceptor
    }

    @Synchronized fun clearOwner(owner: String) {
        entries.entries.removeAll { it.value.owner == owner }
    }
}
