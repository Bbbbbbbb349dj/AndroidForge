package com.nuvio.app.features.player

import kotlin.time.Clock

internal actual object PlayerWallClock {
    actual fun snapshotForRemaining(remainingMs: Long): PlayerWallClockSnapshot =
        playbackWallClockSnapshot(Clock.System.now().toEpochMilliseconds(), remainingMs)
}
