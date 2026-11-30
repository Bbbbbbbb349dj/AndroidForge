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
    sourceHeaders: Map<String, String>,
    externalSubtitles: List<StreamSubtitle>,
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
    val session = remember(sourceUrl, sourceAudioUrl, sourceHeaders, initialPositionRequestKey) {
        CloudStreamSession(context)
    }
    DisposableEffect(session, lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> if (!session.inPip()) session.controller.pause()
                Lifecycle.Event.ON_START -> if (play.value) session.controller.play()
                else -> Unit
            }
        }
        lifecycle.lifecycle.addObserver(observer)
        onDispose { lifecycle.lifecycle.removeObserver(observer); session.close() }
    }
    AndroidView(
        factory = { session.view }, modifier = modifier,
        update = { it.resizeMode = when (resizeMode) {
            PlayerResizeMode.Fit -> AspectRatioFrameLayout.RESIZE_MODE_FIT
            PlayerResizeMode.Fill -> AspectRatioFrameLayout.RESIZE_MODE_FILL
            PlayerResizeMode.Zoom -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
        } },
    )
    LaunchedEffect(session) {
        session.core.initCallbacks({ event ->
            if (!session.closed) when (event) {
                is PlayerAttachedEvent -> {
                    session.player = event.player as? ExoPlayer
                    session.view.player = session.player
                    // CloudStream renders cues through its own decoding/styling pipeline.
                    session.core.initSubtitles(session.view.subtitleView, null, SubtitlesFragment.getCurrentSavedStyle())
                }
                is EmbeddedSubtitlesFetchedEvent -> session.embedded = event.tracks.filter { isEnglishSubtitle(it.languageCode, it.originalName) }
                is ErrorEvent -> error.value(event.error.message ?: "CloudStream playback failed")
                is RequestAudioFocusEvent -> session.requestAudioFocus()
                else -> Unit
            }
        })
        onControllerReady(session.controller)
        try {
            val subtitles = externalSubtitles.filter { isEnglishSubtitle(it.language, it.name) }
                .map { session.subtitle(it.url, it.name ?: "English", it.headers.orEmpty()) }.toSet()
            session.subtitles = subtitles
            val local = sourceUrl.startsWith("file:") || sourceUrl.startsWith("content:")
            val link = if (local) null else newExtractorLink(
                source = "Nuvio", name = "Nuvio source", url = sourceUrl,
                type = when {
                    sourceUrl.substringBefore('?').endsWith(".m3u8", true) -> ExtractorLinkType.M3U8
                    sourceUrl.substringBefore('?').endsWith(".mpd", true) -> ExtractorLinkType.DASH
                    else -> ExtractorLinkType.VIDEO
                },
            ) {
                headers = sourceHeaders
                referer = sourceHeaders.entries.firstOrNull { it.key.equals("Referer", true) }?.value.orEmpty()
                if (!sourceAudioUrl.isNullOrBlank()) audioTracks = listOf(newAudioFile(sourceAudioUrl) { headers = sourceHeaders })
            }
            session.core.loadPlayer(context, false, link,
                if (local) ExtractorUri(Uri.parse(sourceUrl), "Nuvio video") else null,
                initialPositionMs, subtitles, null, play.value, preview = true)
        } catch (cancelled: CancellationException) { throw cancelled
        } catch (failure: Exception) { error.value(failure.message ?: "CloudStream could not open this source") }
    }
    LaunchedEffect(session, playWhenReady) {
        if (playWhenReady) session.controller.play() else session.controller.pause()
    }
    LaunchedEffect(session) {
        var resumeReported = false
        while (isActive && !session.closed) {
            val player = session.player
            if (player != null) {
                if (!resumeReported && player.playbackState == Player.STATE_READY) {
                    resumeReported = true
                    initialPositionRequestKey?.let { initialHandled.value(it, true) }
                    error.value(null)
                }
                snapshot.value(PlayerPlaybackSnapshot(
                    isLoading = player.playbackState == Player.STATE_BUFFERING || player.playbackState == Player.STATE_IDLE,
                    isOpening = !resumeReported,
                    isPlaying = player.isPlaying, isEnded = player.playbackState == Player.STATE_ENDED,
                    durationMs = player.duration.coerceAtLeast(0), positionMs = player.currentPosition.coerceAtLeast(0),
                    bufferedPositionMs = player.bufferedPosition.coerceAtLeast(0), playbackSpeed = player.playbackParameters.speed,
                    videoWidth = player.videoSize.width, videoHeight = player.videoSize.height,
                ))
            }
            delay(500)
        }
    }
}

