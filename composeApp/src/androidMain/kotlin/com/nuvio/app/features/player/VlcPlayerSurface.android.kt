package com.nuvio.app.features.player

import com.nuvio.app.core.diagnostics.Observability

import android.app.Activity
import android.app.PictureInPictureParams
import android.content.Context
import android.content.ContextWrapper
import android.content.res.AssetFileDescriptor
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.util.Rational
import androidx.compose.runtime.*
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.text.AnnotatedString
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CancellationException
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.nuvio.app.core.logging.InAppLogger
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import org.json.JSONObject
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.interfaces.IMedia
import org.videolan.libvlc.util.VLCVideoLayout

/** Embedded VideoLAN engine. Native output goes straight to SurfaceView, not through bitmaps/GL effects. */
@Composable
internal fun VlcPlayerSurface(
    sourceUrl: String, sourceAudioUrl: String?, headers: Map<String, String>,
    modifier: Modifier, playWhenReady: Boolean, initialPositionMs: Long?,
    initialPositionRequestKey: String?, resizeMode: PlayerResizeMode,
    onInitialPositionHandled: (String, Boolean) -> Unit,
    onControllerReady: (PlayerEngineController) -> Unit,
    onSnapshot: (PlayerPlaybackSnapshot) -> Unit, onError: (String?) -> Unit,
) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val error by rememberUpdatedState(onError)
    val handled by rememberUpdatedState(onInitialPositionHandled)
    val localSource = isLocalPlaybackUri(sourceUrl)
    val session = remember(sourceUrl, sourceAudioUrl, headers, initialPositionRequestKey.takeUnless { localSource }) {
        runCatching {
            VlcPlaybackSession(context, sourceUrl, sourceAudioUrl, headers, initialPositionMs ?: 0L,
                initialPositionRequestKey, { key, success -> handled(key, success) }, { error(it) })
        }
    }
    val player = session.getOrNull()
    if (player == null) {
        LaunchedEffect(session) { error("VLC decoder engine could not initialize: ${session.exceptionOrNull()?.javaClass?.simpleName}") }
        return
    }
    // Restore VideoLAN's original native layout and helper. Each source owns its own view.
    key(player) {
        Box(modifier) {
            AndroidView(modifier = Modifier.fillMaxSize(), factory = { VLCVideoLayout(it).also(player::attach) },
                update = { player.setResizeMode(resizeMode) })
            if (player.supportsLiveExternalSubtitleStyling) {
                StyledSubtitleOverlay(player.liveSubtitleCues, player.liveSubtitleStyle,
                    videoResizeMode = resizeMode, videoAspectRatio = player.subtitleAspect)
            }
        }
    }
    LaunchedEffect(player, initialPositionRequestKey) {
        if (localSource) player.updateLocalResume(initialPositionRequestKey, initialPositionMs)
    }
    LaunchedEffect(player, playWhenReady) { if (playWhenReady) player.play() else player.pause() }
    LaunchedEffect(player) {
        while (isActive && !player.closed) {
            player.updateLiveSubtitleCues()
            delay(if (player.supportsLiveExternalSubtitleStyling) 40L else 250L)
        }
    }
    LaunchedEffect(player) {
        onControllerReady(player)
        while (isActive && !player.closed) {
            onSnapshot(player.snapshot())
            delay(250)
        }
    }
    DisposableEffect(player, owner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> player.foreground(true)
                Lifecycle.Event.ON_STOP -> if (context.vlcActivity()?.isInPictureInPictureMode != true) player.foreground(false)
                else -> Unit
            }
        }
        owner.lifecycle.addObserver(observer)
        PlayerPictureInPictureManager.registerPausePlaybackCallback(player::pause)
        onDispose { owner.lifecycle.removeObserver(observer); PlayerPictureInPictureManager.registerPausePlaybackCallback(null) }
    }
    DisposableEffect(player) { onDispose { player.releaseForExit() } }
}

private tailrec fun Context.vlcActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.vlcActivity()
    else -> null
}

