package com.nuvio.app.features.settings

import android.app.Application
import android.content.Context
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.assertExists
import com.nuvio.app.core.ui.LocalInterfaceStyle
import com.nuvio.app.core.ui.NuvioTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

/** Headless semantics/state tests only; deliberately no screenshots or viewer. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w411dp-h891dp")
class InterfaceStyleUiTest {
    @get:Rule val compose = createComposeRule()

    @Test fun selectionRecomposesWithoutReplacingRememberedScreenState() {
        val context = RuntimeEnvironment.getApplication()
        context.getSharedPreferences("nuvio_theme_settings", Context.MODE_PRIVATE).edit().clear().commit()
        ThemeSettingsStorage.initialize(context)
        InterfaceStyleRepository.select(InterfaceStyle.Modern)
        var rendered: InterfaceStyle? = null
        compose.setContent {
            NuvioTheme {
                val style = LocalInterfaceStyle.current
                var counter by remember { mutableIntStateOf(0) }
                SideEffect { rendered = style }
                LazyColumn(Modifier.fillMaxSize().testTag("appearanceList")) {
                    item { Button(onClick = { counter++ }) { Text("Retained $counter") } }
                    item { InterfaceStyleSettings(isTablet = false) }
                }
            }
        }
        compose.onNodeWithText("Retained 0").performClick()
        InterfaceStyle.entries.reversed().forEach { style ->
            compose.onNodeWithText(style.title).performScrollTo().performClick()
            compose.waitForIdle()
            compose.runOnIdle {
                assertEquals(style, rendered)
                assertEquals(style.key, ThemeSettingsStorage.loadInterfaceStyle())
            }
            compose.onNodeWithContentDescription("${style.title} layout preview").assertExists()
            compose.onNodeWithTag("appearanceList").performScrollToIndex(0)
            compose.onNodeWithText("Retained 1").assertExists()
        }
    }
}
