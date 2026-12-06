package com.nuvio.app.features.player

import android.app.Activity
import android.app.PictureInPictureParams
import android.content.Context
import android.content.ContextWrapper
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.C
import androidx.media3.common.MimeTypes
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.PlayerView
import com.lagradost.cloudstream3.newAudioFile
import com.lagradost.cloudstream3.ui.player.CS3IPlayer
import com.lagradost.cloudstream3.ui.player.CSPlayerEvent
import com.lagradost.cloudstream3.ui.player.EmbeddedSubtitlesFetchedEvent
import com.lagradost.cloudstream3.ui.player.ErrorEvent
import com.lagradost.cloudstream3.ui.player.ExtractorUri
import com.lagradost.cloudstream3.ui.player.PlayerAttachedEvent
import com.lagradost.cloudstream3.ui.player.RequestAudioFocusEvent
import com.lagradost.cloudstream3.ui.player.SubtitleData
import com.lagradost.cloudstream3.ui.player.SubtitleOrigin
import com.lagradost.cloudstream3.ui.subtitles.SubtitlesFragment
import com.lagradost.cloudstream3.utils.ExtractorLinkType
import com.lagradost.cloudstream3.utils.newExtractorLink
import com.nuvio.app.features.streams.StreamSubtitle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

/** Real upstream CS3IPlayer, in this process and APK; Nuvio owns the surrounding Compose UI. */
@androidx.annotation.OptIn(UnstableApi::class)
@Composable
internal fun CloudStreamPlayerSurface(
    sourceUrl: String,
    sourceAudioUrl: String?,
    streamType: String?,
    sourceHeaders: Map<String, String>,
    externalSubtitles: List<StreamSubtitle>,
    animeContent: Boolean,
    modifier: Modifier,
    playWhenReady: Boolean,
    initialPositionMs: Long?,
    initialPositionRequestKey: String?,
    resizeMode: PlayerResizeMode,
    onInitialPositionHandled: (String, Boolean) -> Unit,
    onControllerReady: (PlayerEngineController) -> Unit,
    onSnapshot: (PlayerPlaybackSnapshot) -> Unit,
    onError: (String?) -> Unit,
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current
    val error = rememberUpdatedState(onError)
    val play = rememberUpdatedState(playWhenReady)
    val snapshot = rememberUpdatedState(onSnapshot)
    val initialHandled = rememberUpdatedState(onInitialPositionHandled)
    val session = remember(context, sourceUrl, sourceAudioUrl, sourceHeaders, streamType, initialPositionRequestKey, animeContent) {
        CloudStreamSession(context, sourceUrl, sourceHeaders, animeContent)
    }
    session.reportPlaybackError = { error.value(it) }
    val scope = rememberCoroutineScope()
    val autoSync = com.nuvio.app.features.autosync.rememberLibmpvAutoSyncCoordinator(
        scope, sourceUrl, sourceHeaders, externalSubtitles,
        PlayerSettingsRepository.uiState.value.preferredSubtitleLanguage,
        getMpvHost = { null }, // CloudStream uses ExoPlayer, not an MPV audio host.
        onSubtitleDelayChanged = session.controller::setSubtitleDelayMs,
    )
    val controller = remember(session, autoSync) {
        autoSync.wrap(session.controller) { _, path -> session.controller.setSubtitleUri(path) }
    }
    val animeSettings by PlayerSettingsRepository.uiState.collectAsState()
    LaunchedEffect(session, animeContent, animeSettings.androidAnimeUpscaleEnabled, animeSettings.androidAnimeLineSharpenEnabled) {
        session.applyAnimeEffects()
    }
    DisposableEffect(session) { onDispose { session.close() } }
    DisposableEffect(session, lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> if (!session.inPip()) session.setForeground(false)
                Lifecycle.Event.ON_START -> session.setForeground(true)
                else -> Unit
            }
        }
        lifecycle.lifecycle.addObserver(observer)
        onDispose { lifecycle.lifecycle.removeObserver(observer) }
    }
    key(session) { AndroidView(
        factory = { session.view }, modifier = modifier,
        update = { session.applyResizeMode(resizeMode) },
    ) }
    LaunchedEffect(session) {
        session.core.initCallbacks({ event ->
            if (!session.closed) when (event) {
                is PlayerAttachedEvent -> {
                    session.attachPlayer(event.player as? ExoPlayer)
                    // CloudStream renders cues through its own decoding/styling pipeline.
                    session.core.initSubtitles(session.view.subtitleView, null, SubtitlesFragment.getCurrentSavedStyle())
                }
                is EmbeddedSubtitlesFetchedEvent -> session.embedded = event.tracks
                is ErrorEvent -> session.handleFailure(event.error)
                is RequestAudioFocusEvent -> session.requestAudioFocus()
                else -> Unit
            }
        })
        onControllerReady(controller)
        try {
            // External tracks are downloaded/parsed on demand through the existing sidecar.
            // Merging every remote subtitle made a broken unused subtitle block video preparation.
            session.externalSubtitles = externalSubtitles
            val subtitles = emptySet<SubtitleData>()
            val local = sourceUrl.startsWith("file:") || sourceUrl.startsWith("content:")
            val extracted = com.nuvio.app.features.cloudstream.CloudStreamExtractedLinkStore.get(sourceUrl, sourceHeaders)
            val link = if (local) null else if (extracted?.url == sourceUrl) extracted else newExtractorLink(
                source = extracted?.source ?: "Nuvio", name = extracted?.name ?: "Nuvio source", url = sourceUrl,
                type = when {
                    streamType.equals("hls", true) || sourceUrl.substringBefore('?').endsWith(".m3u8", true) -> ExtractorLinkType.M3U8
                    streamType.equals("dash", true) || sourceUrl.substringBefore('?').endsWith(".mpd", true) -> ExtractorLinkType.DASH
                    else -> ExtractorLinkType.VIDEO
                },
            ) {
                headers = sourceHeaders
                referer = sourceHeaders.entries.firstOrNull { it.key.equals("Referer", true) }?.value.orEmpty()
                audioTracks = extracted?.audioTracks.orEmpty()
                if (!sourceAudioUrl.isNullOrBlank()) audioTracks = listOf(newAudioFile(sourceAudioUrl) { headers = sourceHeaders })
            }
            session.core.loadPlayer(context, false, link,
                if (local) ExtractorUri(Uri.parse(sourceUrl), "Nuvio video") else null,
                initialPositionMs, subtitles, null, false, preview = true)
        } catch (cancelled: CancellationException) { throw cancelled
        } catch (failure: Exception) { error.value(failure.message ?: "CloudStream could not open this source") }
    }
    LaunchedEffect(session, externalSubtitles) { session.externalSubtitles = externalSubtitles }
    LaunchedEffect(session, playWhenReady) {
        if (playWhenReady) session.controller.play() else session.controller.pause()
    }
    LaunchedEffect(session) {
        var resumeReported = false
        while (isActive && !session.closed) {
            val player = session.player
            if (player != null) {
                if (!resumeReported && session.videoReady) {
                    resumeReported = true
                    initialPositionRequestKey?.let { initialHandled.value(it, true) }
                    error.value(null)
                }
                session.checkReadinessTimeout()
                snapshot.value(PlayerPlaybackSnapshot(
                    isLoading = !session.failed && (session.opening || player.playbackState == Player.STATE_BUFFERING || player.playbackState == Player.STATE_IDLE),
                    isOpening = session.opening,
                    isPlaying = player.isPlaying, isEnded = player.playbackState == Player.STATE_ENDED,
                    durationMs = player.duration.coerceAtLeast(0), positionMs = player.currentPosition.coerceAtLeast(0),
                    bufferedPositionMs = player.bufferedPosition.coerceAtLeast(0), playbackSpeed = player.playbackParameters.speed,
                    videoWidth = player.videoFormat?.width?.takeIf { it > 0 } ?: 0, videoHeight = player.videoFormat?.height?.takeIf { it > 0 } ?: 0,
                    animeEnhancement = session.animeStatus,
                ))
            }
            delay(500)
        }
    }
}

