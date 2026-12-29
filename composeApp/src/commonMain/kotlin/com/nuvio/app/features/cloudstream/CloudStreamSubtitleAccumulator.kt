package com.nuvio.app.features.cloudstream

import com.nuvio.app.features.player.normalizeLanguageCode

/** Per-extraction bounded storage. Equal URL/language/credentials describe the same
 * subtitle even if extractors supply different display names or language aliases. */
internal class CloudStreamSubtitleAccumulator(
    preferredLanguages: List<String>,
    private val capacity: Int = 128,
    private val perLanguageLimit: Int = 24,
) {
    init { require(capacity > 0 && perLanguageLimit > 0) }

    private data class Identity(val url: String, val language: String, val headers: Map<String, String>)
    private val entries = linkedMapOf<Identity, CloudStreamSubtitle>()
    private val counts = mutableMapOf<String, Int>()
    private val normalized = mutableMapOf<String, String>()
    private val preferred = preferredLanguages.mapNotNull(::normalizeLanguageCode)
        .map { it.substringBefore('-') }.toSet()
    private var cachedSnapshot: List<CloudStreamSubtitle>? = null
    var duplicates = 0L
        private set
    var rejected = 0L
        private set
    var replaced = 0L
        private set

    val size get() = entries.size

    private fun normalize(raw: String): String {
        normalized[raw]?.let { return it }
        val language = normalizeLanguageCode(raw) ?: raw.trim().lowercase()
        if (normalized.size < 256) normalized[raw] = language
        return language
    }

    private fun isPreferred(language: String) = language.substringBefore('-') in preferred

    /** Returns true only on a changed retained snapshot. Called under the extraction lock. */
    fun offer(subtitle: CloudStreamSubtitle): Boolean {
        val parsed = parseCloudStreamPlaybackUrl(subtitle.url)
        if (parsed.url.isBlank()) return false
        val language = normalize(subtitle.language)
        val headers = cloudStreamRequestHeaders(parsed.headers, subtitle.headers)
        val key = Identity(parsed.url, language, headers.mapKeys { it.key.lowercase() })
        if (entries.containsKey(key)) {
            duplicates++
            return false
        }
        val count = counts[language] ?: 0
        val limit = if (isPreferred(language)) (perLanguageLimit * 2).coerceAtMost(capacity) else perLanguageLimit
        if (count >= limit) {
            rejected++
            return false
        }
        if (entries.size >= capacity) {
            // Do not sacrifice the sole entry for an existing language just to
            // keep another mirror for a language already represented. Preferred
            // languages may displace less preferred entries.
            val victim = entries.keys.asSequence()
                .filter { old ->
                    val oldCount = counts[old.language] ?: 0
                    (!isPreferred(old.language) && isPreferred(language)) ||
                        (isPreferred(old.language) == isPreferred(language) && oldCount > count + 1)
                }
                .maxWithOrNull(compareBy<Identity> { if (isPreferred(it.language)) 0 else 1 }
                    .thenBy { counts[it.language] ?: 0 })
            if (victim == null) {
                rejected++
                return false
            }
            entries.remove(victim)
            val remaining = (counts[victim.language] ?: 1) - 1
            if (remaining <= 0) counts.remove(victim.language) else counts[victim.language] = remaining
            replaced++
        }
        entries[key] = subtitle.copy(url = parsed.url, language = language, headers = headers)
        counts[language] = (counts[language] ?: 0) + 1
        cachedSnapshot = null
        return true
    }

    fun snapshot(): List<CloudStreamSubtitle> =
        cachedSnapshot ?: entries.values.toList().also { cachedSnapshot = it }
}
