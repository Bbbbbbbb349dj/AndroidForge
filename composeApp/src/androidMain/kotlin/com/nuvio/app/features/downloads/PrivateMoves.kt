package com.nuvio.app.features.downloads

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import com.nuvio.app.features.library.LibraryStorage
import com.nuvio.app.features.profiles.ProfileRepository
import java.io.File
import java.io.InputStream
import java.net.URI
import java.security.MessageDigest
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal object PrivateMoves {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()
    private var last = emptySet<String>()

    fun completed(context: Context, records: Collection<AndroidDownloadTransfer>) {
        val now = records.filter { it.item.isPlayable && it.item.localFileUri?.startsWith("file:") == true }
            .map { it.generation }.toSet()
        val added = now - last
        last = now
        if (added.isNotEmpty()) schedule(context)
    }

    fun schedule(context: Context) {
        val profile = ProfileRepository.activeProfileId
        val destination = DownloadsStorage.migrationDestination() ?: return
        fun valid() = ProfileRepository.activeProfileId == profile &&
            DownloadsStorage.getDownloadLocationUri() == destination &&
            LibraryStorage.option("$profile.moveDownloads") != "no"
        if (!valid()) return
        scope.launch {
            lock.withLock {
                if (!valid()) return@withLock
                val store = DownloadsPlatformDownloader.scheduler(context).store
                val records = store.transfers.value.values.filter {
                    it.ownerProfileId == profile && it.item.isPlayable && it.item.localFileUri?.startsWith("file:") == true
                }
                if (records.isEmpty()) return@withLock
                var failures = 0
                var retained = 0
                records.forEachIndexed { index, record ->
                    if (!valid()) return@withLock
                    DownloadsRepository.moveStatus.value = "Moving ${index + 1} of ${records.size} · ${record.item.displayTitle()}"
                    runCatching {
                        val folder = checkNotNull(DocumentFile.fromTreeUri(context, Uri.parse(destination)))
                        val source = File(URI(checkNotNull(record.item.localFileUri))).canonicalFile
                        check(source.parentFile == File(context.filesDir, "downloads").canonicalFile)
                        check(source.isFile && source.name == record.item.fileName && source.length() > 0)
                        val originalSize = source.length()
                        val originalTime = source.lastModified()
                        val uri = AndroidDownloadExport.copyInto(folder, source)
                        val target = uri.toString()
                        val before = File(source.path + ".subtitles")
                        val after = AndroidDownloadExport.subtitleDirectory(target)
                        var committed = false
                        try {
                            val hash = source.inputStream().use { digest(it) }
                            check(checkNotNull(context.contentResolver.openInputStream(uri)).use { digest(it) }.contentEquals(hash))
                            val companions = if (before.exists()) checkNotNull(before.listFiles()).toList() else emptyList()
                            for (file in companions) {
                                check(file.isFile && file.canonicalFile.parentFile == before)
                                val copy = file.copyTo(File(after, file.name), overwrite = true)
                                check(file.inputStream().use { digest(it) }.contentEquals(copy.inputStream().use { digest(it) }))
                            }
                            check(valid() && source.length() == originalSize && source.lastModified() == originalTime)
                            val saved = store.update(source.name, record.generation) { current ->
                                check(current.ownerProfileId == profile && current.item.isPlayable &&
                                    current.item.localFileUri == record.item.localFileUri && current.item.id == record.item.id)
                                current.copy(item = current.item.copy(localFileUri = target), exportTreeUri = destination)
                            }
                            check(saved?.item?.localFileUri == target)
                            committed = true
                            if (source.delete()) {
                                companions.forEach { file ->
                                    val copy = File(after, file.name)
                                    if (file.isFile && file.inputStream().use { digest(it) }.contentEquals(copy.inputStream().use { digest(it) })) file.delete()
                                }
                                before.delete()
                            } else retained++
                        } finally {
                            if (!committed) {
                                AndroidDownloadExport.delete(target)
                            }
                        }
                    }.onFailure { failures++ }
                }
                if (valid()) DownloadsRepository.moveStatus.value =
                    "Moved ${records.size - failures} · $failures failed · $retained private copies retained. Select the folder again to retry failures."
            }
        }
    }

    private fun digest(stream: InputStream): ByteArray {
        val sha = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(256 * 1024)
        while (true) {
            val n = stream.read(buffer)
            if (n < 0) break
            sha.update(buffer, 0, n)
        }
        return sha.digest()
    }
}
