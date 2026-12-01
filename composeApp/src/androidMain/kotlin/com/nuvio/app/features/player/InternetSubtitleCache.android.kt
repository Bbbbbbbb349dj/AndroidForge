package com.nuvio.app.features.player

import com.nuvio.app.features.addons.httpGetTextWithHeaders
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

private val internetSubtitleCacheMutex = kotlinx.coroutines.sync.Mutex()

internal actual suspend fun prepareInternetSubtitle(subtitle: AddonSubtitle): String = withContext(Dispatchers.IO) {
    require(isEnglishSubtitle(subtitle.language, subtitle.label)) { "Only English subtitles are supported" }
    if (subtitle.url.isLocalSubtitleUri()) return@withContext subtitle.url
    internetSubtitleCacheMutex.lock()
    try {
        val dir = requireNotNull(SubtitleFileCache.internetCacheDirectory) { "Application is not ready" }
        val identity = subtitle.url + "\n" + subtitle.headers.toSortedMap().entries.joinToString("\n") { "${it.key}:${it.value}" }
        val key = java.security.MessageDigest.getInstance("SHA-256").digest(identity.toByteArray())
            .joinToString("") { "%02x".format(it) }
        listOf("srt", "vtt", "ass", "ssa", "ttml").forEach { extension ->
            val cached = File(dir, "english-$key.$extension")
            if (cached.isFile && cached.length() > 0L && System.currentTimeMillis() - cached.lastModified() < 86_400_000L) {
                return@withContext cached.toURI().toString()
            }
        }
        val body = withTimeout(20_000L) { httpGetTextWithHeaders(subtitle.url, subtitle.headers) }
        require(PlayerSubtitleCueParser.parse(body, subtitle.url).isNotEmpty()) { "Invalid subtitle response" }
        val extension = PlayerSubtitleCueParser.fileExtension(body, subtitle.url)
        val file = File(dir, "english-$key.$extension")
        val temporary = File.createTempFile("english-write-", ".$extension", dir)
        try {
            temporary.writeText(body)
            check(temporary.renameTo(file)) { "Could not finish subtitle cache write" }
            file.toURI().toString()
        } finally { temporary.delete() }
    } finally { internetSubtitleCacheMutex.unlock() }
}
