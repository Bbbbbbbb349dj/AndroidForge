package com.nuvio.android

import android.content.pm.ActivityInfo
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nuvio.app.features.player.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs

/** Decoder + native surface/VO readback. No screenshots, frame copies, viewer, or external media. */
@RunWith(AndroidJUnit4::class)
class VideoResizeRenderingTest {
    @get:Rule val compose = createAndroidComposeRule<ResizeTestActivity>()
    @Test fun media3ResizeMatrix() = exercise(AndroidPlaybackEngine.ExoPlayer)
    @Test fun vlcResizeMatrix() = exercise(AndroidPlaybackEngine.VLC)
    @Test fun libmpvResizeMatrix() = exercise(AndroidPlaybackEngine.Libmpv)
    @Test fun androidNativeResizeMatrix() = exercise(AndroidPlaybackEngine.AndroidNative)

    private fun exercise(engine: AndroidPlaybackEngine) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        check(context.packageName == "com.nuviodebug.com") { "Disposable debug app required" }
        val base = InstrumentationRegistry.getArguments().getString("fixture_url") ?: "http://127.0.0.1:8088"
        val evidence = File(context.cacheDir, "resize-${engine.name}.jsonl")
        evidence.writeText("")
        val source = mutableStateOf("$base/media/resize-16x9.mp4")
        val mode = mutableStateOf(PlayerResizeMode.Fit)
        val mounted = mutableStateOf(true)
        var controller: PlayerEngineController? = null
        var readyCount = 0
        var snapshot = PlayerPlaybackSnapshot()
        var error: String? = null
        var currentFixture = "16x9"
        val diagnostics = File(context.cacheDir, "resize-diagnostic-${engine.name}.jsonl")
        diagnostics.writeText("")
        fun recordDiagnostic(stage: String, geometry: PlayerVideoOutputGeometry? = null) {
            // Numeric/readiness fields only. No URLs, native log strings or frame captures.
            diagnostics.appendText(JSONObject().put("engine", engine.name).put("fixture", currentFixture)
                .put("mode", mode.value.name).put("stage", stage).put("status", "diagnostic_not_a_pass")
                .put("controllerAttached", controller != null).put("errorReported", error != null)
                .put("positionMs", snapshot.positionMs).put("durationMs", snapshot.durationMs)
                .put("isPlaying", snapshot.isPlaying).put("isLoading", snapshot.isLoading)
                .put("videoWidth", snapshot.videoWidth).put("videoHeight", snapshot.videoHeight)
                .put("firstFrameObserved", snapshot.startupProgress?.firstFrameAtMs != null)
                .put("startupStage", snapshot.startupProgress?.stage?.name)
                .put("viewportWidth", geometry?.viewportWidthPx).put("viewportHeight", geometry?.viewportHeightPx)
                .put("renderedWidth", geometry?.renderedWidthPx).put("renderedHeight", geometry?.renderedHeightPx)
                .toString() + "\n")
        }
        PlayerSettingsRepository.ensureLoaded()
        val old = PlayerSettingsRepository.uiState.value
        PlayerSettingsRepository.setUseLibass(false)
        PlayerSettingsRepository.setUseLibmpvAss(false)
        try {
            compose.setContent {
                if (mounted.value) PlatformPlayerSurface(sourceUrl = source.value, playbackEngine = engine,
                    resizeMode = mode.value, modifier = Modifier.fillMaxSize(), playWhenReady = true,
                    onControllerReady = { controller = it; readyCount++ },
                    onSnapshot = { snapshot = it }, onError = { error = it })
            }
            fun healthy() { error?.let { throw AssertionError("$engine: $it") } }
            fun geometry(predicate: (PlayerVideoOutputGeometry) -> Boolean): PlayerVideoOutputGeometry {
                val result = AtomicReference<PlayerVideoOutputGeometry?>()
                val pending = AtomicBoolean()
                try { compose.waitUntil(10_000) {
                    compose.runOnIdle {
                        healthy()
                        if (pending.compareAndSet(false, true)) controller?.readVideoOutputGeometry {
                            result.set(it); pending.set(false)
                        } ?: pending.set(false)
                    }
                    result.get()?.let(predicate) == true
                } } catch (failure: Throwable) {
                    recordDiagnostic("geometry-condition-failed", result.get())
                    throw failure
                }
                return requireNotNull(result.get())
            }
            for ((name, pixels) in listOf("16x9" to (640 to 360), "21x9" to (840 to 360),
                "4x3" to (480 to 360), "encoded-bars" to (640 to 360))) {
                currentFixture = name
                if (name != "16x9") compose.runOnIdle {
                    controller = null; error = null; snapshot = PlayerPlaybackSnapshot()
                    mode.value = PlayerResizeMode.Fit
                    source.value = "$base/media/resize-$name.mp4"
                }
                compose.waitUntil(30_000) {
                    var ready = false
                    compose.runOnIdle {
                        healthy()
                        ready = controller != null && snapshot.isPlaying && snapshot.positionMs >= 250 && snapshot.videoWidth == pixels.first
                    }
                    ready
                }
                val active = requireNotNull(controller)
                assertEquals("Requested engine must actually decode the fixture", engine, active.playbackEngine)
                if (engine != AndroidPlaybackEngine.Libmpv) assertNotNull("Native first-frame evidence required", snapshot.startupProgress?.firstFrameAtMs)
                val session = snapshot.startupProgress?.sessionId
                assertNotNull("A decoded playback session is required", session)
                val initialReadyCount = readyCount
                var audio = ""
                var subtitle = ""
                compose.waitUntil(10_000) {
                    var selected = false
                    compose.runOnIdle {
                        val audios = active.getAudioTracks()
                        val subtitles = active.getSubtitleTracks()
                        if (audios.size >= 2 && subtitles.isNotEmpty()) {
                            audio = audios[1].id; subtitle = subtitles[0].id
                            active.selectAudioTrack(audios[1].index)
                            active.selectSubtitleTrack(subtitles[0].index)
                            selected = true
                        }
                    }
                    selected
                }
                compose.waitUntil(10_000) {
                    var selected = false
                    compose.runOnIdle {
                        selected = active.getAudioTracks().any { it.id == audio && it.isSelected } &&
                            active.getSubtitleTracks().any { it.id == subtitle && it.isSelected }
                    }
                    selected
                }
                for (landscape in listOf(false, true)) {
                    compose.runOnIdle {
                        compose.activity.requestedOrientation = if (landscape) ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                    }
                    geometry { (it.viewportWidthPx > it.viewportHeightPx) == landscape }
                    var fit: PlayerVideoOutputGeometry? = null
                    for (requested in listOf(PlayerResizeMode.Fit, PlayerResizeMode.Zoom, PlayerResizeMode.Fill, PlayerResizeMode.Original, PlayerResizeMode.Fit)) {
                        val before = snapshot.positionMs
                        compose.runOnIdle {
                            mode.value = requested
                            PlayerSettingsRepository.setResizeMode(requested)
                            active.setVideoZoom(1f)
                            active.setResizeMode(requested)
                        }
                        val measured = geometry { g ->
                            val vw = g.viewportWidthPx; val vh = g.viewportHeightPx
                            val ratio = pixels.first.toFloat() / pixels.second
                            val scale = when (requested) {
                                PlayerResizeMode.Fit -> minOf(vw / pixels.first, vh / pixels.second)
                                PlayerResizeMode.Zoom -> maxOf(vw / pixels.first, vh / pixels.second)
                                PlayerResizeMode.Original -> 1f
                                PlayerResizeMode.Fill -> 0f
                            }
                            val ew = if (requested == PlayerResizeMode.Fill) vw else pixels.first * scale
                            val eh = if (requested == PlayerResizeMode.Fill) vh else pixels.second * scale
                            abs(g.renderedWidthPx - ew) <= 6f && abs(g.renderedHeightPx - eh) <= 6f &&
                                (requested == PlayerResizeMode.Fill || abs(g.renderedWidthPx / g.renderedHeightPx - ratio) < .03f)
                        }
                        if (requested == PlayerResizeMode.Fit) fit = measured
                        if (requested == PlayerResizeMode.Zoom) {
                            val previous = requireNotNull(fit)
                            assertTrue("Zoom must change native video bounds, not just a label",
                                measured.renderedWidthPx > previous.renderedWidthPx + 6 || measured.renderedHeightPx > previous.renderedHeightPx + 6)
                        }
                        compose.waitUntil(5_000) { var advanced = false; compose.runOnIdle { healthy(); advanced = snapshot.positionMs > before + 100 }; advanced }
                        compose.runOnIdle {
                            assertSame("Resize/orientation must keep the controller", active, controller)
                            assertEquals(initialReadyCount, readyCount)
                            assertEquals(session, snapshot.startupProgress?.sessionId)
                            assertTrue("No playback rewind", snapshot.positionMs >= before - 100)
                            assertTrue(active.getAudioTracks().any { it.id == audio && it.isSelected })
                            assertTrue(active.getSubtitleTracks().any { it.id == subtitle && it.isSelected })
                            assertEquals(requested, PlayerSettingsRepository.uiState.value.resizeMode)
                        }
                        evidence.appendText(JSONObject().put("engine", engine.name).put("aspect", name)
                            .put("landscape", landscape).put("mode", requested.name).put("session", session)
                            .put("viewportWidth", measured.viewportWidthPx).put("viewportHeight", measured.viewportHeightPx)
                            .put("renderedWidth", measured.renderedWidthPx).put("renderedHeight", measured.renderedHeightPx)
                            .put("readback", measured.evidence).put("status", "passed").toString() + "\n")
                    }
                    if (name == "encoded-bars") {
                        val original = requireNotNull(fit)
                        compose.runOnIdle { active.setVideoZoom(1.35f) }
                        geometry { it.renderedWidthPx > original.renderedWidthPx * 1.3f && it.renderedHeightPx > original.renderedHeightPx * 1.3f }
                        evidence.appendText(JSONObject().put("engine", engine.name).put("case", "explicit-encoded-bar-crop")
                            .put("landscape", landscape).put("status", "passed").toString() + "\n")
                        compose.runOnIdle { active.setVideoZoom(1f) }
                    }
                }
            }
        } finally {
            recordDiagnostic("last-observation-before-release")
            compose.runOnIdle { controller?.releaseForExit(); mounted.value = false }
            PlayerSettingsRepository.setUseLibass(old.useLibass)
            PlayerSettingsRepository.setUseLibmpvAss(old.useLibmpvAss)
            PlayerSettingsRepository.setResizeMode(old.resizeMode)
        }
    }
}
