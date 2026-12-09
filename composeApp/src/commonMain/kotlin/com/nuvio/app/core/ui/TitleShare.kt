package com.nuvio.app.core.ui

import androidx.compose.runtime.Composable
import com.nuvio.app.features.home.MetaPreview

/** Share public metadata links only; never include provider/stream URLs or account headers. */
internal fun titleShareText(item: MetaPreview, imdbId: String? = null): String {
    val imdb = (imdbId ?: item.id.removePrefix("imdb:")).takeIf { it.matches(Regex("tt[0-9]+")) }
    val tmdb = item.id.takeIf { it.startsWith("tmdb:") }?.substringAfter(':')?.toIntOrNull()?.takeIf { it > 0 }
    val url = when {
        imdb != null -> "https://www.imdb.com/title/$imdb/"
        tmdb != null && item.type.lowercase() in setOf("movie", "series", "tv", "show") -> "https://www.themoviedb.org/${if (item.type == "movie") "movie" else "tv"}/$tmdb"
        else -> null
    }
    return listOfNotNull(item.name, item.releaseInfo, url).joinToString("\n")
}

@Composable
internal expect fun rememberTitleShare(): (String) -> Unit
