package com.nuvio.app.features.settings

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class InterfaceStyle(val key: String) {
    Modern("modern"), Original("original");
    companion object {
        // Legacy "modern" values are migrated without touching other preferences.
        fun decode(key: String?): InterfaceStyle = Original
    }
}

/** Device-local presentation preference. Never touches accounts, profiles or synced content. */
object InterfaceStyleRepository {
    private var loaded = false
    private val selected = MutableStateFlow(InterfaceStyle.Original)
    val style = selected.asStateFlow()
    fun ensureLoaded() {
        if (loaded) return
        selected.value = InterfaceStyle.Original
        if (ThemeSettingsStorage.loadInterfaceStyle() != InterfaceStyle.Original.key) {
            ThemeSettingsStorage.saveInterfaceStyle(InterfaceStyle.Original.key)
        }
        loaded = true
    }
    fun select(style: InterfaceStyle) {
        ensureLoaded()
        ThemeSettingsStorage.saveInterfaceStyle(InterfaceStyle.Original.key)
        selected.value = InterfaceStyle.Original
    }
    fun restoreOriginal() = select(InterfaceStyle.Original)
}
