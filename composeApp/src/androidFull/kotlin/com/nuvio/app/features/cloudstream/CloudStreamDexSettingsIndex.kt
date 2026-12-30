package com.nuvio.app.features.cloudstream

import java.io.BufferedInputStream
import java.io.File
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/**
 * Read only bounded ASCII DEX string metadata. Do not load classes, execute plugin
 * constructors or inflate entire compressed DEX files to discover a settings button.
 */
internal object CloudStreamDexSettingsIndex {
    private const val MAX_DEX_BYTES = 32L * 1024 * 1024
    private const val MAX_PACKAGE_DEX_BYTES = 64L * 1024 * 1024
    private const val MAX_DEX_ENTRIES = 8
    private const val MAX_STRING_IDS = 200_000
    private const val MAX_STRING_LENGTH = 160
    private const val MAX_PREF_FILES = 24
    private const val MAX_KEY_HINTS = 48
    private const val MAX_PROVIDER_LISTS = 8
    private val gate = Semaphore(2)

    internal data class Index(
        val referencesSettingsSetter: Boolean = false,
        val preferenceFiles: List<String> = emptyList(),
        val preferenceKeys: List<String> = emptyList(),
        val providerListClasses: List<String> = emptyList(),
        val complete: Boolean = true,
    )

    private data class CacheKey(val path: String, val size: Long, val modified: Long, val version: Int?, val hash: String?)
    private val cache = LinkedHashMap<CacheKey, Index>(24, .75f, true)
    private val prefPattern = Regex("^[A-Za-z0-9_.-]+$")
    private val keyPattern = Regex("^[a-zA-Z][a-zA-Z0-9_.-]*$")
    private val classPattern = Regex("^L(?:[A-Za-z0-9_]+/)+[A-Za-z0-9_]*Providers?ListKt;$")
    private val dexName = Regex("(?:^|/)classes[0-9]*\\.dex$")
    private val hints = listOf(
        "token", "cookie", "febbox", "superstream", "wyzie", "debrid", "realdebrid", "torbox",
        "alldebrid", "premiumize", "tmdb", "imdb", "api_key", "apikey", "proxy",
        "domain", "base_url", "baseurl", "custom_url", "host", "mirror", "server",
        "concurrency", "stremio", "quality", "adult", "nsfw", "sub", "dub", "prefer",
    )

    suspend fun forPlugin(plugin: CloudStreamPluginItem): Index = withContext(Dispatchers.IO) {
        val path = CloudStreamPlatformStorage.packagePath(plugin.metadata.id.storageKey)
            ?: return@withContext Index(complete = false)
        val file = File(path)
        if (!file.isFile) return@withContext Index(complete = false)
        val key = CacheKey(path, file.length(), file.lastModified(), plugin.installedVersion, plugin.installedFileHash?.wireValue)
        synchronized(cache) { cache[key] }?.let { return@withContext it }
        gate.withPermit {
            synchronized(cache) { cache[key] }?.let { return@withPermit it }
            val job = currentCoroutineContext()
            val result = scanPackage(file, plugin.metadata.internalName.removeSuffix("Plugin")) { job.ensureActive() }
            if (file.length() == key.size && file.lastModified() == key.modified) {
                synchronized(cache) {
                    cache[key] = result
                    while (cache.size > 24) cache.remove(cache.keys.first())
                }
            }
            result
        }
    }

    internal fun scanPackage(file: File, baseName: String, checkActive: () -> Unit = {}): Index {
        var settings = false
        var complete = true
        val prefFiles = linkedSetOf<String>()
        val keys = linkedSetOf<String>()
        val classes = linkedSetOf<String>()
        try {
            var bytes = 0L
            var count = 0
            ZipFile(file).use { zip ->
                val entries = zip.entries()
                while (entries.hasMoreElements()) {
                    checkActive()
                    val entry = entries.nextElement()
                    if (entry.isDirectory || !dexName.containsMatchIn(entry.name)) continue
                    if (++count > MAX_DEX_ENTRIES || entry.size !in 112L..MAX_DEX_BYTES ||
                        bytes + entry.size > MAX_PACKAGE_DEX_BYTES) {
                        complete = false
                        continue
                    }
                    bytes += entry.size
                    zip.getInputStream(entry).buffered().use { input ->
                        val valid = scanStrings(input, entry.size, checkActive) { s ->
                            if (s == "setOpenSettings") settings = true
                            if (prefFiles.size < MAX_PREF_FILES && s.length in 3..48 && prefPattern.matches(s) &&
                                (s.equals(baseName, true) || s.endsWith("Prefs", true) ||
                                    s.endsWith("_prefs", true) || s.endsWith("_settings", true))) prefFiles += s
                            if (keys.size < MAX_KEY_HINTS && s.length in 3..38 && keyPattern.matches(s) &&
                                '.' !in s && !s.startsWith("http", true) && !s.startsWith("get") && !s.startsWith("set") &&
                                !s.endsWith("Fragment") && !s.endsWith("Plugin") && !s.endsWith("Activity") &&
                                hints.any { s.contains(it, true) }) keys += s
                            if (classes.size < MAX_PROVIDER_LISTS && classPattern.matches(s)) {
                                classes += s.substring(1, s.length - 1).replace('/', '.')
                            }
                        }
                        if (!valid) complete = false
                    }
                }
            }
            if (count == 0) complete = false
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            complete = false
        }
        return Index(settings, prefFiles.toList(), keys.toList(), classes.toList(), complete)
    }

