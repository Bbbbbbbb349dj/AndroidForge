package com.nuvio.android

import android.os.SystemClock
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.key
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
import org.json.JSONObject
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Real Android renderer callbacks. This is an emulator benchmark, not Moto/hardware certification. */
@RunWith(AndroidJUnit4::class)
class PlaybackStartupFixtureTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun standardExtractorRendersTheControlledStartupScenarios() = exercise(libass = false)
    @Test fun libassExtractorRendersTheControlledStartupScenarios() = exercise(libass = true)

    private fun exercise(libass: Boolean) {
        val args = InstrumentationRegistry.getArguments()
        val base = requireNotNull(args.getString("fixture_url")) { "A controlled fixture server is required" }
        val mp4Pause = requireNotNull(args.getString("mp4_pause_at_byte")).toLong()
        val mkvPause = requireNotNull(args.getString("mkv_pause_at_byte")).toLong()
        val samples = (args.getString("samples")?.toInt() ?: 3).also { require(it in 3..10) }
        val visible = mutableStateOf(false)
        val source = mutableStateOf("")
        val runId = mutableStateOf(0)
        var controller: PlayerEngineController? = null
        var snapshot = PlayerPlaybackSnapshot()
        var error: String? = null
        PlayerSettingsRepository.ensureLoaded()
        val old = PlayerSettingsRepository.uiState.value
        try {
            // Same bounded profile on both sides. Three-second fixtures must not make a long-buffer
            // loader consume the synthetic multi-GB Void after the playable samples.
            PlayerSettingsRepository.setUseLibmpvAss(false)
            PlayerSettingsRepository.setUseLibass(libass)
            PlayerSettingsRepository.setVodDiskCacheEnabled(false)
            PlayerSettingsRepository.setExoNativeMemoryEnabled(false)
            PlayerSettingsRepository.setCustomPlaybackBuffersEnabled(true)
            PlayerSettingsRepository.setPlaybackMinBufferSeconds(1)
            PlayerSettingsRepository.setPlaybackMaxBufferSeconds(2)
            PlayerSettingsRepository.setPlaybackStartBufferSeconds(1)
            PlayerSettingsRepository.setPlaybackRebufferSeconds(1)
            compose.setContent {
                val thisRun = runId.value
                if (visible.value) key(thisRun) {
                    PlatformPlayerSurface(
                        sourceUrl = source.value,
                        modifier = Modifier.fillMaxSize(),
                        playbackEngine = AndroidPlaybackEngine.ExoPlayer,
                        playWhenReady = true,
                        onControllerReady = { if (runId.value == thisRun && visible.value) controller = it },
                        onSnapshot = { if (runId.value == thisRun && visible.value) snapshot = it },
                        onError = { if (runId.value == thisRun && visible.value) error = it },
                    )
                }
            }
            for (scenario in listOf("A-staged-7040ms", "B-tail-and-media-24850ms")) {
                for (deferred in listOf(false, true)) repeat(samples) { sample ->
                    val mkv = scenario.startsWith("B")
                    val url = if (mkv) "$base/media/large-tail-cues.mkv?tail_delay_ms=17199&pause_at_byte=$mkvPause&pause_ms=7651"
                        else "$base/media/compatible-faststart.mp4?pause_at_byte=$mp4Pause&pause_ms=7040"
                    // Removing only ETag selects the original, non-deferring extractor. Identical
                    // media bytes/delays/buffers/renderer on both sides; no production test toggle.
                    val selected = "$url&omit_etag=${if (deferred) 0 else 1}&run=${libass}-${scenario}-${deferred}-${sample}"
                    var started = 0L
                    compose.runOnIdle {
                        controller = null
                        snapshot = PlayerPlaybackSnapshot()
                        error = null
                        source.value = selected
                        runId.value += 1
                        started = SystemClock.elapsedRealtime()
                        visible.value = true
                    }
                    try {
                        compose.waitUntil(65_000) {
                            compose.runOnIdle {
                                error?.let { throw AssertionError("Playback fixture failed: $it") }
                                snapshot.startupProgress?.firstFrameAtMs != null
                            }
                        }
                        var frameMs = 0L
                        var decoderMs: Long? = null
                        compose.runOnIdle {
                            val progress = requireNotNull(snapshot.startupProgress)
                            frameMs = requireNotNull(progress.firstFrameAtMs) - started
                            decoderMs = progress.videoDecoderInitializedAtMs?.minus(started)
                            controller!!.pause()
                        }
                        assertNotNull("Video initialization must be observed independently of a rendered frame", decoderMs)
                        if (!mkv) {
                            assertTrue("Scenario A must initialize its decoder before the delayed media arrives", requireNotNull(decoderMs) < 7040L)
                            assertTrue("The controlled media pause must really delay the first frame", frameMs >= 7040L)
                        } else if (!deferred) {
                            assertTrue("Baseline must encounter both real server delays", frameMs >= 24850L)
                        } else {
                            assertTrue("The media pause remains real", frameMs >= 7651L)
                            assertTrue("Deferring Cues must improve the actual rendered first frame", frameMs < 24850L)
                            compose.waitUntil(35_000) {
                                compose.runOnIdle {
                                    error?.let { throw AssertionError("Deferred index failed: $it") }
                                    snapshot.seekable == true
                                }
                            }
                            compose.runOnIdle { controller!!.seekTo(1_000L); controller!!.play() }
                            compose.waitUntil(15_000) {
                                compose.runOnIdle {
                                    error?.let { throw AssertionError("Indexed seek failed: $it") }
                                    snapshot.positionMs >= 1_000L && !snapshot.isLoading
                                }
                            }
                        }
                        val row = JSONObject().put("scenario", scenario).put("libass", libass)
                            .put("deferred", deferred).put("sample", sample).put("frame_ms", frameMs)
                            .put("video_decoder_ms", decoderMs).put("measurement", "surface-created-through-rendered-first-frame")
                            .put("buffer_profile", "min1s-max2s-start1s; identical baseline/updated")
                        val file = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "playback-fixture-measurements.jsonl")
                        file.appendText(row.toString() + "\n")
                        Log.i("PlaybackFixture", row.toString())
                    } finally {
                        compose.runOnIdle { controller?.releaseForExit(); visible.value = false }
                        compose.waitForIdle()
                    }
                }
            }
        } finally {
            compose.runOnIdle { visible.value = false }
            PlayerSettingsRepository.setUseLibass(old.useLibass)
            PlayerSettingsRepository.setUseLibmpvAss(old.useLibmpvAss)
            PlayerSettingsRepository.setVodDiskCacheEnabled(old.vodDiskCacheEnabled)
            PlayerSettingsRepository.setExoNativeMemoryEnabled(old.exoNativeMemoryEnabled)
            PlayerSettingsRepository.setCustomPlaybackBuffersEnabled(old.customPlaybackBuffersEnabled)
            PlayerSettingsRepository.setPlaybackMinBufferSeconds(old.playbackMinBufferSeconds)
            PlayerSettingsRepository.setPlaybackMaxBufferSeconds(old.playbackMaxBufferSeconds)
            PlayerSettingsRepository.setPlaybackStartBufferSeconds(old.playbackStartBufferSeconds)
            PlayerSettingsRepository.setPlaybackRebufferSeconds(old.playbackRebufferSeconds)
        }
    }
}
