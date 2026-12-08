@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package com.nuvio.app.features.downloads

import android.util.AtomicFile
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

internal fun downloadDigest(value: String): String = downloadDigest(value.toByteArray())
internal fun downloadDigest(value: ByteArray): String = MessageDigest.getInstance("SHA-256")
    .digest(value).joinToString("") { "%02x".format(it) }

/** No URLs, headers, cookies or provider tokens appear in cache keys or this journal. */
@Serializable
internal data class Media3DownloadRecord(
    val schema: Int = 1,
    val releaseIdentity: String,
    val sourceIdentity: String = "",
    val validator: String? = null,
    val total: Long? = null,
    val complete: Boolean = false,
    val progressiveStrategy: String? = null,
    val manifests: Map<String, String> = emptyMap(),
    val spans: Map<String, String> = emptyMap(),
    val adaptiveMime: String? = null,
    val streamKeys: List<String> = emptyList(),
    val outputHash: String? = null,
    val outputSize: Long = 0,
    val copyIdentity: String? = null,
    val copiedBytes: Long = 0,
)

internal class Media3DownloadJournal(private val root: File, identity: String) {
    private val file = AtomicFile(File(root, "journal.json"))
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    var record: Media3DownloadRecord = if (file.baseFile.exists() || File(file.baseFile.path + ".bak").exists()) {
        try { json.decodeFromString<Media3DownloadRecord>(file.readFully().decodeToString()) }
        catch (error: Exception) { throw IOException("Cannot read download checkpoint. Saved media was kept; restore storage or explicitly restart.", error) }
    } else Media3DownloadRecord(releaseIdentity = identity)
        private set

    init {
        if (record.releaseIdentity != identity || record.schema != 1) throw DownloadResumeException(
            "Saved download belongs to a different release or unsupported engine version. It was not overwritten.")
    }

    @Synchronized fun update(change: (Media3DownloadRecord) -> Media3DownloadRecord) {
        val updated = change(record)
        root.mkdirs()
        val out = file.startWrite()
        try {
            out.write(json.encodeToString(updated).toByteArray())
            file.finishWrite(out)
            record = updated
        } catch (error: Throwable) { file.failWrite(out); throw error }
    }

}
