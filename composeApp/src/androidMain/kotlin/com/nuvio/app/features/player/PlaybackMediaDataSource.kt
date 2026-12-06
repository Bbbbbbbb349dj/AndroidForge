@file:OptIn(androidx.media3.common.util.UnstableApi::class)
package com.nuvio.app.features.player

import android.content.Context
import android.media.MediaDataSource
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import com.nuvio.app.core.network.MediaPriority
import java.io.InterruptedIOException
import java.util.concurrent.atomic.AtomicBoolean

/** Native retrievers use the same validated, versioned random-access bytes as the player. */
internal class PlaybackMediaDataSource(
    context: Context,
    private val url: String,
    headers: Map<String, String>,
    priority: MediaPriority,
    progress: PlaybackStartupProgress? = null,
) : MediaDataSource() {
    private val scope = PlaybackCallScope(priority, startup = progress != null)
    private val factory = PlayerPlaybackNetworking.createDataSourceFactory(context, headers, callScope = scope, startupProgress = progress)
        .withPlaybackBuffering(context, PlayerSettingsRepository.uiState.value, setOf(url), headers, scope)
        .countingNetworkBytes(java.util.concurrent.atomic.AtomicLong(), progress)
    @Volatile var failureMessage: String? = null; private set
    private var source: DataSource? = null
    private var cursor = -1L
    private var size = -1L
    private val closed = AtomicBoolean(false)
    // Cancellation is deliberately independent from readAt's monitor: socket reads must unblock.
    fun playing() = scope.playing()
    fun buffer(milliseconds: Long) = scope.buffer(milliseconds)
    fun cancel() { closed.set(true); scope.close() }
    @Synchronized override fun getSize(): Long {
        if (closed.get()) throw InterruptedIOException("Native media reader cancelled")
        if (size >= 0) return size
        ensureOpen(0)
        return size
    }
    private fun ensureOpen(position: Long) {
        if (closed.get()) throw InterruptedIOException("Native media reader cancelled")
        if (source != null && cursor == position) return
        source?.close()
        source = factory.createDataSource()
        val remaining = try { requireNotNull(source).open(DataSpec.Builder().setUri(Uri.parse(url)).setPosition(position).build()) }
            catch (error: java.io.IOException) { if (!closed.get()) failureMessage = mediaTransportFailureMessage(error); throw error }
        if (remaining != C.LENGTH_UNSET.toLong()) size = position + remaining
        cursor = position
    }
    @Synchronized override fun readAt(position: Long, buffer: ByteArray, offset: Int, requested: Int): Int {
        if (requested == 0) return 0
        if (position < 0 || (size >= 0 && position >= size)) return -1
        ensureOpen(position)
        val count = try { requireNotNull(source).read(buffer, offset, requested) }
            catch (error: java.io.IOException) { if (!closed.get()) failureMessage = mediaTransportFailureMessage(error); throw error }
        if (count > 0) cursor += count
        return count
    }
    override fun close() {
        cancel()
        synchronized(this) { source?.close(); source = null }
    }
}
