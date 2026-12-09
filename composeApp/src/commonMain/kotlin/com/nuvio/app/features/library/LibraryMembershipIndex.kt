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
            val aliasGroups = mutableListOf<Set<String>>()
            val imdbEvidence = mutableMapOf<String, MutableSet<String>>()
            val tmdbEvidence = mutableMapOf<String, MutableSet<Int>>()
            fun add(item: LibraryItem, badge: LibraryMembershipBadge) {
                if (badge.title.isBlank() || item.id.isBlank()) return
                val aliases = libraryMembershipAliases(item)
                aliasGroups += aliases
                aliases.forEach { identity ->
                    result.getOrPut(identity) { linkedMapOf() }[badge.key] = badge
                    item.imdbId?.takeIf { it.matches(ImdbMembershipId) }?.let {
                        imdbEvidence.getOrPut(identity) { mutableSetOf() }.add(it.lowercase())
                    }
                    item.id.trim().takeIf { it.matches(ImdbMembershipId) }?.let {
                        imdbEvidence.getOrPut(identity) { mutableSetOf() }.add(it.lowercase())
                    }
                    item.tmdbId?.takeIf { it > 0 }?.let {
                        tmdbEvidence.getOrPut(identity) { mutableSetOf() }.add(it)
                    }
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
            // Conflicting supplied crosswalks are uncertain matches. Omit the ambiguous
            // alias rather than merge memberships from demonstrably different titles.
            val ambiguous = imdbEvidence.filterValues { it.size > 1 }.keys + tmdbEvidence.filterValues { it.size > 1 }.keys
            val parent = mutableMapOf<String, String>()
            fun root(key: String): String {
                var current = key
                while (true) {
                    val next = parent.getOrPut(current) { current }
                    if (next == current) break
                    current = next
                }
                val resolved = current
                current = key
                while (current != resolved) {
                    val next = parent[current] ?: break
                    parent[current] = resolved
                    current = next
                }
                return resolved
            }
            aliasGroups.forEach { aliases ->
                val safe = aliases.filterNot { it in ambiguous }
                val first = safe.firstOrNull() ?: return@forEach
                safe.drop(1).forEach { parent[root(it)] = root(first) }
            }
            val grouped = linkedMapOf<String, LinkedHashMap<String, LibraryMembershipBadge>>()
            result.filterKeys { it !in ambiguous }.forEach { (alias, badges) ->
                grouped.getOrPut(root(alias)) { linkedMapOf() }.putAll(badges)
            }
            return LibraryMembershipIndex(result.keys.filterNot { it in ambiguous }.associateWith { alias ->
                grouped[root(alias)]?.values?.toList().orEmpty()
            })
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
            raw.matches(ImdbMembershipId) -> raw.lowercase()
            raw.matches(PrefixedImdbMembershipId) -> raw.substringAfter(':').lowercase()
            raw.matches(TmdbMembershipId) -> "tmdb:${raw.substringAfter(':').toLongOrNull() ?: raw.substringAfter(':')}"
            else -> raw // Opaque provider identifiers are case-sensitive and keep their namespace.
        }
    }
    return "$type|$id"
}

internal fun libraryMembershipAliases(item: LibraryItem): Set<String> = buildSet {
    add(libraryMembershipIdentityKey(LibraryContentIdentity(item.id, item.type)))
    item.imdbId?.takeIf { it.matches(ImdbMembershipId) }?.let {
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

private val ImdbMembershipId = Regex("(?i)tt[0-9]+")
private val PrefixedImdbMembershipId = Regex("(?i)imdb:tt[0-9]+")
private val TmdbMembershipId = Regex("(?i)tmdb:[0-9]+")
