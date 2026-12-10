package com.nuvio.app.features.player

import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Build
import android.os.SystemClock
import android.view.Surface
import android.view.TextureView
import android.graphics.SurfaceTexture
import android.graphics.Matrix
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.util.concurrent.atomic.AtomicBoolean

/** Independent Android NuPlayer/Stagefright backend. No bundled/keyed native SDK. */
@Composable
internal fun AndroidNativePlayerSurface(
    sourceUrl: String,
    headers: Map<String, String>,
    initialPositionMs: Long?,
    initialPositionRequestKey: String?,
    onInitialPositionHandled: (String, Boolean) -> Unit,
    playWhenReady: Boolean,
    resizeMode: PlayerResizeMode,
    modifier: Modifier,
    onControllerReady: (PlayerEngineController) -> Unit,
    onSnapshot: (PlayerPlaybackSnapshot) -> Unit,
    onError: (String?) -> Unit,
    onRequiresPrimaryRenderer: (positionMs: Long, externalSubtitle: String?) -> Unit,
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current
    var attempt by remember(sourceUrl, headers, initialPositionRequestKey) { mutableIntStateOf(0) }
    var resumeMs by remember(sourceUrl, headers, initialPositionRequestKey) { mutableLongStateOf(initialPositionMs ?: 0L) }
    // A same-source retry replaces the MediaPlayer, not the user's playback preferences.
    var volume by remember(sourceUrl, headers, initialPositionRequestKey) { mutableFloatStateOf(1f) }
    var muted by remember(sourceUrl, headers, initialPositionRequestKey) { mutableStateOf(false) }
    var playbackSpeed by remember(sourceUrl, headers, initialPositionRequestKey) { mutableFloatStateOf(1f) }
    var audioLanguages by remember(sourceUrl, headers, initialPositionRequestKey) { mutableStateOf(emptyList<String>()) }
    var selectedAudio by remember(sourceUrl, headers, initialPositionRequestKey) { mutableStateOf<Int?>(null) }
    var selectedText by remember(sourceUrl, headers, initialPositionRequestKey) { mutableStateOf<Int?>(null) }
    var retainedSubtitleStyle by remember(sourceUrl, headers, initialPositionRequestKey) { mutableStateOf(SubtitleStyleState.DEFAULT) }
    var retainedSubtitlePreferences by remember(sourceUrl, headers, initialPositionRequestKey) { mutableStateOf<NativeSubtitlePreferences?>(null) }
    key(sourceUrl, headers, initialPositionRequestKey, attempt) {
        val player = remember { MediaPlayer() }
        val progress = remember { PlaybackStartupProgress(playbackSessionIds.incrementAndGet(), SystemClock::elapsedRealtime) }
        val data = remember { PlaybackMediaDataSource(context, sourceUrl, headers, com.nuvio.app.core.network.MediaPriority.MEDIA, progress) }
        val disposed = remember { AtomicBoolean() }
        val workScope = rememberCoroutineScope()
        val preview = remember { AndroidSeekPreviewFrameExtractor(sourceUrl, headers, context) }
        var previewJob by remember { mutableStateOf<Job?>(null) }
        var prepared by remember { mutableStateOf(false) }
        var desiredPlay by remember { mutableStateOf(playWhenReady) }
        var playing by remember { mutableStateOf(false) }
        var ended by remember { mutableStateOf(false) }
        var buffering by remember { mutableStateOf(true) }
        var bufferedPercent by remember { mutableIntStateOf(0) }
        var seekable by remember { mutableStateOf(true) }
        val lastTextureFrame = remember { java.util.concurrent.atomic.AtomicLong() }
        val textureFrames = remember { java.util.concurrent.atomic.AtomicInteger() }
        var nominalVideoRate by remember { mutableFloatStateOf(0f) }
        var text by remember { mutableStateOf<String?>(null) }
        var subtitleDelay by remember { mutableIntStateOf(0) }
        var applyPreparedPreferences by remember { mutableStateOf<(() -> Unit)?>(null) }
        var lifecyclePaused by remember { mutableStateOf(false) }
        var nativeSurface by remember { mutableStateOf<Surface?>(null) }
        var texture by remember { mutableStateOf<TextureView?>(null) }
        val snapshotSink by rememberUpdatedState(onSnapshot)
        val errorSink by rememberUpdatedState(onError)
        val fallback by rememberUpdatedState(onRequiresPrimaryRenderer)
        fun position(): Long = if (prepared && !disposed.get()) runCatching { player.currentPosition.toLong() }.getOrDefault(resumeMs) else resumeMs
        fun tracks(type: Int): List<Pair<Int, MediaPlayer.TrackInfo>> = if (prepared && !disposed.get()) runCatching {
            player.trackInfo.mapIndexedNotNull { index, track -> (index to track).takeIf { track.trackType == type } }
        }.getOrDefault(emptyList()) else emptyList()
        fun seek(positionMs: Long) {
            resumeMs = positionMs.coerceAtLeast(0)
            progress.stage(PlaybackStartupStage.SEEKING)
            if (prepared && !disposed.get()) {
                if (Build.VERSION.SDK_INT >= 26) player.seekTo(resumeMs, MediaPlayer.SEEK_CLOSEST_SYNC)
                else player.seekTo(resumeMs.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
            }
        }
        val focus = remember { PlayerAudioFocus(context, { desiredPlay && !lifecyclePaused },
            { if (prepared && !disposed.get()) player.pause() },
            { if (prepared && !disposed.get() && !lifecyclePaused) player.start() }) }
        val nowPlaying = remember { AndroidPlayerNowPlayingController(context, AndroidPlayerNowPlayingController.PlaybackControls(
            play = { desiredPlay = true; if (prepared && !disposed.get() && !lifecyclePaused) player.start() },
            pause = { desiredPlay = false; if (prepared && !disposed.get()) player.pause() },
            seekTo = ::seek, seekBy = { seek(position() + it) })) }
        fun release() {
            if (!disposed.compareAndSet(false, true)) return
            progress.stage(PlaybackStartupStage.CANCELLED)
            data.cancel()
            previewJob?.cancel(); preview.release()
            focus.abandon(); nowPlaying.release()
            texture?.keepScreenOn = false
            prepared = false
            playing = false
            player.release()
            data.close()
            nativeSurface?.release()
        }
        var selectedResize by remember { mutableStateOf(resizeMode) }
        var manualZoom by remember { mutableFloatStateOf(1f) }
        LaunchedEffect(resizeMode) { selectedResize = resizeMode }
        fun updateTransform() {
            if (disposed.get()) return
            val view = texture ?: return
            val width = player.videoWidth
            val height = player.videoHeight
            if (width <= 0 || height <= 0 || view.width <= 0 || view.height <= 0) return
            val format = player.trackInfo.firstOrNull { it.trackType == MediaPlayer.TrackInfo.MEDIA_TRACK_TYPE_VIDEO }?.format
            fun metadata(key: String): Int? = runCatching { if (format?.containsKey(key) == true) format.getInteger(key) else null }.getOrNull()
            val sarW = metadata("sar-width")
            val sarH = metadata("sar-height")
            val sar = if (sarW != null && sarH != null && sarH > 0) sarW.toFloat() / sarH else 1f
            val rotation = metadata("rotation-degrees") ?: 0
            val display = effectiveVideoSize(width.toFloat(), height.toFloat(), sar, rotation)
            val rendered = videoRenderSize(display.width, display.height, view.width.toFloat(), view.height.toFloat(), selectedResize, manualZoom)
            val matrix = Matrix()
            matrix.setScale(rendered.width / view.width, rendered.height / view.height, view.width / 2f, view.height / 2f)
            view.setTransform(matrix)
            RenderingDiagnostics.video("Android Native", selectedResize, view.width, view.height, width, height, sar, rotation, rendered.width, rendered.height)
        }
        DisposableEffect(player) {
            player.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build())
            player.setOnPreparedListener {
                if (!disposed.get()) {
                    prepared = true
                    player.setVideoScalingMode(MediaPlayer.VIDEO_SCALING_MODE_SCALE_TO_FIT)
                    progress.tracks()
                    nominalVideoRate = player.trackInfo.firstOrNull { it.trackType == MediaPlayer.TrackInfo.MEDIA_TRACK_TYPE_VIDEO }?.let {
                        val format = it.format
                        runCatching { format?.getFloat(android.media.MediaFormat.KEY_FRAME_RATE) }.getOrNull()
                            ?: runCatching { format?.getInteger(android.media.MediaFormat.KEY_FRAME_RATE)?.toFloat() }.getOrNull()
                    } ?: 0f
                    if (resumeMs > 0) {
                        if (Build.VERSION.SDK_INT >= 26) player.seekTo(resumeMs, MediaPlayer.SEEK_CLOSEST_SYNC) else player.seekTo(resumeMs.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())
                    }
                    buffering = false
                    progress.stage(PlaybackStartupStage.WAITING_FOR_FIRST_FRAME)
                    applyPreparedPreferences?.invoke()
                    if (desiredPlay && !lifecyclePaused) player.start()
                    updateTransform()
                    initialPositionRequestKey?.let { onInitialPositionHandled(it, initialPositionMs != null) }
                    errorSink(null)
                }
            }
            player.setOnInfoListener { _, what, _ ->
                when (what) {
                    MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START -> { progress.firstFrame(); data.playing() }
                    MediaPlayer.MEDIA_INFO_BUFFERING_START -> { buffering = true; progress.stage(PlaybackStartupStage.BUFFERING) }
                    MediaPlayer.MEDIA_INFO_BUFFERING_END -> { buffering = false }
                    MediaPlayer.MEDIA_INFO_NOT_SEEKABLE -> { seekable = false }
                }
                false
            }
            player.setOnBufferingUpdateListener { _, percent -> bufferedPercent = percent }
            player.setOnCompletionListener { playing = false; ended = true; focus.abandon(); progress.stage(PlaybackStartupStage.COMPLETED) }
            player.setOnSeekCompleteListener { if (playing) progress.stage(PlaybackStartupStage.PLAYING) }
            player.setOnTimedTextListener { _, cue -> text = cue?.text }
            player.setOnVideoSizeChangedListener { _, _, _ -> updateTransform() }
            player.setOnErrorListener { _, what, extra ->
                if (!disposed.get()) {
                    resumeMs = position()
                    prepared = false
                    playing = false
                    buffering = false
                    progress.stage(PlaybackStartupStage.FAILED)
                    data.cancel()
                    val sourceFailure = data.failureMessage
                    if (sourceFailure != null) errorSink(sourceFailure)
                    else if (extra == MediaPlayer.MEDIA_ERROR_UNSUPPORTED) fallback(resumeMs, null)
                    else errorSink("Android native playback failed (media=$what, detail=$extra)")
                }
                true
            }
            onDispose { release() }
        }
        LaunchedEffect(player) {
            try {
                progress.stage(PlaybackStartupStage.CONNECTING)
                player.setDataSource(data)
                if (!disposed.get()) { progress.stage(PlaybackStartupStage.READING_MEDIA_HEADER); player.prepareAsync() }
            } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled
            } catch (error: Exception) {
                if (!disposed.get()) {
                    progress.stage(PlaybackStartupStage.FAILED)
                    buffering = false
                    data.cancel()
                    errorSink("Android native source opening failed: ${error.javaClass.simpleName}")
                }
            }
        }
        LaunchedEffect(player, playWhenReady) {
            desiredPlay = playWhenReady
            if (prepared && !disposed.get()) { if (playWhenReady && !lifecyclePaused) player.start() else player.pause() }
        }
        LaunchedEffect(player, resizeMode) { if (prepared) updateTransform() }
        DisposableEffect(player, lifecycle) {
            val observer = LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_STOP && prepared && !disposed.get()) {
                    val activity = context.nativePlayerActivity()
                    if (Build.VERSION.SDK_INT < 26 || activity?.isInPictureInPictureMode != true) { lifecyclePaused = true; player.pause() }
                } else if (event == Lifecycle.Event.ON_START && lifecyclePaused) {
                    lifecyclePaused = false
                    if (prepared && desiredPlay && !disposed.get()) player.start()
                }
            }
            PlayerPictureInPictureManager.registerPausePlaybackCallback { if (prepared && !disposed.get()) player.pause() }
            lifecycle.lifecycle.addObserver(observer)
            onDispose { lifecycle.lifecycle.removeObserver(observer); PlayerPictureInPictureManager.registerPausePlaybackCallback(null) }
        }
        LaunchedEffect(player) {
            val controller = object : PlayerEngineController {
                fun reapplyPreferences() {
                    if (!disposed.get()) player.setVolume(if (muted) 0f else volume, if (muted) 0f else volume)
                    if (playbackSpeed != 1f) player.playbackParams = player.playbackParams.setSpeed(playbackSpeed)
                    applyAudioLanguagePreferences(audioLanguages)
                    retainedSubtitlePreferences?.let { value -> applySubtitlePreferences(value.language, value.secondary,
                        value.forced, false, false, value.custom) }
                    selectedAudio?.let { index -> if (tracks(MediaPlayer.TrackInfo.MEDIA_TRACK_TYPE_AUDIO).any { it.first == index }) player.selectTrack(index) }
                    selectedText?.let { index -> selectSubtitleTrack(index) }
                    applySubtitleStyle(retainedSubtitleStyle)
                }
                override fun readVideoOutputGeometry(onResult: (PlayerVideoOutputGeometry?) -> Unit) {
                    val view = texture
                    if (view == null || disposed.get() || view.width <= 0 || view.height <= 0) { onResult(null); return }
                    val bounds = android.graphics.RectF(0f, 0f, view.width.toFloat(), view.height.toFloat())
                    view.getTransform(Matrix()).mapRect(bounds)
                    onResult(PlayerVideoOutputGeometry(view.width.toFloat(), view.height.toFloat(), bounds.width(), bounds.height(),
                        "Android TextureView buffer matrix"))
                }
                override fun setResizeMode(mode: PlayerResizeMode) { selectedResize = mode; updateTransform() }
                override fun setVideoZoom(scale: Float) { manualZoom = scale.coerceIn(.8f, 4f); updateTransform() }
                override val playbackEngine = AndroidPlaybackEngine.AndroidNative
                override val supportsNightMode = false
                override fun play() { desiredPlay = true; if (prepared && !disposed.get() && !lifecyclePaused) player.start() }
                override fun pause() { desiredPlay = false; if (prepared && !disposed.get()) player.pause() }
                override fun seekTo(positionMs: Long) = seek(positionMs)
                override fun requestSeekPreviewFrame(positionMs: Long, onResult: (PlayerSeekPreview?) -> Unit) {
                    previewJob?.cancel(); preview.cancel()
                    previewJob = workScope.launch {
                        val frame = withContext(Dispatchers.IO) { preview.extract(positionMs) }
                        if (isActive && !disposed.get()) onResult(frame)
                    }
                }
                override fun updateNowPlayingMetadata(info: PlayerNowPlayingInfo) { nowPlaying.updateMetadata(info) }
                override fun clearNowPlayingInfo() { nowPlaying.clear() }
                override fun seekBy(offsetMs: Long) = seekTo((position() + offsetMs).coerceAtLeast(0))
                override fun retry() { resumeMs = position(); attempt++ }
                override fun abortStartup() { data.cancel(); previewJob?.cancel(); preview.cancel(); if (prepared && !disposed.get()) player.stop(); prepared = false; progress.stage(PlaybackStartupStage.FAILED) }
                override fun releaseForExit() = release()
                override fun startupProgress() = progress.snapshot()
                override fun startupDeadline() = progress.deadline()
                override fun setPlaybackSpeed(speed: Float) {
                    playbackSpeed = speed.coerceIn(.25f, 4f)
                    if (prepared && !disposed.get()) {
                        player.playbackParams = player.playbackParams.setSpeed(playbackSpeed)
                        if (!desiredPlay || lifecyclePaused) player.pause()
                    }
                }
                override fun getAudioTracks(): List<AudioTrack> = tracks(MediaPlayer.TrackInfo.MEDIA_TRACK_TYPE_AUDIO).map { (index, track) ->
                    AudioTrack(index, index.toString(), track.language ?: "Audio ${index + 1}", track.language, index == player.getSelectedTrack(MediaPlayer.TrackInfo.MEDIA_TRACK_TYPE_AUDIO))
                }
                override fun getSubtitleTracks(): List<SubtitleTrack> =
                    (tracks(MediaPlayer.TrackInfo.MEDIA_TRACK_TYPE_TIMEDTEXT) + tracks(MediaPlayer.TrackInfo.MEDIA_TRACK_TYPE_SUBTITLE)).map { (index, track) ->
                        SubtitleTrack(index, index.toString(), track.language ?: "Subtitle ${index + 1}", track.language,
                            index == player.getSelectedTrack(track.trackType),
                            isForced = runCatching { track.format?.getInteger(android.media.MediaFormat.KEY_IS_FORCED_SUBTITLE) == 1 }.getOrDefault(false))
                    }
                override fun applyAudioLanguagePreferences(languages: List<String>) {
                    audioLanguages = languages
                    getAudioTracks().firstOrNull { track -> languages.any { languageMatchesPreference(track.language, it) } }?.let { player.selectTrack(it.index) }
                }
                override fun currentPlayerVolume() = PlayerAudioLevel(volume, muted)
                override fun setPlayerVolume(level: Float): PlayerAudioLevel {
                    volume = level.coerceIn(0f, 1f)
                    if (!disposed.get()) player.setVolume(if (muted) 0f else volume, if (muted) 0f else volume)
                    return currentPlayerVolume()
                }
                override fun setMuted(mute: Boolean) {
                    muted = mute
                    if (!disposed.get()) player.setVolume(if (muted) 0f else volume, if (muted) 0f else volume)
                }
                override fun applySubtitlePreferences(preferredLanguage: String, secondaryPreferredLanguage: String?, useForcedSubtitles: Boolean,
                    autoSelectionApplied: Boolean, hasActiveSubtitle: Boolean, useCustomSubtitles: Boolean) {
                    retainedSubtitlePreferences = NativeSubtitlePreferences(preferredLanguage, secondaryPreferredLanguage, useForcedSubtitles, useCustomSubtitles)
                    if (!secondaryPreferredLanguage.isNullOrBlank() || useCustomSubtitles) {
                        com.nuvio.app.core.ui.NuvioToastController.show("Android Native does not support secondary or addon subtitle composition. Choose a compatible engine manually.")
                        return
                    }
                    if (autoSelectionApplied || hasActiveSubtitle || !prepared) return
                    if (preferredLanguage.lowercase() in setOf("none", "off", "disabled")) { clearExternalSubtitle(); return }
                    val forcedOnly = useForcedSubtitles || preferredLanguage.equals(SubtitleLanguageOption.FORCED, true)
                    getSubtitleTracks().firstOrNull { track ->
                        val native = player.trackInfo.getOrNull(track.index)
                        val forced = runCatching { native?.format?.getInteger(android.media.MediaFormat.KEY_IS_FORCED_SUBTITLE) == 1 }.getOrDefault(false)
                        (!forcedOnly || forced) && (preferredLanguage.equals(SubtitleLanguageOption.FORCED, true) || languageMatchesPreference(track.language, preferredLanguage))
                    }?.let { selectSubtitleTrack(it.index) }
                }
                override fun selectAudioTrack(index: Int) { selectedAudio = index; if (prepared && index >= 0) player.selectTrack(index) }
                override fun selectSubtitleTrack(index: Int) {
                    selectedText = index
                    if (index < 0) { clearExternalSubtitle(); return }
                    if (!prepared) return
                    // MediaPlayer does not expose WebVTT/TTML subtitle layouts through OnTimedText.
                    // Keep those on the existing primary renderer, never silently select an invisible track.
                    if (player.trackInfo.getOrNull(index)?.trackType == MediaPlayer.TrackInfo.MEDIA_TRACK_TYPE_SUBTITLE) {
                        com.nuvio.app.core.ui.NuvioToastController.show("Android Native does not expose this subtitle format. Select Media3 manually to use it.")
                    } else player.selectTrack(index)
                }
                override fun setSubtitleUri(url: String) {
                    // Rich sidecars keep the primary renderer's formatting/delay/appearance support.
                    com.nuvio.app.core.ui.NuvioToastController.show("External subtitles require a compatible subtitle renderer. Select Media3, VLC or libmpv manually.")
                }
                override fun clearExternalSubtitle() {
                    selectedText = -1
                    if (!prepared) return
                    listOf(MediaPlayer.TrackInfo.MEDIA_TRACK_TYPE_SUBTITLE, MediaPlayer.TrackInfo.MEDIA_TRACK_TYPE_TIMEDTEXT).forEach { type ->
                        player.getSelectedTrack(type).takeIf { it >= 0 }?.let { player.deselectTrack(it) }
                    }
                    text = null
                }
                override fun clearExternalSubtitleAndSelect(trackIndex: Int) { clearExternalSubtitle(); selectSubtitleTrack(trackIndex) }
                override fun setSubtitleDelayMs(delayMs: Int) {
                    if (delayMs == 0) subtitleDelay = 0
                    if (delayMs != 0) com.nuvio.app.core.ui.NuvioToastController.show("Android Native timed-text delay is not supported by MediaPlayer; use a compatible engine for delayed subtitles.")
                }
                override fun applySubtitleStyle(style: SubtitleStyleState) {
                    retainedSubtitleStyle = style

                }
            }
            applyPreparedPreferences = controller::reapplyPreferences
            onControllerReady(controller)
            if (prepared) controller.reapplyPreferences()
            while (isActive && !disposed.get()) {
                if (disposed.get()) break
                val at = position()
                val duration = if (prepared) player.duration.toLong().coerceAtLeast(0) else 0
                playing = prepared && player.isPlaying
                if (playing && player.videoWidth == 0 && at > 0) { progress.audioStarted(); data.playing() }
                val info = org.json.JSONObject().put("engine", "Android native (NuPlayer/Stagefright)")
                    .put("videoWidth", if (prepared) player.videoWidth else 0).put("videoHeight", if (prepared) player.videoHeight else 0)
                    .put("decoder_selection", "platform-selected; exact decoder not exposed on all Android versions")
                if (Build.VERSION.SDK_INT >= 26 && prepared) {
                    val metrics = player.metrics
                    metrics?.getString("android.media.mediaplayer.video.codec")?.let { info.put("videoCodec", it) }
                    metrics?.getString("android.media.mediaplayer.audio.codec")?.let { info.put("audioCodec", it) }
                }
                val snapshot = PlayerPlaybackSnapshot(startupProgress = progress.snapshot(), seekable = prepared && seekable && duration > 0,
                    isLoading = !prepared || buffering, isOpening = !prepared, isPlaying = playing, isEnded = ended,
                    durationMs = duration, positionMs = at, bufferedPositionMs = maxOf(at, duration * bufferedPercent / 100), playbackSpeed = playbackSpeed,
                    videoWidth = if (prepared) player.videoWidth else 0, videoHeight = if (prepared) player.videoHeight else 0,
                    mediaInfoJson = PlaybackTransferStats.append(info.toString(), progress.snapshot()))
                data.buffer((snapshot.bufferedPositionMs - at).coerceAtLeast(0))
                if (playing) focus.request()
                val frameAt = lastTextureFrame.get()
                if (playing && !buffering && textureFrames.get() > 50 && nominalVideoRate >= 5f && frameAt > 0 && SystemClock.elapsedRealtime() - frameAt > 15_000 &&
                    texture?.isAttachedToWindow == true && player.videoWidth > 0) {
                    errorSink(null)
                    fallback(at, null)
                    break
                }
                if (!playing || buffering) lastTextureFrame.set(SystemClock.elapsedRealtime())
                texture?.keepScreenOn = playing || buffering
                nowPlaying.syncPlayback(snapshot)
                if (!disposed.get()) snapshotSink(snapshot)
                delay(250)
            }
        }
        Box(modifier) {
            AndroidView(modifier = Modifier.fillMaxSize(), factory = { viewContext ->
                TextureView(viewContext).apply {
                    texture = this
                    surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                        override fun onSurfaceTextureAvailable(surfaceTexture: SurfaceTexture, width: Int, height: Int) {
                            nativeSurface?.release()
                            nativeSurface = Surface(surfaceTexture)
                            if (!disposed.get()) player.setSurface(nativeSurface)
                            if (prepared) updateTransform()
                        }
                        override fun onSurfaceTextureSizeChanged(surfaceTexture: SurfaceTexture, width: Int, height: Int) { if (prepared) updateTransform() }
                        override fun onSurfaceTextureDestroyed(surfaceTexture: SurfaceTexture): Boolean {
                            if (!disposed.get()) player.setSurface(null)
                            nativeSurface?.release(); nativeSurface = null
                            return true
                        }
                        override fun onSurfaceTextureUpdated(surfaceTexture: SurfaceTexture) {
                            lastTextureFrame.set(SystemClock.elapsedRealtime())
                            textureFrames.incrementAndGet()
                            if (prepared && progress.snapshot().firstFrameAtMs == null) { progress.firstFrame(); data.playing() }
                        }
                    }
                }
            })
            text?.let { cue ->
                StyledSubtitleOverlay(StyledSubtitleCues(listOf(StyledSubtitleBlock(androidx.compose.ui.text.AnnotatedString(cue)))),
                    retainedSubtitleStyle, videoAspectRatio = if (prepared && player.videoHeight > 0) player.videoWidth.toFloat() / player.videoHeight else 0f,
                    videoResizeMode = selectedResize, videoPixelWidth = if (prepared) player.videoWidth else 0,
                    videoPixelHeight = if (prepared) player.videoHeight else 0, videoZoom = manualZoom)
            }
        }
    }
}

private data class NativeSubtitlePreferences(val language: String, val secondary: String?, val forced: Boolean, val custom: Boolean)

private tailrec fun android.content.Context.nativePlayerActivity(): android.app.Activity? = when (this) {
    is android.app.Activity -> this
    is android.content.ContextWrapper -> baseContext.nativePlayerActivity()
    else -> null
}
