package com.nuvio.app.features.downloads

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.ensureActive
import okhttp3.Call
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okio.buffer

// Bound adaptive buffers independently of the user's transfer concurrency setting. A permit
// includes fetch/decrypt/write so queued segment byte arrays cannot accumulate per episode.
private val hlsBufferPermits = Semaphore(4)

// Transfers must not inherit playback admission, cache single-flight or playback network cancellation.
// In particular opaque Worker URLs are classified as BACKGROUND by the player scheduler and can wait
// there indefinitely before socket timeouts begin. Keep playback's client entirely unchanged.
internal val downloadHttpClient = OkHttpClient.Builder().eventListenerFactory(com.nuvio.app.core.diagnostics.DiagnosticNetworkListener.factory("downloads"))
    .dns(com.nuvio.app.core.network.NuvioDns)
    .addInterceptor(downloadIdleInterceptor(idleMs = 30_000L))
    .connectTimeout(60, TimeUnit.SECONDS)
    .readTimeout(60, TimeUnit.SECONDS)
    .writeTimeout(60, TimeUnit.SECONDS)
    .addNetworkInterceptor(downloadProgressInterceptor())
    .addNetworkInterceptor(downloadTrafficInterceptor())
    .followRedirects(true)
    .followSslRedirects(true)
    .dispatcher(okhttp3.Dispatcher().apply {
        maxRequests = 8
        maxRequestsPerHost = 4
    })
    .build()

internal open class DownloadResumeException(message: String) : IOException(message)

internal class DownloadHttpException(val statusCode: Int, val retryAfterMs: Long? = null) : IOException("Download failed: HTTP $statusCode")

