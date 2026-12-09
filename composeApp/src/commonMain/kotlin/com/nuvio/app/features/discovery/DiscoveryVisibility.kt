package com.nuvio.app.features.discovery

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.features.home.HomeUiState
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.library.LibraryItem

/** Immutable precomputed lookup shared by recommendation surfaces, not DB work per poster.
 * Search, Library and direct navigation deliberately remain accessible for excluded titles.
 */
internal data class DiscoveryVisibility(val hidden: Set<String> = emptySet(), val ready: Boolean = false) {
    fun allows(item: MetaPreview): Boolean = ready && discoveryKey(item.type, item.id) !in hidden
    fun filter(items: List<MetaPreview>): List<MetaPreview> = if (ready && hidden.isEmpty()) items else items.filter(::allows)
    fun filter(home: HomeUiState): HomeUiState = home.copy(heroItems = filter(home.heroItems),
        sections = home.sections.map { it.copy(items = filter(it.items)) })
}

internal fun buildDiscoveryVisibility(state: DiscoveryStoredState, library: List<LibraryItem>, ready: Boolean): DiscoveryVisibility {
    if (!ready) return DiscoveryVisibility()
    val index = DiscoveryIdentityIndex(state.facts.map { it.title } + state.permanentExclusions.map { it.title } +
        state.feedback.map { it.title } + library.map { DiscoveryTitle(it.id, it.type, it.name, it.imdbId, it.tmdbId) })
    val hidden = buildSet {
        state.permanentExclusions.forEach { exclusion ->
            addAll(exclusion.identityKeys)
            addAll(index.keys(exclusion.title))
        }
        state.feedback.filter { it.feedback == RecommendationFeedback.NOT_INTERESTED || it.feedback == RecommendationFeedback.NEVER_RECOMMEND }
            .forEach { addAll(index.keys(it.title)) }
    }
    return DiscoveryVisibility(hidden, ready = true)
}

/** Discovery catalogues respect feedback; explicit saved/library/search browsing is not erased. */
internal fun catalogUsesDiscoveryExclusions(target: com.nuvio.app.features.catalog.CatalogTarget): Boolean = when (target) {
    is com.nuvio.app.features.catalog.CatalogTarget.MoreLikeThis,
    is com.nuvio.app.features.catalog.CatalogTarget.Addon -> true
    is com.nuvio.app.features.catalog.CatalogTarget.CloudStream -> target.searchQuery.isNullOrBlank()
    else -> false
}

@Composable
internal fun rememberVisibleRecommendations(items: List<MetaPreview>): List<MetaPreview> {
    val visibility by DiscoveryRepository.visibility.collectAsStateWithLifecycle()
    return remember(items, visibility) { visibility.filter(items) }
}