    /** One forward-only stream pass; offsets use <= 800 KiB and candidate strings
     * are discarded immediately. Strict bounds also reject malformed DEX tables. */
    private fun scanStrings(
        input: BufferedInputStream, entrySize: Long, checkActive: () -> Unit, offer: (String) -> Unit,
    ): Boolean {
        val header = ByteArray(112)
        if (!input.readFully(header)) return false
        if (header[0] != 'd'.code.toByte() || header[1] != 'e'.code.toByte() ||
            header[2] != 'x'.code.toByte() || header[3] != '\n'.code.toByte() || header[7] != 0.toByte()) return false
        val h = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
        val fileSize = h.getInt(0x20).toLong()
        val headerSize = h.getInt(0x24)
        val count = h.getInt(0x38)
        val table = h.getInt(0x3c).toLong()
        val tableEnd = table + count.toLong() * 4L
        if (h.getInt(0x28) != 0x12345678 || headerSize < 112 || fileSize != entrySize ||
            count !in 1..MAX_STRING_IDS || table < headerSize || tableEnd > fileSize) return false
        if (!input.skipFully(table - 112L)) return false
        val offsets = IntArray(count)
        val cell = ByteArray(4)
        val cellBuffer = ByteBuffer.wrap(cell).order(ByteOrder.LITTLE_ENDIAN)
        for (i in offsets.indices) {
            if (i % 1024 == 0) checkActive()
            if (!input.readFully(cell)) return false
            val offset = cellBuffer.getInt(0)
            if (offset.toLong() !in tableEnd until fileSize) return false
            offsets[i] = offset
        }
        offsets.sort()
        val scratch = ByteArray(MAX_STRING_LENGTH)
        var cursor = tableEnd
        for (i in offsets.indices) {
            if (i % 1024 == 0) checkActive()
            val start = offsets[i].toLong()
            if (start < cursor) continue
            if (!input.skipFully(start - cursor)) return false
            cursor = start
            var utf16Length = 0L
            var completeLength = false
            for (n in 0 until 5) {
                if (cursor >= fileSize) return false
                val b = input.read()
                if (b < 0) return false
                cursor++
                utf16Length = utf16Length or ((b and 127).toLong() shl (7 * n))
                if ((b and 128) == 0) { completeLength = true; break }
            }
            if (!completeLength) return false
            if (utf16Length !in 2L..MAX_STRING_LENGTH.toLong()) continue
            var size = 0
            var ascii = true
            var terminated = false
            val limit = if (i + 1 < offsets.size) offsets[i + 1].toLong() else fileSize
            while (size <= MAX_STRING_LENGTH && cursor < limit) {
                val b = input.read()
                if (b < 0) return false
                cursor++
                if (b == 0) { terminated = true; break }
                if (b !in 32..126 || size == MAX_STRING_LENGTH) { ascii = false; break }
                scratch[size++] = b.toByte()
            }
            if (terminated && ascii && utf16Length == size.toLong()) offer(String(scratch, 0, size, Charsets.US_ASCII))
        }
        return true
    }

    private fun InputStream.readFully(buffer: ByteArray): Boolean {
        var offset = 0
        while (offset < buffer.size) {
            val n = read(buffer, offset, buffer.size - offset)
            if (n <= 0) return false
            offset += n
        }
        return true
    }

    private fun InputStream.skipFully(bytes: Long): Boolean {
        var left = bytes
        while (left > 0) {
            val skipped = skip(left)
            if (skipped > 0) left -= skipped else {
                if (read() < 0) return false
                left--
            }
        }
        return true
    }
}