internal suspend fun transferAndroidDownload(
    item: DownloadItem,
    sink: DownloadSink,
    validator: String?,
    client: OkHttpClient = downloadHttpClient,
    onHeaders: (totalBytes: Long?, validator: String?) -> Unit,
    onProgress: (downloadedBytes: Long, totalBytes: Long?) -> Unit,
    onPhase: (String?) -> Unit = {},
): Unit = coroutineScope {
    val diagnosticStart = System.nanoTime()
    val diagnosticId = java.util.UUID.randomUUID().toString()
    com.nuvio.app.core.diagnostics.Observability.event("downloads", "transfer-start", correlation = diagnosticId)
    val activeCall = AtomicReference<Call?>()
    val transfer = async(Dispatchers.IO) {
        try {
            require(File(item.fileName).name == item.fileName && item.fileName.isNotBlank())
            if (item.sourceAudioUrl != null || item.streamFormat in setOf("hls", "dash") || looksLikeHlsUrl(item.sourceUrl) || item.sourceUrl.substringBefore('?').endsWith(".mpd", true)) {
                transferAdaptiveDownload(item, sink, client, activeCall, onHeaders, onProgress)
                return@async
            }

            val offset = sink.length()
            if (offset < item.downloadedBytes) throw DownloadResumeException(
                "Saved partial data is missing or shorter than recorded. Progress was not reset; restore the download location or explicitly restart.",
            )

            while (true) {
                ensureActive()
                val request = buildDownloadRequest(item.sourceUrl, item.sourceHeaders, if (validator != null) offset else 0L, validator)
                val call = client.newCall(request)
                activeCall.set(call)
                ensureActive()
                var switchToHlsText: Pair<String, String>? = null
                call.execute().use responseUse@ { response ->
                    if (response.code == 416 && offset > 0L) {
                        throw DownloadResumeException("Source rejected resume. Your partial download was kept; select a fresh source or explicitly restart.")
                    }
                    if (!response.isSuccessful) throw DownloadHttpException(response.code)
                    val contentType = response.header("Content-Type").orEmpty().lowercase()
                    val body = response.body ?: throw IOException("Download response is empty")

                    if (offset == 0L && (contentType.contains("mpegurl") || contentType.contains("m3u"))) {
                        val playlistText = body.string()
                        if (playlistText.trimStart().startsWith("#EXTM3U")) {
                            switchToHlsText = response.request.url.toString() to playlistText
                            return@responseUse
                        }
                    }

                    val range = response.header("Content-Range")?.let(::parseDownloadContentRange)
                    val resumed = response.code == 206
                    if (resumed && (range == null || range.first != offset || range.second == null)) {
                        throw IOException("Server returned an invalid download range")
                    }
                    val startingBytes = if (resumed) offset else 0L
                    val contentLength = body.contentLength().takeIf { it >= 0L }
                    val totalBytes = range?.second ?: contentLength?.let { startingBytes + it }
                    val rangeLength = response.header("Content-Range")?.let { value ->
                        Regex("bytes (\\d+)-(\\d+)/(\\d+|\\*)").matchEntire(value.trim())?.let { match ->
                            val start = match.groupValues[1].toLongOrNull()
                            val end = match.groupValues[2].toLongOrNull()
                            if (start != null && end != null) end - start + 1L else null
                        }
                    }
                    val responseValidator = response.header("ETag")?.takeUnless { it.startsWith("W/") }
                        ?: response.header("Last-Modified")

                    if (resumed && validator != null && responseValidator != null && validator != responseValidator) {
                        throw DownloadResumeException("Source changed while resuming. Partial bytes were kept; select a fresh source.")
                    }
                    body.byteStream().use { input ->
                        // Sniff disguised HLS playlists served as text/plain or application/octet-stream
                        val headBuffer = ByteArray(16)
                        var headLen = 0
                        if (startingBytes == 0L) {
                            while (headLen < headBuffer.size) {
                                val r = input.read(headBuffer, headLen, headBuffer.size - headLen)
                                if (r <= 0) break
                                headLen += r
                                val probe = String(headBuffer, 0, headLen, Charsets.UTF_8).trimStart()
                                if (probe.isNotEmpty() && !"#EXTM3U".startsWith(probe) && !probe.startsWith("#EXTM3U")) break
                            }
                            val prefix = String(headBuffer, 0, headLen, Charsets.UTF_8).trimStart()
                            if (prefix.startsWith("#EXTM3U")) {
                                val out = ByteArrayOutputStream()
                                out.write(headBuffer, 0, headLen)
                                val buf = ByteArray(16 * 1024)
                                while (true) {
                                    ensureActive()
                                    val r = input.read(buf)
                                    if (r == -1) break
                                    out.write(buf, 0, r)
                                }
                                switchToHlsText = response.request.url.toString() to out.toString("UTF-8")
                                return@responseUse
                            }
                        }

                        val chunkFramed = response.header("Transfer-Encoding").orEmpty().split(',').any { it.trim().equals("chunked", true) }
                        if (totalBytes == null && !chunkFramed) throw IOException("Source has neither a file length nor a framed chunked response; completion cannot be established safely")
                        if (item.totalBytes != null && item.totalBytes > 0L && totalBytes != null && totalBytes < item.totalBytes) {
                            throw IOException("Source returned a shorter file than expected; reselect the source")
                        }
                        if (contentType.contains("text/html") || contentType.contains("application/json")) {
                            throw IOException("Source returned a web page instead of video; refresh the source")
                        }
                        // A 200 response or missing validator is NOT permission to erase progress.
                        // Replay and compare the existing prefix, then append only unseen bytes.
                        if (!resumed && offset > 0L) {
                            onPhase("Checking saved data · 0 / ${formatBytes(offset)}")
                            sink.input().use { existing ->
                                var verified = 0L
                                val local = ByteArray(64 * 1024)
                                val remote = ByteArray(64 * 1024)
                                while (verified < offset) {
                                    ensureActive()
                                    val count = minOf(local.size.toLong(), offset - verified).toInt()
                                    var read = 0
                                    while (read < count) {
                                        val n = existing.read(local, read, count - read)
                                        if (n < 0) throw DownloadResumeException("Partial file changed during resume")
                                        read += n
                                    }
                                    val fromHead = (headLen.toLong() - verified).coerceIn(0L, count.toLong()).toInt()
                                    if (fromHead > 0) headBuffer.copyInto(remote, 0, verified.toInt(), verified.toInt() + fromHead)
                                    var received = fromHead
                                    while (received < count) {
                                        val n = input.read(remote, received, count - received)
                                        if (n < 0) throw DownloadResumeException("Source ended before saved progress; partial file kept")
                                        received += n
                                    }
                                    if (!local.copyOf(count).contentEquals(remote.copyOf(count))) {
                                        throw DownloadResumeException("Source bytes changed. Existing progress was kept; explicitly restart to use the new file.")
                                    }
                                    verified += count
                                    onPhase("Checking saved data · ${formatBytes(verified)} / ${formatBytes(offset)}")
                                }
                            }
                        }
                        onPhase(null)
                        onHeaders(totalBytes, responseValidator ?: validator)
                        var downloaded = if (offset > 0L) offset else startingBytes
                        onProgress(downloaded, totalBytes)
                        sink.open(append = offset > 0L).use { output ->
                            val remainingHeadStart = if (!resumed) minOf(offset, headLen.toLong()).toInt() else 0
                            if (headLen > remainingHeadStart) {
                                output.write(headBuffer, remainingHeadStart, headLen - remainingHeadStart)
                                downloaded += headLen - remainingHeadStart
                                onProgress(downloaded, totalBytes)
                            }
                            val buffer = ByteArray(64 * 1024)
                            while (true) {
                                ensureActive()
                                val size = input.read(buffer)
                                if (size == -1) break
                                output.write(buffer, 0, size)
                                downloaded += size
                                onProgress(downloaded, totalBytes)
                            }
                            output.fd.sync()
                        }
                        ensureActive()
                        if (downloaded <= 0L || sink.length() != downloaded || (totalBytes != null && downloaded != totalBytes) || (resumed && rangeLength != null && downloaded - startingBytes != rangeLength)) {
                            throw IOException("Download ended before all bytes were received")
                        }
                        if (totalBytes == null) {
                            if (item.totalBytes != null && downloaded < item.totalBytes) throw IOException("Chunked source ended before the saved expected file size")
                            onHeaders(downloaded, responseValidator ?: validator)
                            onProgress(downloaded, downloaded)
                        }
                    }
                    return@async
                }

                val hlsDetected = switchToHlsText
                if (hlsDetected != null) {
                    transferAdaptiveDownload(item.copy(streamFormat = "hls"), sink, client, activeCall, onHeaders, onProgress)
                    return@async
                }
            }
        } catch (error: Exception) {
            ensureActive()
            throw error
        }
    }
    try {
        transfer.await()
        com.nuvio.app.core.diagnostics.Observability.event("downloads", "transfer-complete", metrics = mapOf("durationMs" to (System.nanoTime() - diagnosticStart) / 1_000_000), correlation = diagnosticId)
    } catch (error: Exception) {
        com.nuvio.app.core.diagnostics.Observability.event("downloads", "transfer-failed", if (error is kotlinx.coroutines.CancellationException) "INFO" else "WARN", code = error.javaClass.simpleName, correlation = diagnosticId)
        throw error
    } finally {
        activeCall.get()?.cancel()
    }
}

