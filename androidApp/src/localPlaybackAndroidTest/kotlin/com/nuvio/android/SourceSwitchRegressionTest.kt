package com.nuvio.android

import android.net.Uri
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nuvio.app.features.player.*
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Real compiled backends, default ASS settings, source mutation and cross-engine disposal. No captures. */
@RunWith(AndroidJUnit4::class)
class SourceSwitchRegressionTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    @Test fun sourceAndEngineLifecycle() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val fixture = File(context.cacheDir, "source-switch.mp4")
        InstrumentationRegistry.getInstrumentation().context.assets.open("h264.mp4").use { input -> fixture.outputStream().use { input.copyTo(it) } }
        val source = mutableStateOf(Uri.fromFile(fixture).toString())
        val engine = mutableStateOf(AndroidPlaybackEngine.Auto)
        val headers = mutableStateOf(emptyMap<String, String>())
        val resume = mutableStateOf<Long?>(null)
        var controller: PlayerEngineController? = null
        var snapshot = PlayerPlaybackSnapshot()
        var error: String? = null
        val rows = JSONArray()
        val file = File(context.cacheDir, "source-switch-results.json")
        fun checkpoint(name: String, state: String) {
            rows.put(JSONObject().put("case", name).put("status", state).put("positionMs", snapshot.positionMs)
                .put("engine", controller?.playbackEngine?.name ?: "none").put("firstFrame", snapshot.startupProgress?.firstFrameAtMs != null))
            file.writeText(rows.toString(2))
        }
        fun switch(name: String, url: String, target: AndroidPlaybackEngine = AndroidPlaybackEngine.Auto,
                   requestHeaders: Map<String, String> = emptyMap(), at: Long? = null) {
            checkpoint(name, "started")
            compose.runOnIdle { error = null; snapshot = PlayerPlaybackSnapshot(); controller = null; resume.value = at; engine.value = target; headers.value = requestHeaders; source.value = url }
        }
        fun ready(name: String, expected: AndroidPlaybackEngine, minimum: Long = 500L) {
            compose.waitUntil(30_000) { compose.runOnIdle { error != null || (snapshot.startupProgress?.firstFrameAtMs != null && snapshot.positionMs >= minimum) } }
            compose.runOnIdle { assertNull("$name: $error", error); assertEquals(expected, controller?.playbackEngine) }
            checkpoint(name, "passed")
        }
        fun recoverable(name: String) {
            compose.waitUntil(30_000) { compose.runOnIdle { error != null } }
            checkpoint(name, "passed")
        }
        PlayerSettingsRepository.ensureLoaded()
        // Exercise shipped default settings, not the old matrix's ASS-disabled shortcut.
        PlayerSettingsRepository.setUseLibass(true)
        PlayerSettingsRepository.setUseLibmpvAss(false)
        compose.setContent {
            PlatformPlayerSurface(sourceUrl = source.value, sourceHeaders = headers.value, modifier = Modifier.fillMaxSize(),
                playbackEngine = engine.value, initialPositionMs = resume.value,
                initialPositionRequestKey = source.value + engine.value.name, playWhenReady = true,
                onControllerReady = { controller = it }, onSnapshot = { snapshot = it }, onError = { error = it })
        }
        checkpoint("offline-vlc-before", "started")
        ready("offline-vlc-before", AndroidPlaybackEngine.VLC)
        val online = "http://127.0.0.1:8088/media/h264.mp4"
        switch("automatic-online", "$online?version=auto")
        ready("automatic-online", AndroidPlaybackEngine.ExoPlayer)
        switch("explicit-zero-resume", "$online?version=zero", at = 0L)
        ready("explicit-zero-resume", AndroidPlaybackEngine.ExoPlayer)
        switch("manual-online", "$online?version=manual", AndroidPlaybackEngine.ExoPlayer)
        ready("manual-online", AndroidPlaybackEngine.ExoPlayer)
        checkpoint("rapid-source-switch", "started")
        repeat(12) { index ->
            compose.runOnIdle { source.value = "$online?version=rapid$index" }
            SystemClock.sleep(75)
        }
        ready("rapid-source-switch", AndroidPlaybackEngine.ExoPlayer)
        compose.runOnIdle { controller?.seekTo(3000) }
        compose.waitUntil(10_000) { compose.runOnIdle { snapshot.positionMs >= 3000 } }
        val at = compose.runOnIdle { snapshot.positionMs }
        switch("position-preserved", "$online?version=resume", at = at)
        ready("position-preserved", AndroidPlaybackEngine.ExoPlayer, at)
        switch("online-vlc-engine", "$online?version=vlc", AndroidPlaybackEngine.VLC)
        ready("online-vlc-engine", AndroidPlaybackEngine.VLC)
        switch("online-media3-engine", "$online?version=media3", AndroidPlaybackEngine.ExoPlayer)
        ready("online-media3-engine", AndroidPlaybackEngine.ExoPlayer)
        switch("unavailable-404", "http://127.0.0.1:8088/http/404")
        recoverable("unavailable-404")
        switch("html-not-video", "http://127.0.0.1:8088/html200")
        recoverable("html-not-video")
        switch("malformed-header", "$online?version=header", requestHeaders = mapOf("X-Fixture" to "bad\r\nvalue"))
        recoverable("malformed-header")
        switch("malformed-url", "http://[invalid")
        recoverable("malformed-url")
        switch("online-after-errors", "$online?version=recovered")
        ready("online-after-errors", AndroidPlaybackEngine.ExoPlayer)
        switch("offline-vlc-after", Uri.fromFile(fixture).toString())
        ready("offline-vlc-after", AndroidPlaybackEngine.VLC)
        compose.runOnIdle { controller?.releaseForExit() }
    }
}
