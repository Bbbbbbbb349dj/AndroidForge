package com.nuvio.app.features.downloads

import android.system.ErrnoException
import android.system.OsConstants
import java.io.FileNotFoundException
import java.io.IOException

internal class DownloadPreferenceException(message: String) : IOException(message)

/** Neither a network fallback nor a different source can fix a full or revoked destination. */
internal fun Throwable.isLocalDownloadFailure(): Boolean = generateSequence(this) { it.cause }.any { cause ->
    when (cause) {
        is SecurityException, is FileNotFoundException -> true
        is ErrnoException -> cause.errno in setOf(OsConstants.ENOSPC, OsConstants.EROFS, OsConstants.EACCES, OsConstants.EPERM)
        is IOException -> cause.message?.let { message ->
            message.contains("ENOSPC") || message.contains("No space left on device", ignoreCase = true) ||
                message.contains("EROFS") || message.contains("EACCES")
        } == true
        else -> false
    }
}
