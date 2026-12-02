package com.nuvio.app.features.settings

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class InterfaceStyle(val key: String) {
    Modern("modern"), Original("original");
    companion object {
        fun decode(key: String?): InterfaceStyle = when (key) {
            null, "modern" -> Modern
            else -> Original // Safe recovery from unknown future/corrupt styles.
        }
    }
}

/** Device-local presentation preference. Never touches accounts, profiles or synced content. */
object InterfaceStyleRepository {
    private var loaded = false
    private val selected = MutableStateFlow(InterfaceStyle.Modern)
    val style = selected.asStateFlow()
    fun ensureLoaded() {
        if (loaded) return
        selected.value = InterfaceStyle.decode(ThemeSettingsStorage.loadInterfaceStyle())
        loaded = true
    }
    fun select(style: InterfaceStyle) {
        ensureLoaded()
        ThemeSettingsStorage.saveInterfaceStyle(style.key)
        selected.value = style
    }
    fun restoreOriginal() = select(InterfaceStyle.Original)
}
