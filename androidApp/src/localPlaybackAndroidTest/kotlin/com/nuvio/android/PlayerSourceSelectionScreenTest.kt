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
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Complete production PlayerScreen + Sources panel, not just PlatformPlayerSurface. No captures. */
@RunWith(AndroidJUnit4::class)
class PlayerSourceSelectionScreenTest {
    @get:Rule val compose = createEmptyComposeRule()

    @Test fun completeScreenSourceSelectionAndReentry() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val evidence = File(context.cacheDir, "source-screen-results.json")
        val rows = JSONArray()
        fun record(name: String, status: String) {
            rows.put(JSONObject().put("case", name).put("status", status))
            evidence.writeText(rows.toString(2))
        }
        PlayerSettingsRepository.ensureLoaded()
        PlayerSettingsRepository.setUseLibass(true)
        PlayerSettingsRepository.setUseLibmpvAss(false)
        AddonRepository.initialize()
        if (AddonRepository.uiState.value.addons.none { it.manifestUrl == "http://127.0.0.1:8088/source-switch-addon/manifest.json" }) {
            val addon = runBlocking { AddonRepository.addAddon("http://127.0.0.1:8088/source-switch-addon/manifest.json") }
            check(addon is AddAddonResult.Success) { "Synthetic addon failed: $addon" }
        }
        for (engine in listOf(AndroidPlaybackEngine.Auto, AndroidPlaybackEngine.ExoPlayer)) {
            val prefix = engine.name
            record("$prefix-screen-startup", "started")
            val intent = Intent(context, PlayerScreenTestActivity::class.java)
                .putExtra("engine", engine.name)
                .putExtra("source", "http://127.0.0.1:8088/media/h264.mp4?version=screen$prefix")
                .putExtra("fixtureVideoId", "local:source-switch")
                .putExtra("fixtureAutoSelected", engine == AndroidPlaybackEngine.Auto)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ActivityScenario.launch<PlayerScreenTestActivity>(intent).use { scenario ->
                fun mounted() {
                    assertEquals(Lifecycle.State.RESUMED, scenario.state)
                    scenario.onActivity { assertTrue(it.playerScreenMounted && !it.isFinishing && !it.isDestroyed) }
                }
                SystemClock.sleep(6000)
                mounted()
                record("$prefix-screen-startup", "passed")
                fun openSources() {
                    if (compose.onAllNodesWithText("Sources").fetchSemanticsNodes().isEmpty()) {
                        compose.onRoot().performTouchInput { click(center) }
                    }
                    compose.waitUntil(15_000) { compose.onAllNodesWithText("Sources").fetchSemanticsNodes().isNotEmpty() }
                    compose.onAllNodesWithText("Sources").onFirst().performClick()
                    compose.waitUntil(30_000) { compose.onAllNodesWithText("Fixture source B", substring = true).fetchSemanticsNodes().isNotEmpty() }
                }
                record("$prefix-manual-sources", "started")
                openSources()
                compose.onAllNodesWithText("Fixture source B", substring = true).onFirst().performClick()
                SystemClock.sleep(1500)
                mounted()
                record("$prefix-manual-sources", "passed")
                record("$prefix-rapid-sources", "started")
                repeat(4) { index ->
                    openSources()
                    val label = if (index % 2 == 0) "Fixture source A" else "Fixture source B"
                    compose.onAllNodesWithText(label, substring = true).onFirst().performClick()
                    SystemClock.sleep(150)
                }
                mounted()
                record("$prefix-rapid-sources", "passed")
                record("$prefix-unavailable-source", "started")
                openSources()
                compose.onAllNodesWithText("Fixture unavailable", substring = true).onFirst().performClick()
                SystemClock.sleep(8000)
                mounted()
                record("$prefix-unavailable-source", "passed")
                record("$prefix-recovered-source", "started")
                openSources()
                compose.onAllNodesWithText("Fixture source A", substring = true).onFirst().performClick()
                SystemClock.sleep(1500)
                mounted()
                record("$prefix-recovered-source", "passed")
                scenario.moveToState(Lifecycle.State.CREATED)
                scenario.moveToState(Lifecycle.State.RESUMED)
                SystemClock.sleep(1000)
                mounted()
                record("$prefix-background-foreground", "passed")
            }
        }
    }
}
