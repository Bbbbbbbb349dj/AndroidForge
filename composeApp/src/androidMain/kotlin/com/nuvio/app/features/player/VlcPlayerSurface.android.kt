package com.nuvio.app.features.player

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
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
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
import org.videolan.libvlc.interfaces.IVLCVout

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
    val session = remember(sourceUrl, sourceAudioUrl, headers, initialPositionRequestKey) {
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
    // A changed source owns a new session. Do not reuse a view attached to the released session:
    // AndroidView.factory is not called again solely because its captured player changed.
    val subtitleClearancePx = with(LocalDensity.current) { LocalPlayerSubtitleBottomClearance.current.roundToPx() }
    key(player) {
        AndroidView(modifier = modifier.clipToBounds(), factory = { VlcSubtitleVideoLayout(it).also(player::attach) },
            update = { player.setResizeMode(resizeMode); player.setSubtitleClearance(subtitleClearancePx) })
    }
    LaunchedEffect(player, playWhenReady) { if (playWhenReady) player.play() else player.pause() }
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
    private val headers: Map<String, String>, initialPosition: Long,
    private val requestKey: String?, private val initialHandled: (String, Boolean) -> Unit,
    private val error: (String?) -> Unit,
) : PlayerEngineController {
    private val lib = LibVLC(context.applicationContext, arrayListOf("--no-video-title-show", "--no-osd", "--stats", "--freetype-fontsize=${(PlayerSettingsRepository.uiState.value.subtitleStyle.fontSizeSp * context.resources.displayMetrics.scaledDensity).toInt()}"))
    private val player = MediaPlayer(lib)
    private val progress = PlaybackStartupProgress(playbackSessionIds.incrementAndGet(), SystemClock::elapsedRealtime)
    private var media: Media? = null
    private val descriptors = mutableListOf<AssetFileDescriptor>()
    private var view: VlcSubtitleVideoLayout? = null
    private var outputWidth = 0
    private var outputHeight = 0
    private var visibleWidth = 0
    private var visibleHeight = 0
    private var pixelAspect = 1f
    private var subtitleStyle = SubtitleStyleState.DEFAULT
    private var subtitleClearancePx = 0
    fun setSubtitleClearance(pixels: Int) { if (pixels != subtitleClearancePx) { subtitleClearancePx = pixels; applyVideoGeometry() } }
    var closed = false; private set
    private var started = false
    private var foreground = true
    private var desiredPlay = true
    private var opening = true
    private var buffering = true
    private var ended = false
    private var failed = false
    private var softwareRetry = false
    private var seekPending = initialPosition.coerceAtLeast(0L)
    private var initialNotified = false
    private var lastResize = PlayerResizeMode.Fit
    private var manualZoom = 1f
    private var speed = 1f
    private var volume = 1f
    private var muted = false
    private var audioId: Int? = null
    private var subtitleId: Int? = null
    private var subtitleUri: String? = null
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
        player.setAudioDigitalOutputEnabled(false)
        player.setEventListener { event ->
            if (!closed) when (event.type) {
                MediaPlayer.Event.Opening -> { opening = true; progress.stage(PlaybackStartupStage.READING_MEDIA_HEADER) }
                MediaPlayer.Event.Buffering -> { buffering = event.buffering < 100f; if (buffering) progress.stage(PlaybackStartupStage.BUFFERING) }
                MediaPlayer.Event.Playing -> {
                    opening = false; buffering = false
                    progress.tracks(); progress.stage(PlaybackStartupStage.WAITING_FOR_FIRST_FRAME)
                    applySelections()
                    applyVideoGeometry()
                    if (seekPending > 0L && player.isSeekable) { player.setTime(seekPending); seekPending = 0L }
                    if (!initialNotified) { initialNotified = true; requestKey?.let { initialHandled(it, initialPosition > 0 && player.isSeekable) } }
                    if (!desiredPlay || !foreground) player.pause()
                    error(null)
                }
                MediaPlayer.Event.ESAdded -> { applySelections(); applyVideoGeometry() }
                MediaPlayer.Event.EndReached -> { ended = true; progress.stage(PlaybackStartupStage.COMPLETED) }
                MediaPlayer.Event.EncounteredError -> if (!softwareRetry) retry() else fail("VLC decoder failed after hardware/software recovery")
            }
        }
    }

    fun attach(layout: VlcSubtitleVideoLayout) {
        if (closed) return
        view = layout
        // Geometry is driven by actual viewport changes and native video layout callbacks,
        // not by every compositor pre-draw. Subtitle/style/resize setters also call this.
        layout.addOnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
            if (right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop) {
                applyVideoGeometry()
            }
        }
        val vout = player.vlcVout
        vout.setVideoView(layout.video)
        vout.setSubtitlesView(layout.subtitles)
        player.setScale(0f)
        player.setAspectRatio(null)
        vout.attachViews(object : IVLCVout.OnNewVideoLayoutListener {
            override fun onNewVideoLayout(vlcVout: IVLCVout, width: Int, height: Int,
                visibleWidth: Int, visibleHeight: Int, sarNum: Int, sarDen: Int) {
                outputWidth = width; outputHeight = height
                this@VlcPlaybackSession.visibleWidth = visibleWidth
                this@VlcPlaybackSession.visibleHeight = visibleHeight
                pixelAspect = if (sarDen > 0) (sarNum.toFloat() / sarDen).takeIf { it.isFinite() && it > 0f } ?: 1f else 1f
                applyVideoGeometry()
            }
        })
        if (!started) { started = true; open() }
    }

    private fun uri(value: String): Uri = vlcPlaybackUri(value)
    private fun mediaFor(value: String): Media {
        val parsed = uri(value)
        return if (parsed.scheme.equals("content", true)) {
            val descriptor = requireNotNull(context.contentResolver.openAssetFileDescriptor(parsed, "r")) { "Local provider did not return a descriptor" }
            descriptors.add(descriptor)
            Media(lib, descriptor)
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
    private fun open() {
        if (closed) return
        runCatching {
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
            subtitleUri?.let { player.addSlave(IMedia.Slave.Type.Subtitle, slaveUri(it), true) }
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
        subtitleId?.let { player.setSpuTrack(it) } ?: subtitleLanguage?.takeIf { subtitleUri == null }?.let { language ->
            if (language.lowercase() in setOf("none", "off", "disabled")) player.setSpuTrack(-1)
            else getSubtitleTracks().firstOrNull { languageMatchesPreference(it.language, language) }?.let { player.setSpuTrack(it.index) }
        }
    }

    private val performance = PlaybackPerformanceWindow("VLC")

    fun snapshot(): PlayerPlaybackSnapshot {
        if (closed) return PlayerPlaybackSnapshot(isLoading = false)
        val at = player.time.coerceAtLeast(0L)
        val duration = player.length.coerceAtLeast(0L)
        val stats = media?.stats
        val all = tracks()
        val video = all.filterIsInstance<IMedia.VideoTrack>().firstOrNull()
        val audio = all.filterIsInstance<IMedia.AudioTrack>().firstOrNull { it.id == player.audioTrack }
        // Playing/Vout alone are NOT proof of a rendered first frame.
        if ((stats?.displayedPictures ?: 0) > 0 && progress.snapshot().firstFrameAtMs == null) {
            progress.decoder(video = true); progress.firstFrame()
        } else if (video == null && !opening && (stats?.playedAbuffers ?: 0) > 0) progress.audioStarted()
        val now = SystemClock.elapsedRealtime()
        val pictures = stats?.displayedPictures ?: 0
        val lost = stats?.lostPictures ?: 0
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
            isLoading = opening || buffering, isOpening = opening, isPlaying = player.isPlaying,
            isEnded = ended, positionMs = at, durationMs = duration, bufferedPositionMs = at,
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
        if (player.isSeekable) player.setTime(positionMs.coerceIn(0L, player.length.coerceAtLeast(0L))) else seekPending = positionMs.coerceAtLeast(0L)
    }
    override fun seekBy(offsetMs: Long) { if (!closed) seekTo(player.time + offsetMs) }
    override fun retry() {
        if (closed) return
        if (softwareRetry) { fail("VLC startup stalled after hardware/software decoder recovery"); return }
        seekPending = player.time.coerceAtLeast(seekPending)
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
        player.setEventListener(null)
        view?.keepScreenOn = false
        player.stop(); player.vlcVout.detachViews(); player.release()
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
                (if (swapped) h else w) * nativeScale * manualZoom,
                (if (swapped) w else h) * nativeScale * manualZoom, "VLC native decoded-pixel scale readback")
        } else measured
        onResult(readback)
    }

    private fun applyVideoGeometry() {
        if (closed) return
        val track = if (outputWidth <= 0 || outputHeight <= 0) player.currentVideoTrack else null
        view?.arrange(outputWidth.takeIf { it > 0 } ?: track?.width ?: 0,
            outputHeight.takeIf { it > 0 } ?: track?.height ?: 0,
            visibleWidth, visibleHeight, pixelAspect, lastResize, manualZoom, subtitleStyle, subtitleClearancePx) { width, height ->
            player.setAspectRatio(null)
            player.setScale(0f)
            player.vlcVout.setWindowSize(width, height)
        }
    }
    override fun applySubtitleStyle(style: SubtitleStyleState) {
        subtitleStyle = style
        applyVideoGeometry()
    }

    override fun setResizeMode(mode: PlayerResizeMode) {
        if (!closed && mode != lastResize) { lastResize = mode; applyVideoGeometry() }
    }
    override fun setVideoZoom(scale: Float) {
        if (!closed) {
            val next = scale.coerceIn(.8f, 4f)
            if (next != manualZoom) { manualZoom = next; applyVideoGeometry() }
        }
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
    override fun selectSubtitleTrack(index: Int) { subtitleId = index; subtitleUri = null; if (!closed) player.setSpuTrack(index) }
    override fun setSubtitleUri(url: String) {
        if (closed) return
        runCatching { if (player.addSlave(IMedia.Slave.Type.Subtitle, slaveUri(url), true)) { subtitleUri = url; subtitleId = null } }
            .onFailure { error("VLC subtitle could not be opened: ${it.javaClass.simpleName}") }
    }
    override fun clearExternalSubtitle() { subtitleUri = null; subtitleId = -1; if (!closed) player.setSpuTrack(-1) }
    override fun clearExternalSubtitleAndSelect(trackIndex: Int) { clearExternalSubtitle(); selectSubtitleTrack(trackIndex) }
    override fun applySubtitlePreferences(preferredLanguage: String, secondaryPreferredLanguage: String?, useForcedSubtitles: Boolean,
        autoSelectionApplied: Boolean, hasActiveSubtitle: Boolean, useCustomSubtitles: Boolean) {
        if (autoSelectionApplied || hasActiveSubtitle || subtitleId != null || subtitleUri != null) return
        subtitleLanguage = preferredLanguage
        if (!closed) applySelections()
    }
    override fun setSubtitleDelayMs(delayMs: Int) { subtitleDelay = delayMs * 1000L; if (!closed) player.setSpuDelay(subtitleDelay) }
    override fun setAudioDelayMs(delayMs: Int) { audioDelay = delayMs * 1000L; if (!closed) player.setAudioDelay(audioDelay) }
    override fun currentPlayerVolume() = PlayerAudioLevel(volume, muted)
    override fun setPlayerVolume(level: Float): PlayerAudioLevel { volume = level.coerceIn(0f, 1f); if (!closed) player.setVolume(if (muted) 0 else (volume * 100).toInt()); return currentPlayerVolume() }
    override fun setMuted(muted: Boolean) { this.muted = muted; setPlayerVolume(volume) }
    override fun updateNowPlayingMetadata(info: PlayerNowPlayingInfo) = nowPlaying.updateMetadata(info)
    override fun clearNowPlayingInfo() = nowPlaying.clear()
    override fun isPictureInPictureSupported() = Build.VERSION.SDK_INT >= 26 && context.packageManager.hasSystemFeature("android.software.picture_in_picture")
    override fun startPictureInPicture() { if (isPictureInPictureSupported()) context.vlcActivity()?.let { activity ->
        val video = tracks().filterIsInstance<IMedia.VideoTrack>().firstOrNull()
        val params = PictureInPictureParams.Builder()
        if (video != null && video.width > 0 && video.height > 0) params.setAspectRatio(Rational(video.width, video.height))
        activity.enterPictureInPictureMode(params.build())
    } }
    override suspend fun getMediaInfo(): PlayerMediaInfo {
        val all = if (closed) emptyList() else tracks()
        val video = all.filterIsInstance<IMedia.VideoTrack>().firstOrNull()
        val audio = all.filterIsInstance<IMedia.AudioTrack>().firstOrNull { it.id == player.audioTrack }
        return PlayerMediaInfo(videoCodec = video?.codec, videoWidth = video?.width, videoHeight = video?.height,
            videoFrameRate = video?.let { if (it.frameRateDen > 0) it.frameRateNum.toFloat() / it.frameRateDen else null },
            audioCodec = audio?.codec, audioChannels = audio?.channels, audioSampleRate = audio?.rate)
    }
}
