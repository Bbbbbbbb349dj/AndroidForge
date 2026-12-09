package com.nuvio.app.features.library

import com.nuvio.app.features.tracking.TrackingLibrarySnapshot
import com.nuvio.app.features.tracking.TrackingLibraryTab
import com.nuvio.app.features.tracking.TrackingLibraryTabKind

/** Stable identifiers only: never infer identity from a title, year, artwork or URL. */
data class LibraryContentIdentity(val id: String, val type: String)

enum class LibraryBadgeIcon { Bookmark, Check, Heart, List, Folder, Collection }

data class LibraryMembershipBadge(
    val key: String,
    val title: String,
    val icon: LibraryBadgeIcon,
)

/** Immutable, shared projection. Building is O(memberships); poster lookup is O(1). */
data class LibraryMembershipIndex internal constructor(
    private val memberships: Map<String, List<LibraryMembershipBadge>> = emptyMap(),
) {
    fun badgesFor(identity: LibraryContentIdentity?): List<LibraryMembershipBadge> =
        identity?.let { memberships[libraryMembershipIdentityKey(it)] }.orEmpty()

    companion object {
        fun build(
            localItems: List<LibraryItem>,
            localTabs: List<TrackingLibraryTab>,
            providers: List<TrackingLibrarySnapshot> = emptyList(),
            extraSections: List<LibrarySection> = emptyList(),
        ): LibraryMembershipIndex {
            val result = linkedMapOf<String, LinkedHashMap<String, LibraryMembershipBadge>>()
            fun add(item: LibraryItem, badge: LibraryMembershipBadge) {
                if (badge.title.isBlank() || item.id.isBlank()) return
                libraryMembershipAliases(item).forEach { identity ->
                    result.getOrPut(identity) { linkedMapOf() }[badge.key] = badge
                }
            }
            val tabs = localTabs.associateBy { it.key }
            localItems.forEach { item ->
                // Legacy saved titles inherit the same default as the existing Library picker.
                (item.effectiveLocalCategoryKeys() + item.listKeys).forEach { key ->
                    tabs[key]?.let { tab -> add(item, tab.toMembershipBadge()) }
                }
            }
            providers.forEach { snapshot ->
                val providerTabs = snapshot.tabs.associateBy { it.key }
                snapshot.items.forEach { item ->
                    item.listKeys.forEach { key ->
                        providerTabs[key]?.let { tab -> add(item, tab.toMembershipBadge()) }
                    }
                }
                // Some adapters expose membership through sections rather than item.listKeys.
                snapshot.sections.forEach { section ->
                    val tab = providerTabs[section.type] ?: return@forEach
                    section.items.forEach { add(it, tab.toMembershipBadge()) }
                }
            }
            extraSections.forEach { section ->
                val badge = LibraryMembershipBadge(section.type, section.displayTitle,
                    if (section.type.startsWith("folder:")) LibraryBadgeIcon.Folder else LibraryBadgeIcon.Collection)
                section.items.forEach { add(it, badge) }
            }
            return LibraryMembershipIndex(result.mapValues { it.value.values.toList() })
        }
    }
}

internal fun libraryMembershipIdentityKey(identity: LibraryContentIdentity): String {
    val type = when (val raw = identity.type.trim().lowercase()) {
        "film" -> "movie"
        "tv", "show" -> "series"
        else -> raw
    }
    val id = identity.id.trim().let { raw ->
        when {
            raw.matches(Regex("(?i)tt[0-9]+")) -> raw.lowercase()
            raw.matches(Regex("(?i)(imdb:tt)[0-9]+")) -> raw.substringAfter(':').lowercase()
            raw.matches(Regex("(?i)tmdb:[0-9]+")) -> "tmdb:${raw.substringAfter(':').toLongOrNull() ?: raw.substringAfter(':')}"
            else -> raw // Opaque provider identifiers are case-sensitive and keep their namespace.
        }
    }
    return "$type|$id"
}

internal fun libraryMembershipAliases(item: LibraryItem): Set<String> = buildSet {
    add(libraryMembershipIdentityKey(LibraryContentIdentity(item.id, item.type)))
    item.imdbId?.takeIf { it.matches(Regex("(?i)tt[0-9]+")) }?.let {
        add(libraryMembershipIdentityKey(LibraryContentIdentity(it, item.type)))
    }
    item.tmdbId?.takeIf { it > 0 }?.let {
        add(libraryMembershipIdentityKey(LibraryContentIdentity("tmdb:$it", item.type)))
    }
}

private fun TrackingLibraryTab.toMembershipBadge(): LibraryMembershipBadge = LibraryMembershipBadge(
    key = key,
    title = title, // The Library's actual label; no duplicated category-name table.
    icon = when (LocalLibraryCategory.fromKey(key)) {
        LocalLibraryCategory.COMPLETED -> LibraryBadgeIcon.Check
        LocalLibraryCategory.FAVOURITES -> LibraryBadgeIcon.Heart
        else -> when (kind) {
            TrackingLibraryTabKind.WATCHLIST -> LibraryBadgeIcon.Bookmark
            TrackingLibraryTabKind.STATUS -> LibraryBadgeIcon.Check
            else -> LibraryBadgeIcon.List
        }
    },
)

/** Keep overflow semantics testable independently of the UI and screen size. */
internal data class LibraryBadgeLayout(val visible: List<LibraryMembershipBadge>, val overflow: List<LibraryMembershipBadge>)
internal fun libraryBadgeLayout(badges: List<LibraryMembershipBadge>, maxVisible: Int = 2): LibraryBadgeLayout {
    val unique = badges.distinctBy { it.key }
    val limit = maxVisible.coerceAtLeast(0)
    return LibraryBadgeLayout(unique.take(limit), unique.drop(limit))
}
