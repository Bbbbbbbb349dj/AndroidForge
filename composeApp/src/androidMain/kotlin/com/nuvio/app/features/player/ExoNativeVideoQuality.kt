@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package com.nuvio.app.features.player

import androidx.media3.common.C
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.exoplayer.ExoPlayer

internal fun Tracks.nativeVideoQualities(): List<PlayerVideoQuality> = buildList {
    groups.forEachIndexed { groupIndex, group ->
        if (group.type == C.TRACK_TYPE_VIDEO) {
            for (index in 0 until group.length) {
                if (!group.isTrackSupported(index)) continue
                val format = group.getTrackFormat(index)
                add(PlayerVideoQuality(
                    id = "$groupIndex:$index:${group.mediaTrackGroup.id}:${format.id.orEmpty()}",
                    width = format.width.takeIf { it > 0 },
                    height = format.height.takeIf { it > 0 },
                    codec = format.codecs ?: format.sampleMimeType.orEmpty(),
                    bandwidth = format.bitrate.takeIf { it > 0 }?.toLong(),
                ))
            }
        }
    }
}

/** A real track override on the prepared master: no playlist rewrite, source restart or lost position. */
internal fun ExoPlayer.selectNativeVideoQuality(id: String?): Boolean {
    val builder = trackSelectionParameters.buildUpon().clearOverridesOfType(C.TRACK_TYPE_VIDEO)
    if (id != null) {
        val quality = currentTracks.nativeVideoQualities().firstOrNull { it.id == id } ?: return false
        val groupIndex = quality.id.substringBefore(':').toIntOrNull() ?: return false
        val index = quality.id.substringAfter(':').substringBefore(':').toIntOrNull() ?: return false
        val group = currentTracks.groups.getOrNull(groupIndex) ?: return false
        // Remove the startup/low-buffer budget before locking a supported representation.
        builder.setMaxVideoSize(Int.MAX_VALUE, Int.MAX_VALUE)
            .setMaxVideoBitrate(Int.MAX_VALUE)
            .setMaxVideoFrameRate(Int.MAX_VALUE)
            .setViewportSize(Int.MAX_VALUE, Int.MAX_VALUE, true)
        builder.setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, listOf(index)))
    }
    trackSelectionParameters = builder.setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, false).build()
    return true
}
