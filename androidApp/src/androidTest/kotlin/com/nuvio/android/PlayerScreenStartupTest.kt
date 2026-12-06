package com.nuvio.android

import android.content.Intent
import android.graphics.Bitmap
import android.os.SystemClock
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nuvio.app.features.player.AndroidPlaybackEngine
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Full PlayerScreen entry/lifecycle regression, not a substitute for rendered-frame tests. */
@RunWith(AndroidJUnit4::class)
class PlayerScreenStartupTest {
    @Test fun exoPlayerScreenSurvivesStartupAndReentry() = exercise(AndroidPlaybackEngine.ExoPlayer)
    @Test fun libmpvPlayerScreenSurvivesStartupAndReentry() = exercise(AndroidPlaybackEngine.Libmpv)
    @Test fun androidNativePlayerScreenSurvivesStartupAndReentry() = exercise(AndroidPlaybackEngine.AndroidNative)

    private fun exercise(engine: AndroidPlaybackEngine) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val base = InstrumentationRegistry.getArguments().getString("fixture_url") ?: "http://127.0.0.1:8088"
        val evidence = File(context.cacheDir, "player-screen-evidence").apply { mkdirs() }
        repeat(2) { attempt ->
            val intent = Intent(context, PlayerScreenTestActivity::class.java)
                .putExtra("engine", engine.name)
                .putExtra("source", "$base/media/compatible-faststart.mp4")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ActivityScenario.launch<PlayerScreenTestActivity>(intent).use { scenario ->
                // Do not wait for Compose idle: playback deliberately has ongoing frame/effect work.
                SystemClock.sleep(12_000)
                instrumentation.waitForIdleSync()
                assertEquals("$engine startup attempt $attempt", Lifecycle.State.RESUMED, scenario.state)
                scenario.onActivity { activity ->
                    check(!activity.isFinishing && !activity.isDestroyed)
                    check(activity.playerScreenMounted) { "The complete player, not Home or a splash screen, must remain mounted" }
                }
                instrumentation.uiAutomation.takeScreenshot()?.let { bitmap ->
                    File(evidence, "${engine.name}-$attempt.png").outputStream().use {
                        bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
                    }
                    bitmap.recycle()
                }
                scenario.moveToState(Lifecycle.State.CREATED)
                scenario.moveToState(Lifecycle.State.RESUMED)
                SystemClock.sleep(2_000)
                assertEquals(Lifecycle.State.RESUMED, scenario.state)
            }
        }
    }
}