private fun looksLikeHlsUrl(url: String): Boolean {
    val lower = url.trim().lowercase()
    val path = lower.substringBefore('?').substringBefore('#')
    return path.endsWith(".m3u8") || ".m3u8/" in path || lower.contains(".m3u8?")
}

internal fun buildDownloadRequest(
    url: String,
    headers: Map<String, String>,
    offset: Long = 0L,
    validator: String? = null,
    byteRange: Pair<Long, Long>? = null,
): Request = Request.Builder().url(url).apply {
    headers.forEach { (key, value) ->
        if (!key.equals("Range", true) && !key.equals("If-Range", true) &&
            !key.equals("Accept-Encoding", true)
        ) {
            header(key, value)
        }
    }
    header("Accept-Encoding", "identity")
    if (byteRange != null) {
        header("Range", "bytes=${byteRange.first}-${byteRange.second}")
    } else if (offset > 0L) {
        header("Range", "bytes=$offset-")
        validator?.let { header("If-Range", it) }
    }
}.build()

private data class HlsKeySpec(
    val method: String,
    val uri: String?,
    val iv: ByteArray?,
)

private data class HlsSegmentSpec(
    val url: String,
    val sequence: Long,
    val key: HlsKeySpec?,
    val byteRange: Pair<Long, Long>?,
)

