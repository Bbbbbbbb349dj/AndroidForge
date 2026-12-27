package com.nuvio.app.features.downloads

private val localTitleSeparators = Regex("""[^\p{L}\p{N}]+""")
private val imdbIdPattern = Regex("tt[0-9]+")
private val nuvioSuffix = Regex("""_([0-9a-z]{8,9})_([0-9a-z]{1,8})$""")

/** DownloadsRepository.nextDownloadId writes epoch milliseconds and positive ordinal in base 36. */
internal fun stripNuvioDownloadSuffix(stem: String): String {
    val match = nuvioSuffix.find(stem) ?: return stem
    val date = match.groupValues[1].toLongOrNull(36) ?: return stem
    val ordinal = match.groupValues[2].toLongOrNull(36) ?: return stem
    if (date !in 1577836800000L..2524608000000L || ordinal <= 0L || match.range.first == 0) return stem
    return stem.substring(0, match.range.first)
}

internal data class LocalMatchCandidate(val id: String, val name: String, val year: Int?, val type: String)
internal fun normalizedLocalTitle(value: String): String =
    value.lowercase().replace(localTitleSeparators, " ").trim()

/** A search rank or partial prefix alone is never sufficient evidence of identity. */
internal fun chooseLocalMatch(title: String, year: Int?, type: String, candidates: List<LocalMatchCandidate>): LocalMatchCandidate? {
    val target = normalizedLocalTitle(title)
    if (target.isBlank()) return null
    val matches = candidates.filter {
        it.type.equals(type, true) && it.id.matches(imdbIdPattern) &&
            (year == null || it.year == year) && normalizedLocalTitle(it.name) == target
    }.distinctBy { it.id }
    return matches.singleOrNull()
}
