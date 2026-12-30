package com.nuvio.app.features.player

import android.content.Intent
import androidx.activity.result.ActivityResultLauncher
import androidx.core.app.ActivityOptionsCompat

/** Single pending external native action; callback survives Activity recreation in
 * the same process, but is deliberately never restored after process death. Main thread only. */
internal object NativeExtensionResultBridge {
    private var pending: ((Int, Intent?) -> Unit)? = null

    fun launch(
        launcher: ActivityResultLauncher<Intent>,
        intent: Intent,
        options: ActivityOptionsCompat?,
        callback: (Int, Intent?) -> Unit,
    ) {
        check(pending == null) { "A native extension action is already awaiting a result" }
        pending = callback
        try { launcher.launch(intent, options) }
        catch (failure: Throwable) {
            pending = null
            throw failure
        }
    }

    fun deliver(resultCode: Int, data: Intent?) {
        val callback = pending
        pending = null
        callback?.invoke(resultCode, data)
    }

    fun clear() { pending = null }
}
