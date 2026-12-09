package com.nuvio.app.features.discovery

import android.app.Application
import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.nuvio.app.core.ui.LocalInterfaceStyle
import com.nuvio.app.core.ui.NuvioTheme
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.settings.InterfaceStyle
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.*

/** Headless semantics, no image captures or live provider requests. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class DiscoveryFeedbackUiTest {
    @get:Rule val compose = createComposeRule()
    @Before fun initialize() {
        val context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences("nuvio_discovery", Context.MODE_PRIVATE).edit().clear().commit()
        DiscoveryStorage.initialize(context)
        DiscoveryRepository.clearLocalState()
        DiscoveryRepository.ensureLoaded()
    }
    @Test fun permanentFeedbackIsPersistentAndCannotBeReversedByLikesInAnyStyle() {
        var style by mutableStateOf(InterfaceStyle.Modern)
        var item by mutableStateOf(MetaPreview("tt1", "movie", "x"))
        compose.setContent {
            NuvioTheme { CompositionLocalProvider(LocalInterfaceStyle provides style) {
                Column { DiscoveryFeedbackActions(item) }
            } }
        }
        InterfaceStyle.entries.forEachIndexed { index, nextStyle ->
            compose.runOnIdle { style = nextStyle; item = item.copy(id = "tt${index + 1}") }
            compose.onNodeWithText("Never recommend again").performClick()
            compose.waitUntil(10000) { DiscoveryRepository.stored.value.permanentExclusions.size == index + 1 }
            compose.onNodeWithText("More like this").performClick()
            compose.waitUntil(10000) { DiscoveryRepository.stored.value.feedback.lastOrNull()?.feedback == RecommendationFeedback.MORE_LIKE_THIS }
            compose.runOnIdle { assertTrue(DiscoveryRepository.isExcluded(item)) }
        }
        compose.runOnIdle {
            DiscoveryRepository.clearLocalState()
            DiscoveryRepository.ensureLoaded()
            assertEquals(InterfaceStyle.entries.size, DiscoveryRepository.stored.value.permanentExclusions.size)
            assertTrue(DiscoveryRepository.isExcluded(item))
        }
    }
}
