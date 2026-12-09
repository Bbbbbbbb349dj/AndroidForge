package com.nuvio.app.features.library

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.LibraryMembershipBadgeStack
import com.nuvio.app.core.ui.LocalInterfaceStyle
import com.nuvio.app.core.ui.NuvioTheme
import com.nuvio.app.features.settings.InterfaceStyle
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Headless semantics only. No captures, viewer, live provider or physical-device claim. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class LibraryMembershipBadgesUiTest {
    @get:Rule val compose = createComposeRule()

    @Test fun overflowAndReactiveRenameRemovalWorkInEveryInterfaceStyle() {
        var style by mutableStateOf(InterfaceStyle.Modern)
        var badges by mutableStateOf((1..5).map { LibraryMembershipBadge("list:$it", "Category $it", LibraryBadgeIcon.List) })
        compose.setContent {
            NuvioTheme {
                CompositionLocalProvider(LocalInterfaceStyle provides style) {
                    Box(Modifier.size(160.dp, 240.dp)) { LibraryMembershipBadgeStack(badges) }
                }
            }
        }
        InterfaceStyle.entries.forEach { nextStyle ->
            compose.runOnIdle { style = nextStyle }
            compose.onNodeWithText("Category 1").assertExists()
            compose.onNodeWithText("Category 3").assertDoesNotExist()
            compose.onNodeWithText("+3").performClick()
            compose.onNodeWithText("Category 5").assertExists()
            compose.onNodeWithText("Close").performClick()
        }
        compose.runOnIdle { badges = badges.map { if (it.key == "list:1") it.copy(title = "Renamed collection") else it } }
        compose.onNodeWithText("Category 1").assertDoesNotExist()
        compose.onNodeWithText("Renamed collection").assertExists()
        compose.runOnIdle { badges = emptyList() }
        compose.onNodeWithText("Renamed collection").assertDoesNotExist()
        compose.onNodeWithText("+3").assertDoesNotExist()
    }
}
