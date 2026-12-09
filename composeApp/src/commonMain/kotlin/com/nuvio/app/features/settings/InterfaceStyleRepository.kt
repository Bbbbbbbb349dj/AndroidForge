package com.nuvio.app.features.settings

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Presentation only. Keys are device-local, independent of account/theme/accent preferences. */
enum class InterfaceStyle(val key: String, val title: String, val description: String) {
    Modern("modern_dark", "Modern Dark", "Solid surfaces, compact navigation and a clear, restrained hierarchy."),
    Cinematic("cinematic", "Cinematic", "Artwork-led browsing, generous poster layouts and prominent titles."),
    Original("classic", "Classic", "Familiar Nuvio layouts with clearer type and quieter styling.");
    companion object {
        fun decode(key: String?): InterfaceStyle = when (key) {
            "original", "classic" -> Original
            "cinematic" -> Cinematic
            else -> Modern // Includes the old modern key and a new installation.
        }
    }
}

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
