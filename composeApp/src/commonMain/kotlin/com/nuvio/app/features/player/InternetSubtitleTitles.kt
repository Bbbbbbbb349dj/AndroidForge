package com.nuvio.app.features.player

import com.nuvio.app.features.addons.encodeAddonPathSegment
import com.nuvio.app.features.addons.httpGetTextWithHeaders
import com.nuvio.app.features.home.MetaPreview
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.*

/** Public title lookup independent of installed addons and a user-supplied TMDB key. */
internal suspend fun searchInternetSubtitleTitles(query: String): List<MetaPreview> = supervisorScope {
    val clean = query.trim().take(200)
    if (clean.isEmpty()) return@supervisorScope emptyList()
    listOf("movie", "series").map { type -> async {
        try {
            withTimeoutOrNull(12_000L) {
                parseSubtitleTitleResults(httpGetTextWithHeaders(
                    "https://v3-cinemeta.strem.io/catalog/$type/top/search=${clean.encodeAddonPathSegment()}.json", emptyMap(),
                ), type)
            }.orEmpty()
        } catch (cancelled: CancellationException) { throw cancelled
        } catch (_: Exception) { emptyList() }
    } }.awaitAll().flatten().distinctBy { it.id }.take(24)
}

internal fun parseSubtitleTitleResults(body: String, type: String): List<MetaPreview> =
    Json.parseToJsonElement(body).jsonObject["metas"]?.jsonArray.orEmpty().mapNotNull { element ->
        val obj = element as? JsonObject ?: return@mapNotNull null
        val id = obj["id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
        val name = obj["name"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
        if (!Regex("tt\\d+").matches(id)) return@mapNotNull null
        MetaPreview(id = id, type = type, name = name,
            releaseInfo = obj["releaseInfo"]?.jsonPrimitive?.contentOrNull)
    }

internal expect suspend fun prepareInternetSubtitle(subtitle: AddonSubtitle): String
