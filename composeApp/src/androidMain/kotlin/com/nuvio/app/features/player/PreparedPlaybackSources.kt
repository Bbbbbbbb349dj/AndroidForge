package com.nuvio.app.features.player

import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** Session-owned originals supply embedded subtitles/chapters alongside prepared primary A/V. */
internal object PreparedPlaybackSources {
    data class Original(val uri: String, val ownedInput: File?)
    private val originals = ConcurrentHashMap<String, Original>()
    fun register(prepared: String, original: String, ownedInput: File?) { originals[prepared] = Original(original, ownedInput) }
    fun original(prepared: String): Original? = originals[prepared]
    fun remove(prepared: String): Original? = originals.remove(prepared)
}
