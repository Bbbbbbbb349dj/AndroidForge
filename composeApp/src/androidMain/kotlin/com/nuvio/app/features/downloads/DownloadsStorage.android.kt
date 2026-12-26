package com.nuvio.app.features.downloads

import android.content.Context
import android.content.SharedPreferences
import com.nuvio.app.core.storage.ProfileScopedKey
import com.nuvio.app.features.profiles.MAX_PROFILES

internal actual object DownloadsStorage {
    private const val preferencesName = "nuvio_downloads"
    private const val payloadKey = "downloads_payload"
    private const val offlineMetadataKey = "downloads_offline_metadata"
    private const val downloadLocationUriKey = "download_location_uri"

    private var application: Context? = null
    private var preferences: SharedPreferences? = null

    fun initialize(context: Context) {
        application = context.applicationContext
        preferences = context.getSharedPreferences(preferencesName, Context.MODE_PRIVATE)
    }

    actual fun loadPayload(): String? =
        preferences?.getString(ProfileScopedKey.of(payloadKey), null)?.let { runCatching { com.nuvio.app.core.storage.PlaybackPrivateStorage.decrypt(it) }.getOrNull() }

    actual fun savePayload(payload: String) {
        preferences
            ?.edit()
            ?.putString(ProfileScopedKey.of(payloadKey), com.nuvio.app.core.storage.PlaybackPrivateStorage.encrypt(payload))
            ?.apply()
    }

    actual fun loadOfflineMetadataPayload(): String? =
        preferences?.getString(ProfileScopedKey.of(offlineMetadataKey), null)

    actual fun saveOfflineMetadataPayload(payload: String) {
        preferences?.edit()?.putString(ProfileScopedKey.of(offlineMetadataKey), payload)?.apply()
    }

    actual fun getDownloadLocationUri(): String? =
        preferences?.getString(ProfileScopedKey.of(downloadLocationUriKey), null)

    actual fun setDownloadLocationUri(uri: String?) {
        preferences
            ?.edit()
            ?.run {
                if (uri == null) {
                    remove(ProfileScopedKey.of(downloadLocationUriKey))
                } else {
                    putString(ProfileScopedKey.of(downloadLocationUriKey), uri)
                }
            }
            ?.apply()
        preferences?.edit()?.putString(ProfileScopedKey.of("migrationDestination"), uri)?.apply()
        DownloadsRepository.moveStatus.value = ""
        if (uri != null) application?.let { PrivateMoves.schedule(it) }
    }

    actual fun clearUnfinishedDownloads() {
        val prefs = preferences ?: return
        (1..MAX_PROFILES).forEach { profileId ->
            val key = ProfileScopedKey.of(payloadKey, profileId)
            val payload = prefs.getString(key, null) ?: return@forEach
            val items = DownloadsCodec.decodePayload(com.nuvio.app.core.storage.PlaybackPrivateStorage.decrypt(payload)).items
            val unfinished = items.filter { it.status != DownloadStatus.Completed }
            unfinished.forEach { DownloadsPlatformDownloader.removePartialFile(it.fileName) }
            prefs.edit().putString(
                key,
                com.nuvio.app.core.storage.PlaybackPrivateStorage.encrypt(DownloadsCodec.encodePayload(items.filter { it.status == DownloadStatus.Completed })),
            ).apply()
        }
    }

    fun migrationDestination(): String? = preferences?.getString(ProfileScopedKey.of("migrationDestination"), null)
    fun loadExternalFolderUri(): String? = getDownloadLocationUri()
    fun saveExternalFolderUri(uri: String?) {
        setDownloadLocationUri(uri)
    }
}
