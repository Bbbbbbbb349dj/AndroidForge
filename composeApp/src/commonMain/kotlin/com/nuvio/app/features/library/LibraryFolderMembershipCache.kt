package com.nuvio.app.features.library

import com.nuvio.app.features.collection.Collection
import com.nuvio.app.features.collection.CollectionSource
import com.nuvio.app.features.home.MetaPreview
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Confirmed, loaded catalogue results only. Never downloads a catalogue for each poster. */
@Serializable
internal data class ConfirmedFolderMembership(
    val collectionId: String,
    val folderId: String,
    val source: CollectionSource,
    val titles: List<ConfirmedFolderTitle>,
)

@Serializable
internal data class ConfirmedFolderTitle(val id: String, val type: String)

internal class LibraryFolderMembershipCache {
    private var entries: List<ConfirmedFolderMembership> = emptyList()
    private val json = Json { ignoreUnknownKeys = true }
    private var projection: Pair<List<Collection>, List<LibrarySection>>? = null

    fun decode(payload: String?) {
        projection = null
        entries = payload?.let { runCatching { json.decodeFromString<List<ConfirmedFolderMembership>>(it) }.getOrNull() }.orEmpty()
    }
    fun encode(): String = json.encodeToString(entries)
    fun clear() { entries = emptyList(); projection = null }

    fun record(collectionId: String, folderId: String, source: CollectionSource, items: List<MetaPreview>, reset: Boolean) {
        projection = null
        val old = entries.firstOrNull { it.collectionId == collectionId && it.folderId == folderId && it.source == source }
        val titles = ((if (reset) emptyList() else old?.titles.orEmpty()) + items.map { ConfirmedFolderTitle(it.id, it.type) })
            .filter { it.id.isNotBlank() }.distinctBy { libraryMembershipIdentityKey(LibraryContentIdentity(it.id, it.type)) }
            .take(10000)
        entries = entries.filterNot { it.collectionId == collectionId && it.folderId == folderId && it.source == source } +
            ConfirmedFolderMembership(collectionId, folderId, source, titles)
    }

    /** Current model names win. Removed folders/sources cannot leave phantom memberships. */
    fun sections(collections: List<Collection>): List<LibrarySection> {
        projection?.takeIf { it.first == collections }?.let { return it.second }
        val sections = mutableListOf<LibrarySection>()
        collections.forEach { collection ->
            val allItems = mutableListOf<LibraryItem>()
            collection.folders.forEach { folder ->
                val sources = folder.resolvedSources.toSet()
                val items = entries.asSequence()
                    .filter { it.collectionId == collection.id && it.folderId == folder.id && it.source in sources }
                    .flatMap { it.titles.asSequence() }
                    .filterNot { title -> folder.excludedTitles.any { it.key == libraryMembershipIdentityKey(LibraryContentIdentity(title.id, title.type)) } }
                    .distinctBy { libraryMembershipIdentityKey(LibraryContentIdentity(it.id, it.type)) }
                    .map { LibraryItem(id = it.id, type = it.type, name = "", savedAtEpochMs = 0L) }.toList()
                if (items.isNotEmpty()) {
                    sections += LibrarySection("folder:${collection.id}:${folder.id}", folder.title, items)
                    allItems += items
                }
            }
            if (allItems.isNotEmpty()) sections += LibrarySection("collection:${collection.id}", collection.title, allItems)
        }
        projection = collections to sections
        return sections
    }

    fun retainValid(collections: List<Collection>) {
        projection = null
        entries = entries.filter { entry -> collections.any { collection ->
            collection.id == entry.collectionId && collection.folders.any { folder ->
                folder.id == entry.folderId && entry.source in folder.resolvedSources
            }
        } }
    }
}
