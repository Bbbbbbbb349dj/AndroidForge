@file:OptIn(androidx.media3.common.util.UnstableApi::class)
package com.nuvio.app.features.player

import com.nuvio.app.core.auth.findCause
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import android.content.Context
import android.net.Uri
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.exoplayer.hls.playlist.HlsPlaylistParser
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/** Capability-URL loopback adapter for native progressive, HLS and DASH shared IO. */
internal class NativePlaybackHttpBridge(
    private val context: Context,
    private val sourceUrl: String,
    private val headers: Map<String, String>,
    private val progress: PlaybackStartupProgress? = null,
) : AutoCloseable {
    @Volatile var failureMessage: String? = null; private set
    private val scope = PlaybackCallScope()
    private val server = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))
    private val token = UUID.randomUUID().toString()
    private val closed = AtomicBoolean()
    private val sockets = ConcurrentHashMap.newKeySet<Socket>()
    private val activeScopes = ConcurrentHashMap.newKeySet<PlaybackCallScope>()
    @Volatile private var bufferedMs = 0L
    @Volatile private var master = androidx.media3.exoplayer.hls.playlist.HlsMultivariantPlaylist.EMPTY
    private val routeKey = javax.crypto.spec.SecretKeySpec(ByteArray(32).also(java.security.SecureRandom()::nextBytes), "AES")
    private val executor = java.util.concurrent.ThreadPoolExecutor(0, 4, 10, java.util.concurrent.TimeUnit.SECONDS,
        java.util.concurrent.SynchronousQueue(), { task -> Thread(task, "native-media-bridge").apply { isDaemon = true } },
        java.util.concurrent.ThreadPoolExecutor.AbortPolicy())
    private val origin = sourceUrl.toHttpUrlOrNull()
    val url: String = resource(sourceUrl)
    private fun resource(remote: String): String {
        val parsed = Uri.parse(remote)
        require(parsed.scheme in setOf("http", "https")) { "Native HTTP adapter refuses non-HTTP child URLs" }
        val extension = parsed.lastPathSegment?.substringAfterLast('.', "media")?.takeIf { it.matches(Regex("[a-zA-Z0-9]{1,8}")) } ?: "media"
        val bytes = remote.toByteArray(Charsets.UTF_8)
        require(bytes.size <= 8192) { "HLS child URI exceeds adapter safety limit" }
        // Per-bridge key plus content-derived nonce gives stable authenticated opaque routes.
        val nonce = java.security.MessageDigest.getInstance("SHA-256").digest(bytes).copyOf(12)
        val cipher = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(javax.crypto.Cipher.ENCRYPT_MODE, routeKey, javax.crypto.spec.GCMParameterSpec(128, nonce))
        val sealed = android.util.Base64.encodeToString(nonce + cipher.doFinal(bytes), android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING)
        return "http://127.0.0.1:${server.localPort}/$token-$sealed.$extension"
    }
    // Only the origin is encrypted for DASH: native $Number$/$Time$ substitution must
    // happen in the visible path/query, not inside an opaque encrypted full-URL token.
    private fun dashResource(remote: String): String {
        val uri = Uri.parse(remote)
        require(uri.scheme in setOf("http", "https")) { "DASH child is not HTTP" }
        return resource("${uri.scheme}://${uri.encodedAuthority}/") +
            uri.encodedPath.orEmpty().ifEmpty { "/" } +
            (uri.encodedQuery?.let { "?$it" } ?: "")
    }
    private fun remote(route: String?): String? = try {
        if (route == null || !route.startsWith("$token-") || route.length > 12_000) null else {
            val routeHead = route.substringBefore('/')
            val suffix = route.substringAfter('/', "")
            val encoded = routeHead.substringAfter("$token-").substringBeforeLast('.')
            val bytes = android.util.Base64.decode(encoded, android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING)
            if (bytes.size < 28) null else {
                val cipher = javax.crypto.Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(javax.crypto.Cipher.DECRYPT_MODE, routeKey, javax.crypto.spec.GCMParameterSpec(128, bytes.copyOf(12)))
                cipher.doFinal(bytes, 12, bytes.size - 12).toString(Charsets.UTF_8)
                    .takeIf { Uri.parse(it).scheme in setOf("http", "https") }
                    ?.let { if (route.contains('/')) it + suffix else it }
            }
        }
    } catch (_: Exception) { null }
    init {
        Thread({
            while (!closed.get()) {
                try {
                    val socket = server.accept()
                    sockets.add(socket)
                    try { executor.execute { serve(socket) } }
                    catch (_: java.util.concurrent.RejectedExecutionException) { sockets.remove(socket); socket.close() }
                } catch (e: IOException) { if (!closed.get()) PlaybackTransferStats.event("native_bridge_accept_failed") }
            }
        }, "native-media-accept").apply { isDaemon = true; start() }
    }
    private fun factory(remote: String, calls: PlaybackCallScope): DataSource.Factory {
        val target = remote.toHttpUrlOrNull()
        val sameOrigin = target != null && origin != null && target.scheme == origin.scheme && target.host == origin.host && target.port == origin.port
        val effective = if (sameOrigin) headers else headers.filterKeys {
            !it.equals("Authorization", true) && !it.equals("Cookie", true) && !it.equals("Proxy-Authorization", true)
        }
        val direct = PlayerPlaybackNetworking.createDataSourceFactory(context, effective, callScope = calls, startupProgress = progress)
        val buffered = if (remote == sourceUrl && !Uri.parse(remote).path.orEmpty().endsWith(".m3u8", true))
            direct.withPlaybackBuffering(context, PlayerSettingsRepository.uiState.value, setOf(remote), effective, calls) else direct
        return buffered.countingNetworkBytes(java.util.concurrent.atomic.AtomicLong(), progress)
    }
    private fun serve(socket: Socket) {
        var sentHeaders = false
        var source: DataSource? = null
        val calls = PlaybackCallScope()
        val cancellation = scope.onCancel { calls.close() }
        activeScopes.add(calls)
        calls.buffer(bufferedMs)
        try {
            socket.soTimeout = 15_000
            val input = BufferedInputStream(socket.getInputStream())
            var headerBytes = 0
            fun line(): String {
                val buffer = StringBuilder()
                while (true) {
                    val byte = input.read()
                    if (byte < 0) throw IOException("Native client disconnected")
                    if (++headerBytes > 16_384) throw IOException("Native HTTP headers exceed limit")
                    if (byte == 10) return buffer.toString().trimEnd('\r')
                    buffer.append(byte.toChar())
                }
            }
            val request = line().split(' ')
            val requestTarget = request.getOrNull(1).orEmpty()
            val route = requestTarget.substringBefore('?').removePrefix("/")
            val remote = remote(route)?.let { original ->
                if (route.contains('/')) {
                    val query = requestTarget.substringAfter('?', "")
                    return@let original + if (query.isEmpty()) "" else "?$query"
                }
                val query = Uri.parse(requestTarget)
                val builder = original.toHttpUrlOrNull()?.newBuilder() ?: return@let null
                listOf("_HLS_msn", "_HLS_part", "_HLS_skip").forEach { name ->
                    query.getQueryParameter(name)?.takeIf { it.length <= 64 }?.let { builder.setQueryParameter(name, it) }
                }
                builder.build().toString()
            }
            if (request.size != 3 || remote == null || request[0] !in setOf("GET", "HEAD")) {
                socket.getOutputStream().write("HTTP/1.1 403 Forbidden\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray()); return
            }
            val incoming = mutableMapOf<String, String>()
            while (true) { val line = line(); if (line.isEmpty()) break; incoming[line.substringBefore(':').lowercase()] = line.substringAfter(':').trim() }
            val range = incoming["range"]
            val match = range?.let { Regex("bytes=(\\d+)-(\\d*)").matchEntire(it) }
            if (range != null && match == null) throw IOException("Unsupported native HTTP range")
            val start = match?.groupValues?.get(1)?.toLongOrNull() ?: 0L
            val end = match?.groupValues?.get(2)?.takeIf { it.isNotBlank() }?.toLongOrNull()
            if (end != null && (end < start || end - start == Long.MAX_VALUE)) throw IOException("Invalid native range")
            val spec = DataSpec.Builder().setUri(Uri.parse(remote)).setPosition(start)
            if (end != null) spec.setLength(end - start + 1)
            val reader = factory(remote, calls).createDataSource()
            source = reader
            val remaining = reader.open(spec.build())
            failureMessage = null
            val responseHeaders = reader.responseHeaders
            fun header(name: String) = responseHeaders.entries.firstOrNull { it.key.equals(name, true) }?.value?.firstOrNull()
            val mime = header("Content-Type").orEmpty()
            // Extensionless/wrong-MIME HLS still needs child-URL rewriting. Preserve these
            // few sniffed bytes for ordinary streaming; never download a direct file to inspect it.
            val prefix = ByteArray(512)
            var prefixSize = 0
            if (start == 0L && request[0] == "GET") {
                while (prefixSize < prefix.size) {
                    val read = reader.read(prefix, prefixSize, prefix.size - prefixSize)
                    if (read < 0) break
                    if (read == 0) break
                    prefixSize += read
                }
            }
            val signatureHls = prefix.copyOf(prefixSize).toString(Charsets.UTF_8).removePrefix("\uFEFF").trimStart().startsWith("#EXTM3U")
            val playlist = start == 0L && (signatureHls || mime.contains("mpegurl", true) || Uri.parse(remote).path.orEmpty().endsWith(".m3u8", true))
            val dash = start == 0L && (mime.contains("dash+xml", true) || Uri.parse(remote).path.orEmpty().endsWith(".mpd", true) ||
                Regex("""<(?:[A-Za-z0-9_]+:)?MPD\b""").containsMatchIn(prefix.copyOf(prefixSize).toString(Charsets.UTF_8)))
            val output = socket.getOutputStream()
            if (dash && request[0] == "GET") {
                val body = ByteArrayOutputStream()
                body.write(prefix, 0, prefixSize)
                val bytes = ByteArray(8192)
                while (!closed.get()) {
                    val read = reader.read(bytes, 0, bytes.size)
                    if (read < 0) break
                    if (body.size() + read > 2 * 1024 * 1024) throw IOException("DASH manifest exceeds bounded graph size")
                    if (read > 0) body.write(bytes, 0, read)
                }
                val rewritten = NativeDashManifestRewriter.rewrite(body.toByteArray(), (reader.uri ?: Uri.parse(remote)).toString(), ::dashResource)
                output.write("HTTP/1.1 200 OK\r\nConnection: close\r\nContent-Type: application/dash+xml\r\nContent-Length: ${rewritten.size}\r\n\r\n".toByteArray())
                sentHeaders = true
                output.write(rewritten); output.flush()
                return
            }
            if (playlist && request[0] == "GET") {
                val body = ByteArrayOutputStream()
                body.write(prefix, 0, prefixSize)
                val bytes = ByteArray(8192)
                while (!closed.get()) {
                    val read = reader.read(bytes, 0, bytes.size)
                    if (read < 0) break
                    if (body.size() + read > 2 * 1024 * 1024) throw IOException("Native HLS playlist exceeds bounded graph size")
                    if (read > 0) body.write(bytes, 0, read)
                }
                val original = body.toByteArray()
                val finalUri = reader.uri ?: Uri.parse(remote)
                val inheritedVariables = master.variableDefinitions
                val parsed = HlsPlaylistParser(master, null).parse(finalUri, original.inputStream())
                if (parsed is androidx.media3.exoplayer.hls.playlist.HlsMultivariantPlaylist) master = parsed
                val variables = mutableMapOf<String, String>()
                val variableReference = Regex("[{][$]([A-Za-z0-9_-]+)[}]")
                fun expand(value: String): String {
                    var expanded = value
                    repeat(16) {
                        if (!variableReference.containsMatchIn(expanded)) return expanded
                        expanded = variableReference.replace(expanded) { variables[it.groupValues[1]] ?: throw IOException("Unresolved HLS variable") }
                    }
                    throw IOException("Cyclic HLS variable expansion")
                }
                val text = original.toString(Charsets.UTF_8).removePrefix("\uFEFF")
                val uriAttribute = Regex("URI=\"([^\"]+)\"")
                fun resolved(value: String): String = androidx.media3.common.util.UriUtil.resolve(finalUri.toString(), expand(value))
                fun rewrite(value: String): String {
                    val resolved = resolved(value)
                    return if (Uri.parse(resolved).scheme in setOf("http", "https")) resource(resolved)
                        else if (Uri.parse(resolved).scheme in setOf("data", "skd")) value
                        else throw IOException("HLS child uses an unsafe protocol")
                }
                val rewritten = buildString {
                text.lineSequence().forEach { value ->
                    val line = when {
                        value.isBlank() -> value
                        value.trimStart().startsWith("#EXT-X-DEFINE:") -> {
                            val attributes = Regex("([A-Z0-9-]+)=\"([^\"]*)\"").findAll(value).associate { it.groupValues[1] to it.groupValues[2] }
                            attributes["IMPORT"]?.let { name -> inheritedVariables[name]?.let { variables[name] = it } }
                            attributes["NAME"]?.let { name -> attributes["VALUE"]?.let { variables[name] = expand(it) } }
                            attributes["QUERYPARAM"]?.let { name -> finalUri.getQueryParameter(name)?.let { variables[name] = it } }
                            value
                        }
                        value.trimStart().startsWith('#') -> uriAttribute.replace(value) { "URI=\"${rewrite(it.groupValues[1])}\"" }
                        else -> rewrite(value.trim())
                    }
                    if (length + line.length + 1 > 8 * 1024 * 1024) throw IOException("Expanded native HLS playlist exceeds graph safety limit")
                    append(line).append('\n')
                }
                }.toByteArray()
                output.write("HTTP/1.1 200 OK\r\nConnection: close\r\nContent-Type: application/vnd.apple.mpegurl\r\nContent-Length: ${rewritten.size}\r\n\r\n".toByteArray())
                sentHeaders = true
                output.write(rewritten); output.flush()
                return
            }
            val total = MediaResponseValidation.parseContentRange(header("Content-Range"))?.total
                ?: remaining.takeIf { it >= 0 && range == null }?.plus(start)
            val status = if (range != null) "206 Partial Content" else "200 OK"
            val response = StringBuilder("HTTP/1.1 $status\r\nConnection: close\r\n")
            if (remaining >= 0) response.append("Content-Length: $remaining\r\n")
            mime.takeIf { it.isNotBlank() && !it.contains('\r') && !it.contains('\n') }?.let { response.append("Content-Type: $it\r\n") }
            if (range != null && remaining > 0) response.append("Content-Range: bytes $start-${start + remaining - 1}/${total?.toString() ?: "*"}\r\n")
            response.append("\r\n")
            output.write(response.toString().toByteArray()); output.flush(); sentHeaders = true
            if (request[0] == "HEAD") return
            if (prefixSize > 0) output.write(prefix, 0, prefixSize)
            val bytes = ByteArray(32 * 1024)
            while (!closed.get()) {
                val read = reader.read(bytes, 0, bytes.size)
                if (read < 0) break
                if (read > 0) { output.write(bytes, 0, read); output.flush() }
            }
        } catch (error: Exception) {
            if (!closed.get() && error is IOException && (!sentHeaders || error !is java.net.SocketException)) failureMessage = mediaTransportFailureMessage(error)
            if (!sentHeaders && !closed.get()) try {
                val http = error.findCause<androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException>()
                val validation = error.findCause<MediaResponseException>()
                val status = http?.responseCode?.takeIf { it in 400..599 } ?: when (validation?.failure) {
                    MediaResponseFailure.INVALID_CONTENT, MediaResponseFailure.EMPTY_BODY -> 422
                    MediaResponseFailure.INVALID_RANGE -> 416
                    else -> 502
                }
                val retry = http?.headerFields?.entries?.firstOrNull { it.key.equals("Retry-After", true) }?.value?.firstOrNull()
                    ?.takeIf { !it.contains('\r') && !it.contains('\n') }?.let { "Retry-After: $it\r\n" }.orEmpty()
                socket.getOutputStream().write("HTTP/1.1 $status Media Source Error\r\n${retry}Content-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
            } catch (_: IOException) { /* Client already disconnected. */ }
            if (!closed.get()) PlaybackTransferStats.event("native_bridge_read_failed")
        } finally {
            cancellation.close(); activeScopes.remove(calls); calls.close()
            try { source?.close() } finally { sockets.remove(socket); socket.close() }
        }
    }
    fun obsoleteReadsCancellation(): () -> Unit {
        val previousScopes = activeScopes.toList()
        val previousSockets = sockets.toList()
        return {
            previousScopes.forEach { it.close() }
            previousSockets.forEach { try { it.close() } catch (_: IOException) { } }
            failureMessage = null
        }
    }
    fun buffer(milliseconds: Long) { bufferedMs = milliseconds; activeScopes.forEach { it.buffer(milliseconds) } }
    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        scope.close(); server.close()
        sockets.forEach { try { it.close() } catch (_: IOException) { } }
        executor.shutdownNow()
    }
}
