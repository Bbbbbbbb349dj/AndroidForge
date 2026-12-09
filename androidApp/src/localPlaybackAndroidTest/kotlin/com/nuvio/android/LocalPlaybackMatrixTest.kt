package com.nuvio.android

import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.core.content.FileProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nuvio.app.features.player.*
import java.io.File
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Real production composable + MediaCodec/software renderers, without screenshots or user data. */
@RunWith(AndroidJUnit4::class)
class LocalPlaybackMatrixTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    @Test fun localFileContentAndStreamingRenderActualFirstFrames() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val matrix = JSONArray(instrumentation.context.assets.open("matrix.json").bufferedReader().use { it.readText() })
        val result = JSONArray()
        val visible = mutableStateOf(false)
        val source = mutableStateOf("")
        val generation = mutableStateOf(0)
        var controller: PlayerEngineController? = null
        var snapshot = PlayerPlaybackSnapshot()
        var error: String? = null
        PlayerSettingsRepository.ensureLoaded()
        val old = PlayerSettingsRepository.uiState.value
        try {
            PlayerSettingsRepository.setUseLibass(false)
            PlayerSettingsRepository.setUseLibmpvAss(false)
            PlayerSettingsRepository.setCustomPlaybackBuffersEnabled(false)
            // Enabled network buffering settings must still leave local I/O on the local data source.
            PlayerSettingsRepository.setVodDiskCacheEnabled(true)
            compose.setContent {
                val thisRun = generation.value
                if (visible.value) key(thisRun) {
                    PlatformPlayerSurface(sourceUrl = source.value, modifier = Modifier.fillMaxSize(),
                        playbackEngine = AndroidPlaybackEngine.ExoPlayer, playWhenReady = true,
                        onControllerReady = { if (generation.value == thisRun) controller = it },
                        onSnapshot = { if (generation.value == thisRun) snapshot = it },
                        onError = { if (generation.value == thisRun) error = it })
                }
            }
            for (i in 0 until matrix.length()) {
                val fixture = matrix.getJSONObject(i)
                val name = fixture.getString("file")
                val multiAudio = fixture.optBoolean("multiAudio", name == "multi-audio.mkv")
                val matchingEpisode = fixture.optBoolean("matchingEpisode", false)
                val local = File(File(context.cacheDir, "subtitles/local-matrix").apply { mkdirs() }, name)
                instrumentation.context.assets.open(name).use { input -> local.outputStream().use { input.copyTo(it) } }
                try { for (transport in listOf("file", "content", "http")) {
                    val row = JSONObject().put("fixture", name).put("transport", transport).put("api", android.os.Build.VERSION.SDK_INT)
                    val started = android.os.SystemClock.elapsedRealtime()
                    val logStart = com.nuvio.app.core.logging.InAppLogger.entries.value.size
                    try {
                        compose.runOnIdle {
                            // Start local High10/Main10 with extensions OFF so an actual platform
                            // decoder failure must reach the production software recovery ladder.
                            PlayerSettingsRepository.setDecoderPriority(if (name in setOf("h264-10.mkv", "hevc-10.mkv") && transport != "http") 0 else 1)
                            controller = null; snapshot = PlayerPlaybackSnapshot(); error = null
                            source.value = when (transport) {
                                "file" -> Uri.fromFile(local).toString()
                                "content" -> FileProvider.getUriForFile(context, context.packageName + ".fileprovider", local).toString()
                                else -> "http://127.0.0.1:8088/$name"
                            }
                            generation.value++; visible.value = true
                        }
                        compose.waitUntil(30_000) {
                            compose.runOnIdle {
                                error?.let { throw AssertionError("Playback reported error") }
                                snapshot.startupProgress?.firstFrameAtMs != null && snapshot.positionMs >= 500
                            }
                        }
                        compose.runOnIdle {
                            assertEquals(AndroidPlaybackEngine.ExoPlayer, controller?.playbackEngine)
                            assertNotNull(snapshot.startupProgress?.videoDecoderInitializedAtMs)
                            assertNotNull(snapshot.startupProgress?.firstFrameAtMs)
                            val media = JSONObject(snapshot.mediaInfoJson)
                            val codecs = JSONObject()
                            for (field in listOf("videoDecoder", "audioDecoder", "videoCodec", "audioCodec", "hwdecCurrent", "videoWidth", "videoHeight", "audioChannels", "audioSampleRate")) {
                                if (media.has(field)) codecs.put(field, media.get(field))
                            }
                            row.put("positionMs", snapshot.positionMs).put("firstFrame", true)
                                .put("decoderInitialized", true).put("media", codecs)
                            if (matchingEpisode) {
                                assertEquals(1920, media.getInt("videoWidth"))
                                assertEquals(1080, media.getInt("videoHeight"))
                                assertEquals(24000.0 / 1001.0, media.getDouble("fps"), 0.05)
                                assertTrue(media.getString("audioCodec").startsWith("mp4a."))
                                assertEquals(6, media.getString("audioChannels").toInt())
                                assertEquals(48000, media.getString("audioSampleRate").toInt())
                                assertTrue(media.getString("videoCodec").startsWith("hvc1.2.") || media.getString("videoCodec").startsWith("hev1.2."))
                            }
                            if (multiAudio) {
                                val tracks = requireNotNull(controller).getAudioTracks()
                                assertTrue("Both audio tracks must be exposed", tracks.size >= 2)
                                requireNotNull(controller).selectAudioTrack(tracks.last().index)
                            }
                        }
                        if (multiAudio) {
                            compose.waitUntil(5000) { compose.runOnIdle { requireNotNull(controller).getAudioTracks().last().isSelected } }
                            row.put("audioSwitch", true)
                        }
                        if (matchingEpisode) {
                            compose.waitUntil(10_000) {
                                com.nuvio.app.core.logging.InAppLogger.entries.value.drop(logStart)
                                    .any { it.tag == "ExoPlayer/Android" && it.message.startsWith("Audio sink advancing") }
                            }
                            row.put("audioSinkAdvancing", true)
                        }
                        row.put("status", "passed")
                    } catch (failure: Throwable) {
                        row.put("status", "failed").put("errorKind", failure.javaClass.simpleName)
                            .put("stage", snapshot.startupProgress?.stage?.name ?: "none")
                            .put("reportedError", com.nuvio.app.core.logging.InAppLogger.sanitize(error.orEmpty()))
                    } finally {
                        val diagnostics = com.nuvio.app.core.logging.InAppLogger.entries.value.drop(logStart)
                            .filter { it.tag == "ExoPlayer/Android" && (it.message.contains("videoDecoder=") ||
                                it.message.contains("videoFormat ") || it.message.contains("Decoder ladder") ||
                                it.message.contains("Playback error") || it.message.contains("firstFrame")) }
                            .takeLast(4).map { it.message.take(600) }
                        row.put("decoderEvents", JSONArray(diagnostics))
                        row.put("elapsedMs", android.os.SystemClock.elapsedRealtime() - started)
                        result.put(row)
                        File(context.cacheDir, "local-playback-matrix.json").writeText(result.toString(2))
                        compose.runOnIdle { controller?.releaseForExit(); visible.value = false }
                        compose.waitForIdle()
                    }
                } } finally { local.delete() }
            }
        } finally {
            compose.runOnIdle { controller?.releaseForExit(); visible.value = false }
            PlayerSettingsRepository.setDecoderPriority(old.decoderPriority)
            PlayerSettingsRepository.setUseLibass(old.useLibass)
            PlayerSettingsRepository.setUseLibmpvAss(old.useLibmpvAss)
            PlayerSettingsRepository.setCustomPlaybackBuffersEnabled(old.customPlaybackBuffersEnabled)
            PlayerSettingsRepository.setVodDiskCacheEnabled(old.vodDiskCacheEnabled)
        }
        assertEquals("Every codec/container/URI row must execute", matrix.length() * 3, result.length())
        assertTrue("Inspect sanitized matrix for failures", (0 until result.length()).all { result.getJSONObject(it).getString("status") == "passed" })
    }
}
