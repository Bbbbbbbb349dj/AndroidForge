package com.nuvio.app.features.cloudstream

import kotlinx.serialization.json.Json
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import android.content.Context
import android.content.SharedPreferences
import java.io.File
import java.io.FileOutputStream

internal actual object CloudStreamPlatformStorage {
    private const val preferencesName = "nuvio_cloudstream"
    private const val stateKey = "state"
    private const val packagesDirectoryName = "cloudstream/packages"

    private var appContext: Context? = null
    private var preferences: SharedPreferences? = null
    private var activeProfileId: Int = 1

    private fun getContext(): Context {
        appContext?.let { return it }
        val fallback = runCatching {
            val activityThreadClass = Class.forName("android.app.ActivityThread")
            val method = activityThreadClass.getMethod("currentApplication")
            method.invoke(null) as? Context
        }.getOrNull()
        if (fallback != null) {
            initialize(fallback)
            return fallback
        }
        error("CloudStream storage is not initialized")
    }

    private fun getPreferences(): SharedPreferences? {
        if (preferences == null) {
            runCatching { getContext() }
        }
        return preferences
    }

    actual fun initialize(context: Any?) {
        val androidContext = context as? Context ?: return
        appContext = androidContext.applicationContext
        preferences = androidContext.getSharedPreferences(preferencesName, Context.MODE_PRIVATE)
        CloudStreamPlatformRuntime.initialize(androidContext)
    }

    actual fun setActiveProfile(profileId: Int) {
        activeProfileId = com.nuvio.app.features.library.spaceOwner(profileId, "CloudStream")?.profileIndex ?: profileId.coerceAtLeast(1)
    }

    private val codec = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private fun stateAt(id: Int): StoredCloudStreamState =
        getPreferences()?.getString("${stateKey}_$id", null)?.let { codec.decodeFromString<StoredCloudStreamState>(it) }
            ?: StoredCloudStreamState()

    // Installed packages and repository membership belong to the space.
    // Enable flags and acceptance of the extension warning belong to the viewer.
    private fun StoredCloudStreamPlugin.identity() = CloudStreamPluginId(repositoryManifestUrl, internalName).value
    private fun overlay(profile: Int) = "switches_${activeProfileId}_$profile"

    actual fun loadState(profileId: Int): String? {
        if (profileId == activeProfileId) return getPreferences()?.getString("${stateKey}_$profileId", null)
        val shared = runCatching { stateAt(activeProfileId) }.getOrNull() ?: return null
        val prefs = getPreferences() ?: return null
        val prefix = overlay(profileId)
        val accepted = prefs.getBoolean("$prefix.accept", false)
        return codec.encodeToString(shared.copy(
            securityWarningAccepted = accepted,
            repositories = shared.repositories.distinctBy { it.manifestUrl }.map {
                it.copy(enabled = prefs.getBoolean("$prefix.repo.${it.manifestUrl}", it.enabled))
            },
            plugins = shared.plugins.distinctBy { it.identity() }.map {
                it.copy(enabled = accepted && prefs.getBoolean("$prefix.ext.${it.identity()}", it.enabled))
            }
        ))
    }

    actual fun saveState(profileId: Int, payload: String) {
        if (profileId != com.nuvio.app.features.profiles.ProfileRepository.activeProfileId) return
        val prefs = getPreferences() ?: return
        val key = "${stateKey}_$activeProfileId"
        if (profileId == activeProfileId) {
            prefs.edit().putString(key, payload).apply()
            return
        }
        if (com.nuvio.app.features.library.spaceOwner(profileId, "CloudStream")?.profileIndex != activeProfileId) return
        val owner = stateAt(activeProfileId)
        val viewer = codec.decodeFromString<StoredCloudStreamState>(payload)
        val prefix = overlay(profileId)
        val changes = prefs.edit().putBoolean("$prefix.accept", viewer.securityWarningAccepted)
        val oldRepos = owner.repositories.associateBy { it.manifestUrl }
        val oldPlugins = owner.plugins.associateBy { it.identity() }
        val merged = owner.copy(
            repositories = viewer.repositories.distinctBy { it.manifestUrl }.map {
                changes.putBoolean("$prefix.repo.${it.manifestUrl}", it.enabled)
                it.copy(enabled = oldRepos[it.manifestUrl]?.enabled ?: false)
            },
            plugins = viewer.plugins.distinctBy { it.identity() }.map {
                changes.putBoolean("$prefix.ext.${it.identity()}", it.enabled)
                it.copy(enabled = oldPlugins[it.identity()]?.enabled ?: false)
            }
        )
        changes.putString(key, codec.encodeToString(merged)).apply()
    }

    actual fun savePackageAtomically(storageKey: String, bytes: ByteArray, ownerProfileId: Int) {
        val directory = packagesDirectory(ownerProfileId)
        val destination = File(directory, "$storageKey.cs3")
        val temporary = File.createTempFile(storageKey, ".tmp", directory)
        val backup = File(directory, "$storageKey.backup")
        try {
            FileOutputStream(temporary).use { output ->
                output.write(bytes)
                output.fd.sync()
            }
            if (backup.exists()) {
                backup.setWritable(true)
                backup.delete()
            }
            if (destination.exists()) {
                destination.setWritable(true)
                if (!destination.renameTo(backup)) {
                    error("Could not prepare existing CloudStream package for update")
                }
            }
            if (!temporary.renameTo(destination)) {
                if (backup.exists()) {
                    backup.setWritable(true)
                    backup.renameTo(destination)
                }
                error("Could not commit CloudStream package")
            }
            if (backup.exists()) {
                backup.setWritable(true)
                backup.delete()
            }
        } finally {
            temporary.setWritable(true)
            temporary.delete()
        }
    }

    actual fun packageExists(storageKey: String): Boolean {
        val scoped = File(packagesDirectory(), "$storageKey.cs3")
        if (scoped.isFile) return true
        val legacy = legacyPackage(storageKey)
        return legacy.isFile && legacy.copyTo(scoped, overwrite = false).isFile
    }

    actual fun migratePackage(oldStorageKey: String, newStorageKey: String): Boolean {
        val directory = packagesDirectory()
        val source = File(directory, "$oldStorageKey.cs3")
        val destination = File(directory, "$newStorageKey.cs3")
        if (destination.isFile) return true
        source.setWritable(true)
        if (source.isFile && source.renameTo(destination)) return true
        val legacy = legacyPackage(oldStorageKey)
        return legacy.isFile && legacy.copyTo(destination, overwrite = false).isFile
    }

    internal fun expectedPackagePath(storageKey: String): String =
        File(packagesDirectory(), "$storageKey.cs3").absolutePath

    actual fun packagePath(storageKey: String): String? {
        if (!packageExists(storageKey)) return null
        return File(packagesDirectory(), "$storageKey.cs3").absolutePath
    }

    actual fun deletePackage(storageKey: String) {
        val packageFile = File(packagesDirectory(), "$storageKey.cs3")
        val backupFile = File(packagesDirectory(), "$storageKey.backup")
        if (packageFile.exists()) {
            packageFile.setWritable(true)
            packageFile.delete()
        }
        if (backupFile.exists()) {
            backupFile.setWritable(true)
            backupFile.delete()
        }
    }

    actual fun clearPackages() {
        packagesRootDirectory().deleteRecursively()
    }

    actual fun clearAllState() {
        getPreferences()?.edit()?.clear()?.apply()
    }

    private fun packagesDirectory(profileId: Int = activeProfileId): File {
        return File(packagesRootDirectory(), "profile-$profileId").apply { mkdirs() }
    }

    private fun legacyPackage(storageKey: String): File {
        return File(packagesRootDirectory(), "$storageKey.cs3")
    }

    private fun packagesRootDirectory(): File {
        val context = getContext()
        return File(context.filesDir, packagesDirectoryName).apply { mkdirs() }
    }
}
