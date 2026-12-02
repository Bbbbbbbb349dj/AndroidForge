package com.nuvio.app.features.player

/** A video session must preroll a real frame on its current surface before advancing the clock.
 * READY alone also describes audio-only playback. No sleeps or timestamp rewriting are used.
 * Media3 renders the first frame while paused, then owns A/V clock synchronization.
 */
internal class CloudStreamVideoGate {
    var surfaceAttached = false
    var ready = false
    var frameRendered = false
    var failed = false
    var wantsPlayback = false
    var foreground = true
    val canPlay: Boolean
        get() = wantsPlayback && foreground && surfaceAttached && ready && frameRendered && !failed
    val opening: Boolean get() = !frameRendered && !failed
    fun invalidateFrame() { frameRendered = false }
    fun resetPlayer() {
        ready = false
        frameRendered = false
        failed = false
    }
}
