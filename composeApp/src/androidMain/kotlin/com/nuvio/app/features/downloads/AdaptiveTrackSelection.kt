package com.nuvio.app.features.downloads

import androidx.media3.common.C
import androidx.media3.common.Format
import com.nuvio.app.features.player.normalizeLanguageCode

/** Stable manifest-order tie break. An explicit track or height must never silently downgrade. */
internal fun <T> DownloadItem.selectAdaptiveVideo(candidates: List<T>, format: (T) -> Format): T {
    val target = selectedVideoHeight?.takeIf { it > 0 } ?: batchQualityHeight(recoveryFilters.quality)
        ?: batchQualityHeight(sourceRefreshPreference?.quality)
    val allowed = candidates.filter {
        val track = format(it)
        track.drmInitData == null && (track.roleFlags and C.ROLE_FLAG_TRICK_PLAY) == 0 &&
            (selectedVideoRepresentation == null || selectedVideoRepresentation == track.id) &&
            (target == null || track.height == target || (selectedVideoHeight == null &&
                recoveryFilters.allowHigherQuality && track.height > target))
    }
    return allowed.maxWithOrNull(compareBy<T>(
        { if (target != null && format(it).height == target) 1 else 0 },
        { format(it).height }, { format(it).width }, { format(it).bitrate }
    )) ?: throw DownloadResumeException("No clear video track matches the selected quality")
}

internal fun <T> DownloadItem.selectAdaptiveAudio(candidates: List<T>, format: (T) -> Format): T? {
    if (candidates.isEmpty()) return null // audio may be in the video container, checked after export
    fun language(value: String?): String? = value?.trim()?.takeIf { it.isNotEmpty() && it !in listOf("?", "multi", "und") }
        ?.let { normalizeLanguageCode(it) ?: it.substringBefore('-').lowercase() }
    val requested = language(selectedAudioLanguage ?: recoveryFilters.languageCode)
    return candidates.filter { candidate ->
        val track = format(candidate)
        track.drmInitData == null && (requested == null || language(track.language) == requested)
    }.maxWithOrNull(compareBy<T>(
        { format(it).selectionFlags and C.SELECTION_FLAG_DEFAULT != 0 },
        { format(it).roleFlags and C.ROLE_FLAG_MAIN != 0 },
        { format(it).bitrate }
    )) ?: throw DownloadResumeException("No clear audio track matches the requested language")
}
