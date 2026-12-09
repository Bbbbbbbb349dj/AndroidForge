package com.nuvio.app.features.discovery

import android.app.Application
import android.content.Context
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.profiles.ProfileRepository
import kotlinx.serialization.encodeToString
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class DiscoveryStorageTest {
    @Before fun initialize() {
        val context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences("nuvio_discovery", Context.MODE_PRIVATE).edit().clear().commit()
        DiscoveryStorage.initialize(context)
        DiscoveryRepository.clearLocalState()
    }
    @Test fun profilePayloadsAreIsolatedAndRoundTrip() {
        val state = DiscoveryStoredState(permanentExclusions = listOf(DiscoveryExclusion(DiscoveryTitle("tt1", "movie", "private"))))
        DiscoveryStorage.save(1, DiscoveryJson.encodeToString(state))
        assertEquals(state, decodeDiscoveryState(DiscoveryStorage.load(1)))
        assertNull(DiscoveryStorage.load(2))
    }
    @Test fun exclusionSurvivesReloadPreferencesAndPositiveFeedbackUntilExplicitRestore() {
        val item = MetaPreview("tt1", "movie", "x")
        DiscoveryRepository.giveFeedback(item, RecommendationFeedback.NEVER_RECOMMEND)
        DiscoveryRepository.setPreferences(DiscoveryPreferences(includeRewatches = true))
        DiscoveryRepository.giveFeedback(item, RecommendationFeedback.MORE_LIKE_THIS)
        DiscoveryRepository.clearLocalState()
        DiscoveryRepository.ensureLoaded()
        assertTrue(DiscoveryRepository.isExcluded(item))
        DiscoveryRepository.restoreExcluded(DiscoveryTitle(item.id, item.type, item.name))
        DiscoveryRepository.clearLocalState()
        DiscoveryRepository.ensureLoaded()
        assertFalse(DiscoveryRepository.isExcluded(item))
    }
    @Test fun metadataCrosswalkExpandsExistingExclusionAndSurvivesReload() {
        DiscoveryRepository.giveFeedback(MetaPreview("tmdb:42", "movie", "x"), RecommendationFeedback.NEVER_RECOMMEND)
        DiscoveryRepository.recordMetadata(MetaDetails("tmdb:42", "movie", "x", imdbId = "tt1"))
        DiscoveryRepository.clearLocalState()
        DiscoveryRepository.ensureLoaded()
        assertTrue(DiscoveryRepository.isExcluded(MetaPreview("tt1", "movie", "x")))
    }
    @Test fun corruptStorageIsNotOverwrittenByAFeedbackCommand() {
        val profile = ProfileRepository.activeProfileId
        DiscoveryStorage.save(profile, "broken storage")
        DiscoveryRepository.ensureLoaded()
        assertNotNull(DiscoveryRepository.lastError.value)
        DiscoveryRepository.giveFeedback(MetaPreview("tt1", "movie", "x"), RecommendationFeedback.MORE_LIKE_THIS)
        assertEquals("broken storage", DiscoveryStorage.load(profile))
        assertNotNull(DiscoveryRepository.lastError.value)
    }
}
