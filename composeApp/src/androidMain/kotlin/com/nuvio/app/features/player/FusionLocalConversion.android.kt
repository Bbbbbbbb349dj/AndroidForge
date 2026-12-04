package com.nuvio.app.features.player

import android.net.Uri
import android.os.Build
import com.nuvio.app.features.streams.SmartStreamDeviceContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

private val conversionMutex = Mutex()
private const val MIB = 1024L * 1024L

/** Optional offline compatibility path. Never edits the source or fetches a URL. */
internal actual suspend fun convertLocalMediaForRecovery(source: String): String? = withContext(Dispatchers.IO) {
    conversionMutex.withLock {
        val context = SmartStreamDeviceContext.context?.applicationContext ?: return@withLock null
        val uri = Uri.parse(source)
        if (Build.VERSION.SDK_INT < 26 || uri.scheme !in setOf("file", "content")) return@withLock null
        val lib = File(context.applicationInfo.nativeLibraryDir)
        val ffmpeg = File(lib, "libfusion_ffmpeg.so")
        val ffprobe = File(lib, "libfusion_ffprobe.so")
        if (!ffmpeg.canExecute() || !ffprobe.canExecute()) return@withLock null
        val root = File(context.cacheDir, "fusion_conversion").apply { mkdirs() }
        if (uri.scheme == "file" && uri.path?.startsWith(root.absolutePath + "/") == true) return@withLock null
        val size = runCatching { context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L }.getOrDefault(-1L)
        if (size <= 0 || size > 2048 * MIB || root.usableSpace < size + 1024 * MIB) return@withLock null
        if (root.walkTopDown().filter { it.isFile }.sumOf { it.length() } > 3072 * MIB) return@withLock null
        val work = File.createTempFile("conversion-", ".work", root).also { it.delete(); check(it.mkdir()) }
        val input = File(work, "input.media")
        val output = File(work, "compatible.mp4")
        val probe = File(work, "probe.json")
        val log = File(work, "ffmpeg.log")
        var complete = false
        try {
            context.contentResolver.openInputStream(uri)?.use { from ->
                input.outputStream().use { to ->
                    val buffer = ByteArray(1024 * 1024)
                    var copied = 0L
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val count = from.read(buffer)
                        if (count < 0) break
                        copied += count
                        if (copied > size || copied > 2048 * MIB) return@withLock null
                        to.write(buffer, 0, count)
                    }
                    if (copied != size) return@withLock null
                }
            } ?: return@withLock null
            val formats = "matroska,webm,mov,mp4,m4a,3gp,3g2,mj2,avi,mpegts,mpeg,flv,asf"
            if (!runFusionProcess(listOf(ffprobe.absolutePath, "-v", "error", "-protocol_whitelist", "file", "-format_whitelist", formats,
                    "-show_streams", "-show_format", "-of", "json", input.absolutePath), probe, log, 45, 2 * MIB)) return@withLock null
            if (probe.length() > 2 * MIB) return@withLock null
            val info = JSONObject(probe.readText())
            val duration = info.optJSONObject("format")?.optString("duration")?.toDoubleOrNull() ?: return@withLock null
            if (!duration.isFinite() || duration <= 0 || duration > 1800) return@withLock null
            val streams = info.getJSONArray("streams")
            val tracks = (0 until streams.length()).map { streams.getJSONObject(it) }
            val video = tracks.singleOrNull { it.optString("codec_type") == "video" } ?: return@withLock null
            if (tracks.any { it.optString("codec_type") !in setOf("video", "audio") } || tracks.count { it.optString("codec_type") == "audio" } > 1) return@withLock null
            // Never silently strip HDR/Dolby Vision or embedded subtitles in this recovery mode.
            if (video.optString("color_transfer") in setOf("smpte2084", "arib-std-b67") ||
                video.optJSONArray("side_data_list")?.toString()?.contains("DOVI", ignoreCase = true) == true ||
                video.optString("codec_tag_string") in setOf("dvh1", "dvhe", "encv") || tracks.any { it.optString("codec_tag_string") == "enca" }) return@withLock null
            val args = listOf(ffmpeg.absolutePath, "-nostdin", "-v", "warning", "-protocol_whitelist", "file", "-format_whitelist", formats,
                "-threads", "3", "-i", input.absolutePath, "-map", "0:v:0", "-map", "0:a:0?", "-map_metadata", "-1", "-map_chapters", "-1",
                "-vf", "scale=w='min(1920,iw)':h='min(1080,ih)':force_original_aspect_ratio=decrease:force_divisible_by=2",
                "-c:v", "libx264", "-preset", "ultrafast", "-crf", "22", "-pix_fmt", "yuv420p", "-threads", "3",
                "-c:a", "aac", "-ac", "2", "-b:a", "192k", "-movflags", "+faststart", "-fs", (1024 * MIB).toString(), "-y", output.absolutePath)
            if (!runFusionProcess(args, File(work, "stdout.log"), log, 1800, 1024 * MIB)) return@withLock null
            if (output.length() <= 0L || output.length() >= 1024 * MIB) return@withLock null
            val verify = File(work, "verify.json")
            if (!runFusionProcess(listOf(ffprobe.absolutePath, "-v", "error", "-show_format", "-show_streams", "-of", "json", output.absolutePath), verify, log, 30, 2 * MIB)) return@withLock null
            val verified = JSONObject(verify.readText())
            val outputDuration = verified.optJSONObject("format")?.optString("duration")?.toDoubleOrNull() ?: return@withLock null
            if (kotlin.math.abs(outputDuration - duration) > maxOf(2.0, duration * 0.01)) return@withLock null
            val verifiedStreams = verified.getJSONArray("streams")
            if ((0 until verifiedStreams.length()).none { verifiedStreams.getJSONObject(it).optString("codec_name") == "h264" }) return@withLock null
            complete = true
            Uri.fromFile(output).toString()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        } finally {
            if (complete) work.listFiles().orEmpty().filter { it != output }.forEach { it.delete() }
            else work.deleteRecursively()
        }
    }
}

private suspend fun runFusionProcess(args: List<String>, stdout: File, stderr: File, seconds: Long, maxBytes: Long): Boolean {
    val process = ProcessBuilder(args).redirectOutput(stdout).redirectError(stderr).start()
    val started = android.os.SystemClock.elapsedRealtime()
    try {
        while (!process.waitFor(250, TimeUnit.MILLISECONDS)) {
            currentCoroutineContext().ensureActive()
            if (android.os.SystemClock.elapsedRealtime() - started > seconds * 1000 || stdout.length() > maxBytes || stderr.length() > 2 * MIB) return false
            delay(25)
        }
        return process.exitValue() == 0 && stdout.length() <= maxBytes && stderr.length() <= 2 * MIB
    } finally {
        if (process.isAlive) { process.destroyForcibly(); process.waitFor(2, TimeUnit.SECONDS) }
    }
}
