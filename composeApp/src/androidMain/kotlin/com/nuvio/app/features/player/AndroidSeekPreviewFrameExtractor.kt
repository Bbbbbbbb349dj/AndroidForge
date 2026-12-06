package com.nuvio.app.features.player

import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.util.LruCache
import androidx.compose.ui.graphics.asImageBitmap

/**
 * Extracts low-resolution frames for timeline scrubbing without touching the active player.
 * Some adaptive streams do not expose frames through the platform retriever, so callers must
 * treat a null result as an unavailable preview rather than as a playback error.
 */
internal class AndroidSeekPreviewFrameExtractor(
    private val sourceUrl: String,
    private val requestHeaders: Map<String, String>,
    private val context: android.content.Context,
) {
    private val active = java.util.concurrent.atomic.AtomicReference<PlaybackMediaDataSource?>()
    private val generation = java.util.concurrent.atomic.AtomicLong()
    fun cancel() { generation.incrementAndGet(); active.getAndSet(null)?.cancel() }
    fun release() { cancel(); synchronized(previewCache) { previewCache.evictAll() } }
    private val previewCache = LruCache<Long, PlayerSeekPreview>(18)

    @Synchronized fun extract(positionMs: Long): PlayerSeekPreview? {
        val requestGeneration = generation.get()
        val normalizedPositionMs = positionMs.coerceAtLeast(0L).let { (it / 1_000L) * 1_000L }
        synchronized(previewCache) {
            previewCache.get(normalizedPositionMs)?.let { return it }
        }

        val preview = runCatching {
            val retriever = MediaMetadataRetriever()
            try {
                val source = PlaybackMediaDataSource(context, sourceUrl, requestHeaders, com.nuvio.app.core.network.MediaPriority.PREVIEW)
                active.set(source)
                if (generation.get() != requestGeneration) { source.close(); return@runCatching null }
                retriever.setDataSource(source)
                val sourceFrame = retriever.getFrameAtTime(
                    normalizedPositionMs * 1_000L,
                    MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                ) ?: return@runCatching null
                val scaledFrame = sourceFrame.scaleForSeekPreview()
                if (scaledFrame !== sourceFrame) {
                    sourceFrame.recycle()
                }
                PlayerSeekPreview(
                    positionMs = normalizedPositionMs,
                    image = scaledFrame.asImageBitmap(),
                )
            } finally {
                active.getAndSet(null)?.close()
                retriever.release()
            }
        }.getOrNull()

        if (preview != null && generation.get() == requestGeneration) {
            synchronized(previewCache) {
                previewCache.put(normalizedPositionMs, preview)
            }
        }
        return preview.takeIf { generation.get() == requestGeneration }
    }
}

private fun Bitmap.scaleForSeekPreview(): Bitmap {
    val maxWidth = 320
    val maxHeight = 180
    if (width <= maxWidth && height <= maxHeight) return this

    val scale = minOf(maxWidth.toFloat() / width, maxHeight.toFloat() / height)
    return Bitmap.createScaledBitmap(
        this,
        (width * scale).toInt().coerceAtLeast(1),
        (height * scale).toInt().coerceAtLeast(1),
        true,
    )
}
