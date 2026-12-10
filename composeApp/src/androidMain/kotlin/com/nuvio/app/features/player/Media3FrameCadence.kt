package com.nuvio.app.features.player

/**
 * Sustained low decoder output, not UI refresh rate. Reset across pause, seek,
 * unknown format, speed change and counter reset. Two independent four-second
 * windows must each deliver less than 35% of the expected video frames.
 */
internal class Media3FrameCadence {
    private var startedAt: Long? = null
    private var startPosition = 0L
    private var lastTime = 0L
    private var lastPosition = 0L
    private var startRendered = 0L
    private var lastRendered = 0L
    private var lastFps = 0f
    private var lastSpeed = 0f
    private var slowWindows = 0

    fun observe(nowMs: Long, positionMs: Long, rendered: Long,
        expectedFps: Float, speed: Float, active: Boolean): Boolean {
        if (!active || !expectedFps.isFinite() || expectedFps < 10f ||
            !speed.isFinite() || speed <= 0f) {
            startedAt = null
            slowWindows = 0
            return false
        }
        val elapsedTick = nowMs - lastTime
        val mediaTick = positionMs - lastPosition
        val reset = startedAt == null || rendered < lastRendered ||
            elapsedTick !in 0..2_000L || mediaTick < 0 ||
            mediaTick > elapsedTick * speed + 1_000 ||
            expectedFps != lastFps || speed != lastSpeed
        lastTime = nowMs
        lastPosition = positionMs
        lastRendered = rendered
        lastFps = expectedFps
        lastSpeed = speed
        if (reset) {
            startedAt = nowMs
            startPosition = positionMs
            startRendered = rendered
            slowWindows = 0
            return false
        }
        val elapsed = nowMs - (startedAt ?: nowMs)
        if (elapsed < 4_000L) return false
        val mediaAdvance = positionMs - startPosition
        val expected = expectedFps * mediaAdvance / 1000.0
        val actual = rendered - startRendered
        val slow = mediaAdvance >= elapsed * speed * .65f &&
            expected >= 20 && actual < expected * .35
        slowWindows = if (slow) slowWindows + 1 else 0
        startedAt = nowMs
        startPosition = positionMs
        startRendered = rendered
        return slowWindows >= 2
    }
}
