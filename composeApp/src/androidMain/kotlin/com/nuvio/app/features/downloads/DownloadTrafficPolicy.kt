package com.nuvio.app.features.downloads

/** A bandwidth policy only; never acquire a playback scheduling lease. */
internal fun downloadPlaybackBusy(): Boolean = com.nuvio.app.core.network.MediaRequestScheduler.hasPlaybackDemand()
