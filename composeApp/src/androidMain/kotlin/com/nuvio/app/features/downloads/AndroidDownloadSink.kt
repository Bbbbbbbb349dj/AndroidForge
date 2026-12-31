package com.nuvio.app.features.downloads

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import java.io.File
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.IOException

internal interface DownloadSink {
    fun input(): java.io.InputStream = throw IOException("This location cannot verify an existing partial download")

    fun length(): Long

    fun open(append: Boolean): FileOutputStream
}

internal class FileDownloadSink(private val file: File) : DownloadSink {
    override fun input(): java.io.InputStream = file.inputStream()

    override fun length(): Long = file.takeIf(File::isFile)?.length() ?: 0L

    override fun open(append: Boolean): FileOutputStream {
        val parent = file.parentFile
        // A second admitted episode may win the first mkdirs() between these checks.
        if (parent != null && !parent.isDirectory && !parent.mkdirs() && !parent.isDirectory) {
            throw java.io.FileNotFoundException("Cannot create downloads directory")
        }
        return FileOutputStream(file, append)
    }
}

internal class DocumentDownloadSink(
    private val context: Context,
    private val uri: Uri,
) : DownloadSink {
    override fun input(): java.io.InputStream = ParcelFileDescriptor.AutoCloseInputStream(openDescriptor("r"))

    override fun length(): Long = try {
        openDescriptor("r").use { it.statSize.coerceAtLeast(0L) }
    } catch (_: FileNotFoundException) {
        0L
    }

    override fun open(append: Boolean): FileOutputStream {
        val pfd = openDescriptor("rw")
        val output = DescriptorOutputStream(pfd)
        try {
            val channel = output.channel
            if (append) channel.position(pfd.statSize.coerceAtLeast(0L)) else channel.truncate(0L)
        } catch (error: Throwable) {
            output.close()
            throw error
        }
        return output
    }

    private fun openDescriptor(mode: String): ParcelFileDescriptor = try {
        context.contentResolver.openFileDescriptor(uri, mode)
            ?: throw IOException("Could not open the file in the selected download location")
    } catch (denied: SecurityException) {
        throw IOException("Access to the selected download location was revoked", denied)
    }

    private class DescriptorOutputStream(
        private val pfd: ParcelFileDescriptor,
    ) : FileOutputStream(pfd.fileDescriptor) {
        private var closed = false

        override fun close() {
            if (closed) return
            closed = true
            try {
                super.close()
            } finally {
                pfd.close()
            }
        }
    }
}