internal suspend fun transferHlsPlaylistDownload(
    item: DownloadItem,
    sink: DownloadSink,
    client: OkHttpClient,
    activeCall: AtomicReference<Call?>,
    onHeaders: (totalBytes: Long?, validator: String?) -> Unit,
    onProgress: (downloadedBytes: Long, totalBytes: Long?) -> Unit,
    initialPlaylistUrl: String? = null,
    initialPlaylistBody: String? = null,
) {
    suspend fun fetchText(url: String): Pair<String, String> {
        val call = client.newCall(buildDownloadRequest(url, item.sourceHeaders)).apply {
            timeout().timeout(90, TimeUnit.SECONDS)
        }
        activeCall.set(call)
        call.execute().use { response ->
            if (!response.isSuccessful) throw DownloadHttpException(response.code)
            val body = response.body?.string() ?: throw IOException("Empty HLS playlist")
            return response.request.url.toString() to body
        }
    }

    suspend fun fetchBytesWithRetry(url: String, byteRange: Pair<Long, Long>? = null): ByteArray {
        var attempt = 0
        while (true) {
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            try {
                return fetchHlsSegment(client, buildDownloadRequest(url, item.sourceHeaders, byteRange = byteRange), byteRange)
            } catch (err: Exception) {
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                attempt++
                if (attempt >= 3) throw err
                delay(600L * attempt)
            }
        }
    }

    var (playlistUrl, playlistText) = if (initialPlaylistUrl != null && initialPlaylistBody != null) {
        initialPlaylistUrl to initialPlaylistBody
    } else {
        fetchText(item.sourceUrl)
    }

    // Resolve master playlist (#EXT-X-STREAM-INF) to best variant media playlist
    if (playlistText.contains("#EXT-X-STREAM-INF")) {
        if (playlistText.lineSequence().any { it.startsWith("#EXT-X-MEDIA:") && it.contains("TYPE=AUDIO") && it.contains("URI=") }) {
            throw IOException("Offline HLS with a separate audio playlist is not supported; choose a combined source")
        }
        val variantUrl = selectBestHlsVariant(playlistUrl, playlistText)
            ?: throw IOException("No playable variant found in HLS master playlist")
        val resolved = fetchText(variantUrl)
        playlistUrl = resolved.first
        playlistText = resolved.second
    }

    if (playlistText.lineSequence().none { it.trim() == "#EXT-X-ENDLIST" }) {
        throw IOException("This HLS playlist is still live or incomplete; a complete offline file cannot be verified")
    }
    if (playlistText.lineSequence().any { it.trim() == "#EXT-X-GAP" }) {
        throw IOException("HLS playlist contains missing media; choose a complete source")
    }
    if (playlistText.lineSequence().any { it.trim() == "#EXT-X-DISCONTINUITY" } ||
        playlistText.lineSequence().count { it.trim().startsWith("#EXT-X-MAP:") } > 1) {
        throw IOException("Offline HLS with discontinuities or changing initialization maps needs remuxing; choose another source")
    }
    // Bind resume to every segment, range, key, sequence and init map, not just the URL.
    val playlistIdentity = java.security.MessageDigest.getInstance("SHA-256")
        .digest((playlistUrl + "\n" + playlistText).toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }
    val (initSegment, segments) = parseHlsMediaPlaylist(playlistUrl, playlistText)
    if (segments.isEmpty()) {
        throw IOException("HLS media playlist contained no segments")
    }

    val keyCache = HashMap<String, ByteArray>()
    suspend fun decryptIfNeeded(raw: ByteArray, segment: HlsSegmentSpec): ByteArray {
        val keySpec = segment.key ?: return raw
        if (keySpec.method.equals("NONE", ignoreCase = true)) return raw
        if (keySpec.uri.isNullOrBlank()) throw IOException("Encrypted HLS segment is missing its key URL")
        if (!keySpec.method.equals("AES-128", ignoreCase = true)) {
            throw IOException("Unsupported HLS encryption: ${keySpec.method}")
        }
        val keyBytes = keyCache.getOrPut(keySpec.uri) {
            fetchBytesWithRetry(keySpec.uri)
        }
        val ivBytes = keySpec.iv ?: ByteBuffer.allocate(16).putLong(8, segment.sequence).array()
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(keyBytes, "AES"), IvParameterSpec(ivBytes))
        return cipher.doFinal(raw)
    }

    // Nuvio Enhanced: segment checkpoint so an interrupted HLS transfer resumes
    // instead of restarting from byte zero.
    val checkpointFile = DownloadsLiveStatusPlatform.checkpointFile("${item.fileName}.hls")
    var checkpointBytes = 0L
    var startSegmentIndex = 0
    val savedCheckpoint = runCatching {
        checkpointFile?.takeIf { it.isFile }?.readText()?.split('\n')
    }.getOrNull()
    if (savedCheckpoint != null && savedCheckpoint.size == 3 && savedCheckpoint[0] == playlistIdentity) {
        startSegmentIndex = savedCheckpoint[1].toIntOrNull()?.takeIf { it in 1..segments.size } ?: 0
        checkpointBytes = savedCheckpoint[2].toLongOrNull() ?: 0L
    }
    val retainedBytes = sink.length()
    if (retainedBytes < item.downloadedBytes) throw DownloadResumeException(
        "Saved HLS data is missing or shorter than recorded. Restore the download location or explicitly restart.",
    )
    val canResume = checkpointBytes > 0 && startSegmentIndex > 0 && retainedBytes == checkpointBytes
    if (!canResume) {
        checkpointBytes = 0L
        startSegmentIndex = 0
        // Never truncate a partial file just because its checkpoint is missing/stale.
        // Replay/decrypt the source and compare the existing prefix before appending.
    }

    val previousTotal = item.totalBytes?.takeIf { it >= retainedBytes && it > 0L }
    onHeaders(previousTotal, null)
    var downloadedBytes = checkpointBytes
    onProgress(retainedBytes, previousTotal)

    VerifiedDownloadAppender(sink, verifyPrefix = !canResume).use { output ->
        if (initSegment != null && !canResume) {
            val initRaw = fetchBytesWithRetry(initSegment.url, initSegment.byteRange)
            val initPlain = decryptIfNeeded(initRaw, initSegment)
            output.write(initPlain)
            downloadedBytes += initPlain.size
            onProgress(maxOf(retainedBytes, downloadedBytes), previousTotal)
        }

        val totalCount = segments.size
        segments.withIndex().drop(startSegmentIndex).forEach { indexed ->
            hlsBufferPermits.withPermit {
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                val rawBytes = fetchBytesWithRetry(indexed.value.url, indexed.value.byteRange)
                val clearBytes = decryptIfNeeded(rawBytes, indexed.value)
                output.write(clearBytes)
                downloadedBytes += clearBytes.size
                val completed = indexed.index + 1
                // Replay is validation, not lost work. Do not publish lower byte counts or
                // replace a good checkpoint until the entire retained prefix is verified.
                if (downloadedBytes >= retainedBytes) {
                    val estimatedTotal = if (completed >= totalCount) downloadedBytes else {
                        ((downloadedBytes.toDouble() * totalCount) / completed).toLong()
                            .coerceAtLeast(downloadedBytes + 1L)
                    }
                    onHeaders(estimatedTotal, null)
                    onProgress(downloadedBytes, estimatedTotal)
                    output.sync()
                    checkpointFile?.let { checkpoint ->
                        val temporary = File(checkpoint.path + ".tmp")
                        try {
                            temporary.outputStream().use { stream ->
                                stream.write("$playlistIdentity\n$completed\n$downloadedBytes".toByteArray())
                                stream.fd.sync()
                            }
                            check(temporary.renameTo(checkpoint)) { "Could not commit HLS checkpoint" }
                        } finally { temporary.delete() }
                    }
                }
            }
        }
        output.finish()
    }
    if (sink.length() != downloadedBytes || downloadedBytes <= 0L) {
        throw IOException("HLS output length did not match the received media")
    }
    checkpointFile?.delete()
    onHeaders(downloadedBytes, null)
    onProgress(downloadedBytes, downloadedBytes)
}

