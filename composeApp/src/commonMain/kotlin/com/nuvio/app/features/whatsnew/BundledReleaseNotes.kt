package com.nuvio.app.features.whatsnew

/** Shipped with the APK: About → What's New also works before publication and offline. */
internal object BundledReleaseNotes {
    val v121 = WhatsNewRelease(
        version = "1.21",
        title = "Nuvio Enhanced 1.21 — Search, playback & your watching space",
        publishedAt = null,
        releaseUrl = "https://github.com/Bbbbbbbb349dj/AndroidForge/releases/tag/nuvio-enhanced-v1.21-apk",
        notes = listOf(
            WhatsNewNote(WhatsNewNoteCategory.FIXES, "Removed the eye overlay from poster artwork without changing watched history or Library categories.", null),
            WhatsNewNote(WhatsNewNoteCategory.FIXES, "Removed the Movie/Series chip and its spacing from text search. Results no longer inherit Discover's last selected content type.", null),
            WhatsNewNote(WhatsNewNoteCategory.FIXES, "Search includes every installed, enabled add-on catalog declaring search support, including legacy extraSupported manifests. CloudStream remains separately opt-in.", null),
            WhatsNewNote(WhatsNewNoteCategory.FEATURES, "Added a More like this player action so movie recommendations can be opened at any time, not only near the credits. Existing end-of-movie recommendations remain.", null),
            WhatsNewNote(WhatsNewNoteCategory.FIXES, "Movie recommendations fall back to TMDB when the configured tracking provider has no results. Empty results are explained rather than hidden.", null),
            WhatsNewNote(WhatsNewNoteCategory.FIXES, "The player Back button now minimizes when Mini Player is enabled. The minimize action no longer depends on a second hidden PiP preference, and disabling Mini Player dismisses its hosted video.", null),
            WhatsNewNote(WhatsNewNoteCategory.FEATURES, "Added a visible Night Mode audio-compression control for both player layouts, with Android 9+ ExoPlayer dynamic-range compression and the existing MPV compressor. Unsupported devices are indicated.", null),
            WhatsNewNote(WhatsNewNoteCategory.FIXES, "Restored Glass Backgrounds on Controls to the main Playback settings page. Turning it off also stops unnecessary video-frame capture.", null),
            WhatsNewNote(WhatsNewNoteCategory.FIXES, "Removed the Buy Me a Coffee card and its unused implementation from Settings.", null),
            WhatsNewNote(WhatsNewNoteCategory.PERFORMANCE, "HLS playback starts immediately instead of waiting for quality inspection. Background inspection is time-bounded and no longer restarts an already playing master playlist.", null),
            WhatsNewNote(WhatsNewNoteCategory.PERFORMANCE, "Reduced default startup buffering while retaining explicit custom buffer values and separate rebuffer protection. Provider throughput still determines sustained playback speed.", null),
            WhatsNewNote(WhatsNewNoteCategory.PERFORMANCE, "HLS downloads fetch up to four segments concurrently, write and decrypt them in playlist order, validate byte ranges, cancel in-flight requests, and checkpoint completed batches. Segment memory is bounded.", null),
            WhatsNewNote(WhatsNewNoteCategory.FEATURES, "Subtitles now have an always-accessible Fetch / refresh action plus All, SDH/CC, Forced and SRT filters. Provider flags and release labels are retained.", null),
            WhatsNewNote(WhatsNewNoteCategory.FIXES, "Downloaded videos can request additional subtitles even when local subtitles already exist. A selected online result is saved once beside the download for later offline playback.", null),
            WhatsNewNote(WhatsNewNoteCategory.FEATURES, "Redesigned the personal profile as a responsive watching dashboard with live collection counts, seven-day activity, watch time, taste analysis, edit/switch actions and useful empty states. No invented profile statistics.", null),
            WhatsNewNote(WhatsNewNoteCategory.FIXES, "Update and release history now use this fork rather than the unavailable upstream. These release notes are bundled for offline access.", null),
            WhatsNewNote(WhatsNewNoteCategory.OTHER, "Retained v1.20 Downloads navigation, Unlimited concurrency, rating-map positioning, CloudStream integration, local media and Library category persistence.", null),
            WhatsNewNote(WhatsNewNoteCategory.OTHER, "Provider-dependent limits: SDH/forced subtitles cannot be created when providers do not supply them. Subtitle fetch needs installed subtitle add-ons and internet access; truly unidentified local files need recognizable title metadata.", null),
        ),
    )

