package com.nuvio.app.features.player

internal actual suspend fun prepareInternetSubtitle(subtitle: AddonSubtitle): String = subtitle.url
