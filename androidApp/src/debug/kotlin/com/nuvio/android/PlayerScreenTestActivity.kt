package com.nuvio.android

import androidx.activity.compose.setContent
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import com.nuvio.app.MainActivity
import com.nuvio.app.core.ui.NuvioTheme
import com.nuvio.app.core.ui.NuvioSheetBackdrop
import com.nuvio.app.core.ui.NuvioSheetBackdropHost
import com.nuvio.app.core.ui.glass.rememberNuvioBackdrop
import com.nuvio.app.features.player.AndroidPlaybackEngine
import com.nuvio.app.features.player.PlayerScreen
import com.nuvio.app.features.player.PlayerSettingsRepository

/** Debug-only entry through real application/activity initialization into the complete player UI. */
class PlayerScreenTestActivity : MainActivity() {
    var playerScreenMounted: Boolean = false
        private set

    // Override the real deferred startup hook: a later MainActivity.showContent must
    // never replace the fixture with Home and produce a false passing lifecycle test.
    override fun showContent() {
        val engine = AndroidPlaybackEngine.valueOf(requireNotNull(intent.getStringExtra("engine")))
        val source = requireNotNull(intent.getStringExtra("source"))
        require(source.startsWith("http://127.0.0.1:8088/") || source.startsWith("file://$cacheDir/"))
        PlayerSettingsRepository.setAndroidPlaybackEngine(engine)
        setContent {
            val backdropSource = rememberNuvioBackdrop()
            val backdrop = remember(backdropSource) { NuvioSheetBackdrop(backdropSource) }
            NuvioSheetBackdropHost(sheetBackdrop = backdrop) {
                NuvioTheme {
                    PlayerScreen(
                        profileId = 1,
                        title = "Player screen regression",
                        sourceUrl = source,
                        providerName = "Local fixture",
                        streamTitle = "Synthetic video",
                        streamSubtitle = null,
                        parentMetaId = "local:player-screen-regression",
                        videoId = intent.getStringExtra("fixtureVideoId"),
                        sourceAutoSelected = intent.getBooleanExtra("fixtureAutoSelected", false),
                        parentMetaType = "movie",
                        contentType = "movie",
                        onBack = { finish() },
                    )
                    DisposableEffect(Unit) {
                        playerScreenMounted = true
                        onDispose { playerScreenMounted = false }
                    }
                }
            }
        }
        contentReady = true
    }
}
