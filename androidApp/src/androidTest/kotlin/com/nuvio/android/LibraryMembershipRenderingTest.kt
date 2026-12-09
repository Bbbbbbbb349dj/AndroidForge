package com.nuvio.android

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nuvio.app.core.ui.LibraryMembershipBadges
import com.nuvio.app.core.ui.LocalInterfaceStyle
import com.nuvio.app.core.ui.NuvioTheme
import com.nuvio.app.features.library.*
import com.nuvio.app.features.settings.InterfaceStyle
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Real repository/persistence + Compose semantics on disposable debug storage only. No captures. */
@RunWith(AndroidJUnit4::class)
class LibraryMembershipRenderingTest {
    @get:Rule val compose = createAndroidComposeRule<ResizeTestActivity>()

    @Test fun sharedPostersStaySynchronizedAcrossStylesMutationsToggleAndRepositoryReload() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        check(context.packageName == "com.nuviodebug.com") { "Refusing to mutate a non-disposable app" }
        val identity = LibraryContentIdentity("nuvio-test:membership-title", "movie")
        val item = LibraryItem(identity.id, identity.type, "Instrumented membership fixture",
            listKeys = setOf(LocalLibraryCategory.PLAN_TO_WATCH.key, LocalLibraryCategory.FAVOURITES.key,
                LocalLibraryCategory.SUBSCRIBED.key), savedAtEpochMs = 0L)
        val style = mutableStateOf(InterfaceStyle.Modern)
        LibraryDisplaySettingsRepository.ensureLoaded()
        val previousSetting = LibraryDisplaySettingsRepository.uiState.value.showLibraryBadges
        LibraryDisplaySettingsRepository.setShowLibraryBadges(true)
        LibraryRepository.ensureLoaded()
        LibraryRepository.remove(item.id)
        compose.setContent {
            NuvioTheme {
                CompositionLocalProvider(LocalInterfaceStyle provides style.value) {
                    Row {
                        repeat(2) {
                            Box(Modifier.size(160.dp, 240.dp)) { LibraryMembershipBadges(identity) }
                        }
                    }
                }
            }
        }
        try {
            compose.onAllNodesWithText(LocalLibraryCategory.PLAN_TO_WATCH.label).assertCountEquals(0)
            compose.runOnIdle { LibraryRepository.save(item) }
            compose.waitUntil(10_000) { LibraryRepository.posterMemberships.value.badgesFor(identity).size == 3 }
            InterfaceStyle.entries.forEach { selected ->
                compose.runOnIdle { style.value = selected }
                compose.onAllNodesWithText(LocalLibraryCategory.PLAN_TO_WATCH.label).assertCountEquals(2)
                compose.onAllNodesWithText("+1").assertCountEquals(2)
            }
            compose.onAllNodesWithText("+1")[0].performClick()
            compose.onNodeWithText(LocalLibraryCategory.SUBSCRIBED.label).assertExists()
            compose.onNodeWithText("Close").performClick()
            compose.runOnIdle { LibraryDisplaySettingsRepository.setShowLibraryBadges(false) }
            compose.onAllNodesWithText(LocalLibraryCategory.PLAN_TO_WATCH.label).assertCountEquals(0)
            compose.runOnIdle { LibraryDisplaySettingsRepository.setShowLibraryBadges(true) }
            compose.onAllNodesWithText(LocalLibraryCategory.PLAN_TO_WATCH.label).assertCountEquals(2)
            compose.runOnIdle { LibraryRepository.save(item.copy(listKeys = setOf(LocalLibraryCategory.COMPLETED.key))) }
            compose.onAllNodesWithText(LocalLibraryCategory.COMPLETED.label).assertCountEquals(2)
            compose.onAllNodesWithText(LocalLibraryCategory.PLAN_TO_WATCH.label).assertCountEquals(0)
            compose.runOnIdle {
                LibraryRepository.clearLocalState() // resets memory, NOT persisted files
                LibraryRepository.ensureLoaded()
            }
            compose.onAllNodesWithText(LocalLibraryCategory.COMPLETED.label).assertCountEquals(2)
            assertEquals(setOf(LocalLibraryCategory.COMPLETED.key),
                LibraryRepository.posterMemberships.value.badgesFor(identity).map { it.key }.toSet())
            compose.runOnIdle { LibraryRepository.remove(item.id) }
            compose.onAllNodesWithText(LocalLibraryCategory.COMPLETED.label).assertCountEquals(0)
        } finally {
            LibraryRepository.remove(item.id)
            LibraryDisplaySettingsRepository.setShowLibraryBadges(previousSetting)
        }
    }
}
