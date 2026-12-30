package com.lagradost.cloudstream3.plugins

import android.content.Context
import android.content.res.Resources
import com.lagradost.cloudstream3.actions.VideoClickAction
import com.lagradost.cloudstream3.actions.VideoClickActionHolder

/** Android host ABI used by standard CloudStream .cs3 packages. */
abstract class Plugin : BasePlugin() {
    @Throws(Throwable::class)
    open fun load(context: Context) {
        load()
    }

    fun registerVideoClickAction(element: VideoClickAction) {
        if (!com.nuvio.app.features.cloudstream.NativeExtensionOwnership.acceptsCallbacks(javaClass.classLoader)) return
        element.sourcePlugin = filename
        VideoClickActionHolder.allVideoClickActions += element
    }

    var resources: Resources? = null
    var openSettings: ((Context) -> Unit)? = null
        set(value) {
            val changed = (field == null) != (value == null)
            field = value
            if (changed) com.nuvio.app.features.cloudstream.CloudStreamExtensionConfigBridge.notifyNativeSettingsChanged()
        }
}
