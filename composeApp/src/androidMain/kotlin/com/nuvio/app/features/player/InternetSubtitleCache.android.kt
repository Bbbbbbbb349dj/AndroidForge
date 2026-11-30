package com.nuvio.app.features.player

import com.nuvio.app.features.addons.httpGetTextWithHeaders
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

internal actual suspend fun prepareInternetSubtitle(subtitle: AddonSubtitle): String = withContext(Dispatchers.IO) {
    if (subtitle.url.startsWith("file:") || subtitle.url.startsWith("content:")) return@withContext subtitle.url
    val body = withTimeout(20_000L) { httpGetTextWithHeaders(subtitle.url, subtitle.headers) }
    require(PlayerSubtitleCueParser.parse(body, subtitle.url).isNotEmpty()) { "Invalid subtitle response" }
    val dir = requireNotNull(SubtitleFileCache.internetCacheDirectory) { "Application is not ready" }
    val extension = PlayerSubtitleCueParser.fileExtension(body, subtitle.url)
    val file = File.createTempFile("english-", ".$extension", dir)
    try { file.writeText(body); file.toURI().toString() } catch (e: Exception) { file.delete(); throw e }
}
