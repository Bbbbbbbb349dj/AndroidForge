package com.nuvio.app.features.library

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.runCurrent
import kotlin.test.*

@OptIn(ExperimentalCoroutinesApi::class)
class LibraryMembershipProjectionFlowTest {
    @Test fun addMoveRenameRemoveAndTogglePropagateWithoutUnrelatedPosterEmissions() = runTest {
        val index = MutableStateFlow(LibraryMembershipIndex())
        val settings = MutableStateFlow(LibraryDisplaySettingsUiState())
        val values = mutableListOf<List<LibraryMembershipBadge>>()
        val observer = launch {
            libraryMembershipBadgesFlow(LibraryContentIdentity("tt123", "movie"), index, settings).collect { values += it }
        }
        runCurrent()
        assertEquals(listOf(emptyList()), values)
        fun item(id: String, category: LocalLibraryCategory) =
            LibraryItem(id, "movie", "Not an identity", listKeys = setOf(category.key), savedAtEpochMs = 1L)
        index.value = LibraryMembershipIndex.build(listOf(item("tt123", LocalLibraryCategory.PLAN_TO_WATCH)), localLibraryCategoryTabs())
        runCurrent()
        assertEquals("Plan to watch", values.last().single().title)
        val beforeUnrelated = values.size
        index.value = LibraryMembershipIndex.build(listOf(item("tt123", LocalLibraryCategory.PLAN_TO_WATCH), item("tt999", LocalLibraryCategory.COMPLETED)), localLibraryCategoryTabs())
        runCurrent()
        assertEquals(beforeUnrelated, values.size)
        index.value = LibraryMembershipIndex.build(listOf(item("tt123", LocalLibraryCategory.COMPLETED)), localLibraryCategoryTabs())
        runCurrent()
        assertEquals("Completed", values.last().single().title)
        val renamedTabs = localLibraryCategoryTabs().map { if (it.key == LocalLibraryCategory.COMPLETED.key) it.copy(title = "Finished list") else it }
        index.value = LibraryMembershipIndex.build(listOf(item("tt123", LocalLibraryCategory.COMPLETED)), renamedTabs)
        runCurrent()
        assertEquals("Finished list", values.last().single().title)
        settings.value = settings.value.copy(showLibraryBadges = false)
        runCurrent()
        assertTrue(values.last().isEmpty())
        settings.value = settings.value.copy(showLibraryBadges = true)
        runCurrent()
        assertEquals("Finished list", values.last().single().title)
        index.value = LibraryMembershipIndex()
        runCurrent()
        assertTrue(values.last().isEmpty())
        observer.cancel()
    }
}
