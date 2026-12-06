package com.nuvio.android

import android.os.Bundle
import androidx.activity.compose.setContent
import com.nuvio.app.MainActivity
import com.nuvio.app.core.ui.NuvioTheme
import com.nuvio.app.features.player.AndroidPlaybackEngine
import com.nuvio.app.features.player.PlayerScreen
import com.nuvio.app.features.player.PlayerSettingsRepository

/** Debug-only entry through real application/activity initialization into the complete player UI. */
class PlayerScreenTestActivity : MainActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val engine = AndroidPlaybackEngine.valueOf(requireNotNull(intent.getStringExtra("engine")))
        val source = requireNotNull(intent.getStringExtra("source"))
        require(source.startsWith("http://127.0.0.1:8088/") || source.startsWith("file://$cacheDir/"))
        PlayerSettingsRepository.setAndroidPlaybackEngine(engine)
        setContent {
            NuvioTheme {
                PlayerScreen(
                    profileId = 1,
                    title = "Player screen regression",
                    sourceUrl = source,
                    providerName = "Local fixture",
                    streamTitle = "Synthetic video",
                    streamSubtitle = null,
                    parentMetaId = "local:player-screen-regression",
                    parentMetaType = "movie",
                    contentType = "movie",
                    onBack = { finish() },
                )
            }
        }
    }
}
