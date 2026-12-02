package com.nuvio.app.features.player

/** OS permission/platform support are additional gates, never replacements for this opt-in. */
internal fun automaticPlayerPipAllowed(enabled: Boolean, active: Boolean, playing: Boolean): Boolean =
    enabled && active && playing
