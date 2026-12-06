package com.nuvio.android

import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nuvio.app.features.player.AndroidPlaybackEngine
import com.nuvio.app.features.player.PlatformPlayerSurface
import com.nuvio.app.features.player.PlayerEngineController
import com.nuvio.app.features.player.PlayerPlaybackSnapshot
import com.nuvio.app.features.player.PlayerSettingsRepository
import com.nuvio.app.features.settings.NuvioEnhancedSettingsRepository
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Default profiles, unlike the latency fixture's explicit custom buffer bypass. */
@RunWith(AndroidJUnit4::class)
class PlaybackEngineStartupTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun exoNetworkDefaultProfilePlays() = exercise(AndroidPlaybackEngine.ExoPlayer, local = false)
    @Test fun exoLocalDefaultProfilePlays() = exercise(AndroidPlaybackEngine.ExoPlayer, local = true)
    @Test fun libmpvNetworkPlays() = exercise(AndroidPlaybackEngine.Libmpv, local = false)
    @Test fun androidNativeNetworkPlays() = exercise(AndroidPlaybackEngine.AndroidNative, local = false)

    private fun exercise(engine: AndroidPlaybackEngine, local: Boolean) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val base = InstrumentationRegistry.getArguments().getString("fixture_url") ?: "http://127.0.0.1:8088"
        val file = File(instrumentation.targetContext.cacheDir, "default-buffer-regression.mp4")
        if (local) instrumentation.context.assets.open("subtitles/video.mp4").use { input ->
            file.outputStream().use(input::copyTo)
        }
        PlayerSettingsRepository.ensureLoaded()
        NuvioEnhancedSettingsRepository.ensureLoaded()
        val old = PlayerSettingsRepository.uiState.value
        val oldMemorySafe = NuvioEnhancedSettingsRepository.uiState.value.androidMemorySafeBufferEnabled
        val visible = mutableStateOf(true)
        var controller: PlayerEngineController? = null
        var snapshot = PlayerPlaybackSnapshot()
        var error: String? = null
        try {
            PlayerSettingsRepository.setCustomPlaybackBuffersEnabled(false)
            PlayerSettingsRepository.setExoNativeMemoryEnabled(false)
            PlayerSettingsRepository.setVodDiskCacheEnabled(false)
            PlayerSettingsRepository.setUseLibass(false)
            PlayerSettingsRepository.setUseLibmpvAss(false)
            NuvioEnhancedSettingsRepository.setAndroidMemorySafeBufferEnabled(false)
            compose.setContent {
                if (visible.value) PlatformPlayerSurface(
                    sourceUrl = if (local) Uri.fromFile(file).toString() else "$base/media/compatible-faststart.mp4",
                    playbackEngine = engine,
                    playWhenReady = true,
                    modifier = Modifier.fillMaxSize(),
                    onControllerReady = { controller = it },
                    onSnapshot = { snapshot = it },
                    onError = { error = it },
                )
            }
            compose.waitUntil(30_000) {
                compose.runOnIdle {
                    error?.let { throw AssertionError("$engine startup failed: $it") }
                    snapshot.positionMs >= 500L && !snapshot.isLoading
                }
            }
            compose.runOnIdle {
                assertEquals("An eligible H264 fixture must exercise the requested engine", engine, controller?.playbackEngine)
                if (engine != AndroidPlaybackEngine.Libmpv) {
                    assertNotNull("Actual Android renderer callback required", snapshot.startupProgress?.firstFrameAtMs)
                }
                controller?.pause()
            }
        } finally {
            compose.runOnIdle { controller?.releaseForExit(); visible.value = false }
            PlayerSettingsRepository.setCustomPlaybackBuffersEnabled(old.customPlaybackBuffersEnabled)
            PlayerSettingsRepository.setExoNativeMemoryEnabled(old.exoNativeMemoryEnabled)
            PlayerSettingsRepository.setVodDiskCacheEnabled(old.vodDiskCacheEnabled)
            PlayerSettingsRepository.setUseLibass(old.useLibass)
            PlayerSettingsRepository.setUseLibmpvAss(old.useLibmpvAss)
            NuvioEnhancedSettingsRepository.setAndroidMemorySafeBufferEnabled(oldMemorySafe)
            file.delete()
        }
    }
}