    val v122 = WhatsNewRelease(
        version = "1.22",
        title = "Nuvio Enhanced 1.22 — Extensions & first-frame playback",
        publishedAt = null,
        releaseUrl = "https://github.com/Bbbbbbbb349dj/AndroidForge/releases/tag/nuvio-enhanced-v1.22-apk",
        notes = listOf(
            WhatsNewNote(WhatsNewNoteCategory.FEATURES, "CloudStream now opens a repository-first extension browser with repository icons, installed counts, descriptions, search, add/remove and a repository extension page.", null),
            WhatsNewNote(WhatsNewNoteCategory.FEATURES, "Added Movie, Series, Anime, Cartoon and Asian Drama filters, language selection, compact extension download/update rows and live Downloaded/Disabled/Not downloaded totals. Existing provider settings, pinning, bulk actions and compatibility tools remain under Advanced management or the extension details sheet.", null),
            WhatsNewNote(WhatsNewNoteCategory.PERFORMANCE, "ExoPlayer no longer waits to accumulate an extra startup buffer when using default buffers. It starts when a decodable frame is available; explicit custom buffers and separate recovery/read-ahead protection remain.", null),
            WhatsNewNote(WhatsNewNoteCategory.PERFORMANCE, "MPV skips initial cache-fill pausing while retaining normal read-ahead and rebuffer protection. HLS quality inspection now waits until playback is running instead of competing for the connection at startup.", null),
            WhatsNewNote(WhatsNewNoteCategory.FIXES, "Subtitle catalog changes no longer recreate the ExoPlayer media item and trigger another prepare/rebuffer cycle. Subtitle selection continues through the existing subtitle controller.", null),
            WhatsNewNote(WhatsNewNoteCategory.OTHER, "The release gate now checks APK alignment and installs the exact signed APK on Android 16 before publication. Provider response time, media layout, decoding and connection speed can still cause loading; zero latency or uninterrupted streaming is not guaranteed.", null),
        ),
    )

    val v123 = WhatsNewRelease(
        version = "1.23",
        title = "Nuvio Enhanced 1.23 — Player stability & built-in VLC",
        publishedAt = null,
        releaseUrl = "https://github.com/Bbbbbbbb349dj/AndroidForge/releases/tag/nuvio-enhanced-v1.23-apk",
        notes = listOf(
            WhatsNewNote(WhatsNewNoteCategory.PERFORMANCE, "Removed decoded-video frame copying and live refraction from player controls. Restored bounded startup caching instead of zero-buffer startup. These changes target responsiveness; they are not a promise that every provider stream will be smooth.", null),
            WhatsNewNote(WhatsNewNoteCategory.FEATURES, "Built-in VideoLAN VLC engine is selectable in Playback settings. The engine switch cycles ExoPlayer, MPV and VLC. Protected-header and split-audio sources use ExoPlayer with an explanation. VLC does not support this app's Night Mode audio effect.", null),
            WhatsNewNote(WhatsNewNoteCategory.FEATURES, "Night Mode and recommendations now live in the bottom controls. Recommendations open a bottom sheet with posters, ratings, genres and provider descriptions instead of a side list. End-of-movie recommendations use a compact bottom prompt.", null),
            WhatsNewNote(WhatsNewNoteCategory.FIXES, "Glass off now uses opaque theme-colored control surfaces with separating borders and matching text. Center transport no longer shifts with title/control measurements.", null),
            WhatsNewNote(WhatsNewNoteCategory.OTHER, "Preserved Downloads, unlimited downloads, Library categories, profile insights, search customization, subtitle caching and the repository-first extension browser.", null),
        ),
    )

    val v124 = WhatsNewRelease(
        version = "1.24",
        title = "Nuvio Enhanced 1.24 — Cleaner player & profile",
        publishedAt = null,
        releaseUrl = "https://github.com/Bbbbbbbb349dj/AndroidForge/releases/tag/nuvio-enhanced-v1.24-apk",
        notes = listOf(
            WhatsNewNote(WhatsNewNoteCategory.FEATURES, "Removed the oversized player deck and nested action capsules. Legacy and modern controls share a compact bottom action row, with Night and Discover integrated rather than stacked underneath. The legacy seekbar is now a thin line with subtle chapter ticks.", null),
            WhatsNewNote(WhatsNewNoteCategory.FEATURES, "Profile now uses a compact identity header, paired viewing/activity summary, a navigable collection list and readable genre bars instead of giant greeting/stat cards and a dominant donut chart. Existing real-data calculations, collection sheets, profile actions and refresh remain.", null),
            WhatsNewNote(WhatsNewNoteCategory.OTHER, "Preserved built-in VLC, opaque themed control backings when glass is off, recommendations with posters/descriptions, and earlier customizations. Build-only delivery: no runtime or device-performance acceptance is claimed.", null),
        ),
    )

