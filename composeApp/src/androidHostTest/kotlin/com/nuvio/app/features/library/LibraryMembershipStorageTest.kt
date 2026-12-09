package com.nuvio.app.features.library

import android.app.Application
import android.content.Context
import com.nuvio.app.features.collection.CollectionStorage
import com.nuvio.app.features.settings.InterfaceStyle
import com.nuvio.app.features.settings.InterfaceStyleRepository
import com.nuvio.app.features.settings.ThemeSettingsStorage
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class LibraryMembershipStorageTest {
    @Before fun initialize() {
        val context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences("nuvio_library_display_settings", Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences("nuvio_collections", Context.MODE_PRIVATE).edit().clear().commit()
        ThemeSettingsStorage.initialize(context)
        LibraryDisplaySettingsStorage.initialize(context)
        CollectionStorage.initialize(context)
        LibraryDisplaySettingsRepository.clearLocalState()
    }

    @Test fun toggleSurvivesRepositoryReloadAndDoesNotChangeExistingDisplaySettingsOrStyle() {
        LibraryDisplaySettingsRepository.ensureLoaded()
        assertTrue(LibraryDisplaySettingsRepository.uiState.value.showLibraryBadges)
        LibraryDisplaySettingsRepository.setLayoutMode(LibraryLayoutMode.VERTICAL)
        LibraryDisplaySettingsRepository.setSortOption(LibrarySortOption.TITLE_ASC)
        LibraryDisplaySettingsRepository.setSelectedSection("existing-list")
        InterfaceStyle.entries.forEach { style ->
            InterfaceStyleRepository.select(style)
            LibraryDisplaySettingsRepository.setShowLibraryBadges(false)
            LibraryDisplaySettingsRepository.clearLocalState()
            LibraryDisplaySettingsRepository.ensureLoaded()
            assertFalse(LibraryDisplaySettingsRepository.uiState.value.showLibraryBadges)
            assertEquals(LibraryLayoutMode.VERTICAL, LibraryDisplaySettingsRepository.uiState.value.layoutMode)
            assertEquals(LibrarySortOption.TITLE_ASC, LibraryDisplaySettingsRepository.uiState.value.sortOption)
            assertEquals("existing-list", LibraryDisplaySettingsRepository.uiState.value.selectedSectionKey)
            assertEquals(style, InterfaceStyleRepository.style.value)
            LibraryDisplaySettingsRepository.setShowLibraryBadges(true)
        }
    }

    @Test fun confirmedFolderStorageSeparatesProfilesAndDoesNotOverwriteCollectionDefinitions() {
        CollectionStorage.savePayload("existing collection definitions")
        CollectionStorage.saveMembershipPayload(1, "profile one confirmed IDs")
        CollectionStorage.saveMembershipPayload(2, "profile two confirmed IDs")
        assertEquals("profile one confirmed IDs", CollectionStorage.loadMembershipPayload(1))
        assertEquals("profile two confirmed IDs", CollectionStorage.loadMembershipPayload(2))
        assertNull(CollectionStorage.loadMembershipPayload(3))
        assertEquals("existing collection definitions", CollectionStorage.loadPayload())
    }
}