private fun resolveRelativeHlsUrl(baseUrl: String, ref: String): String {
    val trimmed = ref.trim()
    if (trimmed.startsWith("http://", true) || trimmed.startsWith("https://", true)) return trimmed
    return baseUrl.toHttpUrlOrNull()?.resolve(trimmed)?.toString()
        ?: runCatching { java.net.URI(baseUrl).resolve(trimmed).toString() }.getOrDefault(trimmed)
}

private fun selectBestHlsVariant(baseUrl: String, masterText: String): String? {
    data class Variant(val url: String, val height: Int, val bandwidth: Long)
    val lines = masterText.lines().map(String::trim)
    val variants = mutableListOf<Variant>()
    var pendingInfo: String? = null
    for (line in lines) {
        if (line.isEmpty()) continue
        if (line.startsWith("#EXT-X-STREAM-INF:", ignoreCase = true)) {
            pendingInfo = line.substringAfter(':')
        } else if (!line.startsWith("#") && pendingInfo != null) {
            val attrs = pendingInfo
            pendingInfo = null
            val height = Regex("RESOLUTION=\\d+x(\\d+)", RegexOption.IGNORE_CASE)
                .find(attrs)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
            val bw = Regex("BANDWIDTH=(\\d+)", RegexOption.IGNORE_CASE)
                .find(attrs)?.groupValues?.getOrNull(1)?.toLongOrNull() ?: 0L
            variants += Variant(resolveRelativeHlsUrl(baseUrl, line), height, bw)
        }
    }
    val preferredMax = DownloadsSettingsRepository.preferredResolution.value.resolution
    val underCap = variants.filter { it.height in 1..preferredMax }
    val chosen = underCap.maxWithOrNull(compareBy<Variant> { it.height }.thenBy { it.bandwidth })
        ?: variants.maxWithOrNull(compareBy<Variant> { it.height }.thenBy { it.bandwidth })
    return chosen?.url
}

