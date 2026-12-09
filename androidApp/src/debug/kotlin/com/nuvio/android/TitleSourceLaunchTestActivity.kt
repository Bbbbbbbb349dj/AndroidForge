package com.nuvio.android

import androidx.activity.compose.setContent
import androidx.compose.runtime.remember
import com.nuvio.app.App
import com.nuvio.app.MainActivity
import com.nuvio.app.core.ui.NuvioSheetBackdrop
import com.nuvio.app.core.ui.NuvioSheetBackdropHost
import com.nuvio.app.core.ui.glass.rememberNuvioBackdrop
import com.nuvio.app.navigation.DetailRoute

/** Synthetic title entry. Only login/profile gate is bypassed; detail/streams/player navigation is real. */
class TitleSourceLaunchTestActivity : MainActivity() {
    override fun showContent() {
        setContent {
            val source = rememberNuvioBackdrop()
            val backdrop = remember(source) { NuvioSheetBackdrop(source) }
            NuvioSheetBackdropHost(sheetBackdrop = backdrop) {
                App(initialRoute = DetailRoute(type = "movie", id = "local:source-switch", title = "Source launch fixture"),
                    bypassAppGate = true)
            }
        }
        contentReady = true
    }
}
