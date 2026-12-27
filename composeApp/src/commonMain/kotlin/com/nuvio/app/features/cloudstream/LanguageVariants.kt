package com.nuvio.app.features.cloudstream

private const val variantPrefix = "nuvio-cs-variants-v1:"

// Only pair unique positive episode identities within one provider response.
// Ambiguous duplicates, missing numbers and specials stay separate.
internal fun groupLanguageVariants(rows: List<Pair<String, CloudStreamEpisode>>): List<CloudStreamEpisode> {
    val groups = rows.groupBy { (_, ep) -> (ep.season to ep.episode) }
    val emitted = mutableSetOf<Pair<Int?, Int?>>()
    return rows.mapNotNull { (_, ep) ->
        val key = (ep.season to ep.episode)
        val pair = groups.getValue(key)
        if ((ep.episode ?: 0) <= 0 || (ep.season ?: 1) <= 0 || pair.size != 2 ||
            pair.map { it.first }.toSet() != setOf("Subbed", "Dubbed")) return@mapNotNull ep
        if (!emitted.add(key)) return@mapNotNull null
        val sub = pair.first { it.first == "Subbed" }.second
        val dub = pair.first { it.first == "Dubbed" }.second
        sub.copy(data = variantPrefix + sub.data.length + ":" + sub.data + dub.data,
            posterUrl = sub.posterUrl ?: dub.posterUrl, description = sub.description ?: dub.description)
    }
}

internal fun decodeLanguageVariants(value: String): List<Pair<String,String>>? {
    if (!value.startsWith(variantPrefix)) return null
    val payload = value.removePrefix(variantPrefix)
    val size = payload.substringBefore(':').toIntOrNull() ?: return null
    val body = payload.substringAfter(':')
    if (size !in 1 until body.length) return null
    return listOf("Subbed" to body.take(size), "Dubbed" to body.drop(size))
}
