package com.nuvio.android

import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.discovery.DiscoveryRepository
import com.nuvio.app.features.discovery.DiscoveryTitle
import com.nuvio.app.features.discovery.RecommendationFeedback
import com.nuvio.app.features.home.MetaPreview
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Actual Android storage and production initialization. Disposable debug app only, no captures. */
@RunWith(AndroidJUnit4::class)
class DiscoveryPersistenceTest {
    @get:Rule val compose = createAndroidComposeRule<ResizeTestActivity>()

    @Test fun permanentExclusionCrosswalkSurvivesReloadLikesAndFiltersUntilManualRestore() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        check(context.packageName == "com.nuviodebug.com") { "Refusing non-disposable app data" }
        DiscoveryRepository.ensureLoaded()
        val previous = DiscoveryRepository.stored.value.preferences
        val item = MetaPreview("tmdb:987654321", "movie", "Discovery instrumentation fixture")
        val alias = item.copy(id = "tt987654321")
        val title = DiscoveryTitle(item.id, item.type, item.name)
        DiscoveryRepository.restoreExcluded(title)
        DiscoveryRepository.clearFeedback(title)
        try {
            DiscoveryRepository.giveFeedback(item, RecommendationFeedback.NEVER_RECOMMEND)
            assertNull(DiscoveryRepository.lastError.value)
            DiscoveryRepository.recordMetadata(MetaDetails(item.id, item.type, item.name, imdbId = alias.id))
            assertTrue(DiscoveryRepository.isExcluded(alias))
            DiscoveryRepository.giveFeedback(alias, RecommendationFeedback.MORE_LIKE_THIS)
            DiscoveryRepository.setPreferences(previous.copy(includeRewatches = true, availableMinutes = 90))
            DiscoveryRepository.clearLocalState() // memory only; do not clear app data
            DiscoveryRepository.ensureLoaded()
            assertNull(DiscoveryRepository.lastError.value)
            assertTrue(DiscoveryRepository.isExcluded(item))
            assertTrue(DiscoveryRepository.isExcluded(alias))
            assertEquals(90, DiscoveryRepository.stored.value.preferences.availableMinutes)
            DiscoveryRepository.clearFeedback(title)
            assertTrue(DiscoveryRepository.isExcluded(alias))
            DiscoveryRepository.restoreExcluded(title)
            DiscoveryRepository.clearLocalState()
            DiscoveryRepository.ensureLoaded()
            assertFalse(DiscoveryRepository.isExcluded(item))
            assertFalse(DiscoveryRepository.isExcluded(alias))
        } finally {
            DiscoveryRepository.restoreExcluded(title)
            DiscoveryRepository.clearFeedback(title)
            DiscoveryRepository.setPreferences(previous)
        }
    }
}
