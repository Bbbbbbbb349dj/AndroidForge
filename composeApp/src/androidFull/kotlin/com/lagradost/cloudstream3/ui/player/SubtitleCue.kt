package com.lagradost.cloudstream3.ui.player

/** CloudStream subtitle timeline model, extracted from SubtitleOffsetItemAdapter.kt. */
data class SubtitleCue(val startTimeMs: Long, val durationMs: Long, val text: List<String>) {
    val endTimeMs = startTimeMs + durationMs
}
