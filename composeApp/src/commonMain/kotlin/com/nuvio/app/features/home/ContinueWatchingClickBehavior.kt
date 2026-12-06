package com.nuvio.app.features.home

import com.nuvio.app.features.watchprogress.ContinueWatchingClickAction
import com.nuvio.app.features.watchprogress.ContinueWatchingItem
import com.nuvio.app.features.watchprogress.WatchProgressClock
import com.nuvio.app.features.watchprogress.parseReleaseDateToEpochMs

internal fun ContinueWatchingItem.isUpcoming(nowEpochMs: Long = WatchProgressClock.nowEpochMs()): Boolean =
    isNextUp && parseReleaseDateToEpochMs(released)
        ?.let { releaseEpochMs -> releaseEpochMs > nowEpochMs } == true

internal fun ContinueWatchingClickAction.opensDetails(
    item: ContinueWatchingItem,
    nowEpochMs: Long = WatchProgressClock.nowEpochMs(),
): Boolean = when (this) {
    ContinueWatchingClickAction.STREAM -> false
    ContinueWatchingClickAction.DETAILS -> true
    ContinueWatchingClickAction.DETAILS_FOR_UPCOMING -> item.isUpcoming(nowEpochMs)
}
