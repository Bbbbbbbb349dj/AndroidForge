package com.nuvio.app.features.downloads

import android.util.AtomicFile
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
internal data class AndroidDownloadTransfer(
    val item: DownloadItem,
    val jobId: Int,
    val generation: String,
    val validator: String? = null,
    val retryCount: Int = 0,
    val retryNotBeforeEpochMs: Long = 0,
    val exportTreeUri: String? = null,
    val partialDocumentUri: String? = null,
    val directWrite: Boolean = true,
    val workManagerFallback: Boolean = false,
    val ownerProfileId: Int = 1,
)

internal class AndroidDownloadStore(
    private val directory: File,
    private val encrypt: (String) -> String = com.nuvio.app.core.storage.PlaybackPrivateStorage::encrypt,
    private val decrypt: (String) -> String = com.nuvio.app.core.storage.PlaybackPrivateStorage::decrypt,
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val lock = Any()
    private val database = android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(
        File(directory.apply { mkdirs() }, "queue-v2.db"), null).apply {
        enableWriteAheadLogging()
        execSQL("PRAGMA synchronous=FULL")
        execSQL("CREATE TABLE IF NOT EXISTS transfers (filename TEXT PRIMARY KEY NOT NULL, payload TEXT NOT NULL, status TEXT NOT NULL DEFAULT '', bytes INTEGER NOT NULL DEFAULT 0, phase TEXT)")
        val columns = rawQuery("PRAGMA table_info(transfers)", null).use { cursor -> buildSet { while (cursor.moveToNext()) add(cursor.getString(1)) } }
        if ("status" !in columns) execSQL("ALTER TABLE transfers ADD COLUMN status TEXT NOT NULL DEFAULT ''")
        if ("bytes" !in columns) execSQL("ALTER TABLE transfers ADD COLUMN bytes INTEGER NOT NULL DEFAULT 0")
        if ("phase" !in columns) execSQL("ALTER TABLE transfers ADD COLUMN phase TEXT")
        execSQL("CREATE TABLE IF NOT EXISTS metadata (name TEXT PRIMARY KEY NOT NULL, value TEXT NOT NULL)")
        com.nuvio.app.core.diagnostics.Observability.event("database", "download-schema", metrics = mapOf(
            "previousColumnCount" to columns.size.toLong(), "schemaUserVersion" to version.toLong()))
    }
    private val state = MutableStateFlow(load())
    val transfers = state.asStateFlow()

    /** Import every queued episode in one durable transaction, before returning control to the UI. */
    fun importQueue(items: List<DownloadItem>, profileId: Int, exportTreeUri: String?) = synchronized(lock) {
        val added = items.filter { get(it.fileName) == null }.map { item -> AndroidDownloadTransfer(
            item = item.copy(status = if (item.status == DownloadStatus.Downloading) DownloadStatus.Queued else item.status),
            jobId = 0, generation = UUID.randomUUID().toString(), ownerProfileId = profileId,
            exportTreeUri = exportTreeUri,
        ) }
        if (added.isEmpty()) return@synchronized
        var id = (state.value.values.maxOfOrNull { it.jobId } ?: 0) + 1
        val assigned = added.map { it.copy(jobId = id++) }
        database.beginTransaction()
        try { assigned.forEach(::writeRow); database.setTransactionSuccessful() } finally { database.endTransaction() }
        state.value = state.value + assigned.associateBy { it.item.fileName }
    }

    /** Upgrade queued history as well as formerly running jobs, without opening the Downloads screen. */
    fun importLegacyHistory(context: android.content.Context) = synchronized(lock) {
        if (database.rawQuery("SELECT value FROM metadata WHERE name='history-import'", null).use { it.moveToFirst() }) return@synchronized
        val prefs = context.getSharedPreferences("nuvio_downloads", android.content.Context.MODE_PRIVATE)
        for (profileId in 1..com.nuvio.app.features.profiles.MAX_PROFILES) {
            val key = com.nuvio.app.core.storage.ProfileScopedKey.of("downloads_payload", profileId)
            val raw = prefs.getString(key, null) ?: continue
            val items = DownloadsCodec.decodePayload(decrypt(raw)).items
            val folder = prefs.getString(com.nuvio.app.core.storage.ProfileScopedKey.of("download_location_uri", profileId), null)
            importQueue(items, profileId, folder)
        }
        database.execSQL("INSERT OR REPLACE INTO metadata VALUES ('history-import','1')")
    }

    fun command(item: DownloadItem) = synchronized(lock) {
        val old = get(item.fileName) ?: return@synchronized
        if (old.item.status == DownloadStatus.Completed) return@synchronized
        if (item.status !in setOf(DownloadStatus.Queued, DownloadStatus.Paused)) return@synchronized
        val next = old.copy(
            item = old.item.copy(status = item.status, errorMessage = null, transferMessage = null,
                updatedAtEpochMs = System.currentTimeMillis()),
            generation = UUID.randomUUID().toString(), retryCount = 0, workManagerFallback = false,
        )
        save(next)
    }

    fun get(fileName: String): AndroidDownloadTransfer? = state.value[fileName]

    fun begin(item: DownloadItem, exportTreeUri: String? = null): AndroidDownloadTransfer = synchronized(lock) {
        val previous = get(item.fileName)?.takeIf { it.item.id == item.id }
        if (previous?.item?.status == DownloadStatus.Downloading) return@synchronized previous
        val transfer = AndroidDownloadTransfer(
            item = item.copy(
                status = DownloadStatus.Downloading, errorMessage = null, transferMessage = null, localFileUri = null,
                downloadedBytes = maxOf(item.downloadedBytes, previous?.item?.downloadedBytes ?: 0L),
                totalBytes = previous?.item?.totalBytes ?: item.totalBytes,
            ),
            jobId = previous?.jobId ?: ((state.value.values.maxOfOrNull { it.jobId } ?: 0) + 1),
            generation = UUID.randomUUID().toString(),
            validator = previous?.validator,
            ownerProfileId = previous?.ownerProfileId ?: com.nuvio.app.features.profiles.ProfileRepository.activeProfileId,
            // Changing the default folder must not move/delete an in-progress transfer.
            exportTreeUri = if (previous != null) previous.exportTreeUri else exportTreeUri,
            partialDocumentUri = previous?.partialDocumentUri,
            directWrite = previous?.directWrite ?: true,
        )
        save(transfer)
        transfer
    }

    fun update(
        fileName: String,
        generation: String,
        transform: (AndroidDownloadTransfer) -> AndroidDownloadTransfer,
    ): AndroidDownloadTransfer? = synchronized(lock) {
        val current = get(fileName)?.takeIf { it.generation == generation } ?: return@synchronized null
        transform(current).also(::save)
    }

    fun remove(fileName: String) = synchronized(lock) {
        database.delete("transfers", "filename=?", arrayOf(fileName))
        state.value = state.value - fileName
    }

    private fun writeRow(transfer: AndroidDownloadTransfer) {
        val start = System.nanoTime()
        val row = android.content.ContentValues().apply {
            put("filename", transfer.item.fileName)
            put("payload", encrypt(json.encodeToString(transfer)))
            put("status", transfer.item.status.name)
            put("bytes", transfer.item.downloadedBytes)
            put("phase", transfer.item.transferMessage)
        }
        check(database.insertWithOnConflict("transfers", null, row,
            android.database.sqlite.SQLiteDatabase.CONFLICT_REPLACE) >= 0) { "Could not persist the download queue" }
        val elapsed = (System.nanoTime() - start) / 1_000_000
        com.nuvio.app.core.diagnostics.Observability.event("database", "download-row-write",
            if (elapsed >= 100) "WARN" else "DEBUG", mapOf("durationMs" to elapsed))
    }
    private fun save(transfer: AndroidDownloadTransfer) {
        writeRow(transfer)
        state.value = state.value + (transfer.item.fileName to transfer)
    }

    private fun load(): Map<String, AndroidDownloadTransfer> {
        val migrated = database.rawQuery("SELECT value FROM metadata WHERE name='legacy-import'", null).use { it.moveToFirst() }
        if (!migrated) {
            val legacy = directory.listFiles().orEmpty()
                .filter { it.name.endsWith(".json") || it.name.endsWith(".json.bak") }
                .map { File(it.path.removeSuffix(".bak")) }.distinct().mapNotNull { file ->
                    runCatching { json.decodeFromString<AndroidDownloadTransfer>(decrypt(AtomicFile(file).readFully().decodeToString())) }.getOrNull()
                }
            database.beginTransaction()
            try {
                legacy.forEach(::writeRow)
                database.execSQL("INSERT OR REPLACE INTO metadata VALUES ('legacy-import','1')")
                database.setTransactionSuccessful()
            } finally { database.endTransaction() }
            // Keep the legacy records as migration backups; never delete media during migration.
        }
        val start = System.nanoTime()
        return database.rawQuery("SELECT payload FROM transfers", null).use { cursor -> buildMap {
            while (cursor.moveToNext()) {
                val transfer = json.decodeFromString<AndroidDownloadTransfer>(decrypt(cursor.getString(0)))
                put(transfer.item.fileName, transfer)
            }
        } }.also { values ->
            com.nuvio.app.core.diagnostics.Observability.event("database", "download-queue-load", metrics = mapOf(
                "durationMs" to (System.nanoTime() - start) / 1_000_000, "count" to values.size.toLong(),
                "dbBytes" to File(directory, "queue-v2.db").length()))
        }
    }

}
