package com.nuvio.app.features.settings

/** Player chrome only: never changes the app theme, video surface or Glass Background. */
internal object PlayerControlThemes {
    val presets = linkedMapOf(
        "Ocean" to 0x4DE3FF,
        "Violet" to 0xC4A7FF,
        "Emerald" to 0x5DE0A0,
        "Amber" to 0xFFD45C,
        "Rose" to 0xFF9DCB,
        "White" to 0xFFFFFF,
    )
    val names: Set<String> = presets.keys + "Custom"

    fun color(settings: NuvioEnhancedSettingsUiState): Int =
        if (settings.playerControlTheme == "Custom") settings.customPlayerControlColor and 0xFFFFFF
        else presets[settings.playerControlTheme] ?: presets.getValue("Ocean")
}
