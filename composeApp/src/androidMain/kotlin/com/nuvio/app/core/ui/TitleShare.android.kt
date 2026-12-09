package com.nuvio.app.core.ui

import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

@Composable
internal actual fun rememberTitleShare(): (String) -> Unit {
    val context = LocalContext.current
    return remember(context) {
        { text ->
            runCatching {
                context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, text)
                }, "Share title").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }.onFailure { NuvioToastController.show("No sharing app is available") }
            Unit
        }
    }
}