private class VlcPlaybackSession(
    private val context: Context, private val source: String, private val audioSource: String?,
    private val headers: Map<String, String>, private var initialPosition: Long,
    private var requestKey: String?, private val initialHandled: (String, Boolean) -> Unit,
    private val error: (String?) -> Unit,
) : PlayerEngineController {
    private var nativeSubtitleStyle = run {
        PlayerSettingsRepository.ensureLoaded()
        PlayerSettingsRepository.uiState.value.subtitleStyle
    }
    private fun baseOptions(style: SubtitleStyleState): ArrayList<String> {
        val margin = (style.subtitleBottomMarginDp.coerceIn(0, 96) * context.resources.displayMetrics.density).toInt()
        return arrayListOf("--no-video-title-show", "--no-osd", "--stats", "--sub-margin=$margin")
    }
    // LibVLC 3 text renderer options are instance scoped. Prepare a new instance only on explicit Apply.
    private fun makeLib(style: SubtitleStyleState): LibVLC {
        val scale = (16.0 * 24.0 / style.fontSizeSp.coerceAtLeast(1)).toInt().coerceIn(4, 64)
        fun rgb(color: androidx.compose.ui.graphics.Color) = color.toArgb() and 0xffffff
        fun opacity(color: androidx.compose.ui.graphics.Color) = (color.alpha * 255).toInt().coerceIn(0, 255)
        val options = baseOptions(style)
        when (style.appearance.fontId) {
            "sans" -> options.add("--freetype-font=sans-serif")
            "serif" -> options.add("--freetype-font=serif")
            "mono" -> options.add("--freetype-font=monospace")
        }
        options.add("--freetype-rel-fontsize=$scale")
        if (style.bold) options.add("--freetype-bold")
        options.add("--freetype-color=${rgb(style.textColor)}")
        options.add("--freetype-opacity=${opacity(style.textColor)}")
        options.add("--freetype-background-color=${rgb(style.backgroundColor)}")
        options.add("--freetype-background-opacity=${opacity(style.backgroundColor)}")
        options.add("--freetype-outline-color=${rgb(style.outlineColor)}")
        options.add("--freetype-outline-opacity=${if (style.outlineEnabled) opacity(style.outlineColor) else 0}")
        options.add("--freetype-outline-thickness=${style.outlineWidth.coerceIn(0, 50)}")
        options.add("--freetype-shadow-opacity=${if (style.appearance.shadowEnabled) style.appearance.shadowOpacity * 255 / 100 else 0}")
        return LibVLC(context.applicationContext, options)
    }
    private var lib = try { makeLib(nativeSubtitleStyle) } catch (failure: RuntimeException) {
        InAppLogger.info("Player/VLC", "Native subtitle options unavailable; using safe defaults")
        LibVLC(context.applicationContext, baseOptions(nativeSubtitleStyle))
    }
    private var player = MediaPlayer(lib)
    private val progress = PlaybackStartupProgress(playbackSessionIds.incrementAndGet(), SystemClock::elapsedRealtime)
    private var media: Media? = null
    private val descriptors = mutableListOf<AssetFileDescriptor>()
    private var view: VLCVideoLayout? = null
    var closed = false; private set
    private var started = false
    private var foreground = true
    private var desiredPlay = true
    private var opening = true
    private var buffering = true
    private var ended = false
    private var failed = false
    private var softwareRetry = false
    private val local = isLocalPlaybackUri(source)
    private var displayed = false
    private var previousPictures = 0
    private var stalledSince = 0L
    private var seekPending = initialPosition.coerceAtLeast(0L)
    private var initialNotified = false
    private var lastResize: PlayerResizeMode? = null
    private var speed = 1f
    private var volume = 1f
    private var muted = false
    private var audioId: Int? = null
    private var subtitleId: Int? = null
    private var subtitleUri: String? = null
    private val subtitleScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var subtitleLoad: Job? = null
    private var subtitleTimeline: List<SubtitleSyncCue> = emptyList()
    private var subtitlePrefixEnd = LongArray(0)
    private var liveSidecar by mutableStateOf(false)
    override val supportsLiveExternalSubtitleStyling: Boolean get() = liveSidecar
    var subtitleAspect by mutableStateOf(0f)
    private var validFrom = -1L
    private var validUntil = -1L
    private var filteredSdh = false
    var liveSubtitleCues by mutableStateOf(StyledSubtitleCues())
        private set
    var liveSubtitleStyle by mutableStateOf(nativeSubtitleStyle)
        private set
    private fun clearLiveSidecar() {
        subtitleLoad?.cancel(); subtitleLoad = null
        validUntil = -1L
        liveSidecar = false; subtitleTimeline = emptyList(); subtitlePrefixEnd = LongArray(0)
        liveSubtitleCues = StyledSubtitleCues()
    }
    fun updateLiveSubtitleCues() {
        if (!liveSidecar || closed) return
        val at = player.time - subtitleDelay / 1000L
        if (opening || ended || failed || at < 0L) { validUntil = -1L; liveSubtitleCues = StyledSubtitleCues(); return }
        if (player.spuTrack >= 0) {
            validUntil = -1L
            liveSubtitleCues = StyledSubtitleCues()
            if (!player.setSpuTrack(-1)) clearLiveSidecar()
            Observability.event("subtitles","vlc-duplicate-prevented")
            return
        }
        if (at >= validFrom && at < validUntil && filteredSdh == liveSubtitleStyle.stripSdh) return
        filteredSdh = liveSubtitleStyle.stripSdh
        validFrom = at
        // Binary search followed by a bounded backward walk; supports overlapping cues and seeks.
        var lo = 0; var hi = subtitleTimeline.size
        while (lo < hi) {
            val mid = (lo + hi) / 2
            if (subtitleTimeline[mid].startTimeMs <= at) lo = mid + 1 else hi = mid
        }
        validUntil = subtitleTimeline.getOrNull(lo)?.startTimeMs ?: Long.MAX_VALUE
        val blocks = mutableListOf<StyledSubtitleBlock>()
        var i = lo - 1
        while (i >= 0 && subtitlePrefixEnd[i] > at) {
            val cue = subtitleTimeline[i--]
            if (cue.endTimeMs <= at) continue
            validUntil = minOf(validUntil,cue.endTimeMs)
            val body = if (liveSubtitleStyle.stripSdh) SubtitleSdhFilter.filter(cue.text).orEmpty() else cue.text
            if (body.isNotBlank()) blocks.add(StyledSubtitleBlock(AnnotatedString(body)))
        }
        val next = styledSubtitleCues(blocks.asReversed())
        if (next != liveSubtitleCues) liveSubtitleCues = next
    }
    private var audioLanguages = emptyList<String>()
    private var subtitleLanguage: String? = null
    private var subtitleDelay = 0L
    private var audioDelay = 0L
    private var lagWindowAt = 0L
    private var lagWindowPictures = 0
    private var lagWindowLost = 0
    private var lagWindowPosition = 0L
    private var seekingUntil = 0L
    private val focus = PlayerAudioFocus(context, { desiredPlay && foreground },
        { if (!closed) player.pause() }, { if (!closed && foreground && desiredPlay) player.play() })
    private val nowPlaying = AndroidPlayerNowPlayingController(context,
        AndroidPlayerNowPlayingController.PlaybackControls(::play, ::pause, ::seekTo, ::seekBy))

    init {
        // PCM output allows VLC/Android to negotiate multichannel downmix rather than require an AVR.
        bindPlayerEvents()
    }

    private fun bindPlayerEvents() {
        player.setAudioDigitalOutputEnabled(false)
        player.setEventListener { event ->
            if (!closed && !failed) when (event.type) {
                MediaPlayer.Event.Opening -> { Observability.event("vlc", "opening"); opening = true; progress.stage(PlaybackStartupStage.READING_MEDIA_HEADER) }
                MediaPlayer.Event.Buffering -> { buffering = event.buffering < 100f; if (buffering) progress.stage(PlaybackStartupStage.BUFFERING) }
                MediaPlayer.Event.Playing -> {
                    val wasOpening = opening
                    opening = false; buffering = false
                    if (wasOpening) {
                        val zoom = requestedZoom
                        appliedManualZoom = 1f
                        applyNativeResize(lastResize ?: PlayerResizeMode.Fit)
                        setVideoZoom(zoom)
                    }
                    progress.tracks(); progress.stage(PlaybackStartupStage.WAITING_FOR_FIRST_FRAME)
                    applySelections()
                    // Local demuxers can announce Playing before the first keyframe or seekability.
                    if (!local || displayed) applyPendingPosition()
                    if (!desiredPlay || !foreground) player.pause()
                    error(null)
                }
                MediaPlayer.Event.ESAdded -> applySelections()
                MediaPlayer.Event.EndReached -> {
                    val stats = media?.stats
                    if (local && !hasOfflinePlaybackEvidence(displayed, stats?.displayedPictures ?: 0,
                            stats?.playedAbuffers ?: 0, player.currentVideoTrack != null ||
                                tracks().any { it is IMedia.VideoTrack })) {
                        Observability.event("vlc", "local-eof-before-output", "WARN")
                        if (softwareRetry) fail("VLC reached the end before rendering this download")
                        else retry()
                    } else {
                        ended = true
                        progress.stage(PlaybackStartupStage.COMPLETED)
                    }
                }
                MediaPlayer.Event.EncounteredError -> {
                    Observability.event("vlc", "player-error", "ERROR", mapOf("softwareRetry" to if (softwareRetry) 1L else 0L))
                    if (!softwareRetry) retry() else fail("VLC decoder failed after hardware/software recovery")
                }
            }
        }
    }

    fun attach(layout: VLCVideoLayout) {
        if (closed) return
        view = layout
        player.attachViews(layout, null, true, false) // SurfaceView + native subtitle surface; no frame copies.
        layout.viewTreeObserver.addOnGlobalLayoutListener(subtitleViewportGuard)
        if (!started) { started = true; open() }
    }

    // VideoHelper shares video layout params with SPU. Correct only the separate subtitle surface
    // after native layout; never scale/replace the hardware video surface.
    private val subtitleViewportGuard = android.view.ViewTreeObserver.OnGlobalLayoutListener {
        val layout = view
        if (!closed && layout != null && layout.width > 0 && layout.height > 0) {
            val surfaces = mutableListOf<android.view.SurfaceView>()
            fun collect(node: android.view.View) {
                if (node is android.view.SurfaceView) surfaces += node
                if (node is android.view.ViewGroup) for (i in 0 until node.childCount) collect(node.getChildAt(i))
            }
            collect(layout)
            val subtitle = surfaces.firstOrNull { surface ->
                runCatching { surface.resources.getResourceEntryName(surface.id).contains("subtitle", true) }.getOrDefault(false)
            } ?: surfaces.getOrNull(1)
            if (subtitle != null) {
                val old = subtitle.layoutParams as? android.widget.FrameLayout.LayoutParams
                val safe = androidSubtitleVisibleRect(layout)
                if (old != null && (old.width > safe.width().toInt() || old.height > safe.height().toInt())) {
                    val parent = subtitle.parent as? android.view.View
                    val w = minOf(safe.width().toInt(), parent?.width ?: layout.width).coerceAtLeast(1)
                    val h = minOf(safe.height().toInt(), parent?.height ?: layout.height).coerceAtLeast(1)
                    val params = android.widget.FrameLayout.LayoutParams(old)
                    params.width = if (old.width > 0) minOf(old.width, w) else w
                    params.height = if (old.height > 0) minOf(old.height, h) else h
                    params.gravity = android.view.Gravity.CENTER
                    subtitle.layoutParams = params
                }
            }
        }
    }

    override fun applySubtitleStyle(style: SubtitleStyleState) {
        liveSubtitleStyle = style
        if (liveSidecar) updateLiveSubtitleCues()
        // Embedded and authored tracks retain native VLC; those settings commit on demand.
    }

    override fun commitSubtitleStyle(style: SubtitleStyleState) {
        if (closed) return
        applySubtitleStyle(style)
        if (liveSidecar || style == nativeSubtitleStyle) return
        val layout = view ?: return
        if (!started || opening || buffering || !player.isSeekable) {
            com.nuvio.app.core.ui.NuvioToastController.show("Apply when seekable playback is ready")
            return
        }
        val replacementLib = runCatching { makeLib(style) }.getOrElse {
            com.nuvio.app.core.ui.NuvioToastController.show("VLC could not apply these subtitle settings")
            return
        }
        val replacementPlayer = runCatching { MediaPlayer(replacementLib) }.getOrElse {
            replacementLib.release()
            com.nuvio.app.core.ui.NuvioToastController.show("VLC could not reload playback")
            return
        }
        val position = player.time.coerceAtLeast(0L)
        audioId = player.audioTrack.takeIf { it >= 0 } ?: audioId
        if (subtitleUri == null) subtitleId = player.spuTrack
        seekPending = position
        seekingUntil = SystemClock.elapsedRealtime() + 5000L
        player.setEventListener(null)
        player.stop()
        player.detachViews()
        player.media = null
        media?.release()
        media = null
        player.release()
        descriptors.forEach { runCatching { it.close() } }
        descriptors.clear()
        lib.release()
        lib = replacementLib
        player = replacementPlayer
        nativeSubtitleStyle = style
        bindPlayerEvents()
        player.attachViews(layout, null, true, false)
        open()
    }

    private fun uri(value: String): Uri = vlcPlaybackUri(value)
    private fun mediaFor(value: String): Media {
        val parsed = uri(value)
        return if (parsed.scheme.equals("content", true)) {
            val descriptor = requireNotNull(context.contentResolver.openAssetFileDescriptor(parsed, "r")) { "Local provider did not return a descriptor" }
            descriptors.add(descriptor)
            val seekable = runCatching {
                android.system.Os.lseek(descriptor.fileDescriptor,descriptor.startOffset,android.system.OsConstants.SEEK_SET)
            }.isSuccess
            Observability.event("vlc","offline-saf-open",metrics=mapOf(
                "seekable" to if(seekable) 1L else 0L, "offset" to descriptor.startOffset))
            // Never discard an asset slice. Keep the owning descriptor until the media is released.
            if (descriptor.startOffset==0L && (descriptor.declaredLength==AssetFileDescriptor.UNKNOWN_LENGTH ||
                    descriptor.declaredLength==descriptor.parcelFileDescriptor.statSize))
                Media(lib,descriptor.fileDescriptor)
            else Media(lib, descriptor)
        } else Media(lib, parsed)
    }
    private fun slaveUri(value: String): Uri {
        val parsed = uri(value)
        if (!parsed.scheme.equals("content", true)) return parsed
        val descriptor = requireNotNull(context.contentResolver.openAssetFileDescriptor(parsed, "r"))
        require(descriptor.startOffset == 0L) { "Offset subtitle providers need a regular sidecar file" }
        descriptors.add(descriptor)
        return Uri.parse("fd://${descriptor.parcelFileDescriptor.fd}")
    }
    fun updateLocalResume(key: String?, position: Long?) {
        if (closed || !local || key == null || key == requestKey || position == null || position <= 0L) return
        requestKey = key
        initialPosition = position
        seekPending = position
        initialNotified = false
    }

    private fun applyPendingPosition() {
        val seekable = player.isSeekable
        if (seekPending > 0L && seekable) {
            val target = validVlcPosition(seekPending, player.length)
            seekPending = 0L
            if (target > 0L) player.setTime(target)
            else Observability.event("vlc", "resume-outside-duration", "WARN")
        }
        if (!initialNotified && (seekable || !local || seekPending == 0L)) {
            initialNotified = true
            requestKey?.let { initialHandled(it, initialPosition > 0 && seekable) }
        }
    }

    private fun open() {
        if (closed) return
        runCatching {
            previousPictures = 0
            displayed = false
            stalledSince = 0L
            failed = false; opening = true; buffering = true; ended = false
            progress.stage(PlaybackStartupStage.READING_MEDIA_HEADER)
            val next = mediaFor(source)
            media = next
            next.setHWDecoderEnabled(!softwareRetry, false) // Respect VideoLAN's compatibility blacklist; do not force a broken codec.
            if (isLocalPlaybackUri(source)) {
                next.addOption(":file-caching=300")
                next.addOption(":no-sub-autodetect-file") // Never scan adjacent providers/network shares.
            } else {
                headers.forEach { (name, value) -> when (name.lowercase()) {
                    "user-agent" -> next.addOption(":http-user-agent=$value")
                    "referer", "referrer" -> next.addOption(":http-referrer=$value")
                    "cookie" -> next.addOption(":http-cookie=$value")
                } }
            }
            audioSource?.let { next.addSlave(IMedia.Slave(IMedia.Slave.Type.Audio, 4, slaveUri(it).toString())) }
            player.media = next
            if (!liveSidecar) subtitleUri?.let { player.addSlave(IMedia.Slave.Type.Subtitle, slaveUri(it), true) }
            focus.request()
            player.play() // Parse/preroll also when paused; Playing callback honors desiredPlay.
            InAppLogger.info("Player/VLC", "Embedded LibVLC ${LibVLC.version()} local=${isLocalPlaybackUri(source)} hardwareAllowed=${!softwareRetry}")
        }.onFailure { fail("VLC could not open media: ${it.javaClass.simpleName}") }
    }
    private fun fail(message: String) {
        if (failed || closed) return
        failed = true
        if (player.isPlaying) player.pause()
        error(message)
    }
    private fun tracks(): List<IMedia.Track> = media?.let { m -> (0 until m.trackCount).mapNotNull(m::getTrack) }.orEmpty()
    private fun applySelections() {
        if (closed) return
        player.setRate(speed)
        player.setVolume(if (muted) 0 else (volume * 100).toInt())
        player.setAudioDelay(audioDelay); player.setSpuDelay(subtitleDelay)
        audioId?.let { player.setAudioTrack(it) } ?: getAudioTracks().firstOrNull { track ->
            audioLanguages.any { languageMatchesPreference(track.language, it) }
        }?.let { player.setAudioTrack(it.index) }
        if (liveSidecar) { player.setSpuTrack(-1); return }
        subtitleId?.let { player.setSpuTrack(it) } ?: subtitleLanguage?.takeIf { subtitleUri == null }?.let { language ->
            if (language.lowercase() in setOf("none", "off", "disabled")) player.setSpuTrack(-1)
            else getSubtitleTracks().firstOrNull { languageMatchesPreference(it.language, language) }?.let { player.setSpuTrack(it.index) }
        }
    }

    private val performance = PlaybackPerformanceWindow("VLC")
    private var lastDiagnosticSample = 0L

    fun snapshot(): PlayerPlaybackSnapshot {
        if (closed) return PlayerPlaybackSnapshot(isLoading = false)
        val at = player.time.coerceAtLeast(0L)
        val duration = player.length.coerceAtLeast(0L)
        val stats = media?.stats
        val all = tracks()
        val video = if (closed) null else player.currentVideoTrack
        if (video != null && video.height>0 && video.width>0) {
            val sar = if(video.sarDen>0 && video.sarNum>0) video.sarNum.toFloat()/video.sarDen else 1f
            val ratio = video.width.toFloat()*sar/video.height
            subtitleAspect = if(video.orientation==IMedia.VideoTrack.Orientation.LeftBottom || video.orientation==IMedia.VideoTrack.Orientation.RightTop) 1f/ratio else ratio
        }
        val audio = all.filterIsInstance<IMedia.AudioTrack>().firstOrNull { it.id == player.audioTrack }
        // Playing/Vout alone are NOT proof of a rendered first frame.
        if (!displayed && (stats?.displayedPictures ?: 0) > 0) {
            displayed = true
            progress.decoder(video = true)
            progress.firstFrame()
            if (local) Observability.event("vlc", "local-first-picture")
        }
        val audioOnly = video == null && all.any { it is IMedia.AudioTrack } &&
            all.none { it is IMedia.VideoTrack } && (stats?.playedAbuffers ?: 0) > 0
        if (!displayed && !opening && audioOnly && !progress.snapshot().playbackEstablished) progress.audioStarted()
        if (local && (displayed || audioOnly) && (!initialNotified || seekPending > 0L)) applyPendingPosition()
        val waitingForPicture = local && !displayed && !audioOnly && !failed && !ended
        val now = SystemClock.elapsedRealtime()
        val pictures = stats?.displayedPictures ?: 0
        val lost = stats?.lostPictures ?: 0
        val stalledBuffer = local && displayed && buffering && !ended && !failed && pictures == previousPictures
        previousPictures = pictures
        if (started && foreground && desiredPlay && (waitingForPicture || stalledBuffer) && now >= seekingUntil) {
            if(stalledSince==0L) stalledSince=now
            if(now-stalledSince>=15_000L) {
                stalledSince=0L
                Observability.event("vlc", if (displayed) "local-rebuffer-timeout" else "local-no-frame-timeout", "WARN")
                retry()
            }
        } else stalledSince=0L
        if (now - lastDiagnosticSample >= 5000) {
            lastDiagnosticSample = now
            Observability.event("vlc", "playback-sample", "DEBUG", mapOf(
                "trackWidth" to (video?.width ?: 0).toLong(), "trackHeight" to (video?.height ?: 0).toLong(),
                "decodedVideo" to (stats?.decodedVideo ?: 0).toLong(), "displayedFrames" to pictures.toLong(),
                "lostFrames" to lost.toLong(), "audioChannels" to (audio?.channels ?: 0).toLong(),
                "audioSampleRate" to (audio?.rate ?: 0).toLong(), "subtitleTrack" to player.spuTrack.toLong(),
                "buffering" to if (buffering) 1L else 0L))
        }
        performance.observe(
            active = !opening && !buffering && player.isPlaying && now >= seekingUntil,
            input = (stats?.decodedVideo ?: 0).toLong(),
            rendered = pictures.toLong(), dropped = lost.toLong(),
            decoder = if (softwareRetry) "LibVLC software recovery" else "LibVLC compatible hardware policy",
            sourceFps = video?.let { if (it.frameRateDen > 0) it.frameRateNum.toFloat() / it.frameRateDen else null },
        )
        if (opening || buffering || !player.isPlaying || now < seekingUntil || !progress.snapshot().playbackEstablished) {
            lagWindowAt = now; lagWindowPictures = pictures; lagWindowLost = lost; lagWindowPosition = at
        } else if (now - lagWindowAt >= 8000L) {
            val elapsed = now - lagWindowAt
            val shown = (pictures - lagWindowPictures).coerceAtLeast(0)
            val drops = (lost - lagWindowLost).coerceAtLeast(0)
            val fps = video?.let { if (it.frameRateDen > 0) it.frameRateNum.toDouble() / it.frameRateDen else 0.0 } ?: 0.0
            if (video != null && at - lagWindowPosition >= 4000 &&
                ((drops >= 24 && drops > shown) || (fps > 0 && shown * 1000.0 / elapsed < fps * 0.4))) {
                fail("VLC severe playback lag: sustained low rendered frame rate")
            }
            lagWindowAt = now; lagWindowPictures = pictures; lagWindowLost = lost; lagWindowPosition = at
        }
        val info = JSONObject().put("engine", "VideoLAN LibVLC").put("version", LibVLC.version())
            .put("videoCodec", video?.codec.orEmpty()).put("audioCodec", audio?.codec.orEmpty())
            .put("videoWidth", video?.width ?: 0).put("videoHeight", video?.height ?: 0)
            .put("audioChannels", audio?.channels ?: 0).put("audioSampleRate", audio?.rate ?: 0)
            .put("displayedFrames", pictures).put("droppedFrames", lost)
            .put("hardwarePolicy", if (softwareRetry) "software recovery" else "compatible hardware with software fallback")
        val snapshot = PlayerPlaybackSnapshot(startupProgress = progress.snapshot(), seekable = player.isSeekable,
            isLoading = opening || buffering || waitingForPicture, isOpening = opening, isPlaying = player.isPlaying,
            isEnded = ended, positionMs = if (waitingForPicture || failed) 0L else at,
            durationMs = if (waitingForPicture || failed) 0L else duration, bufferedPositionMs = at,
            playbackSpeed = speed, videoWidth = video?.width ?: 0, videoHeight = video?.height ?: 0, mediaInfoJson = info.toString())
        view?.keepScreenOn = desiredPlay && !ended && !failed
        nowPlaying.syncPlayback(snapshot)
        return snapshot
    }
    fun foreground(active: Boolean) { foreground = active; if (!active) { if (!closed) player.pause() } else if (desiredPlay) play() }
    override val playbackEngine = AndroidPlaybackEngine.VLC
    override val supportsNightMode = false
    override val rendersAssNatively = true
    override val supportsAudioDelay = true
    override fun play() { desiredPlay = true; if (!closed && started && foreground) { focus.request(); player.play() } }
    override fun pause() { desiredPlay = false; if (!closed) player.pause() }
    override fun seekTo(positionMs: Long) {
        if (closed) return
        seekingUntil = SystemClock.elapsedRealtime() + 3000
        if (player.isSeekable && (!local || displayed || progress.snapshot().playbackEstablished)) {
            seekPending = 0L
            player.setTime(positionMs.coerceIn(0L, player.length.takeIf { it > 0L } ?: Long.MAX_VALUE))
        } else seekPending = positionMs.coerceAtLeast(0L)
    }
    override fun seekBy(offsetMs: Long) { if (!closed) seekTo(player.time + offsetMs) }
    override fun retry() {
        if (closed) return
        if (softwareRetry) { fail("VLC startup stalled after hardware/software decoder recovery"); return }
        if (!local || displayed) seekPending = player.time.coerceAtLeast(seekPending)
        softwareRetry = true
        player.stop(); player.media = null; media?.release(); media = null
        descriptors.forEach { runCatching { it.close() } }; descriptors.clear()
        progress.decoderRetry(); open()
    }
    override fun startupProgress() = progress.snapshot()
    override fun startupDeadline() = progress.deadline()
    override fun abortStartup() { if (!closed) { player.stop(); progress.stage(PlaybackStartupStage.FAILED) } }
    override fun releaseForExit() {
        if (closed) return
        closed = true
        clearLiveSidecar(); subtitleScope.cancel()
        player.setEventListener(null)
        view?.keepScreenOn = false
        view?.viewTreeObserver?.let { if (it.isAlive) it.removeOnGlobalLayoutListener(subtitleViewportGuard) }
        player.stop(); player.detachViews(); player.release()
        media?.release(); media = null
        descriptors.forEach { runCatching { it.close() } }; descriptors.clear()
        lib.release(); focus.abandon(); nowPlaying.release()
        progress.stage(PlaybackStartupStage.CANCELLED)
    }
    override fun setPlaybackSpeed(speed: Float) { this.speed = speed.coerceIn(.25f, 4f); if (!closed) player.setRate(this.speed) }
    override fun readVideoOutputGeometry(onResult: (PlayerVideoOutputGeometry?) -> Unit) {
        val layout = view
        val video = player.currentVideoTrack
        if (closed || layout == null || video == null || layout.width <= 0 || layout.height <= 0) { onResult(null); return }
        // Some VLC outputs resize the SurfaceView; others leave it full-window and scale natively.
        fun videoSurface(node: android.view.View): android.view.SurfaceView? {
            if (node is android.view.SurfaceView) return node
            if (node is android.view.ViewGroup) for (i in 0 until node.childCount) {
                videoSurface(node.getChildAt(i))?.let { return it }
            }
            return null
        }
        val surface = videoSurface(layout)
        val measured = surface?.readOutputGeometry(layout, "VLC SurfaceView/global matrix")
        val nativeScale = player.scale
        val readback = if (nativeScale > 0f) {
            val sar = if (video.sarDen > 0) video.sarNum.toFloat() / video.sarDen else 1f
            val swapped = video.orientation == IMedia.VideoTrack.Orientation.LeftBottom || video.orientation == IMedia.VideoTrack.Orientation.RightTop
            val w = video.width * sar
            val h = video.height.toFloat()
            PlayerVideoOutputGeometry(layout.width.toFloat(), layout.height.toFloat(),
                (if (swapped) h else w) * nativeScale,
                (if (swapped) w else h) * nativeScale, "VLC native decoded-pixel scale readback")
        } else measured
        onResult(readback)
    }

    private var appliedManualZoom = 1f
    private var requestedZoom = 1f

    private fun applyNativeResize(mode: PlayerResizeMode) {
        player.setVideoScale(when (mode) {
            PlayerResizeMode.Fit -> MediaPlayer.ScaleType.SURFACE_BEST_FIT
            PlayerResizeMode.Fill -> MediaPlayer.ScaleType.SURFACE_FILL
            PlayerResizeMode.Zoom -> MediaPlayer.ScaleType.SURFACE_FIT_SCREEN
            PlayerResizeMode.Original -> MediaPlayer.ScaleType.values().firstOrNull { it.name == "SURFACE_ORIGINAL" }
                ?: MediaPlayer.ScaleType.SURFACE_BEST_FIT
        })
    }

    override fun setResizeMode(mode: PlayerResizeMode) {
        if (closed || lastResize == mode) return
        lastResize = mode
        appliedManualZoom = 1f
        applyNativeResize(mode)
    }

    override fun setVideoZoom(scale: Float) {
        if (closed) return
        val next = scale.takeIf { it.isFinite() }?.coerceIn(.8f, 4f) ?: 1f
        requestedZoom = next
        if (next == appliedManualZoom) return
        val mode = lastResize ?: PlayerResizeMode.Fit
        if (next == 1f) {
            appliedManualZoom = next
            player.setScale(0f)
            applyNativeResize(mode)
            return
        }
        // LibVLC expects absolute decoded-pixel scaling, not a relative pinch factor.
        val layout = view ?: return
        val track = player.currentVideoTrack ?: return
        val sar = if (track.sarDen > 0) track.sarNum.toFloat() / track.sarDen else 1f
        val rotated = track.orientation == IMedia.VideoTrack.Orientation.LeftBottom ||
            track.orientation == IMedia.VideoTrack.Orientation.RightTop
        val display = effectiveVideoSize(track.width.toFloat(), track.height.toFloat(), sar, if (rotated) 90 else 0)
        if (display.width <= 0f || display.height <= 0f || layout.width <= 0 || layout.height <= 0) return
        val output = videoRenderSize(display.width, display.height, layout.width.toFloat(), layout.height.toFloat(),
            if (mode == PlayerResizeMode.Fill) PlayerResizeMode.Zoom else mode, next)
        appliedManualZoom = next
        player.setScale(output.width / display.width)
    }
    override fun getAudioTracks(): List<AudioTrack> {
        if (closed) return emptyList()
        val all = tracks()
        return player.audioTracks.orEmpty().filter { it.id >= 0 }.map { track ->
            AudioTrack(track.id, track.id.toString(), track.name, all.firstOrNull { it.type == IMedia.Track.Type.Audio && it.id == track.id }?.language, track.id == player.audioTrack)
        }
    }
    override fun getSubtitleTracks(): List<SubtitleTrack> {
        if (closed) return emptyList()
        val all = tracks()
        return player.spuTracks.orEmpty().filter { it.id >= 0 }.map { track ->
            SubtitleTrack(track.id, track.id.toString(), track.name, all.firstOrNull { it.type == IMedia.Track.Type.Text && it.id == track.id }?.language, track.id == player.spuTrack)
        }
    }
    override fun applyAudioLanguagePreferences(languages: List<String>) { audioLanguages = languages; if (!closed) applySelections() }
    override fun selectAudioTrack(index: Int) { audioId = index; if (!closed) player.setAudioTrack(index) }
    override fun selectSubtitleTrack(index: Int) { clearLiveSidecar(); subtitleId = index; subtitleUri = null; if (!closed) player.setSpuTrack(index) }
    override fun setSubtitleUri(url: String) {
        if (closed) return
        clearLiveSidecar()
        // Set selection intent before addSlave: VLC may deliver ESAdded synchronously.
        val previousUri = subtitleUri
        val previousId = subtitleId
        subtitleUri = url
        subtitleId = null
        val nativeAttached = runCatching {
            player.addSlave(IMedia.Slave.Type.Subtitle, slaveUri(url), true)
        }.getOrDefault(false)
        if (!isLocalPlaybackUri(url)) {
            if (!nativeAttached) {
                subtitleUri = previousUri
                subtitleId = previousId
                com.nuvio.app.core.ui.NuvioToastController.show("VLC could not attach this subtitle")
            }
            return
        }
        subtitleLoad = subtitleScope.launch {
            val timeline = try {
                withContext(Dispatchers.IO) {
                    val raw = context.contentResolver.openInputStream(vlcPlaybackUri(url))?.use { input ->
                        val out = java.io.ByteArrayOutputStream()
                        val buffer = ByteArray(8192)
                        while (true) {
                            val n = input.read(buffer)
                            if (n < 0) break
                            if (out.size() + n > 4 * 1024 * 1024) return@use null
                            out.write(buffer, 0, n)
                        }
                        out.toString("UTF-8")
                    } ?: return@withContext emptyList()
                    // Authored ASS/SSA, positioned VTT, bitmap and styled SRT stay in VLC.
                    if (PlayerSubtitleCueParser.fileExtension(raw, url) != "srt" ||
                        raw.contains('\uFFFD') || Regex("""(?is)<[^>]+>|\{\\[^}]+}""").containsMatchIn(raw)) return@withContext emptyList()
                    PlayerSubtitleCueParser.parseFromText(raw, url).sortedBy { it.startTimeMs }
                }
            } catch (e: CancellationException) { throw e } catch (_: Exception) { emptyList() }
            if (closed || subtitleUri != url) return@launch
            Observability.event("subtitles", "vlc-sidecar-parse", if (timeline.isEmpty() && !nativeAttached) "WARN" else "DEBUG",
                mapOf("cueCount" to timeline.size.toLong(), "nativeAttached" to if (nativeAttached) 1L else 0L))
            if (timeline.isEmpty()) {
                if (!nativeAttached) {
                    subtitleUri = previousUri
                    subtitleId = previousId
                    com.nuvio.app.core.ui.NuvioToastController.show("This subtitle could not be displayed in VLC")
                }
                return@launch
            }
            if (player.spuTrack >= 0 && !player.setSpuTrack(-1)) return@launch
            subtitleTimeline = timeline
            var maxEnd = 0L
            subtitlePrefixEnd = LongArray(timeline.size) { i ->
                maxEnd = maxOf(maxEnd, timeline[i].endTimeMs); maxEnd
            }
            liveSidecar = true
            updateLiveSubtitleCues()
        }
    }
    override fun clearExternalSubtitle() { clearLiveSidecar(); subtitleUri = null; subtitleId = -1; if (!closed) player.setSpuTrack(-1) }
    override fun clearExternalSubtitleAndSelect(trackIndex: Int) { clearExternalSubtitle(); selectSubtitleTrack(trackIndex) }
    override fun applySubtitlePreferences(preferredLanguage: String, secondaryPreferredLanguage: String?, useForcedSubtitles: Boolean,
        autoSelectionApplied: Boolean, hasActiveSubtitle: Boolean, useCustomSubtitles: Boolean) {
        if (autoSelectionApplied || hasActiveSubtitle || subtitleId != null || subtitleUri != null) return
        subtitleLanguage = preferredLanguage
        if (!closed) applySelections()
    }
    override fun setSubtitleDelayMs(delayMs: Int) { subtitleDelay = delayMs * 1000L; if (!closed) { player.setSpuDelay(subtitleDelay); updateLiveSubtitleCues() } }
    override fun setAudioDelayMs(delayMs: Int) { audioDelay = delayMs * 1000L; if (!closed) player.setAudioDelay(audioDelay) }
    override fun currentPlayerVolume() = PlayerAudioLevel(volume, muted)
    override fun setPlayerVolume(level: Float): PlayerAudioLevel { volume = level.coerceIn(0f, 1f); if (!closed) player.setVolume(if (muted) 0 else (volume * 100).toInt()); return currentPlayerVolume() }
    override fun setMuted(muted: Boolean) { this.muted = muted; setPlayerVolume(volume) }
    override fun updateNowPlayingMetadata(info: PlayerNowPlayingInfo) = nowPlaying.updateMetadata(info)
    override fun clearNowPlayingInfo() = nowPlaying.clear()
    override fun isPictureInPictureSupported() = Build.VERSION.SDK_INT >= 26 && context.packageManager.hasSystemFeature("android.software.picture_in_picture")
    override fun startPictureInPicture() { if (isPictureInPictureSupported()) context.vlcActivity()?.let { activity ->
        val video = player.currentVideoTrack
        val params = PictureInPictureParams.Builder()
        if (video != null && video.width > 0 && video.height > 0) params.setAspectRatio(Rational(video.width, video.height))
        activity.enterPictureInPictureMode(params.build())
    } }
    override suspend fun getMediaInfo(): PlayerMediaInfo {
        val all = if (closed) emptyList() else tracks()
        val video = if (closed) null else player.currentVideoTrack
        val audio = all.filterIsInstance<IMedia.AudioTrack>().firstOrNull { it.id == player.audioTrack }
        return PlayerMediaInfo(videoCodec = video?.codec, videoWidth = video?.width, videoHeight = video?.height,
            videoFrameRate = video?.let { if (it.frameRateDen > 0) it.frameRateNum.toFloat() / it.frameRateDen else null },
            audioCodec = audio?.codec, audioChannels = audio?.channels, audioSampleRate = audio?.rate)
    }
}

internal fun validVlcPosition(requestMs: Long, durationMs: Long): Long =
    if (requestMs <= 0L || (durationMs > 0L && requestMs >= durationMs)) 0L else requestMs

internal fun hasOfflinePlaybackEvidence(displayed: Boolean, pictures: Int, audioBuffers: Int, videoTrack: Boolean) =
    displayed || pictures > 0 || (!videoTrack && audioBuffers > 0)