@androidx.annotation.OptIn(UnstableApi::class)
private class CloudStreamSession(
    private val context: Context,
    private val sourceUrl: String,
    private val sourceHeaders: Map<String, String>,
    private val animeContent: Boolean,
) {
    private var chapters: List<PlayerChapter>? = null
    @Volatile private var audioDelayUs = 0L
    @Volatile private var amplificationDb = 0
    val core = CS3IPlayer().apply {
        cacheSize = 32L * 1024 * 1024
        simpleCacheSize = 128L * 1024 * 1024
        videoBufferMs = 60_000
        hostAudioDelayUs = { audioDelayUs }
        hostRenderersFactory = { com.nuvio.app.features.player.cloudstream.CloudStreamAudioRenderersFactory(it) { amplificationDb } }
        hostLoadControl = {
            PlayerSettingsRepository.uiState.value.buildPlaybackLoadControl(localFileSource = sourceUrl.isLocalSubtitleUri())
        }
    }
    val view = PlayerView(context).apply { useController = false; keepScreenOn = true }
    private var desiredResizeMode = PlayerResizeMode.Fit
    fun applyResizeMode(mode: PlayerResizeMode, force: Boolean = false) {
        desiredResizeMode = mode
        view.applyVideoResizeMode(mode, force)
    }
    var player: ExoPlayer? = null
        private set
    @Volatile var animeStatus: AnimeEnhancementStatus? = null
        private set
    private val animeTracker = com.nuvio.app.features.player.anime.AnimeShaderStatusTracker { animeStatus = it }
    private var releaseAudioBoost: (() -> Unit)? = null
    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val subtitleScope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main.immediate)
    private var subtitleDelayMs = 0
    private val gate = CloudStreamVideoGate()
    private var waitingSinceMs = android.os.SystemClock.elapsedRealtime()
    private var recoveryCount = 0
    private var pendingRecovery = false
    var reportPlaybackError: (String?) -> Unit = {}
    val opening get() = gate.opening
    val failed get() = gate.failed
    val videoReady get() = gate.frameRendered && gate.ready && !gate.failed
    var externalSubtitles: List<StreamSubtitle> = emptyList()
    private val sidecar = SidecarSubtitleController(
        subtitleScope, { player }, { subtitleDelayMs },
    )
    private val surfaceCallback = object : android.view.SurfaceHolder.Callback {
        override fun surfaceCreated(holder: android.view.SurfaceHolder) {
            gate.surfaceAttached = holder.surface.isValid
            waitingSinceMs = android.os.SystemClock.elapsedRealtime()
            updatePlayback()
        }
        override fun surfaceChanged(holder: android.view.SurfaceHolder, format: Int, width: Int, height: Int) {
            gate.surfaceAttached = holder.surface.isValid && width > 0 && height > 0
            updatePlayback()
        }
        override fun surfaceDestroyed(holder: android.view.SurfaceHolder) {
            gate.surfaceAttached = false
            gate.invalidateFrame()
            updatePlayback()
        }
    }
    init {
        (view.videoSurfaceView as? android.view.SurfaceView)?.holder?.addCallback(surfaceCallback)
        core.hostSubtitleOutputEnabled = { !sidecar.isSidecarActive() }
        sidecar.bindSubtitleView(view.subtitleView)
    }
    private var playerListener: Player.Listener? = null
    private val frameAnalytics = object : androidx.media3.exoplayer.analytics.AnalyticsListener {
        override fun onDroppedVideoFrames(eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime,
                                          droppedFrames: Int, elapsedMs: Long) {
            animeTracker.onDroppedFrames(droppedFrames, elapsedMs)
        }
    }
    fun attachPlayer(value: ExoPlayer?) {
        playerListener?.let { player?.removeListener(it) }
        player?.removeAnalyticsListener(frameAnalytics)
        releaseAudioBoost?.invoke()
        releaseAudioBoost = null
        player = value
        applyResizeMode(desiredResizeMode, force = true)
        value?.addAnalyticsListener(frameAnalytics)
        gate.resetPlayer()
        waitingSinceMs = android.os.SystemClock.elapsedRealtime()
        value?.playWhenReady = false
        playerListener = value?.let { attached -> object : Player.Listener {
            private fun current() = !closed && player === attached
            override fun onRenderedFirstFrame() {
                if (!current()) return
                gate.frameRendered = true
                updatePlayback()
            }
            override fun onPlaybackStateChanged(state: Int) {
                if (!current()) return
                gate.ready = state == Player.STATE_READY
                if (state == Player.STATE_BUFFERING) waitingSinceMs = android.os.SystemClock.elapsedRealtime()
                if (state == Player.STATE_READY) {
                    val videoGroups = attached.currentTracks.groups.filter { it.type == C.TRACK_TYPE_VIDEO }
                    val audioGroups = attached.currentTracks.groups.filter { it.type == C.TRACK_TYPE_AUDIO }
                    cloudStreamTrackReadinessError(videoGroups.isNotEmpty(), videoGroups.any { it.isSelected },
                        audioGroups.isNotEmpty(), audioGroups.any { it.isSelected })?.let {
                        fail(it)
                        return
                    }
                }
                updatePlayback()
            }
        }.also(attached::addListener) }
        // Connect the exact view hosted by Compose before prepare, never an orphaned PlayerView.
        view.player = value
        gate.surfaceAttached = (view.videoSurfaceView as? android.view.SurfaceView)?.holder?.surface?.isValid == true
        applyAnimeEffects()
        releaseAudioBoost = value?.let(PlayerAudioBoostBridge::attachExoPlayer)
        updatePlayback()
    }
    fun setForeground(active: Boolean) {
        gate.foreground = active
        waitingSinceMs = android.os.SystemClock.elapsedRealtime()
        updatePlayback()
    }
    private fun updatePlayback() {
        if (closed) return
        player?.playWhenReady = gate.canPlay
    }
    private fun invalidateVideo() {
        gate.invalidateFrame()
        waitingSinceMs = android.os.SystemClock.elapsedRealtime()
        updatePlayback()
    }
    private fun fail(message: String) {
        if (closed || gate.failed) return
        gate.failed = true
        updatePlayback()
        reportPlaybackError(message)
    }
    fun handleFailure(failure: Throwable) {
        if (closed || gate.failed || pendingRecovery) return
        val playback = failure as? androidx.media3.common.PlaybackException
        val recoverable = playback?.errorCode in setOf(
            androidx.media3.common.PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
            androidx.media3.common.PlaybackException.ERROR_CODE_DECODING_FAILED,
        )
        if (recoverable && recoveryCount < 1) recover()
        else fail("CloudStream: ${playback?.errorCodeName ?: failure.javaClass.simpleName}: ${failure.message ?: "Stream cannot be played"}")
    }
    private fun recover() {
        if (closed || pendingRecovery) return
        recoveryCount++
        pendingRecovery = true
        player?.playWhenReady = false
        val previous = player
        mainHandler.post {
            if (!closed && player === previous) {
                core.saveData()
                core.reloadPlayer(context)
            }
            pendingRecovery = false
        }
    }
    fun checkReadinessTimeout() {
        if (closed || gate.failed || !gate.foreground || !gate.wantsPlayback || pendingRecovery) return
        val attached = player ?: return
        val stalled = !gate.frameRendered || attached.playbackState == Player.STATE_BUFFERING || attached.playbackState == Player.STATE_IDLE
        if (stalled && android.os.SystemClock.elapsedRealtime() - waitingSinceMs > 45_000L) {
            if (recoveryCount < 1 && gate.surfaceAttached) recover()
            else fail("CloudStream video initialization/buffering timed out. No synchronized video could be rendered; retry or choose another source.")
        }
    }
    fun applyAnimeEffects() {
        animeStatus = null
        val settings = PlayerSettingsRepository.uiState.value
        player?.setVideoEffects(com.nuvio.app.features.player.anime.AnimeShaders.exoVideoEffects(
            context, animeContent && settings.androidAnimeUpscaleEnabled,
            animeContent && settings.androidAnimeLineSharpenEnabled, animeTracker,
        ))
    }
    var embedded = emptyList<SubtitleData>()
    var subtitles = emptySet<SubtitleData>()
    var closed = false
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var hasAudioFocus = false
    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
            controller.pause()
        }
    }
    fun requestAudioFocus() {
        if (!hasAudioFocus) {
            @Suppress("DEPRECATION")
            val result = audioManager.requestAudioFocus(focusListener, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN)
            hasAudioFocus = result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        }
    }
    private fun activity(): Activity? {
        var current = context
        while (current is ContextWrapper) {
            if (current is Activity) return current
            current = current.baseContext
        }
        return current as? Activity
    }
    fun inPip(): Boolean = Build.VERSION.SDK_INT >= 26 && activity()?.isInPictureInPictureMode == true
    private fun select(subtitle: SubtitleData?) {
        sidecar.stopSidecarAddonSubtitle()
        core.setPreferredSubtitles(subtitle)
    }
    private fun externalSubtitle(url: String) {
        core.setPreferredSubtitles(null)
        val metadata = externalSubtitles.firstOrNull { it.url == url }
        fun failedSubtitle() {
            if (!closed) com.nuvio.app.core.ui.NuvioToastController.show("Subtitle could not be loaded or parsed. Select another track or retry.")
        }
        val started = sidecar.startSidecarAddonSubtitle(
            url, metadata?.headers.orEmpty(),
            rawBodyLoader = if (url.isLocalSubtitleUri()) ({
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    val uri = if (url.startsWith("/")) Uri.fromFile(java.io.File(url)) else Uri.parse(url)
                    requireNotNull(context.contentResolver.openInputStream(uri)).use { input ->
                        val bytes = java.io.ByteArrayOutputStream()
                        copySubtitleBounded(input, bytes)
                        com.nuvio.app.features.autosync.SubtitleCharsetDetector.decode(bytes.toByteArray())
                    }
                }
            }) else null,
            onFailure = ::failedSubtitle,
        )
        if (!started) failedSubtitle()
    }
    val controller = object : PlayerEngineController {
        override val playbackEngine = AndroidPlaybackEngine.CloudStream
        override val supportsNightMode = false
        override val supportsAudioDelay = true
        override val supportsAudioAmplification = true
        override fun setAudioDelayMs(delayMs: Int) {
            audioDelayUs = delayMs.coerceIn(AUDIO_DELAY_MIN_MS, AUDIO_DELAY_MAX_MS).toLong() * 1_000L
        }
        override fun setAudioAmplificationDb(db: Int) {
            amplificationDb = db.coerceIn(AUDIO_AMPLIFICATION_MIN_DB, AUDIO_AMPLIFICATION_MAX_DB)
        }
        override fun play() { gate.wantsPlayback = true; updatePlayback() }
        override fun pause() { gate.wantsPlayback = false; updatePlayback() }
        override fun seekTo(positionMs: Long) {
            if (closed || positionMs.coerceAtLeast(0) == player?.currentPosition) return
            invalidateVideo()
            core.seekTo(positionMs.coerceAtLeast(0))
        }
        override fun seekBy(offsetMs: Long) = seekTo((player?.currentPosition ?: 0L) + offsetMs)
        override fun retry() { gate.failed = false; reportPlaybackError(null); recoveryCount = 0; recover() }
        override fun setPlaybackSpeed(speed: Float) = core.setPlaybackSpeed(speed)
        override fun getVideoQualities(): List<PlayerVideoQuality> = player?.currentTracks?.groups.orEmpty()
            .flatMapIndexed { groupIndex, group ->
                if (group.type != C.TRACK_TYPE_VIDEO) emptyList() else (0 until group.length).mapNotNull { trackIndex ->
                    if (!group.isTrackSupported(trackIndex)) null else group.getTrackFormat(trackIndex).let { format ->
                        PlayerVideoQuality("$groupIndex:$trackIndex", format.width.takeIf { it > 0 },
                            format.height.takeIf { it > 0 }, format.codecs.orEmpty(), format.bitrate.toLong().takeIf { it > 0 })
                    }
                }
            }
        override fun selectVideoQuality(id: String?): Boolean {
            val exo = player ?: return false
            val builder = exo.trackSelectionParameters.buildUpon().clearOverridesOfType(C.TRACK_TYPE_VIDEO)
                .setMaxVideoSize(Int.MAX_VALUE, Int.MAX_VALUE).setMinVideoSize(0, 0)
            if (id != null) {
                val indices = id.split(':').mapNotNull(String::toIntOrNull)
                if (indices.size != 2) return false
                val group = exo.currentTracks.groups.getOrNull(indices[0]) ?: return false
                if (group.type != C.TRACK_TYPE_VIDEO || indices[1] !in 0 until group.length || !group.isTrackSupported(indices[1])) return false
                builder.setOverrideForType(TrackSelectionOverride(group.mediaTrackGroup, indices[1]))
            }
            exo.trackSelectionParameters = builder.build()
            return true
        }
        override suspend fun getMediaInfo(): PlayerMediaInfo {
            val video = player?.videoFormat
            val audio = player?.audioFormat
            return PlayerMediaInfo(
                videoCodec = video?.codecs ?: video?.sampleMimeType,
                videoWidth = video?.width?.takeIf { it > 0 }, videoHeight = video?.height?.takeIf { it > 0 },
                videoFrameRate = video?.frameRate?.takeIf { it > 0 }, videoBitrate = video?.bitrate?.takeIf { it > 0 },
                audioCodec = audio?.codecs ?: audio?.sampleMimeType,
                audioChannels = audio?.channelCount?.takeIf { it > 0 }, audioSampleRate = audio?.sampleRate?.takeIf { it > 0 },
            )
        }
        override suspend fun getChapters(): List<PlayerChapter> {
            chapters?.let { return it }
            return PlayerChapterReader.read(sourceUrl, PlayerPlaybackNetworking.createDataSourceFactory(context, sourceHeaders))
                .also { chapters = it }
        }
        override fun getAudioTracks(): List<AudioTrack> {
            val tracks = core.getVideoTracks()
            return tracks.allAudioTracks.mapIndexed { index, track -> AudioTrack(index, track.id ?: "$index",
                track.label ?: track.language ?: "Audio ${index + 1}", track.language, track == tracks.currentAudioTrack) }
        }
        override fun getSubtitleTracks(): List<SubtitleTrack> {
            val tracks = core.getVideoTracks()
            return embedded.mapIndexed { index, track -> SubtitleTrack(index, track.getId(), "${track.originalName} — Embedded",
                track.languageCode, tracks.currentTextTracks.any { it.id == track.url }) }
        }
        override fun applyAudioLanguagePreferences(languages: List<String>) { core.setPreferredAudioTrack(languages.firstOrNull()) }
        override fun selectAudioTrack(index: Int) {
            core.getVideoTracks().allAudioTracks.getOrNull(index)?.let { core.setPreferredAudioTrack(it.language, it.id, it.formatIndex) }
        }
        override fun selectSubtitleTrack(index: Int) = select(embedded.getOrNull(index))
        override fun setSubtitleUri(url: String) = externalSubtitle(url)
        override fun clearExternalSubtitle() = select(null)
        override fun clearExternalSubtitleAndSelect(trackIndex: Int) = selectSubtitleTrack(trackIndex)
        override fun setSubtitleDelayMs(delayMs: Int) {
            subtitleDelayMs = delayMs
            core.setSubtitleOffset(delayMs.toLong())
        }
        override fun applySubtitleStyle(style: SubtitleStyleState) {
            val caption = SubtitlesFragment.getCurrentSavedStyle().copy(
                foregroundColor = style.textColor.toArgb(), backgroundColor = style.backgroundColor.toArgb(),
                edgeColor = style.outlineColor.toArgb(), bold = style.bold,
                fixedTextSize = style.fontSizeSp.toFloat(), elevation = style.bottomOffset,
                removeCaptions = style.stripSdh,
                edgeType = if (style.outlineEnabled) CaptionStyleCompat.EDGE_TYPE_OUTLINE else CaptionStyleCompat.EDGE_TYPE_NONE,
                edgeSize = if (style.outlineEnabled) style.outlineWidth.toFloat() else null,
            )
            SubtitlesFragment.setCurrentStyle(caption)
            core.updateSubtitleStyle(caption)
        }
        override fun currentPlayerVolume(): PlayerAudioLevel = PlayerAudioLevel(player?.volume ?: 1f, player?.volume == 0f)
        override fun setPlayerVolume(level: Float): PlayerAudioLevel {
            player?.volume = level.coerceIn(0f, 1f); return currentPlayerVolume()
        }
        override fun setMuted(muted: Boolean) { if (muted != (player?.volume == 0f)) core.handleEvent(CSPlayerEvent.ToggleMute) }
        override fun setResizeMode(mode: PlayerResizeMode) = applyResizeMode(mode, force = true)
        override fun setVideoZoom(scale: Float) { view.videoSurfaceView?.apply { scaleX = scale; scaleY = scale } }
        override fun isPictureInPictureSupported(): Boolean = Build.VERSION.SDK_INT >= 26 && activity() != null
        override fun startPictureInPicture() {
            if (Build.VERSION.SDK_INT >= 26) runCatching {
                val params = PictureInPictureParams.Builder()
                core.getAspectRatio()?.takeIf { it.toFloat() in 0.42f..2.39f }?.let(params::setAspectRatio)
                activity()?.enterPictureInPictureMode(params.build())
            }
        }
        override fun requestSeekPreviewFrame(positionMs: Long, onResult: (PlayerSeekPreview?) -> Unit) {
            val duration = core.getDuration()?.takeIf { it > 0 }
            val image = duration?.let { core.getPreview((positionMs.toFloat() / it).coerceIn(0f, 1f)) }
            onResult(image?.let { PlayerSeekPreview(positionMs, it.asImageBitmap()) })
        }
    }
    fun close() {
        if (closed) return
        closed = true
        sidecar.stopSidecarAddonSubtitle()
        subtitleScope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
        mainHandler.removeCallbacksAndMessages(null)
        playerListener?.let { player?.removeListener(it) }
        playerListener = null
        player?.removeAnalyticsListener(frameAnalytics)
        (view.videoSurfaceView as? android.view.SurfaceView)?.holder?.removeCallback(surfaceCallback)
        view.player = null
        releaseAudioBoost?.invoke()
        releaseAudioBoost = null
        core.releaseCallbacks()
        core.release()
        @Suppress("DEPRECATION")
        audioManager.abandonAudioFocus(focusListener)
    }
}