private fun parseHlsMediaPlaylist(
    baseUrl: String,
    mediaText: String,
): Pair<HlsSegmentSpec?, List<HlsSegmentSpec>> {
    var mediaSequence = 0L
    var currentKey: HlsKeySpec? = null
    var initSegment: HlsSegmentSpec? = null
    var pendingByteRange: Pair<Long, Long>? = null
    var lastRangeEnd = 0L
    val segments = mutableListOf<HlsSegmentSpec>()

    fun parseAttr(line: String, name: String): String? {
        val quoted = Regex("$name=\"([^\"]*)\"", RegexOption.IGNORE_CASE).find(line)?.groupValues?.getOrNull(1)
        if (quoted != null) return quoted
        return Regex("$name=([^,\\s]+)", RegexOption.IGNORE_CASE).find(line)?.groupValues?.getOrNull(1)
    }

    fun parseByteRangeSpec(spec: String?): Pair<Long, Long>? {
        if (spec.isNullOrBlank()) return null
        val len = spec.substringBefore('@').toLongOrNull() ?: return null
        val start = if ('@' in spec) {
            spec.substringAfter('@').toLongOrNull() ?: lastRangeEnd
        } else {
            lastRangeEnd
        }
        val end = start + len - 1L
        lastRangeEnd = end + 1L
        return start to end
    }

    for (rawLine in mediaText.lines()) {
        val line = rawLine.trim()
        if (line.isEmpty()) continue
        when {
            line.startsWith("#EXT-X-MEDIA-SEQUENCE:", true) -> {
                mediaSequence = line.substringAfter(':').trim().toLongOrNull() ?: 0L
            }
            line.startsWith("#EXT-X-KEY:", true) -> {
                val method = parseAttr(line, "METHOD") ?: "NONE"
                val uri = parseAttr(line, "URI")?.let { resolveRelativeHlsUrl(baseUrl, it) }
                val ivHex = parseAttr(line, "IV")?.removePrefix("0x")?.removePrefix("0X")
                val iv = ivHex?.takeIf { it.length == 32 }?.chunked(2)
                    ?.mapNotNull { it.toIntOrNull(16)?.toByte() }
                    ?.takeIf { it.size == 16 }
                    ?.toByteArray()
                currentKey = HlsKeySpec(method = method, uri = uri, iv = iv)
            }
            line.startsWith("#EXT-X-MAP:", true) -> {
                val mapUri = parseAttr(line, "URI")?.let { resolveRelativeHlsUrl(baseUrl, it) }
                val mapRange = parseByteRangeSpec(parseAttr(line, "BYTERANGE"))
                if (mapUri != null) {
                    initSegment = HlsSegmentSpec(
                        url = mapUri,
                        sequence = mediaSequence,
                        key = currentKey,
                        byteRange = mapRange,
                    )
                }
            }
            line.startsWith("#EXT-X-BYTERANGE:", true) -> {
                pendingByteRange = parseByteRangeSpec(line.substringAfter(':').trim())
            }
            !line.startsWith("#") -> {
                val segIndex = mediaSequence + segments.size
                segments += HlsSegmentSpec(
                    url = resolveRelativeHlsUrl(baseUrl, line),
                    sequence = segIndex,
                    key = currentKey,
                    byteRange = pendingByteRange,
                )
                pendingByteRange = null
            }
        }
    }
    return initSegment to segments
}

