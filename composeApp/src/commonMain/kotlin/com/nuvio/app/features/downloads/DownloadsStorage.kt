package com.nuvio.app.features.downloads

internal expect object DownloadsStorage {
    fun loadBatchJournal(profileId: Int): String?
    fun saveBatchJournal(profileId: Int, payload: String): Boolean
    fun loadPayload(): String?
    fun savePayload(payload: String)
    fun loadOfflineMetadataPayload(): String?
    fun saveOfflineMetadataPayload(payload: String)
    fun getDownloadLocationUri(): String?
    fun setDownloadLocationUri(uri: String?)
    fun clearUnfinishedDownloads()
}
