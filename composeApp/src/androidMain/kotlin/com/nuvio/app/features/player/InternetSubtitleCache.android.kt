package com.nuvio.app.features.player

import com.nuvio.app.features.addons.httpGetTextWithHeaders
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

private object SubtitlePreparationLocks {
    private data class Entry(val mutex: kotlinx.coroutines.sync.Mutex = kotlinx.coroutines.sync.Mutex(), var users: Int = 0)
    private val entries = mutableMapOf<String, Entry>()
    suspend fun <T> use(key: String, block: suspend () -> T): T {
        val entry = synchronized(entries) { entries.getOrPut(key) { Entry() }.also { it.users++ } }
        try {
            entry.mutex.lock()
            return try { block() } finally { entry.mutex.unlock() }
        } finally { synchronized(entries) { entry.users--; if (entry.users == 0) entries.remove(key) } }
    }
}

internal actual suspend fun prepareInternetSubtitle(subtitle: AddonSubtitle): String = withContext(Dispatchers.IO) {
    if (subtitle.url.isLocalSubtitleUri()) return@withContext subtitle.url
    val started = android.os.SystemClock.elapsedRealtime()
    val identity = subtitle.url + "\n" + subtitle.headers.entries.sortedBy { it.key.lowercase() }.joinToString("\n") { "${it.key.lowercase()}:${it.value}" }
    val key = java.security.MessageDigest.getInstance("SHA-256").digest(identity.toByteArray())
        .joinToString("") { "%02x".format(it.toInt() and 255) }
    SubtitlePreparationLocks.use(key) {
        val dir = requireNotNull(SubtitleFileCache.internetCacheDirectory) { "Application is not ready" }
        listOf("srt", "vtt", "ass", "ssa", "ttml").forEach { extension ->
            val cached = File(dir, "subtitle-$key.$extension")
            if (cached.isFile && cached.length() > 0L && System.currentTimeMillis() - cached.lastModified() < 86_400_000L) {
                return@use cached.toURI().toString()
            }
        }
        val body = withTimeout(20_000L) { selectedSubtitleText(subtitle) }
        require(parseSidecarTimedCuesRobust(body, subtitle.url).cues.isNotEmpty()) { "Invalid subtitle response" }
        val extension = PlayerSubtitleCueParser.fileExtension(body, subtitle.url)
        val file = File(dir, "subtitle-$key.$extension")
        val temporary = File.createTempFile("subtitle-write-", ".$extension", dir)
        try {
            temporary.writeText(body)
            check(temporary.renameTo(file)) { "Could not finish subtitle cache write" }
            file.toURI().toString()
        } finally { temporary.delete() }
    }.also {
        PlaybackTransferStats.event("subtitle_prepared", durationMs = android.os.SystemClock.elapsedRealtime() - started)
    }
}

private suspend fun selectedSubtitleText(subtitle: AddonSubtitle): String = kotlinx.coroutines.suspendCancellableCoroutine { continuation ->
    val calls = PlaybackCallScope(com.nuvio.app.core.network.MediaPriority.SELECTED_SUBTITLE)
    val request = okhttp3.Request.Builder().url(subtitle.url).apply {
        subtitle.headers.forEach { (name, value) -> header(name, value) }
    }.build()
    val call = calls.factory(com.nuvio.app.core.network.SharedOkHttpClient.base).newCall(request)
    continuation.invokeOnCancellation { calls.close() }
    call.enqueue(object : okhttp3.Callback {
        override fun onFailure(call: okhttp3.Call, error: java.io.IOException) {
            calls.finished(call); calls.close()
            if (continuation.isActive) continuation.resumeWith(Result.failure(error))
        }
        override fun onResponse(call: okhttp3.Call, response: okhttp3.Response) {
            val result = runCatching {
                response.use {
                    if (!it.isSuccessful) throw java.io.IOException("Subtitle HTTP ${it.code}")
                    val body = it.body ?: throw java.io.IOException("Empty subtitle response")
                    val output = java.io.ByteArrayOutputStream()
                    body.byteStream().use { stream -> copySubtitleBounded(stream, output) }
                    var bytes = output.toByteArray()
                    if (bytes.size > 2 && bytes[0] == 0x1f.toByte() && bytes[1] == 0x8b.toByte()) {
                        val expanded = java.io.ByteArrayOutputStream()
                        java.util.zip.GZIPInputStream(bytes.inputStream()).use { stream -> copySubtitleBounded(stream, expanded) }
                        bytes = expanded.toByteArray()
                    }
                    com.nuvio.app.features.autosync.SubtitleCharsetDetector.decode(bytes)
                }
            }
            calls.finished(call); calls.close()
            if (continuation.isActive) continuation.resumeWith(result)
        }
    })
}