internal fun parseDownloadContentRange(value: String): Pair<Long, Long?>? {
    val match = Regex("bytes (\\d+)-(\\d+)/(\\d+|\\*)").matchEntire(value.trim()) ?: return null
    val start = match.groupValues[1].toLongOrNull() ?: return null
    val end = match.groupValues[2].toLongOrNull() ?: return null
    val total = match.groupValues[3].toLongOrNull()
    if (end < start || (total != null && end >= total)) return null
    return start to total
}

internal fun downloadProgressInterceptor(
    nowMs: () -> Long = { android.os.SystemClock.elapsedRealtime() },
): okhttp3.Interceptor = okhttp3.Interceptor { chain ->
    val response = chain.proceed(chain.request())
    val body = response.body
    if (body == null) response else {
        // Per response, so waiting for an HLS buffer permit cannot trigger a false stall.
        // A server sending a tiny trickle must not evade readTimeout indefinitely.
        val progress = DownloadProgressWindow(nowMs())
        val watched = object : okio.ForwardingSource(body.source()) {
            override fun read(sink: okio.Buffer, byteCount: Long): Long {
                val count = super.read(sink, byteCount)
                if (count >= 0L && progress.isStalled(count, nowMs())) {
                    throw IOException("Source stalled: less than 64 KiB received in 3 minutes. Partial data was kept; retry or select another source.")
                }
                return count
            }
        }.buffer()
        response.newBuilder().body(object : okhttp3.ResponseBody() {
            override fun contentType() = body.contentType()
            override fun contentLength() = body.contentLength()
            override fun source(): okio.BufferedSource = watched
        }).build()
    }
}
