package com.nuvio.app.features.downloads

import com.nuvio.app.core.diagnostics.DownloadEvidence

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
    val recoveryEligible: Boolean = false,
    val retryNotBeforeEpochMs: Long = 0,
    val exportTreeUri: String? = null,
    val partialDocumentUri: String? = null,
    val directWrite: Boolean = true,
    val workManagerFallback: Boolean = false,
    val ownerProfileId: Int = 1,
    // Existing 372 rows default to their original paths, including older replacements.
    val isolatedReplacement: Boolean = false,
    val originalPartialDocumentUri: String? = null,
    val archiveJournal: ArchiveJournal? = null,
    // Lifetime counters survive process death, network handoff and replacement.
    val workerStarts: Long = 0,
    val transferAttempts: Long = 0,
    val subtitlesPending: Boolean = false,
    val markersPending: Boolean = false,
)

internal class AndroidDownloadStore(
    private val directory: File,
    private val encrypt: (String) -> String = com.nuvio.app.core.storage.PlaybackPrivateStorage::encrypt,
    private val decrypt: (String) -> String = com.nuvio.app.core.storage.PlaybackPrivateStorage::decrypt,
) : java.io.Closeable {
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
    override fun close() = synchronized(lock) { database.close() }

    private val state = MutableStateFlow(load())
    val transfers = state.asStateFlow()

    /** Import every queued episode in one durable transaction, before returning control to the UI. */
    fun importQueue(items: List<DownloadItem>, profileId: Int, exportTreeUri: String?,
                    repairInputs: Map<String,ArchiveJournal> = emptyMap()) = synchronized(lock) {
        val added = items.distinctBy { it.fileName }.filter { get(it.fileName) == null }.map { item -> AndroidDownloadTransfer(
            item = item.copy(status = if (item.status == DownloadStatus.Downloading) DownloadStatus.Queued else item.status),
            jobId = 0, generation = UUID.randomUUID().toString(), ownerProfileId = profileId,
            exportTreeUri = exportTreeUri, archiveJournal = repairInputs[item.id],
        ) }
        if (added.isEmpty()) return@synchronized
        var id = (state.value.values.maxOfOrNull { it.jobId } ?: 0) + 1
        val assigned = added.map { it.copy(jobId = id++) }
        database.beginTransaction()
        try { assigned.forEach(::writeRow); database.setTransactionSuccessful() } finally { database.endTransaction() }
        state.value = state.value + assigned.associateBy { it.item.fileName }
        assigned.forEach { transfer -> DownloadEvidence.event(transfer.item, "queue-persisted", mapOf("status" to transfer.item.status.ordinal.toLong())) }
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

    fun command(item: DownloadItem): AndroidDownloadTransfer? = commands(listOf(item)).singleOrNull()

    /** Publish one durable snapshot even when a batch command affects every row. */
    fun commands(items: List<DownloadItem>): List<AndroidDownloadTransfer> = synchronized(lock) {
        val now = System.currentTimeMillis()
        val changes = items.distinctBy { it.fileName }.mapNotNull { item ->
            val old = get(item.fileName) ?: return@mapNotNull null
            if (old.item.id != item.id || old.item.status == DownloadStatus.Completed ||
                old.item.status == item.status ||
                (item.status != DownloadStatus.Queued && item.status != DownloadStatus.Paused)) return@mapNotNull null
            old to old.copy(
                item = old.item.copy(status = item.status, errorMessage = null, transferMessage = null, updatedAtEpochMs = now),
                generation = UUID.randomUUID().toString(), retryCount = 0, retryNotBeforeEpochMs = 0L,
                recoveryEligible = false, workManagerFallback = false,
            )
        }
        if (changes.isEmpty()) return@synchronized emptyList()
        database.beginTransaction()
        try {
            changes.forEach { writeRow(it.second) }
            database.setTransactionSuccessful()
        } finally { database.endTransaction() }
        state.value = state.value + changes.associate { it.second.item.fileName to it.second }
        changes.forEach { (old, next) ->
            DownloadEvidence.event(next.item, "queue-command", mapOf("previousState" to old.item.status.ordinal.toLong(),
                "status" to next.item.status.ordinal.toLong()), code = next.item.status.name)
        }
        changes.map { it.first }
    }

    fun get(fileName: String): AndroidDownloadTransfer? = state.value[fileName]

    /** Claim under the same lock as pause/remove. A stale pump must not resurrect a row. */
    fun claimQueued(expected: AndroidDownloadTransfer): AndroidDownloadTransfer? = synchronized(lock) {
        val current = get(expected.item.fileName) ?: return@synchronized null
        if (current.generation != expected.generation || current.item.id != expected.item.id ||
            current.item.status != DownloadStatus.Queued) return@synchronized null
        begin(current.item, current.exportTreeUri)
    }

    fun begin(item: DownloadItem, exportTreeUri: String? = null): AndroidDownloadTransfer = synchronized(lock) {
        val previous = get(item.fileName)?.takeIf { it.item.id == item.id }
        if (previous != null && previous.item.status in setOf(DownloadStatus.Downloading, DownloadStatus.Completed)) return@synchronized previous
        val transfer = AndroidDownloadTransfer(
            item = (previous?.item ?: item).copy(
                status = DownloadStatus.Downloading, errorMessage = null, transferMessage = null, localFileUri = null,
                downloadedBytes = maxOf(item.downloadedBytes, previous?.item?.downloadedBytes ?: 0L),
                totalBytes = previous?.item?.totalBytes ?: item.totalBytes,
            ),
            jobId = previous?.jobId ?: ((state.value.values.maxOfOrNull { it.jobId } ?: 0) + 1),
            generation = UUID.randomUUID().toString(),
            validator = previous?.validator,
            retryCount = previous?.retryCount ?: 0,
            workerStarts = previous?.workerStarts ?: 0L,
            transferAttempts = previous?.transferAttempts ?: 0L,
            recoveryEligible = previous?.recoveryEligible ?: false,
            retryNotBeforeEpochMs = previous?.retryNotBeforeEpochMs ?: 0L,
            ownerProfileId = previous?.ownerProfileId ?: com.nuvio.app.features.profiles.ProfileRepository.activeProfileId,
            // Changing the default folder must not move/delete an in-progress transfer.
            exportTreeUri = if (previous != null) previous.exportTreeUri else exportTreeUri,
            partialDocumentUri = previous?.partialDocumentUri,
            directWrite = previous?.directWrite ?: true,
            isolatedReplacement = previous?.isolatedReplacement ?: false,
            originalPartialDocumentUri = previous?.originalPartialDocumentUri,
            archiveJournal = previous?.archiveJournal,
        )
        save(transfer)
        transfer
    }

    /** Returning the unchanged row would let a second caller mistake a previous claim for its own. */
    fun claimRecovery(expected: AndroidDownloadTransfer): AndroidDownloadTransfer? = synchronized(lock) {
        val current = get(expected.item.fileName) ?: return@synchronized null
        if (current.generation != expected.generation || current.item.id != expected.item.id ||
            current.item.status != DownloadStatus.Downloading || !current.recoveryEligible ||
            current.item.recoveryAttempted || current.item.replacementSelected) return@synchronized null
        current.copy(recoveryEligible = false, item = current.item.copy(
            recoveryAttempted = true, recoverySearchInProgress = true,
            transferMessage = "Searching once for matching replacement", errorMessage = null,
        )).also(::save)
    }

    fun update(
        fileName: String,
        generation: String,
        transform: (AndroidDownloadTransfer) -> AndroidDownloadTransfer,
    ): AndroidDownloadTransfer? = synchronized(lock) {
        val current = get(fileName)?.takeIf { it.generation == generation } ?: return@synchronized null
        transform(current).also { if (it != current) save(it) }
    }

    fun remove(fileName: String) = synchronized(lock) {
        val removed = get(fileName)
        database.delete("transfers", "filename=?", arrayOf(fileName))
        removed?.let { DownloadEvidence.event(it.item, "queue-record-removed", mapOf("previousState" to it.item.status.ordinal.toLong())) }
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
        val previous = get(transfer.item.fileName)?.takeIf { it.item.id == transfer.item.id }
        val item = transfer.item
        // Keep the full encrypted recipe for every structural change. Byte ticks need
        // only the existing numeric column, avoiding encryption of every subtitle and header.
        val progressOnly = previous != null && item.status == DownloadStatus.Downloading &&
            previous.copy(item = previous.item.copy(downloadedBytes = item.downloadedBytes,
                storedBytes = item.storedBytes, updatedAtEpochMs = item.updatedAtEpochMs)) == transfer
        if (progressOnly) {
            val values = android.content.ContentValues().apply { put("bytes", item.downloadedBytes) }
            check(database.update("transfers", values, "filename=?", arrayOf(item.fileName)) == 1)
        } else writeRow(transfer)
        if (previous == null || previous.item.status != item.status) {
            val before = previous?.item?.status
            val inconsistent = before == DownloadStatus.Completed && item.status != DownloadStatus.Completed
            DownloadEvidence.event(item, "state-transition", mapOf(
                "previousState" to (before?.ordinal ?: -1).toLong(), "newState" to item.status.ordinal.toLong(),
                "downloadedBytes" to item.downloadedBytes, "expectedBytes" to (item.totalBytes ?: -1L),
                "retryCount" to transfer.retryCount.toLong(), "hasLocalFile" to if (item.localFileUri != null) 1L else 0L),
                if (inconsistent) "WARN" else "INFO", if (inconsistent) "unexpected-completed-transition" else item.status.name)
        }
        if (previous != null && previous.retryCount != transfer.retryCount) {
            DownloadEvidence.event(item, "retry-state", mapOf("retryCount" to transfer.retryCount.toLong(),
                "notBeforeEpochMs" to transfer.retryNotBeforeEpochMs, "resumeBytes" to item.downloadedBytes), subsystem = "download-recovery")
        }
        if (item.downloadedBytes < 0 || item.totalBytes?.let { it > 0 && item.downloadedBytes > it } == true ||
            previous?.item?.let { it.status == DownloadStatus.Downloading && item.status == DownloadStatus.Downloading && item.downloadedBytes < it.downloadedBytes } == true) {
            DownloadEvidence.event(item, "progress-inconsistent", mapOf("downloadedBytes" to item.downloadedBytes,
                "previousBytes" to (previous?.item?.downloadedBytes ?: -1), "expectedBytes" to (item.totalBytes ?: -1)), "WARN")
        }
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
        return database.rawQuery("SELECT payload,bytes,status FROM transfers", null).use { cursor -> buildMap {
            while (cursor.moveToNext()) {
                val transfer = json.decodeFromString<AndroidDownloadTransfer>(decrypt(cursor.getString(0)))
                val committed = cursor.getLong(1)
                val row = if (transfer.item.status == DownloadStatus.Downloading &&
                    cursor.getString(2) == DownloadStatus.Downloading.name && committed >= 0L &&
                    committed != transfer.item.downloadedBytes) {
                    transfer.copy(item = transfer.item.copy(downloadedBytes = committed, storedBytes = committed))
                } else transfer
                put(row.item.fileName, row)
            }
        } }.also { values ->
            values.values.filter { it.item.status in setOf(DownloadStatus.Queued, DownloadStatus.Downloading, DownloadStatus.Paused) }.take(512).forEach {
                DownloadEvidence.event(it.item, "queue-recovered", mapOf("status" to it.item.status.ordinal.toLong(),
                    "downloadedBytes" to it.item.downloadedBytes, "retryCount" to it.retryCount.toLong()), subsystem = "download-recovery")
            }
            com.nuvio.app.core.diagnostics.Observability.event("database", "download-queue-load", metrics = mapOf(
                "durationMs" to (System.nanoTime() - start) / 1_000_000, "count" to values.size.toLong(),
                "dbBytes" to File(directory, "queue-v2.db").length()))
        }
    }

}
