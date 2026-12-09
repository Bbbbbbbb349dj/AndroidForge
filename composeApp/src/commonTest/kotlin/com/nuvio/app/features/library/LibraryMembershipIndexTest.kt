package com.nuvio.app.features.library

import com.nuvio.app.features.collection.Collection
import com.nuvio.app.features.collection.CollectionFolder
import com.nuvio.app.features.collection.CollectionSource
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.tracking.TrackingLibrarySnapshot
import com.nuvio.app.features.tracking.TrackingLibraryTab
import com.nuvio.app.features.tracking.TrackingLibraryTabKind
import kotlin.test.*

class LibraryMembershipIndexTest {
    private fun item(id: String = "tt123", type: String = "movie", keys: Set<String> = setOf(LocalLibraryCategory.PLAN_TO_WATCH.key), name: String = "Title") =
        LibraryItem(id = id, type = type, name = name, listKeys = keys, savedAtEpochMs = 1L)
    private fun identity(id: String = "tt123", type: String = "movie") = LibraryContentIdentity(id, type)
    private fun customTab(name: String) = TrackingLibraryTab("future:user-list", name, null, TrackingLibraryTabKind.PERSONAL)

    @Test fun unsavedAndSameNameDifferentTitleHaveNoBadges() {
        val index = LibraryMembershipIndex.build(listOf(item()), localLibraryCategoryTabs())
        assertTrue(index.badgesFor(identity("tt999")).isEmpty())
        assertTrue(index.badgesFor(identity(type = "series")).isEmpty())
        assertTrue(index.badgesFor(null).isEmpty())
    }

    @Test fun multipleMembershipsAreDeduplicatedByKeyNotName() {
        val title = item(keys = setOf(LocalLibraryCategory.COMPLETED.key, LocalLibraryCategory.FAVOURITES.key))
        val index = LibraryMembershipIndex.build(listOf(title, title), localLibraryCategoryTabs())
        assertEquals(listOf("Completed", "Favourites"), index.badgesFor(identity()).map { it.title })
    }

    @Test fun actualNamesAreDynamicAndFutureCategoriesNeedNoRendererChange() {
        val saved = item(keys = setOf("future:user-list"))
        val before = LibraryMembershipIndex.build(emptyList(), emptyList(), listOf(TrackingLibrarySnapshot(items = listOf(saved), tabs = listOf(customTab("Cinema club")))))
        assertEquals("Cinema club", before.badgesFor(identity()).single().title)
        val renamed = LibraryMembershipIndex.build(emptyList(), emptyList(), listOf(TrackingLibrarySnapshot(items = listOf(saved), tabs = listOf(customTab("Weekend films")))))
        assertEquals("Weekend films", renamed.badgesFor(identity()).single().title)
        val deleted = LibraryMembershipIndex.build(emptyList(), emptyList(), listOf(TrackingLibrarySnapshot(items = listOf(saved))))
        assertTrue(deleted.badgesFor(identity()).isEmpty())
    }

    @Test fun newLocalCategoryMetadataIsRespectedWithoutHardcodingItsName() {
        val saved = item(keys = setOf("future:user-list"))
        val index = LibraryMembershipIndex.build(listOf(saved), listOf(customTab("A new category")))
        assertEquals("A new category", index.badgesFor(identity()).single().title)
    }

    @Test fun providerSectionMembershipsWorkWithoutListKeys() {
        val saved = item(keys = emptySet())
        val snapshot = TrackingLibrarySnapshot(tabs = listOf(customTab("From section")),
            sections = listOf(LibrarySection("future:user-list", "Do not use stale label", listOf(saved))))
        assertEquals("From section", LibraryMembershipIndex.build(emptyList(), emptyList(), listOf(snapshot)).badgesFor(identity()).single().title)
    }

    @Test fun onlyExplicitExternalIdentifiersLinkDifferentCatalogues() {
        val saved = item("provider:opaque", "series").copy(imdbId = "tt123", tmdbId = 42)
        val index = LibraryMembershipIndex.build(listOf(saved), localLibraryCategoryTabs())
        val expected = index.badgesFor(identity("provider:opaque", "series"))
        assertEquals(expected, index.badgesFor(identity("imdb:TT123", "tv")))
        assertEquals(expected, index.badgesFor(identity("TMDB:00042", "show")))
        assertTrue(index.badgesFor(identity("provider:other", "series")).isEmpty())
        assertTrue(index.badgesFor(identity("tt123", "movie")).isEmpty())
    }

    @Test fun confirmedIdentifierCrosswalkSharesAllMembershipsInBothDirections() {
        val saved = item("tt123").copy(imdbId = "tt123", tmdbId = 42)
        val folderMember = item("tmdb:42", keys = emptySet())
        val index = LibraryMembershipIndex.build(listOf(saved), localLibraryCategoryTabs(),
            extraSections = listOf(LibrarySection("folder:c:f", "My real folder", listOf(folderMember))))
        assertEquals(index.badgesFor(identity("tmdb:42")), index.badgesFor(identity("tt123")))
        assertEquals(setOf("Plan to watch", "My real folder"), index.badgesFor(identity()).map { it.title }.toSet())
    }

    @Test fun opaqueProviderIdentifiersAreNotLowercasedOrStripped() {
        val index = LibraryMembershipIndex.build(listOf(item("cs3:Alpha:42")), localLibraryCategoryTabs())
        assertTrue(index.badgesFor(identity("cs3:alpha:42")).isEmpty())
        assertTrue(index.badgesFor(identity("42")).isEmpty())
    }

