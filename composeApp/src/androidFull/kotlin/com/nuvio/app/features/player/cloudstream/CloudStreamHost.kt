package com.nuvio.app.features.player.cloudstream

import android.content.res.Resources

/** Density conversion retained for the extension subtitle-style compatibility utility. */
internal val Int.toPx: Int get() = (this * Resources.getSystem().displayMetrics.density).toInt()
