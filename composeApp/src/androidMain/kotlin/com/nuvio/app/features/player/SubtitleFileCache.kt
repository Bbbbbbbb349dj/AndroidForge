package com.nuvio.app.features.player

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.core.content.FileProvider
import com.nuvio.app.core.diagnostics.SentryNetworkBreadcrumbInterceptor
import com.nuvio.app.core.network.NetworkErrorInterceptor
import com.nuvio.app.features.streams.redactedForLogs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.net.URI
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Downloads subtitle files from remote URLs to local cache and provides
 * content:// URIs via FileProvider so external players can read them.
 */
object SubtitleFileCache {
    private const val TAG = "SubtitleFileCache"
    private const val SUBTITLE_CACHE_DIR = "subtitles"

    private var appContext: Context? = null
    private val okHttpClient: OkHttpClient by lazy {
        com.nuvio.app.core.network.SharedOkHttpClient.base.newBuilder()
            .callTimeout(30, TimeUnit.SECONDS)
            .dns(com.nuvio.app.core.network.NuvioDns)
            .addInterceptor(NetworkErrorInterceptor())
            .addInterceptor(SentryNetworkBreadcrumbInterceptor())
            .build()
    }

    fun initialize(context: Context) {
        appContext = context.applicationContext
    }

    private val cacheDir: File?
        get() = appContext?.let { File(it.cacheDir, SUBTITLE_CACHE_DIR).also { dir -> dir.mkdirs() } }

    internal val internetCacheDirectory: File? get() = cacheDir
    internal fun openLocalSubtitle(url: String): java.io.InputStream? {
        val uri = Uri.parse(url)
        return when (uri.scheme) {
            "file" -> File(URI(url)).inputStream()
            "content" -> appContext?.contentResolver?.openInputStream(uri)
            null -> File(url).takeIf { it.isFile }?.inputStream()
            else -> null
        }
    }

    /**
     * Downloads subtitle files and returns updated [SubtitleInput] list with
     * content:// URIs instead of HTTP URLs.
     *
     * Subtitles that fail to download are silently skipped (not included in result).
     * Returns null if no subtitles could be downloaded.
     */
    suspend fun cacheSubtitles(subtitles: List<SubtitleInput>): List<SubtitleInput>? {
        if (subtitles.isEmpty()) return null
        val context = appContext ?: return null

        // Another external player may still be reading a previously granted URI.
        // Never clear its files when preparing a new launch.

        val cached = subtitles.mapNotNull { input ->
            currentCoroutineContext().ensureActive()
            try {
                val localUri = downloadToCache(context, input)
                if (localUri != null) {
                    input.copy(url = localUri.toString())
                } else {
                    Log.w(TAG, "Failed to download subtitle: ${input.name}")
                    null
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                Log.w(TAG, "Error caching subtitle: ${input.name}", e)
                null
            }
        }

        return cached.ifEmpty { null }
    }

    /**
     * Downloads a single subtitle file and returns a content:// URI.
     */
    private suspend fun downloadToCache(context: Context, input: SubtitleInput): Uri? =
        withContext(Dispatchers.IO) {
            val dir = cacheDir ?: return@withContext null
            val extension = guessExtension(input.url)
            // Names are not identities: different tracks can have identical labels.
            val file = File.createTempFile("subtitle-", ".$extension", dir)

            try {
                val uri = Uri.parse(input.url)
                if (uri.scheme == "file" || uri.scheme == "content") {
                    val stream = if (uri.scheme == "file") File(URI(input.url)).inputStream()
                        else context.contentResolver.openInputStream(uri) ?: throw IOException("Subtitle is unavailable")
                    stream.use { source -> file.outputStream().use { copySubtitleBounded(source, it) } }
                    currentCoroutineContext().ensureActive()
                    return@withContext FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                }
                val request = Request.Builder().url(input.url).build()
                okHttpClient.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        Log.w(TAG, "HTTP ${response.code} downloading subtitle: ${input.url.redactedForLogs()}")
                        throw IOException("Subtitle HTTP ${response.code}")
                    }

                    val body = response.body ?: throw IOException("Empty subtitle response")
                    file.outputStream().use { output ->
                        body.byteStream().use { copySubtitleBounded(it, output) }
                    }
                }

                currentCoroutineContext().ensureActive()
                // Return content:// URI via FileProvider
                FileProvider.getUriForFile(
                    context,
                    "${context.packageName}.fileprovider",
                    file
                )
            } catch (e: Exception) {
                file.delete()
                if (e is CancellationException) throw e
                Log.w(TAG, "Failed to download subtitle file: ${input.url.redactedForLogs()}", e)
                null
            }
        }

    /**
     * Removes all cached subtitle files.
     */
    fun clearCache() {
        try {
            cacheDir?.listFiles()?.forEach { it.delete() }
        } catch (e: Exception) {
            Log.w(TAG, "Failed to clear subtitle cache", e)
        }
    }

    private fun guessExtension(url: String): String {
        val path = url.substringBefore('?').substringBefore('#').trimEnd('/')
        return when {
            path.endsWith(".vtt", ignoreCase = true) -> "vtt"
            path.endsWith(".ass", ignoreCase = true) -> "ass"
            path.endsWith(".ssa", ignoreCase = true) -> "ssa"
            path.endsWith(".ttml", ignoreCase = true) -> "ttml"
            path.endsWith(".dfxp", ignoreCase = true) -> "dfxp"
            else -> "srt"
        }
    }

}

/** Subtitles are text, not unbounded media downloads. Limit both network and local copies. */
internal fun copySubtitleBounded(source: java.io.InputStream, output: java.io.OutputStream) {
    val buffer = ByteArray(8192)
    var total = 0L
    while (true) {
        val count = source.read(buffer)
        if (count < 0) break
        if (count == 0) continue
        total += count
        if (total > 20L * 1024 * 1024) throw IOException("Subtitle exceeds 20 MiB limit")
        output.write(buffer, 0, count)
    }
}
