package com.nuvio.app.features.player

/** Persisted action visibility and order shared by modern, legacy and fold bottom rows.
 * Overflow is a fixed three-dot menu; the action row never scrolls.
 */
enum class PlayerToolbarButton(val storageId: String) {
    WATCH_PARTY("watch_party"),
    PICTURE_IN_PICTURE("picture_in_picture"),
    QUALITY("quality"),
    SUBTITLES("subtitles"),
    AUDIO("audio"),
    NEXT_EPISODE("next_episode"),
    SPEED("speed"),
    RESIZE("resize"),
    CHAPTERS("chapters"),
    SWITCH_ENGINE("switch_engine"),
    SHUFFLE("shuffle"),
    ORIENTATION("orientation"),
    CAST("cast"),
    SOURCES("sources"),
    EPISODES("episodes"),
    RATE("rate"),
    EXTERNAL_PLAYER("external_player"),
    PLAYBACK_INFO("playback_info"),
    VIDEO_SETTINGS("video_settings"),
    SUBMIT_INTRO("submit_intro"),
    ;

    companion object {
        fun fromStorageId(value: String): PlayerToolbarButton? =
            entries.firstOrNull { it.storageId == value }
    }
}

data class PlayerToolbarEntry(
    val button: PlayerToolbarButton,
    val visible: Boolean,
)

data class PlayerToolbarLayout(val entries: List<PlayerToolbarEntry>) {
    val visibleButtons: List<PlayerToolbarButton>
        get() = entries.filter { it.visible }.map { it.button }

    val hiddenButtons: List<PlayerToolbarButton>
        get() = entries.filterNot { it.visible }.map { it.button }

    fun withVisibility(button: PlayerToolbarButton, visible: Boolean): PlayerToolbarLayout =
        PlayerToolbarLayout(entries.map { if (it.button == button) it.copy(visible = visible) else it })

    fun moved(fromIndex: Int, toIndex: Int): PlayerToolbarLayout {
        if (fromIndex !in entries.indices || toIndex !in entries.indices || fromIndex == toIndex) return this
        val updated = entries.toMutableList()
        updated.add(toIndex, updated.removeAt(fromIndex))
        return PlayerToolbarLayout(updated)
    }

    fun encode(): String = entries.joinToString(",") { entry ->
        "${entry.button.storageId}:${if (entry.visible) "v" else "h"}"
    }

    companion object {
        private val DefaultPrimaryButtons = listOf(PlayerToolbarButton.SOURCES, PlayerToolbarButton.AUDIO, PlayerToolbarButton.QUALITY)
        val Default = PlayerToolbarLayout(
            DefaultPrimaryButtons.map { PlayerToolbarEntry(it, visible = true) } +
                PlayerToolbarButton.entries.filterNot { it in DefaultPrimaryButtons }
                    .map { PlayerToolbarEntry(it, visible = false) },
        )

        fun decode(value: String?): PlayerToolbarLayout {
            if (value.isNullOrBlank()) return Default
            val parsed = value.split(',').mapNotNull { token ->
                val button = PlayerToolbarButton.fromStorageId(token.substringBefore(':').trim())
                    ?: return@mapNotNull null
                PlayerToolbarEntry(button, visible = token.substringAfter(':', "v").trim() != "h")
            }.distinctBy { it.button }
            val missing = Default.entries.filter { default -> parsed.none { it.button == default.button } }
            return PlayerToolbarLayout(parsed + missing)
        }
    }
}

/** Count only full-size buttons, reserving the 48dp overflow target. */
internal fun playerRowCapacity(widthDp: Float): Int =
    ((widthDp.coerceIn(0f, 640f) - 48f) / 76f).toInt().coerceAtLeast(0)
