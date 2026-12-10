package com.nuvio.app.features.player

import android.net.Uri
import java.io.File

/** libVLC needs an Android file URI, not Java File.toURI()'s single-slash MRL.
 * Decode the path once before Uri.fromFile encodes it; leave provider/network URIs intact. */
internal fun vlcPlaybackUri(value: String): Uri {
    val parsed = Uri.parse(value)
    return when {
        parsed.scheme == null -> Uri.fromFile(File(value))
        parsed.scheme.equals("file", ignoreCase = true) && parsed.authority.isNullOrEmpty() &&
            parsed.path?.startsWith("/") == true -> Uri.fromFile(File(requireNotNull(parsed.path)))
        else -> parsed
    }
}