@androidx.annotation.OptIn(UnstableApi::class)
private class CloudStreamSession(private val context: Context) {
    val core = CS3IPlayer().apply {
        cacheSize = 32L * 1024 * 1024
        simpleCacheSize = 128L * 1024 * 1024
        videoBufferMs = 60_000
    }
    val view = PlayerView(context).apply { useController = false; keepScreenOn = true }
    var player: ExoPlayer? = null
    var embedded = emptyList<SubtitleData>()
    var subtitles = emptySet<SubtitleData>()
    var closed = false
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var hasAudioFocus = false
    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        if (change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) {
            core.handleEvent(CSPlayerEvent.Pause)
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
    fun subtitle(url: String, name: String = "English", headers: Map<String, String> = emptyMap()) = SubtitleData(
        name, "", url,
        if (url.startsWith("file:") || url.startsWith("content:")) SubtitleOrigin.DOWNLOADED_FILE else SubtitleOrigin.URL,
        when (url.substringBefore('?').substringAfterLast('.').lowercase()) {
            "vtt" -> MimeTypes.TEXT_VTT
            "ass", "ssa" -> MimeTypes.TEXT_SSA
            "ttml", "xml" -> MimeTypes.APPLICATION_TTML
            else -> MimeTypes.APPLICATION_SUBRIP
        }, headers, "en",
    )
    private fun select(subtitle: SubtitleData?) {
        core.saveData()
        if (core.setPreferredSubtitles(subtitle)) core.reloadPlayer(context)
    }
    val controller = object : PlayerEngineController {
        override val playbackEngine = AndroidPlaybackEngine.CloudStream
        override val supportsNightMode = false
        override fun play() { if (!closed) core.handleEvent(CSPlayerEvent.Play) }
        override fun pause() { if (!closed) core.handleEvent(CSPlayerEvent.Pause) }
        override fun seekTo(positionMs: Long) = core.seekTo(positionMs.coerceAtLeast(0))
        override fun seekBy(offsetMs: Long) = core.seekTime(offsetMs)
        override fun retry() { core.saveData(); core.reloadPlayer(context) }
        override fun setPlaybackSpeed(speed: Float) = core.setPlaybackSpeed(speed)
        override fun getAudioTracks(): List<AudioTrack> {
            val tracks = core.getVideoTracks()
            return tracks.allAudioTracks.mapIndexed { index, track -> AudioTrack(index, track.id ?: "$index",
                track.label ?: track.language ?: "Audio ${index + 1}", track.language, track == tracks.currentAudioTrack) }
        }
        override fun getSubtitleTracks(): List<SubtitleTrack> {
            val tracks = core.getVideoTracks()
            return embedded.mapIndexed { index, track -> SubtitleTrack(index, track.getId(), track.originalName,
                track.languageCode, tracks.currentTextTracks.any { it.id == track.url }) }
        }
        override fun applyAudioLanguagePreferences(languages: List<String>) { core.setPreferredAudioTrack(languages.firstOrNull()) }
        override fun selectAudioTrack(index: Int) {
            core.getVideoTracks().allAudioTracks.getOrNull(index)?.let { core.setPreferredAudioTrack(it.language, it.id, it.formatIndex) }
        }
        override fun selectSubtitleTrack(index: Int) = select(embedded.getOrNull(index))
        override fun setSubtitleUri(url: String) {
            val sub = subtitle(url)
            subtitles = subtitles + sub
            core.setActiveSubtitles(subtitles)
            select(sub)
        }
        override fun clearExternalSubtitle() = select(null)
        override fun clearExternalSubtitleAndSelect(trackIndex: Int) = selectSubtitleTrack(trackIndex)
        override fun setSubtitleDelayMs(delayMs: Int) = core.setSubtitleOffset(delayMs.toLong())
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
        closed = true
        view.player = null
        core.releaseCallbacks()
        core.release()
        @Suppress("DEPRECATION")
        audioManager.abandonAudioFocus(focusListener)
    }
}
