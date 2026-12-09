package com.nuvio.android

import android.content.Intent
import android.os.SystemClock
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nuvio.app.features.addons.AddAddonResult
import com.nuvio.app.features.addons.AddonRepository
import com.nuvio.app.features.player.AndroidPlaybackEngine
import com.nuvio.app.features.player.PlayerSettingsRepository
import com.nuvio.app.features.streams.StreamAutoPlayMode
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** User-reported entry: real title detail -> Play -> source card -> real player destination. */
@RunWith(AndroidJUnit4::class)
class TitleSourceLaunchRegressionTest {
    @get:Rule val compose = createEmptyComposeRule()
    @Test fun titlePlaySourcePlayerEntry() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val evidence = File(context.cacheDir, "title-source-results.json")
        val rows = JSONArray()
        fun record(name: String, status: String) {
            rows.put(JSONObject().put("case", name).put("status", status))
            evidence.writeText(rows.toString(2))
        }
        PlayerSettingsRepository.ensureLoaded()
        PlayerSettingsRepository.setUseLibass(true)
        PlayerSettingsRepository.setUseLibmpvAss(false)
        PlayerSettingsRepository.setExternalPlayerEnabled(false)
        PlayerSettingsRepository.setStreamReuseLastLinkEnabled(false)
        PlayerSettingsRepository.setStreamAutoPlayMode(StreamAutoPlayMode.MANUAL)
        AddonRepository.initialize()
        if (AddonRepository.uiState.value.addons.none { it.manifestUrl == "http://127.0.0.1:8088/source-switch-addon/manifest.json" }) {
            val addon = runBlocking { AddonRepository.addAddon("http://127.0.0.1:8088/source-switch-addon/manifest.json") }
            check(addon is AddAddonResult.Success) { "Synthetic addon failed: $addon" }
        }
        for (engine in listOf(AndroidPlaybackEngine.Auto, AndroidPlaybackEngine.ExoPlayer)) {
            PlayerSettingsRepository.setAndroidPlaybackEngine(engine)
            for (source in listOf("Fixture source A", "Fixture source B")) {
                val case = "${engine.name}-$source"
                record(case, "started")
                val intent = Intent(context, TitleSourceLaunchTestActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                ActivityScenario.launch<TitleSourceLaunchTestActivity>(intent).use { scenario ->
                    compose.waitUntil(45_000) { compose.onAllNodesWithText("Play", ignoreCase = true).fetchSemanticsNodes().isNotEmpty() }
                    compose.onAllNodesWithText("Play", ignoreCase = true).onFirst().performClick()
                    compose.waitUntil(45_000) { compose.onAllNodesWithText(source, substring = true).fetchSemanticsNodes().isNotEmpty() }
                    compose.onAllNodesWithText(source, substring = true).onFirst().performClick()
                    // This close action belongs to PlayerScreen, not detail or the source list.
                    compose.waitUntil(30_000) { compose.onAllNodesWithContentDescription("Close player").fetchSemanticsNodes().isNotEmpty() }
                    SystemClock.sleep(2000)
                    assertEquals(Lifecycle.State.RESUMED, scenario.state)
                    scenario.onActivity { check(!it.isFinishing && !it.isDestroyed) }
                    record(case, "passed")
                }
            }
        }
    }
}