    @Test fun largeConfirmedAliasGroupsRemainDeduplicatedWithoutRecursiveTraversal() {
        val items = (1..5000).map { item("provider:$it").copy(imdbId = "tt123", tmdbId = 42) }
        val index = LibraryMembershipIndex.build(items, localLibraryCategoryTabs())
        assertEquals(1, index.badgesFor(identity()).size)
        assertEquals(index.badgesFor(identity()), index.badgesFor(identity("provider:1")))
        assertEquals(index.badgesFor(identity()), index.badgesFor(identity("provider:5000")))
    }

    @Test fun conflictingCrosswalksDoNotMergeUncertainTitles() {
        val left = item("provider:left").copy(imdbId = "tt123", tmdbId = 42)
        val right = item("provider:right").copy(imdbId = "tt999", tmdbId = 42)
        val index = LibraryMembershipIndex.build(listOf(left, right), localLibraryCategoryTabs())
        assertTrue(index.badgesFor(identity("tmdb:42")).isEmpty())
        assertEquals(1, index.badgesFor(identity("provider:left")).size)
        assertEquals(1, index.badgesFor(identity("provider:right")).size)
    }

    @Test fun removalsMovesAndProfileResetReplaceInsteadOfAccumulating() {
        val before = LibraryMembershipIndex.build(listOf(item()), localLibraryCategoryTabs())
        val after = LibraryMembershipIndex.build(listOf(item(keys = setOf(LocalLibraryCategory.COMPLETED.key))), localLibraryCategoryTabs())
        assertNotEquals(before.badgesFor(identity()), after.badgesFor(identity()))
        assertEquals("Completed", after.badgesFor(identity()).single().title)
        assertTrue(LibraryMembershipIndex().badgesFor(identity()).isEmpty())
    }

    @Test fun overflowCountsUniqueCategoriesAndPreservesFullNames() {
        val badges = (1..6).map { LibraryMembershipBadge("list:$it", "My long category $it", LibraryBadgeIcon.List) }
        val layout = libraryBadgeLayout(badges + badges[0])
        assertEquals(2, layout.visible.size)
        assertEquals(4, layout.overflow.size)
        assertEquals(badges, layout.visible + layout.overflow)
    }

    @Test fun appearanceToggleDefaultsOnAndRoundTripsWithoutChangingOtherSettings() {
        val previous = decodeLibraryDisplaySettings("""{"layout_mode":"VERTICAL","selected_section_key":"mine"}""")
        assertTrue(previous.showLibraryBadges)
        val restored = decodeLibraryDisplaySettings(encodeLibraryDisplaySettings(previous.copy(showLibraryBadges = false)))
        assertEquals(previous.copy(showLibraryBadges = false), restored)
        assertTrue(decodeLibraryDisplaySettings(null).showLibraryBadges)
    }

    @Test fun confirmedFoldersPersistRenameDeleteAndRespectSourceChanges() {
        val source = CollectionSource(provider = "tmdb", tmdbId = 5)
        val folder = CollectionFolder("folder-1", "Space stories", sources = listOf(source))
        val collection = Collection("collection-1", "My cinema", folders = listOf(folder))
        val cache = LibraryFolderMembershipCache()
        cache.record(collection.id, folder.id, source, listOf(MetaPreview("tt123", "movie", "Title")), reset = true)
        val restored = LibraryFolderMembershipCache().also { it.decode(cache.encode()) }
        val renamed = collection.copy(title = "Renamed collection", folders = listOf(folder.copy(title = "Renamed folder")))
        val sections = restored.sections(listOf(renamed))
        assertEquals(setOf("Renamed folder", "Renamed collection"), sections.map { it.displayTitle }.toSet())
        val index = LibraryMembershipIndex.build(emptyList(), emptyList(), extraSections = sections)
        assertEquals(2, index.badgesFor(identity()).size)
        assertTrue(restored.sections(listOf(collection.copy(folders = emptyList()))).isEmpty())
        assertTrue(restored.sections(listOf(collection.copy(folders = listOf(folder.copy(sources = listOf(source.copy(tmdbId = 6))))))).isEmpty())
        assertTrue(restored.sections(emptyList()).isEmpty())
    }

    @Test fun folderResetRemovesStaleResultsAndUnknownTitlesAreNotInvented() {
        val source = CollectionSource(provider = "tmdb", tmdbId = 5)
        val collection = Collection("c", "C", folders = listOf(CollectionFolder("f", "F", sources = listOf(source))))
        val cache = LibraryFolderMembershipCache()
        cache.record("c", "f", source, listOf(MetaPreview("tt123", "movie", "A")), reset = true)
        cache.record("c", "f", source, listOf(MetaPreview("tt456", "movie", "B")), reset = false)
        assertEquals(2, cache.sections(listOf(collection)).first().items.size)
        cache.record("c", "f", source, listOf(MetaPreview("tt456", "movie", "B")), reset = true)
        val index = LibraryMembershipIndex.build(emptyList(), emptyList(), extraSections = cache.sections(listOf(collection)))
        assertTrue(index.badgesFor(identity()).isEmpty())
        assertEquals(2, index.badgesFor(identity("tt456")).size)
        cache.clear()
        assertTrue(cache.sections(listOf(collection)).isEmpty())
    }
}
