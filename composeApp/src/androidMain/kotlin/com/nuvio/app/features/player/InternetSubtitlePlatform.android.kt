package com.nuvio.app.features.player

import android.util.AtomicFile
import com.nuvio.app.core.storage.PlaybackPrivateStorage
import com.nuvio.app.core.storage.ProfileScopedKey
import com.nuvio.app.core.network.MediaPriority
import com.nuvio.app.core.network.SharedOkHttpClient
import java.io.File
import java.net.URI
import java.security.MessageDigest
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*
import okhttp3.Request
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody

internal actual object InternetSubtitlePlatform {
    private val mutex = Mutex()
    private var lastRequest = 0L
    private val configFile get() = PlaybackPrivateStorage.file(ProfileScopedKey.of("opensubtitles.json"))
    private val directory get() = PlaybackPrivateStorage.file("${ProfileScopedKey.of("subtitle-cache")}/.keep").parentFile!!
    private val hostFile get() = PlaybackPrivateStorage.file(ProfileScopedKey.of("opensubtitles-host.txt"))
    private var retryNotBefore = 0L
    private fun apiHost(raw: String): String {
        val host = raw.removePrefix("https://").trimEnd('/').lowercase()
        require(host == "api.opensubtitles.com" || (host.endsWith(".opensubtitles.com") && Regex("[a-z0-9.-]+").matches(host))) { "Invalid subtitle API host" }
        return host
    }
    actual suspend fun readSubtitle(url: String): String = withContext(Dispatchers.IO) {
        val stream = SubtitleFileCache.openLocalSubtitle(url) ?: throw java.io.IOException("Subtitle file unavailable")
        stream.use { input ->
            val output = java.io.ByteArrayOutputStream(); val buffer = ByteArray(8192)
            while (true) { val n = input.read(buffer); if (n < 0) break; require(output.size() + n <= 8 * 1024 * 1024); output.write(buffer,0,n) }
            com.nuvio.app.features.autosync.SubtitleCharsetDetector.decode(output.toByteArray())
        }
    }
    actual fun configuration(): Pair<String, String> = runCatching {
        val obj = Json.parseToJsonElement(PlaybackPrivateStorage.decrypt(configFile.readText())).jsonObject
        obj["key"]!!.jsonPrimitive.content to obj["token"]!!.jsonPrimitive.content
    }.getOrDefault("" to "")
    actual fun saveConfiguration(apiKey: String, token: String) {
        val file = AtomicFile(configFile); val output = file.startWrite()
        try { output.write(PlaybackPrivateStorage.encrypt(buildJsonObject { put("key", apiKey.trim()); put("token", token.trim()) }.toString()).toByteArray()); file.finishWrite(output) }
        catch (e: Throwable) { file.failWrite(output); throw e }
    }
    actual suspend fun login(apiKey: String, username: String, password: String): String {
        require(apiKey.isNotBlank() && username.isNotBlank() && password.isNotBlank())
        val destination = hostFile
        val request = Request.Builder().url("https://api.opensubtitles.com/api/v1/login")
            .header("Api-Key", apiKey.trim()).header("User-Agent", "NuvioEnhanced v1.33")
            .post(buildJsonObject { put("username", username); put("password", password) }.toString().toRequestBody("application/json".toMediaType())).build()
        val result = Json.parseToJsonElement(execute(request)).jsonObject
        val token = result["token"]?.jsonPrimitive?.contentOrNull ?: throw SubtitleProviderUnavailable("OpenSubtitles login failed")
        val host = apiHost(result["base_url"]?.jsonPrimitive?.contentOrNull ?: "api.opensubtitles.com")
        val atomic = AtomicFile(destination); val out = atomic.startWrite()
        try { out.write(host.toByteArray()); atomic.finishWrite(out) } catch (e: Throwable) { atomic.failWrite(out); throw e }
        return token
    }
    actual suspend fun request(path: String, parameters: Map<String, String>, body: String?): String {
        require(path in setOf("subtitles", "download"))
        val (key, token) = configuration()
        if (key.isBlank() || token.isBlank()) throw SubtitleProviderUnavailable("Subtitle provider unavailable · configure OpenSubtitles API key and account in Playback → Subtitles")
        val host = runCatching { apiHost(hostFile.readText()) }.getOrDefault("api.opensubtitles.com")
        val url = "https://$host/api/v1/$path".toHttpUrl().newBuilder().apply {
            parameters.forEach { (key, value) -> addQueryParameter(key, value) }
        }.build()
        val request = Request.Builder().url(url).header("Api-Key", key).header("Authorization", "Bearer $token")
            .header("User-Agent", "NuvioEnhanced v1.33").apply { body?.let { post(it.toRequestBody("application/json".toMediaType())) } }.build()
        return execute(request)
    }
    private suspend fun execute(request: Request): String = mutex.withLock {
        if (android.os.SystemClock.elapsedRealtime() < retryNotBefore) throw SubtitleProviderUnavailable("Subtitle provider unavailable · rate limit; retry later")
        val wait = 1100 - (android.os.SystemClock.elapsedRealtime() - lastRequest)
        if (wait > 0) delay(wait)
        lastRequest = android.os.SystemClock.elapsedRealtime()
        withTimeout(20_000) {
            suspendCancellableCoroutine { continuation ->
                val owner = PlaybackCallScope(MediaPriority.SELECTED_SUBTITLE)
                val call = owner.factory(SharedOkHttpClient.base).newCall(request)
                continuation.invokeOnCancellation { owner.close() }
                call.enqueue(object : okhttp3.Callback {
                    override fun onFailure(call: okhttp3.Call, e: java.io.IOException) {
                        owner.finished(call); owner.close()
                        if (continuation.isActive) continuation.resumeWith(Result.failure(SubtitleProviderUnavailable("Subtitle provider unavailable")))
                    }
                    override fun onResponse(call: okhttp3.Call, response: okhttp3.Response) {
                        val result = runCatching {
                            response.use {
                                if (it.code == 429) retryNotBefore = android.os.SystemClock.elapsedRealtime() +
                                    ((it.header("Retry-After")?.toLongOrNull() ?: 60).coerceIn(1, 86400) * 1000)
                                if (!it.isSuccessful) throw SubtitleProviderUnavailable(when (it.code) {
                                    401, 403 -> "Subtitle provider unavailable · account/API key needs attention"
                                    406, 429 -> "Subtitle provider unavailable · account download/rate limit reached; retry later"
                                    else -> "Subtitle provider unavailable · HTTP ${it.code}"
                                })
                                val body = it.body ?: throw SubtitleProviderUnavailable("Subtitle provider unavailable")
                                val out = java.io.ByteArrayOutputStream()
                                body.byteStream().use { input -> val buffer = ByteArray(8192); while (true) {
                                    val n = input.read(buffer); if (n < 0) break
                                    require(out.size() + n <= 2 * 1024 * 1024) { "Subtitle API response too large" }; out.write(buffer, 0, n)
                                } }
                                out.toString("UTF-8")
                            }
                        }
                        owner.finished(call); owner.close()
                        if (continuation.isActive) continuation.resumeWith(result)
                    }
                })
            }
        }
    }
    private fun key(identity: InternetMediaIdentity): String = MessageDigest.getInstance("SHA-256").digest(identity.cacheIdentity.toByteArray()).joinToString("") { "%02x".format(it) }
    actual suspend fun cached(identity: InternetMediaIdentity): AddonSubtitle? = withContext(Dispatchers.IO) {
        val directory = directory
        runCatching {
            val metadata = File(directory, "${key(identity)}.json")
            val obj = Json.parseToJsonElement(metadata.readText()).jsonObject
            val file = File(directory, obj["file"]!!.jsonPrimitive.content)
            require(file.canonicalFile.parentFile == directory.canonicalFile && file.isFile)
            val cues = PlayerSubtitleCueParser.parse(file.readText(), file.name)
            require(cues.isNotEmpty() && cues.all { it.startTimeMs >= 0 && it.endTimeMs > it.startTimeMs })
            require(identity.durationMs <= 0 || cues.last().endTimeMs <= identity.durationMs + 5000)
            AddonSubtitle("cache:${key(identity)}", file.toURI().toString(), "en", "English · Local cache",
                addonName = "Local cache · OpenSubtitles", label = obj["label"]?.jsonPrimitive?.contentOrNull, format = file.extension, delayMs = obj["delay"]?.jsonPrimitive?.intOrNull)
        }.getOrNull()
    }
    actual suspend fun remember(identity: InternetMediaIdentity, subtitle: AddonSubtitle, localUri: String, delayMs: Int) = withContext(Dispatchers.IO) {
        val directory = directory
        val input = File(URI(localUri)); require(input.length() in 1..8_388_608)
        val body = input.readText(); val cues = PlayerSubtitleCueParser.parse(body, input.name)
        require(cues.isNotEmpty() && cues.all { it.startTimeMs >= 0 && it.endTimeMs > it.startTimeMs })
        require(identity.durationMs <= 0 || cues.last().endTimeMs <= identity.durationMs + 5000) { "Subtitle timing does not match this video" }
        val name = "${key(identity)}.${input.extension}"; val file = AtomicFile(File(directory, name)); val out = file.startWrite()
        try { out.write(body.toByteArray()); file.finishWrite(out) } catch (e: Throwable) { file.failWrite(out); throw e }
        val metadata = AtomicFile(File(directory, "${key(identity)}.json")); val output = metadata.startWrite()
        try { output.write(buildJsonObject { put("file", name); put("label", subtitle.label.orEmpty()); put("delay", delayMs); put("hash", identity.hash.orEmpty()); put("provider", "OpenSubtitles") }.toString().toByteArray()); metadata.finishWrite(output) }
        catch(e: Throwable) { metadata.failWrite(output); throw e }
        directory.listFiles().orEmpty().filter { it.isFile }.sortedByDescending { it.lastModified() }.drop(400).forEach { it.delete() }
        Unit
    }
    actual suspend fun clearCache() = withContext(Dispatchers.IO) { directory.listFiles().orEmpty().filter { it.isFile }.forEach { it.delete() }; Unit }
}
