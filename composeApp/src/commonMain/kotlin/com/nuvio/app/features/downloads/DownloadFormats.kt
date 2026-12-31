package com.nuvio.app.features.downloads

/** Providers use file extensions, protocol names and MIME types interchangeably. */
internal fun adaptiveDownloadFormat(format: String?, url: String): String? {
    val hint = format?.substringBefore(';')?.trim()?.lowercase()?.removePrefix(".")
    val extension = url.substringBefore('?').substringBefore('#').substringAfterLast('/').substringAfterLast('.', "").lowercase()
    return when (hint) {
        "hls", "m3u8", "application/vnd.apple.mpegurl", "application/x-mpegurl", "audio/mpegurl", "audio/x-mpegurl" -> "hls"
        "dash", "mpd", "application/dash+xml" -> "dash"
        else -> when (extension) {
            "m3u8" -> "hls"
            "mpd" -> "dash"
            else -> null
        }
    }
}
