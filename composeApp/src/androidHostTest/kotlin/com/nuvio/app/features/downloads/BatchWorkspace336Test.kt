package com.nuvio.app.features.downloads

import android.app.Application
import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.nuvio.app.core.ui.NuvioTheme
import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.details.MetaVideo
import com.nuvio.app.features.details.components.BatchDownloadDialog
import com.nuvio.app.features.streams.StreamItem
import java.io.File
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w393dp-h851dp-port")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BatchWorkspace336Test {
    @get:Rule val compose = createComposeRule()
    private fun plan(state: (Int) -> EpisodePlanStatus): BatchDownloadPlan {
        val videos = (1..48).map { MetaVideo(id = "fixture:$it", title = "Episode $it", season = 1, episode = it) }
        return BatchDownloadPlan(
            meta = MetaDetails("fixture", "series", "Orbit Station · QA", videos = videos),
            availableSeasons = listOf(1), seasonsToSource = listOf(1), visibleSeason = 1,
            episodesBySeason = mapOf(1 to videos), selectedEpisodeKeys = videos.map { it.batchKey(1) }.toSet(),
            step = BatchDialogStep.SourceSelection(0),
            seasonPlans = mapOf(1 to PlannedSeasonEpisodes(1, videos.map { video ->
                val stream = StreamItem(name = "Fixture source E${video.episode} ·1080p", addonName = "QA Fixture", addonId = "fixture", url = "https://fixture.invalid/${video.episode}")
                val status = state(video.episode!!)
                PlannedEpisodeItem(video, status, streamCandidate = stream.takeIf { status == EpisodePlanStatus.Ready },
                    allAvailableStreams = listOf(stream).takeIf { status == EpisodePlanStatus.Ready }.orEmpty(),
                    isWaitingForScan = status == EpisodePlanStatus.Loading)
            }))
        )
    }
    private fun show(plan: BatchDownloadPlan, confirm: (Boolean) -> Unit = {}) {
        compose.setContent { NuvioTheme(darkTheme = true) { BatchDownloadDialog(plan, onDismissRequest = {}, onConfirm = confirm) } }
    }
    private fun screenshot(name: String) {
        compose.waitForIdle()
        val out = File("build/reports/batch336/$name.png").also { it.parentFile.mkdirs() }
        out.outputStream().use { compose.onNodeWithTag("batch-workspace").captureToImage().asAndroidBitmap().compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun fortyEightRowsScrollWithoutLosingTheFixedQueueAction() {
        show(plan { EpisodePlanStatus.Ready })
        compose.onNodeWithText("Queue 48 downloads").assertIsDisplayed().assertIsEnabled()
        screenshot("portrait-ready")
        compose.onNodeWithTag("batch-episode-list").performScrollToNode(hasText("Fixture source E48 ·1080p"))
        compose.onNodeWithText("Fixture source E48 ·1080p").assertIsDisplayed()
        compose.onNodeWithText("Queue 48 downloads").assertIsDisplayed()
    }

    @Test fun pendingEpisodesKeepQueueDisabled() {
        show(plan { if (it <= 2) EpisodePlanStatus.Ready else EpisodePlanStatus.Loading })
        compose.onNodeWithText("Checking sources…").assertIsNotEnabled().assertIsDisplayed()
        screenshot("portrait-waiting")
    }

    @Test fun missingSourceFilterAndPartialConsentAreExplicit() {
        var partial: Boolean? = null
        show(plan { if (it == 7) EpisodePlanStatus.NoSourceFound else EpisodePlanStatus.Ready }) { partial = it }
        compose.onNodeWithText("Needs source").performClick()
        screenshot("portrait-missing")
        compose.onNodeWithText("Queue 47 ready only").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(true, partial) }
    }

    @Test
    @Config(qualifiers = "w720dp-h360dp-land")
    fun landscapeKeepsQueueReachableWithoutAClippedEpisodeList() {
        show(plan { EpisodePlanStatus.Ready })
        compose.onNodeWithText("Queue 48 downloads").assertIsDisplayed().assertIsEnabled()
        compose.onNodeWithTag("batch-episode-list").assertIsDisplayed()
        compose.onNodeWithText("Fixture source E1 ·1080p").assertIsDisplayed()
        screenshot("landscape-ready")
    }
    @Test
    @Config(qualifiers = "w720dp-h360dp-land")
    fun deviceSourceAndLanguageFiltersRemainReachableWithoutClippingTheQueue() {
        show(plan { EpisodePlanStatus.Ready })
        compose.onNodeWithTag("rescan-episode-1").assertIsDisplayed().assertIsEnabled()
        // Nested Android dialogs animate independently. Drive their Compose clock explicitly
        // rather than asking Robolectric/Espresso to auto-advance a window animation forever.
        compose.mainClock.autoAdvance = false
        compose.onNodeWithText("Source filters").performClick()
        compose.mainClock.advanceTimeBy(1_000)
        compose.onNodeWithText("Batch source filters").assertIsDisplayed()
        compose.onNodeWithText("Source: All sources").assertIsDisplayed()
        compose.onNodeWithText("Language: All languages").assertIsDisplayed()
        compose.onNodeWithText("Suitable for this device").assertIsDisplayed()
        compose.onNodeWithText("Done").performClick()
        compose.mainClock.advanceTimeBy(1_000)
        compose.mainClock.autoAdvance = true
        compose.onNodeWithText("Queue 48 downloads").assertIsDisplayed().assertIsEnabled()
    }

}
