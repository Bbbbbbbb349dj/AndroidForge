package com.nuvio.app.features.downloads

/** Monotonic-clock network progress guard. Normal slow downloads are not subject to a total-time limit. */
internal class DownloadProgressWindow(
    startedAtMs: Long,
    private val windowMs: Long = 180_000L,
    private val minimumBytes: Long = 64L * 1024L,
) {
    private var windowStart = startedAtMs
    private var bytesInWindow = 0L

    /** Call after a network read; socket read/connect timeouts cover reads that never return. */
    fun isStalled(bytes: Long, nowMs: Long): Boolean {
        bytesInWindow += bytes.coerceAtLeast(0L)
        if (nowMs - windowStart >= windowMs && bytesInWindow < minimumBytes) return true
        if (bytesInWindow >= minimumBytes) {
            windowStart = nowMs
            bytesInWindow = 0L
        }
        return false
    }
}