    private val v125 = WhatsNewRelease(
        version = "1.25",
        title = "Nuvio Enhanced 1.25 — Player & download integrity",
        publishedAt = null,
        releaseUrl = "https://github.com/Bbbbbbbb349dj/AndroidForge/releases/tag/nuvio-enhanced-v1.25-apk",
        notes = listOf(
            WhatsNewNote(WhatsNewNoteCategory.FEATURES, "Centered player controls, clearer seeking, independent player control themes with Custom color/HEX input, optional chapter button and opt-in Picture in Picture (off by default). Existing Glass Background is preserved.", null),
            WhatsNewNote(WhatsNewNoteCategory.OTHER, "Correct movie/episode download targets, reject incomplete HLS playlists and stale checkpoints, verify final byte counts and safely restart unverifiable partial files. Unlimited downloads remain available with bounded segment buffers.", null),
        ),
    )

    private val v126 = WhatsNewRelease(
        version = "1.26",
        title = "Nuvio Enhanced 1.26 — Reliability repair",
        publishedAt = null,
        releaseUrl = "https://github.com/Bbbbbbbb349dj/AndroidForge/releases/tag/nuvio-enhanced-v1.26-apk",
        notes = listOf(
            WhatsNewNote(WhatsNewNoteCategory.FIXES, "Source fallback respects your opt-in and manual selection. Codec recovery tries the playback engine before another source. CloudStream headers and signed links are preserved.", null),
            WhatsNewNote(WhatsNewNoteCategory.FEATURES, "Centered Sources, Audio and Quality controls with a three-dot menu for extras, original Nuvio seekbar and a saved top-left/top-right back-arrow option.", null),
            WhatsNewNote(WhatsNewNoteCategory.FIXES, "Enhanced Settings opens on All with visible wrapping categories. Restored tablet categories and About entries are repaired.", null),
            WhatsNewNote(WhatsNewNoteCategory.FIXES, "Repeated movie/episode download taps preserve progress and completed files. Resumed downloads ignore stale callbacks, missing Android jobs are rescheduled and batch preparation shows useful feedback.", null),
            WhatsNewNote(WhatsNewNoteCategory.FIXES, "Library sync ignores old replayed events; Home avoids redundant catalog fetches; external subtitle forwarding uses unique bounded cache files.", null),
            WhatsNewNote(WhatsNewNoteCategory.OTHER, "Existing Glass Background, player themes, VLC/MPV/Exo, Downloads Unlimited, profiles and extension support are retained. Live providers and physical-device playback still need acceptance testing.", null),
        ),
    )

    private val v129 = WhatsNewRelease(
        version = "1.29",
        title = "Nuvio Enhanced 1.29 — Modern interface",
        publishedAt = null,
        releaseUrl = "https://github.com/Bbbbbbbb349dj/AndroidForge/actions/workflows/build-nuvio-enhanced.yml",
        notes = listOf(
            WhatsNewNote(WhatsNewNoteCategory.FEATURES, "Modern presentation now extends to detail cast/reviews/trailers/episodes, library/server insights, profiles/PIN, collections, Live TV guides, extensions and custom settings dialogs. Settings → Appearance → Interface Style retains Original UI and Restore Original UI.", null),
            WhatsNewNote(WhatsNewNoteCategory.PERFORMANCE, "Anime processing no longer forces 4K. ExoPlayer and embedded CloudStream use conservative screen/device budgets and dropped-frame backoff. This is not a guarantee of lag-free playback.", null),
            WhatsNewNote(WhatsNewNoteCategory.FIXES, "Resize actions are no longer overwritten by a stale settings collection. The Quality control shows decoded playback dimensions, not a recommended or requested ceiling.", null),
            WhatsNewNote(WhatsNewNoteCategory.OTHER, "Build-only packaging requested after the UI implementation follow-up. No further tests or device verification were run. Earlier host subtitle-related failures remain unresolved; playback/account/provider behavior is not certified.", null),
        ),
    )

    fun merge(content: WhatsNewContent?, currentVersion: String): WhatsNewContent {
        val releases = listOf(v129, v126, v125, v124, v123, v122, v121) + content?.snapshot?.releases.orEmpty()
        return WhatsNewContent(
            snapshot = WhatsNewSnapshotBuilder.build(releases, currentVersion),
            fromCache = content?.fromCache ?: true,
            isStale = content?.isStale ?: false,
            fetchedAtMillis = content?.fetchedAtMillis ?: 0L,
        )
    }
}
