package com.nuvio.app.features.player

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.NuvioTheme
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w411dp-h891dp")
class SeekControlsRepairTest {
    @get:Rule val compose = createComposeRule()

    @Test fun legacySliderCommitsDraggedValueWithoutWaitingForParentRecomposition() {
        var committed = -1L
        compose.setContent {
            NuvioTheme {
                Box(Modifier.width(360.dp)) {
                    PlayerSeekBar(
                        durationMs = 240_000L,
                        displayedPositionMs = 10_000L,
                        metrics = PlayerLayoutMetrics.fromWidth(360.dp),
                        onScrubChange = {}, // Deliberately don't echo the requested value.
                        onScrubFinished = { committed = it },
                    )
                }
            }
        }
        compose.onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo))
            .performTouchInput {
                swipe(Offset(width * 0.2f, centerY), Offset(width * 0.8f, centerY), 250L)
            }
        compose.runOnIdle { assertTrue(committed > 150_000L, "Committed stale/incorrect position: $committed") }
    }
    @Test fun extrasAreInAThreeDotMenuAndTheActionRunsOnce() {
        var clicks = 0
        compose.setContent {
            NuvioTheme {
                Box(Modifier.width(320.dp)) {
                    PlayerBottomActionRow(
                        primary = listOf(PlayerControlAction("Sources", {}), PlayerControlAction("Audio", {}), PlayerControlAction("Quality", {})),
                        overflow = listOf(PlayerControlAction("Playback details", { clicks++ })),
                    )
                }
            }
        }
        compose.onNodeWithText("Sources").assertIsDisplayed()
        compose.onNodeWithText("Audio").assertIsDisplayed()
        compose.onNodeWithText("Quality").assertIsDisplayed()
        compose.onNodeWithText("Playback details").assertDoesNotExist()
        compose.onNodeWithContentDescription("More controls").performClick()
        compose.onNodeWithText("Playback details").assertIsDisplayed().performClick()
        compose.runOnIdle { kotlin.test.assertEquals(1, clicks) }
        compose.onNodeWithText("Playback details").assertDoesNotExist()
    }
}
