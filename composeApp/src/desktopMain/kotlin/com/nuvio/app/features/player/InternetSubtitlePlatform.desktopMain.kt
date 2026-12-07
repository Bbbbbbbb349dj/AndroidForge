package com.nuvio.app.features.player
internal actual object InternetSubtitlePlatform {
    actual suspend fun readSubtitle(url: String): String = throw SubtitleProviderUnavailable("Offline subtitle preparation is Android-only")
    actual fun configuration(): Pair<String,String> = "" to ""
    actual fun saveConfiguration(apiKey: String, token: String) { error("Built-in OpenSubtitles configuration is Android-only") }
    actual suspend fun login(apiKey: String, username: String, password: String): String = throw SubtitleProviderUnavailable("Built-in OpenSubtitles is Android-only")
    actual suspend fun request(path: String, parameters: Map<String,String>, body: String?): String = throw SubtitleProviderUnavailable("Built-in OpenSubtitles is Android-only")
    actual suspend fun cached(identity: InternetMediaIdentity): AddonSubtitle? = null
    actual suspend fun remember(identity: InternetMediaIdentity, subtitle: AddonSubtitle, localUri: String, delayMs: Int) { error("Built-in OpenSubtitles cache is Android-only") }
    actual suspend fun clearCache() { error("Built-in OpenSubtitles cache is Android-only") }
}
