package com.nuvio.app.features.player

import com.nuvio.app.core.diagnostics.Observability

import com.nuvio.app.core.auth.findCause

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.text.SpannableString
import android.net.Uri
import android.util.Log
import android.util.TypedValue
import android.graphics.RectF
import android.os.Build
import android.os.Handler
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.util.AttributeSet
import android.view.SurfaceHolder
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import com.nuvio.app.features.streams.redactedForLogs
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.getString
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.C
import androidx.media3.common.Effect
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.VideoSize
import androidx.media3.common.text.Cue
import androidx.media3.common.text.CueGroup
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.media3.exoplayer.ForwardingRenderer
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.audio.AudioRendererEventListener
import androidx.media3.exoplayer.mediacodec.MediaCodecInfo
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.LoadEventInfo
import androidx.media3.exoplayer.source.MediaLoadData
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.text.TextOutput
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.exoplayer.video.VideoRendererEventListener
import androidx.media3.extractor.DefaultExtractorsFactory
import androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory
import androidx.media3.extractor.ts.TsExtractor
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import androidx.media3.ui.SubtitleView
import androidx.media3.ui.CaptionStyleCompat
import com.nuvio.app.features.audiosync.AudioSyncFallback
import com.nuvio.app.features.audiosync.AudioSyncSettings
import com.nuvio.app.features.audiosync.AudioSyncTaps
import com.nuvio.app.features.audiosync.MpvAudioSyncHost
import com.nuvio.app.features.autosync.AutoSyncExtractorsFactory
import com.nuvio.app.features.autosync.AutoSyncPreferencesRepository
import com.nuvio.app.features.autosync.LIBMPV_AUTOSYNC_FILE_PREFIX
import com.nuvio.app.features.autosync.rememberAutoSyncCoordinator
import com.nuvio.app.features.player.aiostreams.AiostreamsAss
import com.nuvio.app.features.player.aiostreams.AiostreamsAssEngine
import com.nuvio.app.features.player.swdecoder.SoftwareVideoRenderer
import com.nuvio.app.features.usenet.UsenetPlayback
import com.nuvio.app.features.player.bluray.BlurayPlaybackSession
import com.nuvio.app.features.autosync.rememberLibmpvAutoSyncCoordinator
import com.nuvio.app.R
import com.nuvio.app.core.logging.InAppLogger
import com.nuvio.app.features.settings.NuvioEnhancedSettingsRepository
import com.nuvio.app.features.streams.normalizeStreamType
import `is`.xyz.mpv.BaseMPVView
import `is`.xyz.mpv.MPV
import `is`.xyz.mpv.MPVNode
import `is`.xyz.mpv.Utils
import com.nuvio.tv.libass.media.widget.AssSubtitleSurfaceView
import kotlinx.coroutines.delay
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executors
import androidx.media3.decoder.ffmpeg.FfmpegAudioRenderer
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.atomic.AtomicLong

private const val TAG = "NuvioPlayer"
private const val PLAYER_DIAGNOSTIC_TAG = "NuvioPlayerDiag"

internal val playbackSessionIds = AtomicLong()

private class PlaybackDiagnostics {
    var prepareStartedAtMs: Long = 0L
    var attempt: Int = 0
}

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
actual fun PlatformPlayerSurface(
    sourceUrl: String,
    sourceAudioUrl: String?,
    sourceHeaders: Map<String, String>,
    sourceResponseHeaders: Map<String, String>,
    externalSubtitles: List<com.nuvio.app.features.streams.StreamSubtitle>,
    streamType: String?,
    useYoutubeChunkedPlayback: Boolean,
    modifier: Modifier,
    playWhenReady: Boolean,
    initialPositionMs: Long?,
    initialPositionRequestKey: String?,
    resizeMode: PlayerResizeMode,
    playbackEngine: AndroidPlaybackEngine?,
    animeContent: Boolean,
    useNativeController: Boolean,
    discPlaybackEnabled: Boolean,
    liveStream: Boolean,
    onInitialPositionHandled: (key: String, handled: Boolean) -> Unit,
    onControllerReady: (PlayerEngineController) -> Unit,
    onSnapshot: (PlayerPlaybackSnapshot) -> Unit,
    onError: (String?) -> Unit,
) {
    var regularMedia = false
    if (isLocalPlaybackUri(sourceUrl)) {
        val app = LocalContext.current.applicationContext
        var detectedMime by remember(sourceUrl) { mutableStateOf<String?>(null) }
        val report = rememberUpdatedState(onError)
        LaunchedEffect(sourceUrl) {
            try {
                detectedMime = withContext(Dispatchers.IO) { inspectLocalPlaybackInput(app,sourceUrl) }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                report.value(com.nuvio.app.features.downloads.localProblem(error))
            }
        }
        if (detectedMime == null) return
        regularMedia = detectedMime != "video/*"
    }
    val playerSettings = remember {
        PlayerSettingsRepository.ensureLoaded()
        PlayerSettingsRepository.uiState.value
    }
    val playerSourceKey = listOf(
        sourceUrl,
        sourceAudioUrl.orEmpty(),
        sanitizePlaybackHeaders(sourceHeaders),
        sanitizePlaybackResponseHeaders(sourceResponseHeaders),
        normalizeStreamType(streamType).orEmpty(),
        useYoutubeChunkedPlayback,
        initialPositionRequestKey.orEmpty(),
    )

    val castBridge = rememberPlayerCastBridge(enabled = !useYoutubeChunkedPlayback)
    if (castBridge != null) {
        SideEffect {
            castBridge.bind(
                source = PlayerCastSource(
                    url = sourceUrl,
                    audioUrl = sourceAudioUrl,
                    responseHeaders = sanitizePlaybackResponseHeaders(sourceResponseHeaders),
                    streamType = streamType,
                    initialPositionMs = initialPositionMs,
                ),
                snapshotSink = onSnapshot,
                controllerSink = onControllerReady,
            )
        }
    }
    val surfaceOnControllerReady: (PlayerEngineController) -> Unit =
        if (castBridge != null) castBridge::onLocalControllerReady else onControllerReady
    val surfaceOnSnapshot: (PlayerPlaybackSnapshot) -> Unit =
        if (castBridge != null) castBridge::onLocalSnapshot else onSnapshot
    val requestedEngine = playbackEngine ?: playerSettings.androidPlaybackEngine
    var activeEngine by remember(playerSourceKey, requestedEngine) {
        mutableStateOf(if (ProviderPlaybackTransport.find(sourceUrl, sourceHeaders) != null)
            ResolvedAndroidPlaybackEngine.ExoPlayer else requestedEngine.initialAndroidEngine(sourceUrl))
    }
    var engineAutoEscalated by remember(playerSourceKey, requestedEngine) { mutableStateOf(false) }
    val surfaceOnError: (String?) -> Unit = { message ->
        // Nuvio Enhanced Player Core v2: the surface only REPORTS. All recovery runs once
        // in PlayerScreenRuntimeUi.onError — expired-link refresh -> source fallback ->
        // codec-gated engine switch (position preserved) -> error. A surface-side engine
        // flip here would skip source fallback and could lose the playback position.
        if (message == null || castBridge?.isCasting != true) {
            onError(message)
        }
    }

    LaunchedEffect(activeEngine, playerSourceKey, requestedEngine) {
        InAppLogger.info(
            "Player/Android",
            "engine=$activeEngine configured=$requestedEngine url=${InAppLogger.redactUrl(sourceUrl)} " +
                "audio=${!sourceAudioUrl.isNullOrBlank()} subtitles=${externalSubtitles.size} " +
                "streamType=${normalizeStreamType(streamType) ?: "unknown"}",
        )
    }

    val preparationScope = rememberCoroutineScope()
    val preparationContext = LocalContext.current
    var preparedSource by remember(playerSourceKey) { mutableStateOf<String?>(null) }
    var preparedPosition by remember(playerSourceKey) { mutableStateOf<Long?>(null) }
    var preparationMessage by remember(playerSourceKey) { mutableStateOf<String?>(null) }
    var preparationJob by remember(playerSourceKey) { mutableStateOf<Job?>(null) }
    var preparationSnapshot by remember(playerSourceKey) { mutableStateOf(PlayerPlaybackSnapshot()) }
    var preparationActiveController by remember(playerSourceKey) { mutableStateOf<PlayerEngineController?>(null) }
    var preparedControllerSource by remember(playerSourceKey) { mutableStateOf<String?>(null) }
    var preparedSeekPending by remember(playerSourceKey) { mutableStateOf(false) }
    var nativePendingSubtitle by remember(playerSourceKey) { mutableStateOf<String?>(null) }
    val effectiveSource = preparedSource ?: sourceUrl
    val latestPreparedSource by rememberUpdatedState(preparedSource)
    DisposableEffect(playerSourceKey) { onDispose { preparationJob?.cancel(); LocalCompatibilityPreparation.deletePrepared(preparationContext, latestPreparedSource) } }
    val preparationController: (PlayerEngineController) -> Unit = { engineController ->
        preparationActiveController = engineController
        preparedControllerSource = effectiveSource
        surfaceOnControllerReady(object : PlayerEngineController by engineController {
            override val supportsCompatibilityPreparation: Boolean get() = PlaybackDrmRegistry.forUrl(sourceUrl) == null &&
                !liveStream && isProgressivePlaybackSource(sourceUrl, sourceResponseHeaders, streamType)
            override fun prepareCompatibilityCopy(mode: CompatibilityPreparationMode): Boolean {
                if (!supportsCompatibilityPreparation || preparationJob?.isActive == true) return false
                preparedPosition = preparationSnapshot.positionMs
                engineController.pause()
                preparationJob = preparationScope.launch {
                    try {
                        val local = LocalCompatibilityPreparation.prepare(preparationContext, sourceUrl, sourceHeaders, mode) { message -> preparationScope.launch(Dispatchers.Main.immediate) { preparationMessage = message } }
                        preparedSeekPending = true
                        LocalCompatibilityPreparation.deletePrepared(preparationContext, preparedSource)
                        preparedSource = local.toString()
                        activeEngine = ResolvedAndroidPlaybackEngine.ExoPlayer
                        preparedPosition = preparedPosition ?: 0L
                    } catch (cancelled: kotlinx.coroutines.CancellationException) {
                        preparationMessage = "Offline preparation cancelled; original source preserved"
                        throw cancelled
                    } catch (error: Exception) {
                        val detail = if (error is androidx.media3.transformer.ExportException) "export code ${error.errorCode}" else error.javaClass.simpleName
                        preparationMessage = "Offline preparation failed: $detail. Original source preserved."
                    }
                }
                return true
            }
            override fun cancelCompatibilityPreparation(): Boolean {
                val active = preparationJob?.takeIf { it.isActive } ?: return false
                active.cancel()
                return true
            }
            override fun releaseForExit() { preparationJob?.cancel(); engineController.releaseForExit() }
        })
    }
    val preparationOnSnapshot: (PlayerPlaybackSnapshot) -> Unit = { observed ->
        preparationSnapshot = observed
        if (preparationActiveController?.playbackEngine == AndroidPlaybackEngine.ExoPlayer && !observed.isOpening && !observed.isLoading) {
            nativePendingSubtitle?.let { subtitle -> nativePendingSubtitle = null; preparationActiveController?.setSubtitleUri(subtitle) }
        }
        if (preparedSeekPending && preparedSource != null && preparedControllerSource == preparedSource && !observed.isOpening && !observed.isLoading) {
            preparedSeekPending = false
            preparedPosition?.takeIf { it > 0 }?.let { preparationActiveController?.seekTo(it) }
            if (playWhenReady) preparationActiveController?.play()
        }
        val info = try { org.json.JSONObject(observed.mediaInfoJson) } catch (_: Exception) { org.json.JSONObject() }
        preparationMessage?.let { info.put("preparation", it) }
        surfaceOnSnapshot(observed.copy(mediaInfoJson = info.toString()))
    }
    val offline = isLocalPlaybackUri(effectiveSource)
    val playbackAudio = sourceAudioUrl?.takeIf { preparedSource == null && (!offline || isLocalPlaybackUri(it)) }
    val unsupportedHeaders = !offline && sourceHeaders.keys.any {
        it.lowercase() !in setOf("user-agent", "referer", "referrer", "cookie")
    }
    when (activeEngine) {
        ResolvedAndroidPlaybackEngine.VLC -> {
            if (PlaybackDrmRegistry.forUrl(sourceUrl) != null || useYoutubeChunkedPlayback || unsupportedHeaders) {
                LaunchedEffect(playerSourceKey) { activeEngine = ResolvedAndroidPlaybackEngine.ExoPlayer }
            } else VlcPlayerSurface(
                sourceUrl = effectiveSource, sourceAudioUrl = playbackAudio, headers = if (offline) emptyMap() else sourceHeaders,
                modifier = modifier, playWhenReady = playWhenReady && castBridge?.isCasting != true,
                initialPositionMs = preparedPosition ?: initialPositionMs, initialPositionRequestKey = initialPositionRequestKey,
                resizeMode = resizeMode, onInitialPositionHandled = onInitialPositionHandled,
                onControllerReady = preparationController, onSnapshot = preparationOnSnapshot, onError = { message ->
                    if (message != null && activeEngine == ResolvedAndroidPlaybackEngine.VLC &&
                        !engineAutoEscalated && playerSettings.autoSwitchPlaybackEngineOnError) {
                        engineAutoEscalated = true
                        preparationSnapshot.positionMs.takeIf { it > 0 }?.let { preparedPosition = it }
                        activeEngine = ResolvedAndroidPlaybackEngine.ExoPlayer
                        surfaceOnError(null)
                    } else surfaceOnError(message)
                },
            )
        }
        ResolvedAndroidPlaybackEngine.AndroidNative -> {
            if (PlaybackDrmRegistry.forUrl(sourceUrl) != null || !sourceAudioUrl.isNullOrBlank() ||
                useYoutubeChunkedPlayback || !isProgressivePlaybackSource(effectiveSource, sourceResponseHeaders, streamType)) {
                LaunchedEffect(playerSourceKey) { activeEngine = ResolvedAndroidPlaybackEngine.ExoPlayer }
            } else AndroidNativePlayerSurface(
                sourceUrl = effectiveSource, headers = sourceHeaders, initialPositionMs = preparedPosition ?: initialPositionMs,
                initialPositionRequestKey = if (preparedSource != null) "prepared:$preparedSource" else initialPositionRequestKey,
                onInitialPositionHandled = onInitialPositionHandled,
                playWhenReady = playWhenReady && castBridge?.isCasting != true, resizeMode = resizeMode, modifier = modifier,
                onControllerReady = preparationController, onSnapshot = preparationOnSnapshot, onError = surfaceOnError,
                onRequiresPrimaryRenderer = { position, subtitle ->
                    preparedPosition = position
                    nativePendingSubtitle = subtitle
                    activeEngine = ResolvedAndroidPlaybackEngine.ExoPlayer
                },
            )
        }
        ResolvedAndroidPlaybackEngine.ExoPlayer -> ExoPlayerSurface(
            sourceUrl = effectiveSource,
            sourceAudioUrl = playbackAudio,
            sourceHeaders = if (offline) emptyMap() else sourceHeaders,
            sourceResponseHeaders = sourceResponseHeaders.takeIf { preparedSource == null && !offline } ?: emptyMap(),
            externalSubtitles = externalSubtitles,
            streamType = streamType.takeIf { preparedSource == null && !offline },
            useYoutubeChunkedPlayback = useYoutubeChunkedPlayback && preparedSource == null,
            modifier = modifier,
            playWhenReady = playWhenReady && castBridge?.isCasting != true,
            initialPositionMs = preparedPosition ?: initialPositionMs,
            initialPositionRequestKey = if (preparedSource != null) "prepared:$preparedSource" else initialPositionRequestKey,
            resizeMode = resizeMode,
            useNativeController = useNativeController,
            animeContent = animeContent,
            liveStream = liveStream,
            discPlaybackEnabled = discPlaybackEnabled && !regularMedia,
            onInitialPositionHandled = onInitialPositionHandled,
            onControllerReady = preparationController,
            onSnapshot = preparationOnSnapshot,
            recoverMatroska = { position ->
                val allowed = activeEngine == ResolvedAndroidPlaybackEngine.ExoPlayer &&
                    !engineAutoEscalated && playerSettings.autoSwitchPlaybackEngineOnError &&
                    !unsupportedHeaders && !useYoutubeChunkedPlayback && castBridge?.isCasting != true &&
                    PlaybackDrmRegistry.forUrl(sourceUrl) == null && PlaybackDrmRegistry.forUrl(effectiveSource) == null &&
                    (offline || effectiveSource.startsWith("https://", true) || effectiveSource.startsWith("http://", true))
                if (allowed) {
                    engineAutoEscalated = true
                    preparedPosition = position.takeIf { it > 0 } ?: preparationSnapshot.positionMs.coerceAtLeast(0L)
                    activeEngine = ResolvedAndroidPlaybackEngine.VLC
                    surfaceOnError(null)
                }
                allowed
            },
            onError = { message ->
                if (offline && message != null && activeEngine == ResolvedAndroidPlaybackEngine.ExoPlayer &&
                    !engineAutoEscalated && playerSettings.autoSwitchPlaybackEngineOnError &&
                    castBridge?.isCasting != true && PlaybackDrmRegistry.forUrl(effectiveSource)==null) {
                    engineAutoEscalated = true
                    preparationSnapshot.positionMs.takeIf { it > 0 }?.let { preparedPosition = it }
                    com.nuvio.app.core.diagnostics.Observability.event("playback","offline-media3-to-vlc")
                    activeEngine = ResolvedAndroidPlaybackEngine.VLC
                    surfaceOnError(null)
                } else surfaceOnError(message)
            },
        )
        ResolvedAndroidPlaybackEngine.Libmpv -> {
            LaunchedEffect(initialPositionRequestKey) {
                initialPositionRequestKey?.let { key ->
                    onInitialPositionHandled(key, false)
                }
            }
            LibmpvPlayerSurface(
                sourceUrl = effectiveSource,
                animeContent = animeContent,
                sourceAudioUrl = sourceAudioUrl.takeIf { preparedSource == null },
                sourceHeaders = sourceHeaders,
                externalSubtitles = externalSubtitles,
                modifier = modifier,
                playWhenReady = playWhenReady && castBridge?.isCasting != true,
                resizeMode = resizeMode,
                videoOutput = playerSettings.androidLibmpvVideoOutput,
                hardwareDecodingEnabled = playerSettings.androidLibmpvHardwareDecodingEnabled,
                yuv420pEnabled = playerSettings.androidLibmpvYuv420pEnabled,
                preferredSubtitleLanguage = playerSettings.preferredSubtitleLanguage,
                onControllerReady = preparationController,
                onSnapshot = preparationOnSnapshot,
                onError = surfaceOnError,
            )
        }
    }
    if (castBridge != null) {
        PlayerCastOverlay(bridge = castBridge, modifier = modifier)
    }
}

private enum class ResolvedAndroidPlaybackEngine {
    VLC,
    AndroidNative,
    ExoPlayer,
    Libmpv,
}

private fun AndroidPlaybackEngine.initialAndroidEngine(source: String): ResolvedAndroidPlaybackEngine =
    when (this) {
        AndroidPlaybackEngine.Auto -> if (isLocalPlaybackUri(source)) ResolvedAndroidPlaybackEngine.VLC else ResolvedAndroidPlaybackEngine.ExoPlayer
        AndroidPlaybackEngine.VLC -> ResolvedAndroidPlaybackEngine.VLC
        AndroidPlaybackEngine.ExoPlayer -> ResolvedAndroidPlaybackEngine.ExoPlayer
        AndroidPlaybackEngine.Libmpv -> ResolvedAndroidPlaybackEngine.Libmpv
        AndroidPlaybackEngine.AndroidNative -> ResolvedAndroidPlaybackEngine.AndroidNative
    }

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
private fun ExoPlayerSurface(
    sourceUrl: String,
    sourceAudioUrl: String?,
    sourceHeaders: Map<String, String>,
    sourceResponseHeaders: Map<String, String>,
    externalSubtitles: List<com.nuvio.app.features.streams.StreamSubtitle>,
    streamType: String?,
    useYoutubeChunkedPlayback: Boolean,
    modifier: Modifier,
    playWhenReady: Boolean,
    initialPositionMs: Long?,
    initialPositionRequestKey: String?,
    resizeMode: PlayerResizeMode,
    useNativeController: Boolean,
    animeContent: Boolean,
    liveStream: Boolean,
    discPlaybackEnabled: Boolean,
    onInitialPositionHandled: (key: String, handled: Boolean) -> Unit,
    onControllerReady: (PlayerEngineController) -> Unit,
    onSnapshot: (PlayerPlaybackSnapshot) -> Unit,
    recoverMatroska: (Long) -> Boolean,
    onError: (String?) -> Unit,
) {
    val latestMatroskaRecovery = rememberUpdatedState(recoverMatroska)
    val latestAnimeContent = rememberUpdatedState(animeContent)
    var videoEffectsNeeded by remember(sourceUrl) { mutableStateOf(false) }
    var animeRebuildGeneration by remember(sourceUrl) { mutableStateOf(0) }
    var rendererRecoveryCount by remember(sourceUrl, sourceHeaders, initialPositionRequestKey) { mutableStateOf(0) }
    val exoVideoEffects = remember(sourceUrl) { ExoVideoEffectsHolder() }
    var attachedAddonSubtitleConfig by remember(sourceUrl) { mutableStateOf<MediaItem.SubtitleConfiguration?>(null) }
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val latestOnSnapshot = rememberUpdatedState(onSnapshot)
    val latestOnError = rememberUpdatedState(onError)
    val latestOnInitialPositionHandled = rememberUpdatedState(onInitialPositionHandled)
    val latestPlayWhenReady = rememberUpdatedState(playWhenReady)
    val coroutineScope = rememberCoroutineScope()
    var animeStatus by remember(sourceUrl) { mutableStateOf<AnimeEnhancementStatus?>(null) }
    val animeTracker = remember(sourceUrl) {
        com.nuvio.app.features.player.anime.AnimeShaderStatusTracker { animeStatus = it }
    }
    val liveAnimeSettings by PlayerSettingsRepository.uiState.collectAsStateWithLifecycle()

    val playerSettings = remember {
        PlayerSettingsRepository.ensureLoaded()
        PlayerSettingsRepository.uiState.value
    }

    // Memory-safe buffer is an Enhanced setting, read once like playerSettings.
    // The LoadControl is fixed when ExoPlayer is created, so toggling it
    // takes effect the next time playback starts, not mid-playback.
    val memorySafeBufferEnabled = remember {
        NuvioEnhancedSettingsRepository.ensureLoaded()
        NuvioEnhancedSettingsRepository.uiState.value.androidMemorySafeBufferEnabled
    }

    val sanitizedSourceHeaders = remember(sourceHeaders) {
        sanitizePlaybackHeaders(sourceHeaders)
    }
    val sanitizedSourceResponseHeaders = remember(sourceResponseHeaders) {
        sanitizePlaybackResponseHeaders(sourceResponseHeaders)
    }
    val normalizedStreamType = remember(streamType) {
        normalizeStreamType(streamType)
    }
    val useLibmpvAss = playerSettings.useLibmpvAss && AiostreamsAss.isAvailable
    val useLibass = playerSettings.useLibass && !useLibmpvAss
    val aiostreamsAss = remember {
        if (useLibmpvAss) AiostreamsAssEngine(context, playerSettings.tunnelingEnabled) else null
    }
    val libassRenderMode = playerSettings.libassRenderMode
    val playerSourceKey = listOf(
        sourceUrl,
        sourceAudioUrl.orEmpty(),
        sanitizedSourceHeaders,
        sanitizedSourceResponseHeaders,
        normalizedStreamType.orEmpty(),
        useYoutubeChunkedPlayback,
        initialPositionRequestKey.orEmpty(),
    )
    val playbackDiagnostics = remember(playerSourceKey) { PlaybackDiagnostics() }
    var subtitleDelayMs by remember(playerSourceKey) { mutableStateOf(0) }
    var selectedExternalSubtitleMimeType by remember(playerSourceKey) { mutableStateOf<String?>(null) }
    val seekPreviewExtractor = remember(playerSourceKey) {
        AndroidSeekPreviewFrameExtractor(sourceUrl, sanitizedSourceHeaders, context)
    }
    var seekPreviewJob by remember(playerSourceKey) { mutableStateOf<Job?>(null) }
    val latestSubtitleDelayMs = rememberUpdatedState(subtitleDelayMs)
    val latestExternalSubtitleMimeType = rememberUpdatedState(selectedExternalSubtitleMimeType)
    var playerViewRef by remember { mutableStateOf<PlayerView?>(null) }
    var videoAspectRatio by remember(playerSourceKey) { mutableStateOf(0f) }
    val latestVideoAspectRatio = rememberUpdatedState(videoAspectRatio)
    var currentSubtitleStyle by remember { mutableStateOf(SubtitleStyleState.DEFAULT) }
    val subtitlePresenter = remember(playerSourceKey) { SubtitleCuePresenter { currentSubtitleStyle } }
    var sidecarControllerRef by remember { mutableStateOf<SidecarSubtitleController?>(null) }
    val subtitleStyleGuard = remember { SubtitleStyleGuard() }
    // Player Core v2: finite decoder ladder — one re-prepare per rung, per source.
    var decoderRetryCount by remember(playerSourceKey) { mutableStateOf(0) }
    // An audio sink/decoder failure must not consume the video recovery ladder.
    var stereoAudioRecovery by remember(playerSourceKey) { mutableStateOf(false) }
    var performanceDirectOutput by remember(playerSourceKey) { mutableStateOf(false) }
    var slowVideoRecovery by remember(playerSourceKey) { mutableStateOf(false) }
    var avoidVideoDecoder by remember(playerSourceKey) { mutableStateOf<String?>(null) }
    var audioSinkStartedAtMs by remember(playerSourceKey) { mutableStateOf<Long?>(null) }
    var fallbackStartPositionMs by remember(playerSourceKey) { mutableStateOf<Long?>(null) }
    var initializedVideoDecoderName by remember(playerSourceKey) { mutableStateOf<String?>(null) }
    var initializedAudioDecoderName by remember(playerSourceKey) { mutableStateOf<String?>(null) }
    var playerChapters by remember(playerSourceKey) { mutableStateOf<List<PlayerChapter>>(emptyList()) }
    var chaptersProbeDone by remember(playerSourceKey) { mutableStateOf(false) }
    val audioDelayUs = remember { AtomicLong(0L) }
    val audioAmplificationDb = remember { AtomicInteger(AUDIO_AMPLIFICATION_MIN_DB) }
    val centerMixLevelDb = remember { AtomicInteger(0) }
    val ffmpegAudioRenderer = remember { AtomicReference<FfmpegAudioRenderer?>(null) }
    val nightMode = remember { AtomicReference(playerSettings.effectiveNightMode) }
    val effectiveDecoderPriority = when (decoderRetryCount) {
        1 -> DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON
        2 -> DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER
        else -> playerSettings.decoderPriority
    }
    val effectiveTunneling = playerSettings.tunnelingEnabled && decoderRetryCount == 0 && !stereoAudioRecovery && !performanceDirectOutput
    val forceSoftwareVideo = decoderRetryCount == 2
    val volumeBoostAudioProcessor = remember(playerSourceKey, stereoAudioRecovery) {
        PlayerOutputAudioProcessor(stereoDownmixEnabled = stereoAudioRecovery || !playerSettings.androidAudioPassthroughEnabled)
    }

    // Subtitle catalog updates must not replace the media item and re-prepare the video.
    // New user/auto selections attach through the sidecar subtitle controller instead.
    // Warm local container metadata off the UI thread before creating the engine.
    // Remote streams still prepare immediately, without an extra HEAD/probe request.
    var localHeaderReady by remember(sourceUrl) {
        mutableStateOf(!isLocalPlaybackUri(sourceUrl))
    }
    LaunchedEffect(sourceUrl) {
        if (!localHeaderReady) {
            withContext(Dispatchers.IO) {
                val local = playbackMediaItemFromUrl(sourceUrl, sanitizedSourceResponseHeaders, normalizedStreamType)
                com.nuvio.app.core.diagnostics.Observability.event("playback","offline-media3-open",
                    code=local.localConfiguration?.mimeType?.takeIf {it.startsWith("video/")}?.take(48) ?: "sniff")
            }
            localHeaderReady = true
        }
    }
    if (!localHeaderReady) return

    var resolvedMediaItem by remember(playerSourceKey) {
        mutableStateOf(
            playbackMediaItemFromUrl(
                url = sourceUrl,
                responseHeaders = sanitizedSourceResponseHeaders,
                streamType = normalizedStreamType,
            ).buildUpon()
                .setMediaId(sourceUrl)
                .apply {
                    // Local tracks stay in the picker. Load only a selected sidecar via setSubtitleUri.
                    val subtitleConfigs = if (isLocalPlaybackUri(sourceUrl)) emptyList() else startupSubtitleConfigurations(externalSubtitles)
                    if (subtitleConfigs.isNotEmpty()) {
                        setSubtitleConfigurations(subtitleConfigs)
                    }
                }
                .build(),
        )
    }

    val stallSession = remember(playerSourceKey) { PlaybackReopenSession(initialPositionMs) }
    var playbackResumeGeneration by remember(playerSourceKey) { mutableStateOf(0) }
    var probeAttempted by remember(playerSourceKey) { mutableStateOf(false) }

    val isLocalFileSource = remember(resolvedMediaItem) {
        resolvedMediaItem.isLocalFileSource()
    }

    val drm = remember(sourceUrl) { PlaybackDrmRegistry.forUrl(sourceUrl) }
    val drmSessionManagerProvider = remember(drm, sanitizedSourceHeaders) {
        drm?.exoDrmSessionManagerProvider(sanitizedSourceHeaders)
    }
    val startupProgress = remember(playerSourceKey) {
        PlaybackStartupProgress(playbackSessionIds.incrementAndGet(), SystemClock::elapsedRealtime)
    }
    val playbackCallScope = remember(startupProgress) { PlaybackCallScope(startup = true) }
    DisposableEffect(startupProgress) {
        onDispose {
            startupProgress.stage(PlaybackStartupStage.CANCELLED)
            playbackCallScope.close()
        }
    }
    val resourceIdentity = remember(startupProgress) { PlaybackResourceIdentity() }
    val networkBytesRead = remember(playerSourceKey) { AtomicLong(0L) }
    val networkSpeedSampler = remember(playerSourceKey) { ByteRateSampler() }
    val dataSourceFactory = remember(
        startupProgress,
        playbackCallScope,
        context,
        sourceUrl,
        sanitizedSourceHeaders,
        sanitizedSourceResponseHeaders,
        useYoutubeChunkedPlayback,
        externalSubtitles,
        liveStream,
    ) {
        if (isLocalFileSource && !discPlaybackEnabled && sourceAudioUrl.isNullOrBlank()) {
            // Dispatch SAF and plain files directly to Media3's ContentDataSource/FileDataSource.
            androidx.media3.datasource.DefaultDataSource.Factory(context)
        } else PlatformPlaybackDataSourceFactory.create(
            context = context,
            defaultRequestHeaders = sanitizedSourceHeaders,
            defaultResponseHeaders = sanitizedSourceResponseHeaders,
            useYoutubeChunkedPlayback = useYoutubeChunkedPlayback,
            useLongReadTimeout = isLoopbackPlaybackSource(sourceUrl),
            externalSubtitles = externalSubtitles,
            startupProgress = startupProgress,
            callScope = playbackCallScope,
            sourceUrl = sourceUrl,
        ).let { factory ->
            if (resolvedMediaItem.localConfiguration?.mimeType == MimeTypes.APPLICATION_M3U8) HlsParameterSetInitDataSource.Factory(factory) else factory
        }.withPlaybackBuffering(
            context = context,
            settings = playerSettings,
            callScope = playbackCallScope,
            defaultRequestHeaders = sanitizedSourceHeaders,
            bufferedUrls = if (isLocalFileSource || liveStream || useYoutubeChunkedPlayback || isLoopbackPlaybackSource(sourceUrl)) {
                emptySet()
            } else {
                listOfNotNull(sourceUrl, sourceAudioUrl?.takeIf { it.isNotBlank() })
                    .filter {
                        isProgressivePlaybackSource(it, sanitizedSourceResponseHeaders, normalizedStreamType)
                    }
                    .toSet()
            },
        ).observingResourceIdentity(resourceIdentity).countingNetworkBytes(networkBytesRead, startupProgress)
    }

    // A separate call scope is created per deferred index. Reuse the same pooled HTTP
    // stack and response/header/cache wrappers, but never cancel P0 media while stopping
    // a blocked tail-index request. Index reads must not advance the media startup clock.
    val indexDataSourceFactory: (PlaybackCallScope) -> DataSource.Factory = remember(dataSourceFactory) {
        { indexCalls ->
            PlatformPlaybackDataSourceFactory.create(
                context = context,
                defaultRequestHeaders = sanitizedSourceHeaders,
                defaultResponseHeaders = sanitizedSourceResponseHeaders,
                useYoutubeChunkedPlayback = false,
                useLongReadTimeout = isLoopbackPlaybackSource(sourceUrl),
                callScope = indexCalls,
                sourceUrl = sourceUrl,
            ).withPlaybackBuffering(
                context = context,
                settings = playerSettings,
                callScope = indexCalls,
                defaultRequestHeaders = sanitizedSourceHeaders,
                bufferedUrls = if (isLocalFileSource) emptySet() else setOf(sourceUrl),
            ).countingNetworkBytes(networkBytesRead)
        }
    }
    // A fresh launch has a nullable resume position. Resolve its policy outside the
    // inlined Compose remember calculation: build344's release stack unboxed the
    // nullable Long here on initial online entry (PlayerEngine.android.kt:653).
    // The remembered factory captures only a primitive Boolean, never that Long?.
    val deferMatroskaIndex = shouldDeferMatroskaStartupIndex(
        liveStream = liveStream,
        localFileSource = isLocalFileSource,
        youtubeChunkedPlayback = useYoutubeChunkedPlayback,
        initialPositionMs = initialPositionMs,
    )
    val matroskaIndexGate = remember(startupProgress, deferMatroskaIndex) {
        if (deferMatroskaIndex) MatroskaIndexGate() else null
    }
    DisposableEffect(matroskaIndexGate) { onDispose { matroskaIndexGate?.close() } }
    val extractorsFactory = remember(sourceUrl, liveStream, dataSourceFactory, matroskaIndexGate) {
        DefaultExtractorsFactory()
            .setTsExtractorFlags(DefaultTsPayloadReaderFactory.FLAG_ENABLE_HDMV_DTS_AUDIO_STREAMS or liveTsExtractorFlags(liveStream))
            .setTsExtractorTimestampSearchBytes(1500 * TsExtractor.TS_PACKET_SIZE)
            .let { factory -> // AutoSync hook: no observation while disabled.
                AutoSyncPreferencesRepository.ensureLoaded()
                if (AutoSyncPreferencesRepository.preferredSubtitleAutoSyncOnStart.value) {
                    AudioSyncFallback.initialize(context)
                    val audioDelegate = if (AudioSyncSettings.fallbackEnabled.value) {
                        AudioSyncTaps.wrapExtractors(factory, sourceUrl)
                    } else factory
                    AutoSyncExtractorsFactory(audioDelegate, sourceUrl)
                } else factory
            }
            .let { factory -> aiostreamsAss?.extractors(factory) ?: factory }
            .withDeferredMatroskaCues(indexDataSourceFactory, matroskaIndexGate, Uri.parse(sourceUrl), resourceIdentity)
    }
    LaunchedEffect(playerSourceKey) {
        InAppLogger.info(
            "ExoPlayer/Android",
            "prepare source url=${InAppLogger.redactUrl(sourceUrl)} audio=${!sourceAudioUrl.isNullOrBlank()} " +
                "subtitles=${externalSubtitles.size} requestHeaders=${InAppLogger.headerKeys(sanitizedSourceHeaders)} " +
                "responseHeaderOverrides=${InAppLogger.headerKeys(sanitizedSourceResponseHeaders)} " +
                "streamType=${normalizedStreamType ?: "unknown"} youtubeChunked=$useYoutubeChunkedPlayback",
        )
    }

    val bluraySession = remember(playerSourceKey, discPlaybackEnabled) {
        val adaptive = normalizedStreamType in setOf("hls", "m3u8", "dash", "mpd", "smoothstreaming", "ss")
        if (liveStream || !discPlaybackEnabled || !sourceAudioUrl.isNullOrBlank() || useYoutubeChunkedPlayback || adaptive) {
            null
        } else {
            BlurayPlaybackSession(
                sourceUrl = sourceUrl,
                metadataFactory = PlatformPlaybackDataSourceFactory.create(
                    context = context,
                    defaultRequestHeaders = sanitizedSourceHeaders,
                    defaultResponseHeaders = sanitizedSourceResponseHeaders,
                    useYoutubeChunkedPlayback = false,
                    useLongReadTimeout = isLoopbackPlaybackSource(sourceUrl),
                ),
            )
        }
    }
    var discSnapshotVersion by remember(playerSourceKey) { mutableStateOf(0) }

    fun ExoPlayer.setPlaybackMediaItem(videoMediaItem: MediaItem, startPositionMs: Long? = null) {
        PreparedPlaybackSources.original(sourceUrl)?.let { original ->
            val factory = DefaultMediaSourceFactory(dataSourceFactory, extractorsFactory)
                .setLoadErrorHandlingPolicy(PlaybackLoadErrorPolicy())
            aiostreamsAss?.let { factory.setSubtitleParserFactory(it.scripts()) }
            val primary = factory.createMediaSource(videoMediaItem)
            val embedded = androidx.media3.exoplayer.source.FilteringMediaSource(
                factory.createMediaSource(MediaItem.fromUri(original.uri)), C.TRACK_TYPE_TEXT)
            val merged = AudioDelayMediaSource(MergingMediaSource(true, true, primary, embedded), audioDelayUs::get)
            if (startPositionMs != null) setMediaSource(merged, startPositionMs.coerceAtLeast(0L)) else setMediaSource(merged)
            return
        }
        val discSource = bluraySession?.mediaSource(dataSourceFactory, videoMediaItem)
        if (discSource != null) {
            val delayed = AudioDelayMediaSource(discSource, audioDelayUs::get)
            if (startPositionMs != null) setMediaSource(delayed, startPositionMs.coerceAtLeast(0L))
            else setMediaSource(delayed)
        } else if (!sourceAudioUrl.isNullOrBlank()) {
            val mediaSourceFactory = DefaultMediaSourceFactory(dataSourceFactory, extractorsFactory).apply {
                setLoadErrorHandlingPolicy(PlaybackLoadErrorPolicy())
                drmSessionManagerProvider?.let(::setDrmSessionManagerProvider)
            }
            aiostreamsAss?.let { mediaSourceFactory.setSubtitleParserFactory(it.scripts()) }
            val videoSource = mediaSourceFactory.createMediaSource(videoMediaItem)
            val audioSource = mediaSourceFactory.createMediaSource(playbackMediaItemFromUrl(sourceAudioUrl))
            val mergedSource = AudioDelayMediaSource(MergingMediaSource(videoSource, audioSource), audioDelayUs::get)
            if (startPositionMs != null) {
                setMediaSource(mergedSource, startPositionMs.coerceAtLeast(0L))
            } else {
                setMediaSource(mergedSource)
            }
        } else if (liveStream) {
            val source = AudioDelayMediaSource(
                createLiveMediaSource(dataSourceFactory, extractorsFactory, videoMediaItem, drmSessionManagerProvider),
                audioDelayUs::get,
            )
            setMediaSource(source)
        } else if (drmSessionManagerProvider != null) {
            val factory = DefaultMediaSourceFactory(dataSourceFactory, extractorsFactory)
                .setLoadErrorHandlingPolicy(PlaybackLoadErrorPolicy())
                .setDrmSessionManagerProvider(drmSessionManagerProvider)
            val source = AudioDelayMediaSource(factory.createMediaSource(videoMediaItem), audioDelayUs::get)
            if (startPositionMs != null) setMediaSource(source, startPositionMs.coerceAtLeast(0L))
            else setMediaSource(source)
        } else if (startPositionMs != null) {
            setMediaItem(videoMediaItem, startPositionMs.coerceAtLeast(0L))
        } else {
            setMediaItem(videoMediaItem)
        }
    }

    val visualSession=LocalVisualSession.current
    val visual=remember(playerSourceKey) { VisualController(context) }
    var visualEnabled by remember(playerSourceKey) { mutableStateOf(false) }
    var visualGeneration by remember(playerSourceKey) { mutableStateOf(0) }
    val exoPlayer = remember(
        visualGeneration,
        sourceUrl,
        sourceAudioUrl,
        sanitizedSourceHeaders,
        sanitizedSourceResponseHeaders,
        normalizedStreamType,
        useYoutubeChunkedPlayback,
        effectiveDecoderPriority,
        decoderRetryCount,
        stereoAudioRecovery,
        performanceDirectOutput,
        initialPositionRequestKey,
        liveStream,
        videoEffectsNeeded,
        animeRebuildGeneration,
    ) {
        aiostreamsAss?.reset(
            PlatformPlaybackDataSourceFactory.create(
                context = context,
                defaultRequestHeaders = sanitizedSourceHeaders,
                defaultResponseHeaders = sanitizedSourceResponseHeaders,
                useYoutubeChunkedPlayback = false,
                useLongReadTimeout = isLoopbackPlaybackSource(sourceUrl),
            ),
        )
        // Bluetooth headphones and speakers are stereo: decode audio with FFmpeg and mix surround
        // down to a clean 2.0, so dialogue keeps its level against music and effects.
        val bluetoothOutput = context.isMediaOutputBluetooth()
        val audioDownmix = when {
            stereoAudioRecovery -> FfmpegAudioDownmix(channels = AudioOutputChannels.CHANNELS_2_0, normalize = true)
            bluetoothOutput -> FfmpegAudioDownmix(
                channels = AudioOutputChannels.CHANNELS_2_0,
                normalize = !playerSettings.maintainOriginalAudioOnDownmix,
            )
            playerSettings.effectiveDownmixEnabled -> FfmpegAudioDownmix(
                channels = playerSettings.audioOutputChannels,
                normalize = !playerSettings.maintainOriginalAudioOnDownmix,
            )
            else -> null
        }
        Log.i(TAG, "Audio downmix: ${audioDownmix?.channels?.settingValue ?: "off"} (bluetooth=$bluetoothOutput)")
        val decoderToAvoid = avoidVideoDecoder
        val decoderAttempt = decoderRetryCount
        val renderersFactory = SubtitleOffsetRenderersFactory(
            context = context,
            subtitleDelayUsProvider = { latestSubtitleDelayMs.value.toLong() * 1_000L },
            shouldNormalizeCuePositionProvider = {
                latestExternalSubtitleMimeType.value == MimeTypes.TEXT_VTT
            },
            shouldStripSdhProvider = { currentSubtitleStyle.stripSdh },
            volumeBoostAudioProcessor = volumeBoostAudioProcessor,
            audioPassthroughEnabled = playerSettings.androidAudioPassthroughEnabled && !stereoAudioRecovery,
            nightModeProvider = nightMode::get,
            audioDelayUsProvider = audioDelayUs::get,
            audioAmplificationDbProvider = audioAmplificationDb::get,
            audioDownmix = audioDownmix,
            preferAppAudioDecoder = bluetoothOutput || stereoAudioRecovery,
            forceSoftwareVideo = forceSoftwareVideo,
            centerMixLevelDbProvider = centerMixLevelDb::get,
            onFfmpegAudioRenderer = ffmpegAudioRenderer::set,
            presentCues = { cues ->
                val format = playerViewRef?.player?.currentTracks?.groups
                    ?.firstOrNull { it.type == C.TRACK_TYPE_TEXT && it.isSelected }
                    ?.getTrackFormat(0)
                if (sidecarControllerRef?.isSidecarActive() == true) {
                    sidecarControllerRef?.invalidateCuePresentation()
                    emptyList()
                } else subtitlePresenter.present(cues, format?.sampleMimeType != MimeTypes.TEXT_SSA && format?.codecs != MimeTypes.TEXT_SSA)
            },
            videoBoundsFractionProvider = {
                playerViewRef?.videoBoundsFraction(latestVideoAspectRatio.value)
            },
        )
            .setExtensionRendererMode(effectiveDecoderPriority)
            .setEnableDecoderFallback(true)
            .setMediaCodecSelector(MediaCodecSelector { mime, secure, tunnel ->
                val codecs = PlaybackCodecRegistry.get(context).selector.getDecoderInfos(mime, secure, tunnel)
                if (!MimeTypes.isVideo(mime)) codecs
                else {
                    // Media3 retries an alternate hardware decoder before CPU decoding.
                    // Never exclude the only usable decoder or change audio decoder order.
                    val avoid = decoderToAvoid
                    val candidates = codecs.filterNot { it.name == avoid }
                    if (decoderAttempt == 2) codecs.sortedBy { if (it.softwareOnly) 0 else 1 }
                    else if (avoid != null && candidates.any { it.hardwareAccelerated }) {
                        candidates.sortedBy { if (it.hardwareAccelerated) 0 else 1 } + codecs.filter { it.name == avoid }
                    } else codecs.sortedBy { if (it.hardwareAccelerated) 0 else 1 }
                }
            })
            .setMapDV7ToHevc(playerSettings.mapDV7ToHevc)

        val trackSelector = DefaultTrackSelector(context).apply {
            var parameters = buildUponParameters()
                .setAllowInvalidateSelectionsOnRendererCapabilitiesChange(true)
            if (effectiveTunneling) {
                parameters = parameters.setTunnelingEnabled(true)
            }
            val captioningManager = context.getSystemService(Context.CAPTIONING_SERVICE)
                as? android.view.accessibility.CaptioningManager
            if (captioningManager != null) {
                if (!runCatching { captioningManager.isEnabled }.getOrDefault(false)) {
                    parameters = parameters.setIgnoredTextSelectionFlags(
                        parameters.build().ignoredTextSelectionFlags or C.SELECTION_FLAG_DEFAULT
                    )
                }
                runCatching { captioningManager.locale }.getOrNull()?.let { locale ->
                    parameters = parameters.setPreferredTextLanguage(locale.isO3Language)
                }
            }
            if (playerSettings.subtitleStyle.useForcedSubtitles) {
                parameters = parameters.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            } else {
                parameters = parameters.setIgnoredTextSelectionFlags(
                    parameters.build().ignoredTextSelectionFlags or C.SELECTION_FLAG_FORCED
                )
            }
            setParameters(parameters)
        }

        val loadControl = playerSettings.buildPlaybackLoadControl(
            localFileSource = isLocalFileSource,
            memorySafeBufferEnabled = memorySafeBufferEnabled,
        )

        InAppLogger.info(
            "ExoPlayer/Android",
            "Initializing ExoPlayer decoderPriority=${effectiveDecoderPriority.decoderPriorityName()} " +
                "decoderFallback=true tunneling=$effectiveTunneling softwareFallback=$forceSoftwareVideo libass=$useLibass " +
                "libassRenderMode=$libassRenderMode mapDV7ToHevc=${playerSettings.mapDV7ToHevc}",
        )

        val liveAnimeSettings = PlayerSettingsRepository.uiState.value
        val animeUpscaleEnabled = latestAnimeContent.value && liveAnimeSettings.androidAnimeUpscaleEnabled
        val animeLineSharpenEnabled = latestAnimeContent.value && liveAnimeSettings.androidAnimeLineSharpenEnabled
        val animeVideoEffects = if (effectiveTunneling || decoderRetryCount > 0 || performanceDirectOutput) {
            emptyList()
        } else {
            com.nuvio.app.features.player.anime.AnimeShaders.exoVideoEffects(
                context = context,
                upscaleEnabled = animeUpscaleEnabled,
                lineSharpenEnabled = animeLineSharpenEnabled,
                statusTracker = animeTracker,
            )
        }

        val pictureEffects:List<Effect> = if(visualEnabled && !visual.failed && animeVideoEffects.isEmpty() &&
            !effectiveTunneling && decoderRetryCount==0 && !performanceDirectOutput) listOf(visual.effect) else emptyList()
        val playerBuilder = ExoPlayer.Builder(context)
            .setAudioAttributes(playbackAudioAttributes, false)
            .setTrackSelector(trackSelector)
            .setLoadControl(if (liveStream) LiveStartLoadControl(loadControl) else loadControl)

        val player = if (useLibass) {
            // Set render scale before building the player
            val scaleValue = when (playerSettings.libassRenderScale) {
                "THREE_QUARTER" -> 0.75f
                "HALF" -> 0.5f
                "THIRD" -> 0.33f
                "QUARTER" -> 0.25f
                else -> 1.0f
            }
            com.nuvio.tv.libass.media.AssHandler.setRenderScale(scaleValue)
            playerBuilder.buildWithAssSupportCompat(
                context = context,
                dataSourceFactory = dataSourceFactory,
                indexDataSourceFactory = indexDataSourceFactory,
                extractorsFactory = extractorsFactory,
                renderersFactory = renderersFactory,
                audioDelayUsProvider = audioDelayUs::get,
                matroskaIndexGate = matroskaIndexGate,
                requestUri = Uri.parse(sourceUrl),
                resourceIdentity = resourceIdentity,
            ).also { builtPlayer ->
                builtPlayer.getAssHandlerCompat()?.applyAssFontScaleCompat(
                    playerSettings.assSubtitleStyle.assScale.toFloat(),
                )
                // Apply video effects only when ASS track was detected as selected.
                // On first init videoEffectsNeeded is false. When onTracksChanged
                // detects a selected ASS track, it flips to true which triggers a
                // player rebuild via the remember key.
                var assVideoEffects = emptyList<Effect>()
                if (videoEffectsNeeded) {
                    val effectiveMode = when {
                        effectiveTunneling || decoderRetryCount > 0 || performanceDirectOutput -> "OVERLAY"
                        animeVideoEffects.isNotEmpty() -> "VIDEO_EFFECT"
                        else -> "OVERLAY"
                    }
                    if (effectiveMode != "OVERLAY") {
                        builtPlayer.getAssHandlerCompat()?.let { handler ->
                            assVideoEffects = listOf(com.nuvio.tv.libass.media.effect.AssVideoEffectAsync(handler))
                        }
                    }
                }
                val videoEffects = pictureEffects + animeVideoEffects + assVideoEffects
                if (videoEffects.isNotEmpty()) {
                    builtPlayer.setVideoEffects(videoEffects)
                }
                exoVideoEffects.update(
                    pipelineConfigured = videoEffects.isNotEmpty(),
                    animeBuilt = animeVideoEffects.isNotEmpty(),
                    upscaleEnabled = animeUpscaleEnabled,
                    lineSharpenEnabled = animeLineSharpenEnabled,
                )
            }

        } else {
            val mediaSourceFactory = DefaultMediaSourceFactory(
                dataSourceFactory,
                extractorsFactory,
            ).setLoadErrorHandlingPolicy(PlaybackLoadErrorPolicy())
            aiostreamsAss?.let { mediaSourceFactory.setSubtitleParserFactory(it.scripts()) }

            playerBuilder
                .setRenderersFactory(renderersFactory)
                .setMediaSourceFactory(AudioDelayMediaSourceFactory(mediaSourceFactory, audioDelayUs::get))
                .build().also { builtPlayer ->
                    val effects=pictureEffects+animeVideoEffects
                    if (effects.isNotEmpty()) builtPlayer.setVideoEffects(effects)
                    exoVideoEffects.update(effects.isNotEmpty(), animeVideoEffects.isNotEmpty(), animeUpscaleEnabled, animeLineSharpenEnabled)
                }
        }

        player.setVideoChangeFrameRateStrategy(C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_ONLY_IF_SEAMLESS)
        visual.lockedTrack?.let { selection ->
            player.trackSelectionParameters=player.trackSelectionParameters.buildUpon()
                .setMaxVideoSize(Int.MAX_VALUE,Int.MAX_VALUE).setMaxVideoBitrate(Int.MAX_VALUE)
                .setMaxVideoFrameRate(Int.MAX_VALUE).setViewportSize(Int.MAX_VALUE,Int.MAX_VALUE,true)
                .setOverrideForType(selection).build()
        }
        player.applySubtitleTrackPreferences(
            preferredLanguage = playerSettings.preferredSubtitleLanguage,
            useForcedSubtitles = playerSettings.subtitleStyle.useForcedSubtitles,
            autoSelectionApplied = false,
            hasActiveSubtitle = false,
            useCustomSubtitles = false,
        )
        player
    }

    val frameProcessingAtMs = remember(exoPlayer) { AtomicLong(0) }
    val nowPlayingController = remember(context, exoPlayer) {
        AndroidPlayerNowPlayingController(
            context = context,
            controls = AndroidPlayerNowPlayingController.PlaybackControls(
                play = {
                    exoPlayer.playWhenReady = true
                    exoPlayer.play()
                },
                pause = exoPlayer::pause,
                seekTo = { positionMs -> exoPlayer.seekTo(positionMs.coerceAtLeast(0L)) },
                seekBy = { offsetMs ->
                    exoPlayer.seekTo((exoPlayer.currentPosition + offsetMs).coerceAtLeast(0L))
                },
            ),
        )
    }

    val exoMediaInfoCache = remember(exoPlayer) { ExoMediaInfoCache() }

    val liveEdgeRejoin = remember(exoPlayer) { if (liveStream) LiveEdgeRejoin() else null }

    fun dispatchExoPlayerSnapshot() {
        val snapshot = exoPlayer.snapshot(
            initializedVideoDecoderName,
            initializedAudioDecoderName,
            playerChapters,
            exoMediaInfoCache,
        )
        playbackCallScope.buffer((snapshot.bufferedPositionMs - snapshot.positionMs).coerceAtLeast(0L))
        val discSnapshot = bluraySession?.takeIf { it.hasTitles }?.let { session ->
            snapshot.copy(
                isEnded = snapshot.isEnded && !session.isExtraPlaying,
                discTitles = session.titles(), activeDiscTitleIndex = session.activeIndex,
                discExtraPlaying = session.isExtraPlaying, discFeaturePositionMs = session.featurePositionMs,
            )
        } ?: snapshot
        PlaybackTransferStats.bufferMs = (discSnapshot.bufferedPositionMs - discSnapshot.positionMs).coerceAtLeast(0L)
        PlaybackTransferStats.mediaBitrate = exoPlayer.videoFormat?.bitrate?.takeIf { it > 0 }
        latestOnSnapshot.value(discSnapshot.copy(animeEnhancement = animeStatus, startupProgress = startupProgress.snapshot(),
            mediaInfoJson = PlaybackTransferStats.append(discSnapshot.mediaInfoJson, startupProgress.snapshot())))
        nowPlayingController.syncPlayback(discSnapshot)
    }

    LaunchedEffect(exoPlayer, playerSourceKey) {
        if (chaptersProbeDone || useYoutubeChunkedPlayback) return@LaunchedEffect
        if (!isProgressivePlaybackSource(sourceUrl, sanitizedSourceResponseHeaders, normalizedStreamType)) {
            return@LaunchedEffect
        }
        while (
            exoPlayer.playbackState != Player.STATE_READY ||
            exoPlayer.duration == C.TIME_UNSET ||
            exoPlayer.isCurrentMediaItemLive
        ) {
            delay(500)
        }
        val chapterDataSourceFactory = PlatformPlaybackDataSourceFactory.create(
            context = context,
            defaultRequestHeaders = sanitizedSourceHeaders,
            defaultResponseHeaders = sanitizedSourceResponseHeaders,
            useYoutubeChunkedPlayback = false,
            useLongReadTimeout = isLoopbackPlaybackSource(sourceUrl),
        )
        val chapters = withTimeoutOrNull(20_000L) {
            PlayerChapterReader.read(PreparedPlaybackSources.original(sourceUrl)?.uri ?: sourceUrl, chapterDataSourceFactory)
        }.orEmpty()
        chaptersProbeDone = true
        if (chapters.isNotEmpty()) {
            playerChapters = chapters
            dispatchExoPlayerSnapshot()
        }
    }

    DisposableEffect(nowPlayingController) {
        onDispose { nowPlayingController.release() }
    }

    DisposableEffect(exoPlayer) {
        val cleanupAudioBoost = PlayerAudioBoostBridge.attachExoPlayer(exoPlayer)
        onDispose {
            cleanupAudioBoost()
        }
    }

    val audioFocus = remember(context, exoPlayer) {
        PlayerAudioFocus(
            context = context,
            playWhenReady = { exoPlayer.playWhenReady },
            pause = exoPlayer::pause,
            resume = exoPlayer::play,
        )
    }

    DisposableEffect(audioFocus) {
        onDispose { audioFocus.abandon() }
    }

    LaunchedEffect(exoPlayer, resolvedMediaItem, initialPositionRequestKey, playbackResumeGeneration) {
        val mediaItem = attachedAddonSubtitleConfig?.let { config ->
            resolvedMediaItem.buildUpon().setSubtitleConfigurations(listOf(config)).build()
        } ?: resolvedMediaItem
        InAppLogger.info(
            "ExoPlayer/Android",
            "load mediaItem uri=${InAppLogger.redactUrl(mediaItem.localConfiguration?.uri?.toString() ?: sourceUrl)} " +
                "mime=${mediaItem.localConfiguration?.mimeType ?: "unknown"} startPositionMs=${fallbackStartPositionMs ?: 0L}",
        )
        val requestedStartPositionMs = stallSession.prepareStartPositionMs(fallbackStartPositionMs)
        val mediaMimeType = mediaItem.localConfiguration?.mimeType
        if (bluraySession != null && mediaMimeType != MimeTypes.APPLICATION_M3U8 &&
            mediaMimeType != MimeTypes.APPLICATION_MPD && mediaMimeType != MimeTypes.APPLICATION_SS
        ) {
            if (bluraySession.resolveBeforePlayback() != null) {
                InAppLogger.info("ExoPlayer/Android", "Blu-ray source detected url=${InAppLogger.redactUrl(sourceUrl)}")
                discSnapshotVersion += 1
            }
        }
        playbackDiagnostics.attempt += 1
        playbackDiagnostics.prepareStartedAtMs = SystemClock.elapsedRealtime()
        Log.i(
            PLAYER_DIAGNOSTIC_TAG,
            "prepare begin attempt=${playbackDiagnostics.attempt} " +
                "source=${diagnosticPlaybackSource(sourceUrl)} audioSource=${!sourceAudioUrl.isNullOrBlank()} " +
                "mime=${mediaItem.localConfiguration?.mimeType ?: "auto"} " +
                "startPositionMs=${requestedStartPositionMs ?: 0L}",
        )
        UsenetPlayback.markStartup(sourceUrl, "prepare")
        exoPlayer.setPlaybackMediaItem(mediaItem, requestedStartPositionMs)
        startupProgress.stage(PlaybackStartupStage.CONNECTING)
        exoPlayer.prepare()
        if (fallbackStartPositionMs == null) {
            initialPositionRequestKey?.let { key ->
                latestOnInitialPositionHandled.value(
                    key,
                    requestedStartPositionMs != null,
                )
            }
        }
    }

    val pendingSubtitleTrackIndex = remember(playerSourceKey) { mutableListOf<Int>() }
    val pendingAudioTrackSelection = remember(playerSourceKey) { mutableListOf<TrackSelectionSnapshot>() }
    var subtitleSelectionJob by remember { mutableStateOf<Job?>(null) }
    fun rebuildPicture(enabled:Boolean) {
        pendingAudioTrackSelection.clear()
        exoPlayer.captureSelectedTrack(C.TRACK_TYPE_AUDIO)?.let(pendingAudioTrackSelection::add)
        val subtitle=exoPlayer.currentTracks.selectedTextTrackOrdinal()
        if(subtitle>=0) { pendingSubtitleTrackIndex.clear(); pendingSubtitleTrackIndex.add(subtitle) }
        fallbackStartPositionMs=exoPlayer.currentPosition.coerceAtLeast(0L)
        visualEnabled=enabled
        visualGeneration++
    }
    fun samplePicture(tick:Boolean) {
        val session=visualSession ?: return
        val reason=when {
            effectiveTunneling -> "Tunneling"
            performanceDirectOutput || decoderRetryCount>0 -> "Decoder recovery"
            exoVideoEffects.animeBuilt -> "Legacy anime pipeline"
            liveStream -> "Live playback"
            else -> null
        }
        val view=playerViewRef?.videoSurfaceView
        val next=visual.sample(exoPlayer,session,visualEnabled,reason,view?.width ?: 0,view?.height ?: 0,tick)
        if(next!=visualEnabled || visual.resizePending) {
            visual.resizePending=false
            rebuildPicture(next)
        }
    }
    LaunchedEffect(exoPlayer,visualSession,visualSession?.requested,visualSession?.compare) { samplePicture(false) }
    LaunchedEffect(exoPlayer) {
        var stableSince = SystemClock.elapsedRealtime()
        var previousPosition = exoPlayer.currentPosition
        var healthySince = SystemClock.elapsedRealtime()
        var healthyReported = false
        while (isActive) {
            samplePicture(true)
            // A completed local file has no adaptive bandwidth constraint. For a
            // single-track stream the ABR policy must not churn the track selector.
            if (!isLocalFileSource && exoPlayer.currentTracks.groups.any {
                    it.type == C.TRACK_TYPE_VIDEO && it.length > 1
                }) {
                exoPlayer.applyRuntimeQualityPolicy(PlaybackCodecRegistry.get(context))
            }
            val now = SystemClock.elapsedRealtime()
            val position = exoPlayer.currentPosition
            if (!exoPlayer.isPlaying || exoPlayer.isLoading || position <= previousPosition || position - previousPosition > 5_000) {
                healthySince = now; healthyReported = false
            } else if (!healthyReported && now - healthySince >= 30_000) {
                val registry = PlaybackCodecRegistry.get(context)
                registry.healthy(initializedVideoDecoderName, exoPlayer.videoFormat)
                registry.healthy(initializedAudioDecoderName, exoPlayer.audioFormat)
                healthyReported = true
            }
            val video = exoPlayer.videoFormat
            val surface = playerViewRef
            val eligible = exoPlayer.isPlaying && !exoPlayer.isLoading && !exoPlayer.isPlayingAd &&
                !effectiveTunneling && video != null && video.frameRate >= 5f &&
                surface?.isAttachedToWindow == true && surface.visibility == View.VISIBLE &&
                position > previousPosition && position - previousPosition < 5_000 && startupProgress.snapshot().playbackEstablished
            if (!eligible) stableSince = now
            val lastFrames = frameProcessingAtMs.get()
            // This observes decoder frame-processing callbacks, not guessed bandwidth or UI readiness.
            if (eligible && lastFrames > 0 && now - maxOf(stableSince, lastFrames) > 12_000) {
                PlaybackTransferStats.event("video_output_stalled", durationMs = now - lastFrames)
                if (rendererRecoveryCount < 1 && !slowVideoRecovery) {
                    rendererRecoveryCount++
                    slowVideoRecovery = true
                    performanceDirectOutput = true
                    avoidVideoDecoder = initializedVideoDecoderName
                    fallbackStartPositionMs = position.coerceAtLeast(0)
                    pendingAudioTrackSelection.clear()
                    exoPlayer.captureSelectedTrack(C.TRACK_TYPE_AUDIO)?.let { pendingAudioTrackSelection.add(it) }
                    val subtitle = exoPlayer.currentTracks.selectedTextTrackOrdinal()
                    if (subtitle >= 0) { pendingSubtitleTrackIndex.clear(); pendingSubtitleTrackIndex.add(subtitle) }
                    startupProgress.stage(PlaybackStartupStage.RECOVERING)
                    animeRebuildGeneration++
                } else {
                    exoPlayer.pause()
                    startupProgress.stage(PlaybackStartupStage.FAILED)
                    playbackCallScope.cancelActive()
                    latestOnError.value("Video renderer stopped producing frames while the playback clock advanced")
                }
                break
            }
            previousPosition = position
            delay(2_000L)
        }
    }

    val isInPip = rememberIsInPictureInPicture()
    // Player size outside PiP, so PiP subtitles keep the full-screen size relative to the video.
    var playerSizeOutsidePip by remember { mutableStateOf(IntSize.Zero) }
    val pipVideoHeightPx by rememberUpdatedState(
        if (isInPip) displayedVideoHeightPx(playerSizeOutsidePip, exoPlayer.videoSize) ?: 0f else null,
    )

    val sidecarController = remember(exoPlayer, coroutineScope) {
        SidecarSubtitleController(
            scope = coroutineScope,
            getPlayer = { exoPlayer },
            getSubtitleDelayMs = { latestSubtitleDelayMs.value },
            getAudioDelayUs = audioDelayUs::get,
            presentCues = { cues -> subtitlePresenter.present(cues, sidecarControllerRef?.subtitleMimeType != MimeTypes.TEXT_SSA) },
        ).also { sidecarControllerRef = it }
    }

    val autoSyncCoordinator = rememberAutoSyncCoordinator( // AutoSync hook
        scope = coroutineScope,
        player = exoPlayer,
        sidecar = sidecarController,
        playerSourceKey = playerSourceKey,
        sourceUrl = sourceUrl,
        sourceHeaders = sanitizedSourceHeaders,
        externalSubtitles = externalSubtitles,
        useLibass = useLibass || useLibmpvAss,
        preferredSubtitleLanguage = playerSettings.preferredSubtitleLanguage,
        onMimeTypeSelected = { selectedExternalSubtitleMimeType = it },
        onSubtitleDelayChanged = { subtitleDelayMs = it },
    )

    fun syncPlayerViewKeepScreenOn() {
        playerViewRef?.keepScreenOn = exoPlayer.shouldKeepPlayerScreenOn()
    }

    fun preserveAudioSelectionForReload(reason: String) {
        pendingAudioTrackSelection.clear()
        val selection = exoPlayer.captureSelectedTrack(C.TRACK_TYPE_AUDIO) ?: return
        pendingAudioTrackSelection.add(selection)
        Log.d(TAG, "$reason: preserving audio track index=${selection.index} id=${selection.id}")
    }

    fun playDiscTitle(startPositionMs: Long, reason: String) {
        val mediaItem = attachedAddonSubtitleConfig?.let { config ->
            resolvedMediaItem.buildUpon().setSubtitleConfigurations(listOf(config)).build()
        } ?: resolvedMediaItem
        InAppLogger.info(
            "ExoPlayer/Android",
            "Blu-ray $reason title=${bluraySession?.activeIndex} startPositionMs=$startPositionMs",
        )
        exoPlayer.setPlaybackMediaItem(mediaItem, startPositionMs)
        exoPlayer.prepare()
        exoPlayer.playWhenReady = true
        discSnapshotVersion += 1
    }

    fun returnToDiscFeature(reason: String): Boolean {
        val resumeMs = bluraySession?.returnToFeature() ?: return false
        playDiscTitle(resumeMs, reason)
        return true
    }

    LaunchedEffect(exoPlayer, discSnapshotVersion) { dispatchExoPlayerSnapshot() }
    LaunchedEffect(exoPlayer, animeContent, liveAnimeSettings.androidAnimeUpscaleEnabled, liveAnimeSettings.androidAnimeLineSharpenEnabled) {
        val upscale = animeContent && liveAnimeSettings.androidAnimeUpscaleEnabled
        val sharpen = animeContent && liveAnimeSettings.androidAnimeLineSharpenEnabled
        // These sessions deliberately omit effects. Comparing their empty pipeline
        // with saved enabled settings used to rebuild forever, interrupting playback.
        if (effectiveTunneling || decoderRetryCount > 0 || performanceDirectOutput ||
            exoVideoEffects.matches(upscale, sharpen)) return@LaunchedEffect
        pendingAudioTrackSelection.clear()
        exoPlayer.captureSelectedTrack(C.TRACK_TYPE_AUDIO)?.let { pendingAudioTrackSelection.add(it) }
        val selectedSubtitle = exoPlayer.currentTracks.selectedTextTrackOrdinal()
        if (selectedSubtitle >= 0) {
            pendingSubtitleTrackIndex.clear()
            pendingSubtitleTrackIndex.add(selectedSubtitle)
        }
        if (useLibass && (upscale || sharpen) && exoPlayer.currentTracks.hasSelectedAssWithoutDolbyVision()) videoEffectsNeeded = true
        fallbackStartPositionMs = exoPlayer.currentPosition.coerceAtLeast(0L)
        animeRebuildGeneration += 1
    }

    DisposableEffect(exoPlayer) {
        PlayerPictureInPictureManager.registerPausePlaybackCallback {
            exoPlayer.pause()
        }

        fun reportPlayerError(error: PlaybackException) {
            if (startupProgress.snapshot().terminal) return
            // Initial streaming/local renderer configuration and actual decoder-error
            // recovery are shared. Network/read failures never enter this ladder.
            val rendererError = error as? ExoPlaybackException
            val audioFailure = error.findCause<AudioSink.InitializationException>() != null ||
                error.findCause<AudioSink.ConfigurationException>() != null ||
                error.findCause<AudioSink.WriteException>() != null ||
                rendererError?.rendererFormat?.sampleMimeType?.let(MimeTypes::isAudio) == true ||
                rendererError?.rendererName?.contains("Audio", ignoreCase = true) == true
            if (audioFailure && !stereoAudioRecovery) {
                // Preserve the chosen language, decode AAC/other audio to PCM, and rebuild
                // AudioTrack for stereo. No global setting or video codec change is needed.
                pendingAudioTrackSelection.clear()
                exoPlayer.captureSelectedTrack(C.TRACK_TYPE_AUDIO)?.let(pendingAudioTrackSelection::add)
                fallbackStartPositionMs = exoPlayer.currentPosition.coerceAtLeast(0L)
                audioSinkStartedAtMs = null
                stereoAudioRecovery = true
                InAppLogger.warn("ExoPlayer/Android", "Audio recovery code=${error.errorCodeName} " +
                    "channels=${exoPlayer.audioFormat?.channelCount} sampleRate=${exoPlayer.audioFormat?.sampleRate} " +
                    "PCM=stereo passthrough=false; videoAttempt=$decoderRetryCount")
                startupProgress.decoderRetry()
                latestOnError.value(null)
                return
            }
            // Never reinterpret audio sink failures or generic buffering/source errors
            // as HEVC/MediaCodec video initialization failures.
            val decoderClassFailure = error.isDecoderFailure() && !audioFailure
            if (decoderRetryCount < 2 && decoderClassFailure) {
                pendingAudioTrackSelection.clear()
                exoPlayer.captureSelectedTrack(C.TRACK_TYPE_AUDIO)?.let(pendingAudioTrackSelection::add)
                val nextMode = if (decoderRetryCount == 0) DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON else DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER
                avoidVideoDecoder = initializedVideoDecoderName
                val subtitle = exoPlayer.currentTracks.selectedTextTrackOrdinal()
                if (subtitle >= 0) { pendingSubtitleTrackIndex.clear(); pendingSubtitleTrackIndex.add(subtitle) }
                decoderRetryCount++
                Log.w(
                    TAG,
                    "Decoder failure (${error.errorCodeName}); decoder ladder -> mode=$nextMode (attempt $decoderRetryCount)",
                    error,
                )
                InAppLogger.warn(
                    "ExoPlayer/Android",
                    "Decoder ladder ${error.errorCodeName} -> mode=$nextMode attempt=$decoderRetryCount. " +
                        "cause=${error.cause?.let(InAppLogger::throwableSummary) ?: InAppLogger.throwableSummary(error)}",
                )
                fallbackStartPositionMs = exoPlayer.currentPosition.coerceAtLeast(0L)
                startupProgress.decoderRetry()
                latestOnError.value(null)
                return
            }
            InAppLogger.error(
                "ExoPlayer/Android",
                "Playback error code=${error.errorCodeName} message=${error.localizedMessage ?: error.message ?: "unknown"} " +
                    "cause=${error.cause?.let(InAppLogger::throwableSummary) ?: "none"}",
            )
            startupProgress.stage(PlaybackStartupStage.FAILED)
            playbackCallScope.cancelActive()
            coroutineScope.launch {
                val message = if (isLocalFileSource) error.localPlaybackMessage() else error.toDisplayMessage()
                if (startupProgress.snapshot().stage != PlaybackStartupStage.CANCELLED) latestOnError.value(message)
            }
        }

        fun handleSourceError(error: PlaybackException, isSourceError: Boolean) {
                if (startupProgress.snapshot().terminal) return
                if (isSourceError && !isLocalFileSource && !probeAttempted) {
                    probeAttempted = true
                    coroutineScope.launch {
                        val probedMime = withContext(Dispatchers.IO) {
                            probeMimeType(sourceUrl, sanitizedSourceHeaders)
                        }
                        if (probedMime != null) {
                            Log.d(TAG, "Playback failed with source error. Probed MIME type: $probedMime. Retrying...")
                            InAppLogger.warn(
                                "ExoPlayer/Android",
                                "Source error recovered by MIME probe mime=$probedMime url=${InAppLogger.redactUrl(sourceUrl)}",
                            )
                            if (resolvedMediaItem.localConfiguration?.mimeType == probedMime) {
                                exoPlayer.prepare()
                                exoPlayer.playWhenReady = latestPlayWhenReady.value
                            } else {
                                resolvedMediaItem = resolvedMediaItem.buildUpon().setMimeType(probedMime).build()
                            }
                            latestOnError.value(null)
                            return@launch
                        }
                        reportPlayerError(error)
                    }
                    return
                }

                reportPlayerError(error)
        }

        val listener = object : Player.Listener {
            private var lastDiagnosticTracks: androidx.media3.common.Tracks? = null

            override fun onPlayerError(error: PlaybackException) {
                if (error.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED &&
                    isMatroskaInflateFailure(error.cause) && bluraySession == null && !liveStream) {
                    val switched = latestMatroskaRecovery.value(exoPlayer.currentPosition)
                    Observability.event("media3", "matroska-inflate-failure", "WARN", mapOf(
                        "switchToVlc" to if (switched) 1L else 0L,
                        "local" to if (isLocalFileSource) 1L else 0L
                    ))
                    if (switched) return
                }
                if(visualEnabled && !visual.failed && (visual.effect.failed ||
                    error.errorCode==PlaybackException.ERROR_CODE_VIDEO_FRAME_PROCESSING_FAILED)) {
                    visual.failed=true
                    Observability.event("visual","direct-recovery","WARN")
                    rebuildPicture(false)
                    return
                }
                val errorMetrics = mutableMapOf("errorCode" to error.errorCode.toLong())
                error.findCause<androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException>()
                    ?.let { errorMetrics["httpStatus"] = it.responseCode.toLong() }
                Observability.event("media3", "player-error", "ERROR", errorMetrics, error.cause?.javaClass?.simpleName)
                if (error.errorCode in setOf(PlaybackException.ERROR_CODE_DECODER_INIT_FAILED, PlaybackException.ERROR_CODE_DECODING_FAILED)) {
                    val failedDecoder = error.findCause<androidx.media3.exoplayer.mediacodec.MediaCodecRenderer.DecoderInitializationException>()?.codecInfo?.name
                        ?: error.findCause<androidx.media3.exoplayer.mediacodec.MediaCodecDecoderException>()?.codecInfo?.name
                    val failedFormat = if (failedDecoder != null && failedDecoder == initializedAudioDecoderName) exoPlayer.audioFormat
                        else if (failedDecoder != null && failedDecoder == initializedVideoDecoderName) exoPlayer.videoFormat else null
                    PlaybackCodecRegistry.get(context).outcome(failedDecoder, false, failedFormat,
                        runtime = error.errorCode == PlaybackException.ERROR_CODE_DECODING_FAILED)
                }
                if (liveEdgeRejoin?.tryRejoin(error, exoPlayer) == true) return
                if (bluraySession?.isExtraPlaying == true && returnToDiscFeature("extra failed")) return
                syncPlayerViewKeepScreenOn()
                InAppLogger.error(
                    "ExoPlayer/Android",
                    "onPlayerError code=${error.errorCodeName} recoverableProbe=${!probeAttempted} " +
                        "message=${error.localizedMessage ?: error.message ?: "unknown"}",
                )
                Log.e(
                    PLAYER_DIAGNOSTIC_TAG,
                    "error attempt=${playbackDiagnostics.attempt} " +
                        "elapsedMs=${diagnosticElapsedSince(playbackDiagnostics.prepareStartedAtMs)} " +
                        "code=${error.errorCodeName} cause=${error.cause?.javaClass?.simpleName ?: "none"} " +
                        "positionMs=${exoPlayer.currentPosition.coerceAtLeast(0L)} " +
                        "bufferedMs=${exoPlayer.bufferedPosition.coerceAtLeast(0L)} " +
                        "durationMs=${exoPlayer.duration.coerceAtLeast(0L)} " +
                        "message=${diagnosticPlayerMessage(error.message)} " +
                        "causeChain=${diagnosticThrowableChain(error)}",
                    error,
                )

                if (error.findCause<MediaResponseException>() != null) {
                    reportPlayerError(error)
                    return
                }
                if (stallSession.onFailure(error.toPlaybackSourceFailure(), exoPlayer.currentPosition.coerceAtLeast(0L), exoPlayer.duration.coerceAtLeast(0L))) {
                    pendingAudioTrackSelection.clear()
                    exoPlayer.captureSelectedTrack(C.TRACK_TYPE_AUDIO)?.let { pendingAudioTrackSelection.add(it) }
                    playbackResumeGeneration = stallSession.resumeGeneration
                    latestOnError.value(null)
                    return
                }

                val isSourceError = error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW ||
                        error.errorCode == PlaybackException.ERROR_CODE_IO_UNSPECIFIED ||
                        error.cause?.toString()?.contains("UnrecognizedInputFormatException") == true ||
                        (liveStream && error.errorCode in LIVE_PROBE_ERROR_CODES)

                val discSession = bluraySession
                val isContainerError = isSourceError ||
                    error.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED ||
                    error.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED
                if (discSession != null && discSession.canProbeAfterFailure && isContainerError && exoPlayer.duration == C.TIME_UNSET) {
                    val resumeMs = stallSession.prepareStartPositionMs(fallbackStartPositionMs) ?: exoPlayer.currentPosition.coerceAtLeast(0L)
                    coroutineScope.launch {
                        if (discSession.probeAfterFailure() != null) {
                            latestOnError.value(null)
                            playDiscTitle(resumeMs, "container probe")
                        } else handleSourceError(error, isSourceError)
                    }
                    return
                }
                handleSourceError(error, isSourceError)
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                val stateName = when (playbackState) {
                    Player.STATE_IDLE -> "IDLE"
                    Player.STATE_BUFFERING -> "BUFFERING"
                    Player.STATE_READY -> "READY"
                    Player.STATE_ENDED -> "ENDED"
                    else -> "UNKNOWN($playbackState)"
                }
                Log.d(TAG, "onPlaybackStateChanged: $stateName")
                InAppLogger.debug("ExoPlayer/Android", "state=$stateName playWhenReady=${exoPlayer.playWhenReady}")
                Log.i(
                    PLAYER_DIAGNOSTIC_TAG,
                    "state=$stateName attempt=${playbackDiagnostics.attempt} " +
                        "elapsedMs=${diagnosticElapsedSince(playbackDiagnostics.prepareStartedAtMs)} " +
                        "positionMs=${exoPlayer.currentPosition.coerceAtLeast(0L)} " +
                        "bufferedMs=${exoPlayer.bufferedPosition.coerceAtLeast(0L)} " +
                        "durationMs=${exoPlayer.duration.coerceAtLeast(0L)} " +
                        "playWhenReady=${exoPlayer.playWhenReady} " +
                        "terminalError=${exoPlayer.playerError?.errorCodeName ?: "none"}",
                )
                if (playbackState == Player.STATE_ENDED && bluraySession?.isExtraPlaying == true &&
                    returnToDiscFeature("extra ended")
                ) return
                when (playbackState) {
                    Player.STATE_BUFFERING -> startupProgress.stage(PlaybackStartupStage.BUFFERING)
                    Player.STATE_READY -> startupProgress.stage(PlaybackStartupStage.WAITING_FOR_FIRST_FRAME)
                    Player.STATE_ENDED -> startupProgress.stage(PlaybackStartupStage.COMPLETED)
                }
                if (playbackState == Player.STATE_READY && !startupProgress.snapshot().terminal) {
                    fallbackStartPositionMs = null
                    stallSession.onReady()
                    UsenetPlayback.markStartup(sourceUrl, "player_ready")
                    latestOnError.value(null)
                    exoPlayer.logCurrentTracks("STATE_READY")
                    exoPlayer.logSelectedPlaybackDetails("STATE_READY")
                }
                syncPlayerViewKeepScreenOn()
                dispatchExoPlayerSnapshot()
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (playWhenReady) audioFocus.request()
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying && exoPlayer.currentTracks.groups.none { it.type == C.TRACK_TYPE_VIDEO }) {
                    startupProgress.audioStarted()
                    playbackCallScope.playing()
                    matroskaIndexGate?.playbackEstablished()
                } else if (isPlaying && startupProgress.snapshot().playbackEstablished) {
                    startupProgress.stage(PlaybackStartupStage.PLAYING)
                }
                InAppLogger.debug("ExoPlayer/Android", "isPlaying=$isPlaying")
                Log.i(
                    PLAYER_DIAGNOSTIC_TAG,
                    "isPlaying=$isPlaying attempt=${playbackDiagnostics.attempt} " +
                        "elapsedMs=${diagnosticElapsedSince(playbackDiagnostics.prepareStartedAtMs)} " +
                        "positionMs=${exoPlayer.currentPosition.coerceAtLeast(0L)}",
                )
                syncPlayerViewKeepScreenOn()
                dispatchExoPlayerSnapshot()
            }

            override fun onRenderedFirstFrame() {
                Observability.event("media3", "first-rendered-frame", metrics = mapOf("elapsedMs" to diagnosticElapsedSince(playbackDiagnostics.prepareStartedAtMs)))
                startupProgress.firstFrame()
                playbackCallScope.playing()
                matroskaIndexGate?.playbackEstablished()
                UsenetPlayback.onFirstFrame(sourceUrl)
                InAppLogger.info(
                    "ExoPlayer/Android",
                    "firstFrame attempt=${playbackDiagnostics.attempt} " +
                        "elapsedMs=${diagnosticElapsedSince(playbackDiagnostics.prepareStartedAtMs)} " +
                        "positionMs=${exoPlayer.currentPosition.coerceAtLeast(0L)}",
                )
                Log.i(
                    PLAYER_DIAGNOSTIC_TAG,
                    "firstFrame attempt=${playbackDiagnostics.attempt} " +
                        "elapsedMs=${diagnosticElapsedSince(playbackDiagnostics.prepareStartedAtMs)} " +
                        "positionMs=${exoPlayer.currentPosition.coerceAtLeast(0L)}",
                )
            }

            override fun onPlaybackParametersChanged(playbackParameters: androidx.media3.common.PlaybackParameters) {
                InAppLogger.debug(
                    "ExoPlayer/Android",
                    "playbackSpeed=${playbackParameters.speed} pitch=${playbackParameters.pitch}",
                )
                dispatchExoPlayerSnapshot()
            }

            override fun onVideoSizeChanged(videoSize: VideoSize) {
                Observability.event("media3", "video-size", metrics = mapOf("width" to videoSize.width.toLong(), "height" to videoSize.height.toLong()))
                InAppLogger.info("ExoPlayer/Android", "videoSize=${videoSize.toLogSummary()}")
                if (videoSize.width > 0 && videoSize.height > 0) {
                    // Include anamorphic pixel width so fitted subtitle geometry follows
                    // the display aspect ratio reported by Media3.
                    videoAspectRatio = (
                        videoSize.width.toFloat() * videoSize.pixelWidthHeightRatio
                    ) / videoSize.height.toFloat()
                }
                if (exoVideoEffects.pipelineConfigured) {
                    exoPlayer.videoFormat?.takeIf { it.width > 0 && it.height > 0 }?.let {
                        exoPlayer.getAssHandlerCompat()?.setVideoSize(it.width, it.height)
                    }
                }
                dispatchExoPlayerSnapshot()
                playerViewRef?.post {
                    playerViewRef?.syncLibassOverlayGeometry()
                }
            }

            override fun onTracksChanged(tracks: androidx.media3.common.Tracks) {
                visual.tracks(tracks)
                if (lastDiagnosticTracks != tracks) {
                    lastDiagnosticTracks = tracks
                for (group in tracks.groups) {
                    for (i in 0 until minOf(group.length, 64)) {
                        val format = group.getTrackFormat(i)
                        Observability.event("media3", "track", "DEBUG", mapOf(
                            "type" to group.type.toLong(), "selected" to if (group.isTrackSelected(i)) 1L else 0L,
                            "supported" to if (group.isTrackSupported(i)) 1L else 0L,
                            "width" to format.width.toLong(), "height" to format.height.toLong(),
                            "bitrate" to format.bitrate.toLong(), "channels" to format.channelCount.toLong(),
                            "sampleRate" to format.sampleRate.toLong()), format.sampleMimeType)
                    }
                }
                }
                if (!tracks.isEmpty) startupProgress.tracks()
                if (!tracks.isEmpty) UsenetPlayback.markStartup(sourceUrl, "tracks_known")
                Log.d(TAG, "onTracksChanged: ${tracks.groups.size} groups total")
                InAppLogger.info("ExoPlayer/Android", "tracksChanged groups=${tracks.groups.size}")
                exoPlayer.logCurrentTracks("onTracksChanged")
                exoPlayer.logSelectedPlaybackDetails("onTracksChanged")
                pendingAudioTrackSelection.firstOrNull()?.let { selection ->
                    if (tracks.groups.any { it.type == C.TRACK_TYPE_AUDIO }) {
                        val restored = exoPlayer.restoreTrackSelection(selection)
                        if (restored) pendingAudioTrackSelection.clear()
                        Log.d(TAG, "onTracksChanged: restored pending audio selection=$restored")
                    }
                }
                if (pendingSubtitleTrackIndex.isNotEmpty() && tracks.groups.isNotEmpty()) {
                    val idx = pendingSubtitleTrackIndex.removeAt(0)
                    Log.d(TAG, "onTracksChanged: applying pending subtitle selection index=$idx")
                    exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters
                        .buildUpon()
                        .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, idx < 0)
                        .build()
                    if (idx >= 0) {
                        exoPlayer.selectTrackByIndex(C.TRACK_TYPE_TEXT, idx)
                    }
                }
                if (!performanceDirectOutput && decoderRetryCount == 0 && !videoEffectsNeeded && useLibass && exoVideoEffects.libassRenderMode(libassRenderMode) != "OVERLAY" &&
                    tracks.hasSelectedAssWithoutDolbyVision()
                ) {
                    val selected = tracks.selectedTextTrackOrdinal()
                    if (selected >= 0) { pendingSubtitleTrackIndex.clear(); pendingSubtitleTrackIndex.add(selected) }
                    fallbackStartPositionMs = exoPlayer.currentPosition.coerceAtLeast(0L)
                    videoEffectsNeeded = true
                }
                dispatchExoPlayerSnapshot()
            }
        }

        val analyticsListener = object : AnalyticsListener {
            private var lastBandwidthLogUptimeMs = 0L

            override fun onVideoInputFormatChanged(
                eventTime: AnalyticsListener.EventTime,
                format: Format,
                decoderReuseEvaluation: androidx.media3.exoplayer.DecoderReuseEvaluation?,
            ) {
                val profile = androidx.media3.exoplayer.mediacodec.MediaCodecUtil.getCodecProfileAndLevel(format)
                InAppLogger.info("ExoPlayer/Android", "videoFormat local=$isLocalFileSource mime=${format.sampleMimeType} " +
                    "codecs=${format.codecs} size=${format.width}x${format.height} " +
                    "depth=${format.colorInfo?.lumaBitdepth} profile=${profile?.first} level=${profile?.second} " +
                    "decoderAttempt=$decoderRetryCount tunneling=$effectiveTunneling softwareFallback=$forceSoftwareVideo")
            }

            override fun onVideoDecoderInitialized(
                eventTime: AnalyticsListener.EventTime,
                decoderName: String,
                initializedTimestampMs: Long,
                initializationDurationMs: Long,
            ) {
                Observability.event("media3", "video-decoder-initialized", metrics = mapOf("durationMs" to initializationDurationMs), code = decoderName)
                startupProgress.decoder(video = true, initializedAtMs = initializedTimestampMs)
                initializedVideoDecoderName = decoderName
                PlaybackCodecRegistry.get(context).outcome(decoderName, true, exoPlayer.videoFormat)
                InAppLogger.info(
                    "ExoPlayer/Android",
                    "videoDecoder=$decoderName acceleration=${decoderName.decoderAccelerationHint()} initMs=$initializationDurationMs",
                )
                dispatchExoPlayerSnapshot()
            }

            override fun onAudioDecoderInitialized(
                eventTime: AnalyticsListener.EventTime,
                decoderName: String,
                initializedTimestampMs: Long,
                initializationDurationMs: Long,
            ) {
                Observability.event("media3", "audio-decoder-initialized", metrics = mapOf("durationMs" to initializationDurationMs), code = decoderName)
                startupProgress.decoder(video = false, initializedAtMs = initializedTimestampMs)
                initializedAudioDecoderName = decoderName
                PlaybackCodecRegistry.get(context).outcome(decoderName, true, exoPlayer.audioFormat)
                InAppLogger.info(
                    "ExoPlayer/Android",
                    "audioDecoder=$decoderName acceleration=${decoderName.decoderAccelerationHint()} initMs=$initializationDurationMs",
                )
                dispatchExoPlayerSnapshot()
            }

            override fun onAudioInputFormatChanged(
                eventTime: AnalyticsListener.EventTime,
                format: Format,
                decoderReuseEvaluation: androidx.media3.exoplayer.DecoderReuseEvaluation?,
            ) {
                InAppLogger.info("ExoPlayer/Android", "audioFormat mime=${format.sampleMimeType} " +
                    "codecs=${format.codecs} channels=${format.channelCount} sampleRate=${format.sampleRate} " +
                    "language=${format.language} stereoRecovery=$stereoAudioRecovery")
            }

            override fun onAudioPositionAdvancing(eventTime: AnalyticsListener.EventTime, playoutStartSystemTimeMs: Long) {
                if (audioSinkStartedAtMs == null) {
                    audioSinkStartedAtMs = SystemClock.elapsedRealtime()
                    InAppLogger.info("ExoPlayer/Android", "Audio sink advancing stereoRecovery=$stereoAudioRecovery")
                }
            }

            override fun onAudioSinkError(eventTime: AnalyticsListener.EventTime, audioSinkError: Exception) {
                InAppLogger.warn("ExoPlayer/Android", "Audio sink error (not video decoder): ${InAppLogger.throwableSummary(audioSinkError)}")
            }

            override fun onLoadError(
                eventTime: AnalyticsListener.EventTime,
                loadEventInfo: LoadEventInfo,
                mediaLoadData: MediaLoadData,
                error: IOException,
                wasCanceled: Boolean,
            ) {
                InAppLogger.warn(
                    "Network/Playback",
                    "loadError url=${InAppLogger.redactUrl(loadEventInfo.uri.toString())} " +
                        "type=${mediaLoadData.dataType} trackType=${mediaLoadData.trackType} canceled=$wasCanceled " +
                        "error=${InAppLogger.throwableSummary(error)}",
                )
            }

            override fun onVideoFrameProcessingOffset(eventTime: AnalyticsListener.EventTime, totalProcessingOffsetUs: Long, frameCount: Int) {
                if (frameCount > 0) frameProcessingAtMs.set(SystemClock.elapsedRealtime())
            }

            override fun onDroppedVideoFrames(eventTime: AnalyticsListener.EventTime, droppedFrames: Int, elapsedMs: Long) {
                Observability.event("media3", "dropped-frames", "WARN", mapOf("droppedFrames" to droppedFrames.toLong(), "intervalMs" to elapsedMs))
                PlaybackTransferStats.droppedFrames += droppedFrames
                animeTracker.onDroppedFrames(droppedFrames, elapsedMs)
                // One-way, per source. Remove expensive GPU/effect round-trips only
                // after observed sustained drops; never change resolution, language,
                // decoder rung, stored settings or downloads to conceal the problem.
                val fps = exoPlayer.videoFormat?.frameRate?.takeIf { it > 0f } ?: 24f
                val expected = fps * elapsedMs / 1000f
                // The native-counter watchdog owns sustained-lag recovery, including
                // slow decoding with few reported drops. Do not race it with failover here.

                if (!performanceDirectOutput && !slowVideoRecovery && startupProgress.snapshot().playbackEstablished &&
                    exoVideoEffects.pipelineConfigured && ((exoVideoEffects.animeBuilt && animeTracker.bypassEffects) ||
                    (droppedFrames >= 12 && elapsedMs >= 1000 && expected > 0f && droppedFrames / expected >= 0.15f))) {
                    pendingAudioTrackSelection.clear()
                    exoPlayer.captureSelectedTrack(C.TRACK_TYPE_AUDIO)?.let(pendingAudioTrackSelection::add)
                    val subtitle = exoPlayer.currentTracks.selectedTextTrackOrdinal()
                    if (subtitle >= 0) { pendingSubtitleTrackIndex.clear(); pendingSubtitleTrackIndex.add(subtitle) }
                    fallbackStartPositionMs = exoPlayer.currentPosition.coerceAtLeast(0L)
                    performanceDirectOutput = true
                    InAppLogger.warn("ExoPlayer/Android", "Frame drops=$droppedFrames intervalMs=$elapsedMs fps=$fps; " +
                        "switching to direct video output with subtitle overlay; decoder=$initializedVideoDecoderName")
                }
            }

            override fun onBandwidthEstimate(
                eventTime: AnalyticsListener.EventTime,
                totalLoadTimeMs: Int,
                totalBytesLoaded: Long,
                bitrateEstimate: Long,
            ) {
                val now = SystemClock.uptimeMillis()
                if (now - lastBandwidthLogUptimeMs < 5_000L) return
                lastBandwidthLogUptimeMs = now
                InAppLogger.debug(
                    "Network/Playback",
                    "bandwidth bitrate=${bitrateEstimate.formatBitrate()} " +
                        "totalBytes=${totalBytesLoaded.formatBytes()} loadTimeMs=$totalLoadTimeMs",
                )
            }
        }

        exoPlayer.addListener(listener)
        exoPlayer.addAnalyticsListener(analyticsListener)
        onDispose {
            PlayerPictureInPictureManager.registerPausePlaybackCallback(null)
            exoPlayer.removeListener(listener)
            exoPlayer.removeAnalyticsListener(analyticsListener)
            playerViewRef?.keepScreenOn = false
            subtitleSelectionJob?.cancel()
            sidecarController.stopSidecarAddonSubtitle(clearView = true)
        }
    }

    // Lifecycle observers may change without a new player (activity recreation).
    // Releasing the player belongs to the player lifetime, not the observer's.
    DisposableEffect(exoPlayer) {
        onDispose {
            playerViewRef?.releaseLibassOverlay()
            seekPreviewJob?.cancel()
            seekPreviewExtractor.cancel()
            exoPlayer.releaseWithAssSupportCompat()
        }
    }

    DisposableEffect(exoPlayer, lifecycleOwner) {
        val activity = context.findActivity()
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> {
                    InAppLogger.debug(
                        "ExoPlayer/Android",
                        "lifecycle ON_START restorePlayWhenReady=${latestPlayWhenReady.value}",
                    )
                    exoPlayer.playWhenReady = latestPlayWhenReady.value
                }
                Lifecycle.Event.ON_STOP -> {
                    val isInPictureInPicture =
                        Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && activity?.isInPictureInPictureMode == true
                    val isFinishing = activity?.isFinishing == true
                    InAppLogger.debug(
                        "ExoPlayer/Android",
                        "lifecycle ON_STOP pip=$isInPictureInPicture finishing=$isFinishing positionMs=${exoPlayer.currentPosition.coerceAtLeast(0L)}",
                    )
                    if (!isInPictureInPicture || isFinishing) {
                        exoPlayer.pause()
                    }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            InAppLogger.info(
                "ExoPlayer/Android",
                "detach lifecycle observer positionMs=${exoPlayer.currentPosition.coerceAtLeast(0L)} durationMs=${exoPlayer.duration.coerceAtLeast(0L)}",
            )
        }
    }

    DisposableEffect(aiostreamsAss) {
        onDispose { aiostreamsAss?.release() }
    }

    DisposableEffect(exoPlayer, aiostreamsAss) {
        aiostreamsAss?.bind(exoPlayer)
        onDispose { aiostreamsAss?.unbind(exoPlayer) }
    }

    LaunchedEffect(aiostreamsAss, subtitleDelayMs) {
        aiostreamsAss?.setSubtitleDelayMs(subtitleDelayMs)
    }

    // PCM compression also works below Android 28; avoid stacking the old session limiter.
    LaunchedEffect(exoPlayer) {
        PlayerSettingsRepository.uiState.map { it.effectiveNightMode }.distinctUntilChanged()
            .collect { nightMode.set(it) }
    }

    LaunchedEffect(exoPlayer, playWhenReady) {
        exoPlayer.playWhenReady = latestPlayWhenReady.value
        syncPlayerViewKeepScreenOn()
        dispatchExoPlayerSnapshot()
    }

    LaunchedEffect(exoPlayer) {
        onControllerReady(
            autoSyncCoordinator.wrap(object : PlayerEngineController { // AutoSync hook
                override val playbackEngine = AndroidPlaybackEngine.ExoPlayer
                override val supportsNightMode: Boolean get() = !playerSettings.androidAudioPassthroughEnabled && !playerSettings.tunnelingEnabled
                override fun setNightMode(mode: NightMode) { nightMode.set(mode) }
                override val supportsAssStyleCustomization: Boolean get() = useLibass || useLibmpvAss
                override val rendersAssNatively: Boolean get() = useLibass || useLibmpvAss
                override fun releaseForExit() {
                    startupProgress.stage(PlaybackStartupStage.CANCELLED)
                    playbackCallScope.close()
                    matroskaIndexGate?.close()
                    sidecarController.stopSidecarAddonSubtitle(clearView = true)
                    seekPreviewJob?.cancel()
                    seekPreviewExtractor.cancel()
                    exoPlayer.stop()
                    exoPlayer.clearMediaItems()
                }

                private var lastAppliedVolume: Float? = null

                override fun networkSpeedBytesPerSecond(): Long? =
                    networkSpeedSampler.sample(networkBytesRead.get(), SystemClock.elapsedRealtime())

                private val audioTrackCache = AudioTrackCache()
                override fun play() {
                    InAppLogger.debug("ExoPlayer/Android", "control play positionMs=${exoPlayer.currentPosition.coerceAtLeast(0L)}")
                    exoPlayer.playWhenReady = true
                    exoPlayer.play()
                }

                override fun pause() {
                    InAppLogger.debug("ExoPlayer/Android", "control pause positionMs=${exoPlayer.currentPosition.coerceAtLeast(0L)}")
                    exoPlayer.pause()
                }

                override fun seekTo(positionMs: Long) {
                    val targetMs = positionMs.coerceAtLeast(0L)
                    InAppLogger.info(
                        "ExoPlayer/Android",
                        "control seekTo fromMs=${exoPlayer.currentPosition.coerceAtLeast(0L)} targetMs=$targetMs",
                    )
                    startupProgress.stage(PlaybackStartupStage.SEEKING)
                    exoPlayer.seekTo(targetMs)
                }

                override fun seekBy(offsetMs: Long) {
                    val currentMs = exoPlayer.currentPosition.coerceAtLeast(0L)
                    val targetMs = (currentMs + offsetMs).coerceAtLeast(0L)
                    InAppLogger.info("ExoPlayer/Android", "control seekBy offsetMs=$offsetMs fromMs=$currentMs targetMs=$targetMs")
                    startupProgress.stage(PlaybackStartupStage.SEEKING)
                    exoPlayer.seekTo(targetMs)
                }

                override fun requestSeekPreviewFrame(
                    positionMs: Long,
                    onResult: (PlayerSeekPreview?) -> Unit,
                ) {
                    seekPreviewJob?.cancel()
                    seekPreviewExtractor.cancel()
                    seekPreviewJob = coroutineScope.launch {
                        delay(90L)
                        val preview = withContext(Dispatchers.IO) {
                            seekPreviewExtractor.extract(positionMs)
                        }
                        if (isActive) {
                            onResult(preview)
                        }
                    }
                }

                override fun abortStartup() {
                    matroskaIndexGate?.cancelActive()
                    // stop() cancels Media3 loaders; cancel the scoped calls as well so a blocked
                    // synchronous HTTP read does not wait for the socket read timeout.
                    startupProgress.stage(PlaybackStartupStage.FAILED)
                    seekPreviewJob?.cancel()
                    seekPreviewExtractor.cancel()
                    exoPlayer.stop()
                    playbackCallScope.cancelActive()
                    dispatchExoPlayerSnapshot()
                }

                override fun startupProgress(): PlaybackStartupSnapshot = startupProgress.snapshot()
                override fun startupDeadline(): PlaybackStartupDeadline? = startupProgress.deadline()
                override fun retry() {
                    if (startupProgress.snapshot().stage == PlaybackStartupStage.CANCELLED) return
                    val observed = startupProgress.snapshot()
                    val stalledAt = observed.stage
                    if (isLocalFileSource && !stereoAudioRecovery &&
                        observed.videoDecoderInitializedAtMs != null && audioSinkStartedAtMs == null &&
                        (exoPlayer.audioFormat?.channelCount ?: 0) > 2 &&
                        stalledAt in setOf(PlaybackStartupStage.WAITING_FOR_FIRST_FRAME, PlaybackStartupStage.BUFFERING)) {
                        pendingAudioTrackSelection.clear()
                        exoPlayer.captureSelectedTrack(C.TRACK_TYPE_AUDIO)?.let(pendingAudioTrackSelection::add)
                        fallbackStartPositionMs = exoPlayer.currentPosition.coerceAtLeast(0L)
                        stereoAudioRecovery = true
                        InAppLogger.warn("ExoPlayer/Android", "Startup stalled with video initialized and multichannel audio not advancing; trying stereo PCM, not claiming video decoder failure")
                        startupProgress.decoderRetry()
                        latestOnError.value(null)
                        return
                    }
                    if (isLocalFileSource && decoderRetryCount < 2 && stalledAt in setOf(
                        PlaybackStartupStage.INITIALIZING_DECODER, PlaybackStartupStage.WAITING_FOR_FIRST_FRAME,
                    )) {
                        pendingAudioTrackSelection.clear()
                        exoPlayer.captureSelectedTrack(C.TRACK_TYPE_AUDIO)?.let(pendingAudioTrackSelection::add)
                        fallbackStartPositionMs = exoPlayer.currentPosition.coerceAtLeast(0L)
                        avoidVideoDecoder = initializedVideoDecoderName
                        decoderRetryCount++
                        startupProgress.decoderRetry()
                        latestOnError.value(null)
                        return
                    }
                    startupProgress.retry()
                    InAppLogger.info("ExoPlayer/Android", "control retry positionMs=${exoPlayer.currentPosition.coerceAtLeast(0L)}")
                    val resumePosition = exoPlayer.currentPosition.coerceAtLeast(0L)
                    exoPlayer.stop()
                    playbackCallScope.cancelActive()
                    matroskaIndexGate?.cancelActive()
                    playbackCallScope.resume(startup = true)
                    matroskaIndexGate?.resume()
                    exoPlayer.seekTo(resumePosition)
                    exoPlayer.prepare()
                    exoPlayer.playWhenReady = true
                }

                override fun setPlaybackSpeed(speed: Float) {
                    InAppLogger.info("ExoPlayer/Android", "control speed=$speed")
                    exoPlayer.setPlaybackSpeed(speed)
                }

                override fun readVideoOutputGeometry(onResult: (PlayerVideoOutputGeometry?) -> Unit) {
                    val view = playerViewRef
                    onResult(if (view == null) null else view.videoSurfaceView?.readOutputGeometry(view, "Media3 surface/global matrix"))
                }

                override fun setResizeMode(mode: PlayerResizeMode) {
                    playerViewRef?.applyVideoResizeMode(mode, force = true)
                }

                override fun setVideoZoom(scale: Float) {
                    playerViewRef?.applyVideoManualZoom(scale)
                }

                override fun updateNowPlayingMetadata(info: PlayerNowPlayingInfo) {
                    nowPlayingController.updateMetadata(info)
                }

                override fun clearNowPlayingInfo() {
                    nowPlayingController.clear()
                }

                override fun currentPlayerVolume(): PlayerAudioLevel {
                    val current = volumeBoostAudioProcessor.level.coerceIn(0f, 2f)
                    return PlayerAudioLevel(
                        fraction = current,
                        isMuted = current <= 0.001f,
                    )
                }

                override fun setPlayerVolume(level: Float): PlayerAudioLevel {
                    val target = level.coerceIn(0f, 2f)
                    if (target != lastAppliedVolume) {
                        lastAppliedVolume = target
                        exoPlayer.volume = 1f
                        volumeBoostAudioProcessor.level = target
                    }
                    return PlayerAudioLevel(
                        fraction = target,
                        isMuted = target <= 0.001f,
                    )
                }

                override val supportsNativeVideoQualitySelection: Boolean get() = true
                override fun getVideoQualities(): List<PlayerVideoQuality> = exoPlayer.currentTracks.nativeVideoQualities()
                override fun selectVideoQuality(id: String?): Boolean {
                    if(!exoPlayer.selectNativeVideoQuality(id)) return false
                    visual.lockedTrack=exoPlayer.trackSelectionParameters.overrides.values.firstOrNull { it.mediaTrackGroup.type==C.TRACK_TYPE_VIDEO }
                    return true
                }

                override fun getAudioTracks(): List<AudioTrack> =
                    audioTrackCache.tracks(exoPlayer, context)

                override fun selectDiscTitle(index: Int) {
                    val session = bluraySession ?: return
                    val startMs = session.select(index, exoPlayer.currentPosition) ?: return
                    playDiscTitle(startMs, "select")
                }

                override fun loadDiscTitleDetails() {
                    val session = bluraySession ?: return
                    if (!session.hasTitles) return
                    coroutineScope.launch {
                        session.loadLanguages { discSnapshotVersion += 1 }
                    }
                }

                override suspend fun getMediaInfo(): PlayerMediaInfo {
                    val video = exoPlayer.videoFormat
                    val audio = exoPlayer.audioFormat
                    return PlayerMediaInfo(
                        videoCodec = exoVideoCodec(video),
                        videoWidth = video?.width?.takeIf { it > 0 },
                        videoHeight = video?.height?.takeIf { it > 0 },
                        videoFrameRate = video?.frameRate?.takeIf { it > 0f },
                        videoBitrate = video?.bitrate?.takeIf { it > 0 },
                        audioCodec = CustomDefaultTrackNameProvider.formatNameFromMime(audio?.sampleMimeType),
                        audioChannels = audio?.channelCount?.takeIf { it > 0 },
                        audioSampleRate = audio?.sampleRate?.takeIf { it > 0 },
                        audioProfiles = exoAudioProfiles(audio),
                        hdr = video?.hdrFormats().orEmpty(),
                        bitDepth = video?.exoBitDepth(),
                    )
                }

                override fun getSubtitleTracks(): List<SubtitleTrack> {
                    val tracks = exoPlayer.extractSubtitleTracks(context)
                    InAppLogger.debug(
                        "ExoPlayer/Android",
                        "getSubtitleTracks count=${tracks.size} selected=${tracks.firstOrNull { it.isSelected }?.index ?: -1}",
                    )
                    Log.d(TAG, "getSubtitleTracks: found ${tracks.size} tracks")
                    tracks.forEach { t ->
                        Log.d(TAG, "  track idx=${t.index} id=${t.id} label='${t.label}' lang=${t.language} selected=${t.isSelected}")
                    }
                    return tracks
                }

                override fun selectAudioTrack(index: Int) {
                    InAppLogger.info("ExoPlayer/Android", "select audio track index=$index")
                    exoPlayer.selectTrackByIndex(C.TRACK_TYPE_AUDIO, index)
                }

                override fun applyAudioLanguagePreferences(languages: List<String>) {
                    exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters
                        .buildUpon()
                        .clearOverridesOfType(C.TRACK_TYPE_AUDIO)
                        .setPreferredAudioLanguages(*languages.toTypedArray())
                        .build()
                }

                override fun selectSubtitleTrack(index: Int) {
                    InAppLogger.info("ExoPlayer/Android", "select subtitle track index=$index")
                    Log.d(TAG, "selectSubtitleTrack: index=$index")
                    sidecarController.stopSidecarAddonSubtitle(clearView = true)
                    aiostreamsAss?.clearExternal()
                    if (index < 0) {
                        Log.d(TAG, "selectSubtitleTrack: disabling text tracks")
                        exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters
                            .buildUpon()
                            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                            .build()
                        return
                    }
                    exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters
                        .buildUpon()
                        .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                        .build()
                    exoPlayer.selectTrackByIndex(C.TRACK_TYPE_TEXT, index)
                    Log.d(TAG, "selectSubtitleTrack: after selection, textDisabled=${exoPlayer.trackSelectionParameters.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT)}")
                    exoPlayer.logCurrentTracks("after selectSubtitleTrack")
                }

                override fun setSubtitleUri(url: String) {
                    Log.d(TAG, "setSubtitleUri: url=${url.redactedForLogs()}")
                    InAppLogger.info("ExoPlayer/Android", "set external subtitle url=${InAppLogger.redactUrl(url)}")
                    subtitleSelectionJob?.cancel()
                    if (aiostreamsAss != null && PlayerSubtitleUtils.mimeTypeFromUrl(url) == MimeTypes.TEXT_SSA) {
                        sidecarController.stopSidecarAddonSubtitle(clearView = true)
                        val headers = externalSubtitles.firstOrNull { it.url == url }?.headers.orEmpty()
                        subtitleSelectionJob = coroutineScope.launch {
                            if (aiostreamsAss.showExternal(url, headers)) {
                                exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters
                                    .buildUpon()
                                    .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                                    .build()
                            } else {
                                InAppLogger.warn("ExoPlayer/Android", "libmpv ASS could not load url=${InAppLogger.redactUrl(url)}")
                                // The selected ASS file is still usable through Media3.
                                aiostreamsAss.clearExternal()
                                val attached = sidecarController.startSidecarAddonSubtitle(url, headers, useLibass = false,
                                    onFailure = {
                                        com.nuvio.app.core.ui.NuvioToastController.show("Subtitle could not be rendered. Try another track.")
                                    })
                                if (attached) exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters
                                    .buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()
                            }
                        }
                        return
                    }
                    aiostreamsAss?.clearExternal()
                    val attachViaMediaItem: (String) -> Unit = { targetUrl ->
                        sidecarController.stopSidecarAddonSubtitle(clearView = true)
                        subtitleSelectionJob = coroutineScope.launch {
                            val currentPosition = exoPlayer.currentPosition
                            val wasPlaying = exoPlayer.isPlaying
                            val currentMediaItem = exoPlayer.currentMediaItem ?: run {
                                Log.e(TAG, "setSubtitleUri: currentMediaItem is null, aborting")
                                InAppLogger.warn("ExoPlayer/Android", "set external subtitle aborted: currentMediaItem is null")
                                return@launch
                            }
                            preserveAudioSelectionForReload("setSubtitleUri")
                            val resolvedMime = PlayerSubtitleUtils.mimeTypeFromUrl(targetUrl)
                            selectedExternalSubtitleMimeType = resolvedMime
                            InAppLogger.info(
                                "ExoPlayer/Android",
                                "external subtitle resolved mime=$resolvedMime positionMs=$currentPosition wasPlaying=$wasPlaying",
                            )
                            Log.d(TAG, "setSubtitleUri: currentPosition=$currentPosition, wasPlaying=$wasPlaying")
                            val subtitleConfig = MediaItem.SubtitleConfiguration.Builder(markedSubtitleUri(targetUrl))
                                .setId(addonSubtitleTrackId(targetUrl))
                                .setMimeType(resolvedMime)
                                .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                                .setRoleFlags(C.ROLE_FLAG_SUBTITLE)
                                .build()
                            Log.d(
                                TAG,
                                "setSubtitleUri: subtitleConfig built, uri=${InAppLogger.redactUrl(subtitleConfig.uri.toString())}, mime=${subtitleConfig.mimeType}, selectionFlags=${subtitleConfig.selectionFlags}"
                            )
                            attachedAddonSubtitleConfig = subtitleConfig
                            val newMediaItem = currentMediaItem.buildUpon()
                                .setSubtitleConfigurations(listOf(subtitleConfig))
                                .build()
                            Log.d(TAG, "setSubtitleUri: newMediaItem subtitleConfigs count=${newMediaItem.localConfiguration?.subtitleConfigurations?.size}")
                            exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters
                                .buildUpon()
                                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                                .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                                .setPreferredTextRoleFlags(C.ROLE_FLAG_SUBTITLE)
                                .build()
                            Log.d(TAG, "setSubtitleUri: track params set before prepare, textDisabled=${exoPlayer.trackSelectionParameters.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT)}")
                            exoPlayer.setPlaybackMediaItem(newMediaItem, currentPosition)
                            exoPlayer.prepare()
                            exoPlayer.playWhenReady = wasPlaying
                            Log.d(TAG, "setSubtitleUri: prepare() called, waiting for STATE_READY")
                        }
                    }

                    if (sidecarController.canAttachAddonSubtitleViaSidecar(url, useLibass)) {
                        Log.d(TAG, "setSubtitleUri: using buffer-preserving sidecar for url=${url.redactedForLogs()}")
                        val headers = externalSubtitles.firstOrNull { it.url == url }?.headers.orEmpty()
                        val attached = sidecarController.startSidecarAddonSubtitle(
                            url = url,
                            headers = headers,
                            useLibass = useLibass,
                            onFailure = {
                                Log.w(TAG, "Sidecar subtitle failed; falling back to ExoPlayer media reload for url=${url.redactedForLogs()}")
                                attachViaMediaItem(url)
                            },
                        )
                        if (attached) {
                            exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters
                                .buildUpon()
                                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                                .build()
                            return
                        }
                    }
                    attachViaMediaItem(url)
                }

                override fun clearExternalSubtitle() {
                    attachedAddonSubtitleConfig = null
                    Log.d(TAG, "clearExternalSubtitle called")
                    InAppLogger.info("ExoPlayer/Android", "clear external subtitle")
                    subtitleSelectionJob?.cancel()
                    sidecarController.stopSidecarAddonSubtitle(clearView = true)
                    aiostreamsAss?.clearExternal()
                    selectedExternalSubtitleMimeType = null
                    val currentPosition = exoPlayer.currentPosition
                    val wasPlaying = exoPlayer.isPlaying
                    val currentMediaItem = exoPlayer.currentMediaItem ?: run {
                        InAppLogger.warn("ExoPlayer/Android", "clear external subtitle aborted: currentMediaItem is null")
                        return
                    }
                    if (currentMediaItem.localConfiguration?.subtitleConfigurations?.isNotEmpty() == true) {
                        preserveAudioSelectionForReload("clearExternalSubtitle")
                        val newMediaItem = currentMediaItem.buildUpon()
                            .setSubtitleConfigurations(emptyList())
                            .build()
                        exoPlayer.setPlaybackMediaItem(newMediaItem, currentPosition)
                        exoPlayer.prepare()
                        exoPlayer.playWhenReady = wasPlaying
                    } else {
                        selectSubtitleTrack(-1)
                    }
                    Log.d(TAG, "clearExternalSubtitle: done, position=$currentPosition")
                }

                override fun clearExternalSubtitleAndSelect(trackIndex: Int) {
                    attachedAddonSubtitleConfig = null
                    Log.d(TAG, "clearExternalSubtitleAndSelect: trackIndex=$trackIndex")
                    InAppLogger.info("ExoPlayer/Android", "clear external subtitle and select builtInIndex=$trackIndex")
                    subtitleSelectionJob?.cancel()
                    sidecarController.stopSidecarAddonSubtitle(clearView = true)
                    aiostreamsAss?.clearExternal()
                    selectedExternalSubtitleMimeType = null
                    val currentPosition = exoPlayer.currentPosition
                    val wasPlaying = exoPlayer.isPlaying
                    val currentMediaItem = exoPlayer.currentMediaItem ?: run {
                        InAppLogger.warn("ExoPlayer/Android", "clear external subtitle/select aborted: currentMediaItem is null")
                        return
                    }
                    if (currentMediaItem.localConfiguration?.subtitleConfigurations?.isNotEmpty() == true) {
                        pendingSubtitleTrackIndex.clear()
                        pendingSubtitleTrackIndex.add(trackIndex)
                        preserveAudioSelectionForReload("clearExternalSubtitleAndSelect")
                        val newMediaItem = currentMediaItem.buildUpon()
                            .setSubtitleConfigurations(emptyList())
                            .build()
                        exoPlayer.setPlaybackMediaItem(newMediaItem, currentPosition)
                        exoPlayer.prepare()
                        exoPlayer.playWhenReady = wasPlaying
                    } else {
                        pendingSubtitleTrackIndex.clear()
                        selectSubtitleTrack(trackIndex)
                    }
                    Log.d(TAG, "clearExternalSubtitleAndSelect: done, pending=$trackIndex position=$currentPosition")
                }

                override fun applySubtitleStyle(style: SubtitleStyleState) {
                    InAppLogger.debug(
                        "ExoPlayer/Android",
                        "apply subtitle style font=${style.fontSizeSp} bold=${style.bold} outline=${style.outlineEnabled}:${style.outlineWidth} bottom=${style.bottomOffset}",
                    )
                    exoPlayer.getAssHandlerCompat()?.applyAssFontScaleCompat(style.assScale.toFloat())
                    currentSubtitleStyle = style
                    playerViewRef?.subtitleView?.setCues(subtitlePresenter.refresh())
                    playerViewRef?.applySubtitleStyle(style, pipVideoHeightPx)
                }

                override fun applySubtitlePreferences(
                    preferredLanguage: String,
                    secondaryPreferredLanguage: String?,
                    useForcedSubtitles: Boolean,
                    autoSelectionApplied: Boolean,
                    hasActiveSubtitle: Boolean,
                    useCustomSubtitles: Boolean,
                ) {
                    exoPlayer.applySubtitleTrackPreferences(
                        preferredLanguage = preferredLanguage,
                        useForcedSubtitles = useForcedSubtitles,
                        autoSelectionApplied = autoSelectionApplied,
                        hasActiveSubtitle = hasActiveSubtitle,
                        useCustomSubtitles = useCustomSubtitles,
                    )
                }

                override val supportsAudioDelay = true
                override fun setAudioDelayMs(delayMs: Int) {
                    val us = delayMs.coerceIn(AUDIO_DELAY_MIN_MS, AUDIO_DELAY_MAX_MS).toLong() * 1000L
                    audioDelayUs.set(us)
                    exoPlayer.getAssHandlerCompat()?.audioDelayUs = us
                }
                override val supportsAudioAmplification = true
                override fun setAudioAmplificationDb(db: Int) {
                    audioAmplificationDb.set(db.coerceIn(AUDIO_AMPLIFICATION_MIN_DB, AUDIO_AMPLIFICATION_MAX_DB))
                }
                override fun isCenterMixActive(): Boolean = ffmpegAudioRenderer.get()?.isCenterMixActive() == true
                override fun setCenterMixLevelDb(db: Int) {
                    val clamped = db.coerceIn(CENTER_MIX_LEVEL_MIN_DB, CENTER_MIX_LEVEL_MAX_DB)
                    centerMixLevelDb.set(clamped)
                    ffmpegAudioRenderer.get()?.setCenterMixLevelDb(clamped)
                }
                override fun setSubtitleDelayMs(delayMs: Int) {
                    val targetMs = delayMs.coerceIn(SUBTITLE_DELAY_MIN_MS, SUBTITLE_DELAY_MAX_MS)
                    InAppLogger.info("ExoPlayer/Android", "set subtitle delay ms=$targetMs")
                    subtitleDelayMs = targetMs
                }
            }),
        )
    }

    // A single polling loop publishes snapshots and native frame counters.
    val controlsSubtitleClearance = LocalPlayerSubtitleBottomClearance.current
    val controlsSubtitleClearancePx = with(LocalDensity.current) { controlsSubtitleClearance.roundToPx() }
    LaunchedEffect(exoPlayer) {
        val performance = PlaybackPerformanceWindow("Media3")
        val cadence = Media3FrameCadence()
        while (isActive) {
            exoPlayer.videoDecoderCounters?.let { counters ->
                counters.ensureUpdated()
                performance.observe(
                    active = exoPlayer.isPlaying && !exoPlayer.isLoading &&
                        exoPlayer.playbackState == Player.STATE_READY,
                    input = counters.queuedInputBufferCount.toLong(),
                    rendered = counters.renderedOutputBufferCount.toLong(),
                    dropped = counters.droppedBufferCount.toLong(),
                    decoder = initializedVideoDecoderName,
                    sourceFps = exoPlayer.videoFormat?.frameRate?.takeIf { it > 0f },
                )
                val surface = playerViewRef
                val slow = cadence.observe(
                    nowMs = SystemClock.elapsedRealtime(),
                    positionMs = exoPlayer.currentPosition,
                    rendered = counters.renderedOutputBufferCount.toLong(),
                    expectedFps = exoPlayer.videoFormat?.frameRate ?: 0f,
                    speed = exoPlayer.playbackParameters.speed,
                    active = startupProgress.snapshot().playbackEstablished &&
                        exoPlayer.isPlaying && exoPlayer.playbackState == Player.STATE_READY &&
                        !exoPlayer.isPlayingAd && surface?.isAttachedToWindow == true &&
                        surface.visibility == View.VISIBLE,
                )
                if (slow) {
                    if (!slowVideoRecovery) {
                        pendingAudioTrackSelection.clear()
                        exoPlayer.captureSelectedTrack(C.TRACK_TYPE_AUDIO)?.let(pendingAudioTrackSelection::add)
                        val subtitle = exoPlayer.currentTracks.selectedTextTrackOrdinal()
                        if (subtitle >= 0) { pendingSubtitleTrackIndex.clear(); pendingSubtitleTrackIndex.add(subtitle) }
                        fallbackStartPositionMs = exoPlayer.currentPosition.coerceAtLeast(0L)
                        avoidVideoDecoder = initializedVideoDecoderName
                        slowVideoRecovery = true
                        performanceDirectOutput = true
                        InAppLogger.warn("ExoPlayer/Android", "Sustained low native frame output; retry direct Media3 with alternate hardware when available")
                        animeRebuildGeneration++
                    } else {
                        latestOnError.value("Media3 severe playback lag: sustained low native frame output after recovery")
                    }
                    break
                }
            }
            dispatchExoPlayerSnapshot()
            delay(250L)
        }
    }

    Box(modifier = modifier) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { viewContext ->
                PlayerView(viewContext).apply {
                    useController = useNativeController
                    layoutParams = android.view.ViewGroup.LayoutParams(MATCH_PARENT, MATCH_PARENT)
                    player = exoPlayer
                    keepScreenOn = exoPlayer.shouldKeepPlayerScreenOn()
                    applyVideoResizeMode(resizeMode, force = true)
                    setShutterBackgroundColor(android.graphics.Color.BLACK)
                    playerViewRef = this
                    sidecarController.bindSubtitleView(this.subtitleView)
                    subtitleView?.addOnLayoutChangeListener { view, _, _, _, _, _, _, _, _ ->
                        val inPip = Build.VERSION.SDK_INT >= Build.VERSION_CODES.N &&
                            context.findActivity()?.isInPictureInPictureMode == true
                        val size = IntSize(
                            view.width - view.paddingLeft - view.paddingRight,
                            view.height - view.paddingTop - view.paddingBottom,
                        )
                        if (!inPip && size.width > 0 && size.height > 0) playerSizeOutsidePip = size
                    }
                    syncLibassOverlay(
                        player = exoPlayer,
                        enabled = useLibass,
                        renderMode = "OVERLAY",
                        tunnelingEnabled = playerSettings.tunnelingEnabled,
                    )
                    aiostreamsAss?.attach(this)
                    aiostreamsAss?.setStyle(currentSubtitleStyle)
                    if (subtitleStyleGuard.shouldApply(this, currentSubtitleStyle, pipVideoHeightPx)) {
                        applySubtitleStyle(currentSubtitleStyle, pipVideoHeightPx)
                    }
                }
            },
            update = { playerView ->
                // SRT/embedded Media3 cues use SubtitleView, not StyledSubtitleOverlay.
                // Reserve transient controls clearance without changing saved styling or video geometry.
                playerView.applySafeSubtitlePadding(currentSubtitleStyle, controlsSubtitleClearancePx)
                playerView.player = exoPlayer
                playerView.useController = useNativeController
                playerView.applyVideoResizeMode(resizeMode)
                playerViewRef = playerView
                sidecarController.bindSubtitleView(playerView.subtitleView)
                syncPlayerViewKeepScreenOn()
                playerView.syncLibassOverlay(
                    player = exoPlayer,
                    enabled = useLibass,
                    renderMode = "OVERLAY",
                    tunnelingEnabled = playerSettings.tunnelingEnabled,
                )
                aiostreamsAss?.attach(playerView)
                aiostreamsAss?.setStyle(currentSubtitleStyle)
                if (subtitleStyleGuard.shouldApply(playerView, currentSubtitleStyle, pipVideoHeightPx)) {
                    playerView.applySubtitleStyle(currentSubtitleStyle, pipVideoHeightPx)
                }
            },
        )
        StyledSubtitleOverlay(
            subtitlePresenter.cues,
            currentSubtitleStyle,
            videoAspectRatio = videoAspectRatio,
            videoResizeMode = resizeMode,
        )
    }
}

@Composable
private fun LibmpvPlayerSurface(
    sourceUrl: String,
    animeContent: Boolean,
    sourceAudioUrl: String?,
    sourceHeaders: Map<String, String>,
    externalSubtitles: List<com.nuvio.app.features.streams.StreamSubtitle>,
    modifier: Modifier,
    playWhenReady: Boolean,
    resizeMode: PlayerResizeMode,
    videoOutput: AndroidLibmpvVideoOutput,
    hardwareDecodingEnabled: Boolean,
    yuv420pEnabled: Boolean,
    preferredSubtitleLanguage: String?,
    onControllerReady: (PlayerEngineController) -> Unit,
    onSnapshot: (PlayerPlaybackSnapshot) -> Unit,
    onError: (String?) -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val latestOnSnapshot = rememberUpdatedState(onSnapshot)
    val latestOnError = rememberUpdatedState(onError)
    val latestPlayWhenReady = rememberUpdatedState(playWhenReady)
    val coroutineScope = rememberCoroutineScope()
    val playbackDiagnostics = remember { PlaybackDiagnostics() }
    val sanitizedSourceHeaders = remember(sourceHeaders) {
        sanitizePlaybackHeaders(sourceHeaders)
    }
    val seekPreviewExtractor = remember(sourceUrl, sanitizedSourceHeaders) {
        AndroidSeekPreviewFrameExtractor(sourceUrl, sanitizedSourceHeaders, context)
    }
    var seekPreviewJob by remember(sourceUrl, sanitizedSourceHeaders) { mutableStateOf<Job?>(null) }
    var playerViewRef by remember { mutableStateOf<NuvioLibmpvView?>(null) }
    val autoSyncCoordinator = rememberLibmpvAutoSyncCoordinator( // AutoSync hook
        scope = coroutineScope,
        sourceUrl = sourceUrl,
        sourceHeaders = sanitizedSourceHeaders,
        externalSubtitles = externalSubtitles,
        preferredSubtitleLanguage = preferredSubtitleLanguage,
        getMpvHost = { playerViewRef },
        onSubtitleDelayChanged = { delay -> playerViewRef?.setSubtitleDelayMs(delay) },
    )
    val nowPlayingController = remember(context, playerViewRef) {
        playerViewRef?.let { view ->
            AndroidPlayerNowPlayingController(
                context = context,
                controls = AndroidPlayerNowPlayingController.PlaybackControls(
                    play = { view.setPaused(false) },
                    pause = { view.setPaused(true) },
                    seekTo = { positionMs -> view.seekToMs(positionMs) },
                    seekBy = { offsetMs -> view.seekByMs(offsetMs) },
                ),
            )
        }
    }

    DisposableEffect(nowPlayingController) {
        onDispose { nowPlayingController?.release() }
    }

    DisposableEffect(playerViewRef) {
        val view = playerViewRef ?: return@DisposableEffect onDispose {}
        val cleanupAudioBoost = PlayerAudioBoostBridge.attachLibmpv { volumeDouble ->
            view.setBoostVolume(volumeDouble)
        }
        onDispose {
            cleanupAudioBoost()
        }
    }

    val audioFocus = remember(context) {
        PlayerAudioFocus(
            context = context,
            playWhenReady = { latestPlayWhenReady.value },
            pause = { playerViewRef?.setPaused(true) },
            resume = { playerViewRef?.setPaused(false) },
        )
    }

    DisposableEffect(audioFocus) {
        onDispose { audioFocus.abandon() }
    }

    DisposableEffect(lifecycleOwner, nowPlayingController) {
        val activity = context.findActivity()
        val observer = LifecycleEventObserver { _, event ->
            val view = playerViewRef ?: return@LifecycleEventObserver
            when (event) {
                Lifecycle.Event.ON_START -> view.setPaused(!latestPlayWhenReady.value)
                Lifecycle.Event.ON_STOP -> {
                    val isInPictureInPicture =
                        Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && activity?.isInPictureInPictureMode == true
                    val isFinishing = activity?.isFinishing == true
                    if (!isInPictureInPicture || isFinishing) {
                        view.setPaused(true)
                    }
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            seekPreviewJob?.cancel()
            seekPreviewExtractor.cancel()
        }
    }

    DisposableEffect(playerViewRef, nowPlayingController) {
        val view = playerViewRef ?: return@DisposableEffect onDispose {}
        fun dispatchSnapshot(updateKeepScreenOn: Boolean = false) {
            coroutineScope.launch(Dispatchers.Main.immediate) {
                val snapshot = view.snapshot()
                withContext(Dispatchers.Main.immediate) {
                    latestOnSnapshot.value(snapshot)
                    nowPlayingController?.syncPlayback(snapshot)
                    if (updateKeepScreenOn) {
                        view.keepScreenOn = snapshot.isPlaying || snapshot.isLoading
                    }
                }
            }
        }
        val observer = object : MPV.EventObserver {
            override fun eventProperty(property: String) {
                if (property == "sub-text" || property == "sid") view.updateStyledSubtitle()
            }
            override fun eventProperty(property: String, value: Long) {
                if (property == "sid") view.updateStyledSubtitle()
                if (property == "cache-buffering-state") {
                    dispatchSnapshot(updateKeepScreenOn = true)
                }
            }
            override fun eventProperty(property: String, value: Boolean) {
                if (property == "eof-reached" && value) {
                    Log.w(
                        PLAYER_DIAGNOSTIC_TAG,
                        "mpv_property=eof-reached value=true attempt=${playbackDiagnostics.attempt} " +
                            "elapsedMs=${diagnosticElapsedSince(playbackDiagnostics.prepareStartedAtMs)}",
                    )
                }
                if (property == "pause" && !value) {
                    coroutineScope.launch(Dispatchers.Main.immediate) { audioFocus.request() }
                }
                if (property == "eof-reached" || property == "pause" || property == "paused-for-cache" || property == "seeking") {
                    dispatchSnapshot(updateKeepScreenOn = true)
                }
            }
            override fun eventProperty(property: String, value: String) {
                if (property == "video-codec" || property == "audio-codec" || property == "hwdec-current") {
                    InAppLogger.info("MPV/Android", "$property=$value")
                }
                if (property == "sub-text" || property == "sid") view.updateStyledSubtitle()
            }
            override fun eventProperty(property: String, value: Double) {
                if (property == "duration" || property == "time-pos" || property == "speed") {
                    dispatchSnapshot()
                }
            }
            override fun eventProperty(property: String, value: MPVNode) {
                when (property) {
                    "track-list" -> {
                        InAppLogger.info("MPV/Android", "track-list updated")
                        view.refreshTracks(context)
                        view.updateStyledSubtitle()
                        dispatchSnapshot()
                    }
                    "video-params" -> InAppLogger.info("MPV/Android", "videoParams=${value.toMpvNodeSummary()}")
                    "audio-params" -> InAppLogger.info("MPV/Android", "audioParams=${value.toMpvNodeSummary()}")
                }
            }
            override fun event(eventId: Int, data: MPVNode) {
                when (eventId) {
                    MPV.mpvEvent.MPV_EVENT_START_FILE -> {
                        view.onFileStarted()
                        Log.i(
                            PLAYER_DIAGNOSTIC_TAG,
                            "mpv_event=START_FILE attempt=${playbackDiagnostics.attempt} " +
                                "elapsedMs=${diagnosticElapsedSince(playbackDiagnostics.prepareStartedAtMs)}",
                        )
                        coroutineScope.launch(Dispatchers.Main.immediate) {
                            latestOnError.value(null)
                            val snapshot = PlayerPlaybackSnapshot()
                            latestOnSnapshot.value(snapshot)
                            nowPlayingController?.syncPlayback(snapshot)
                        }
                    }
                    MPV.mpvEvent.MPV_EVENT_FILE_LOADED,
                    MPV.mpvEvent.MPV_EVENT_PLAYBACK_RESTART -> {
                        if (eventId == MPV.mpvEvent.MPV_EVENT_FILE_LOADED) { view.onFileLoaded(); view.attachStartupSubtitles() }
                        else view.onPlaybackRestarted()
                        coroutineScope.launch(Dispatchers.Main.immediate) {
                            InAppLogger.info(
                                "MPV/Android",
                                "event=$eventId playback ready ${view.playbackDiagnosticsForLogs()}",
                            )
                            latestOnError.value(null)
                            val snapshot = view.snapshot()
                            Log.i(
                                PLAYER_DIAGNOSTIC_TAG,
                                "mpv_event=${if (eventId == MPV.mpvEvent.MPV_EVENT_FILE_LOADED) "FILE_LOADED" else "PLAYBACK_RESTART"} " +
                                    "attempt=${playbackDiagnostics.attempt} " +
                                    "elapsedMs=${diagnosticElapsedSince(playbackDiagnostics.prepareStartedAtMs)} " +
                                    "positionMs=${snapshot.positionMs} bufferedMs=${snapshot.bufferedPositionMs} " +
                                    "durationMs=${snapshot.durationMs}",
                            )
                            latestOnSnapshot.value(snapshot)
                            nowPlayingController?.syncPlayback(snapshot)
                        }
                    }
                    MPV.mpvEvent.MPV_EVENT_END_FILE -> {
                        val failure = view.onFileEnded(data)
                        coroutineScope.launch(Dispatchers.Main.immediate) {
                            if (failure != null) latestOnError.value(failure)
                            val snapshot = view.snapshot()
                            Log.w(
                                PLAYER_DIAGNOSTIC_TAG,
                                "mpv_event=END_FILE attempt=${playbackDiagnostics.attempt} " +
                                    "elapsedMs=${diagnosticElapsedSince(playbackDiagnostics.prepareStartedAtMs)} " +
                                    "positionMs=${snapshot.positionMs} bufferedMs=${snapshot.bufferedPositionMs} " +
                                    "durationMs=${snapshot.durationMs} eof=${snapshot.isEnded} " +
                                    "data=${diagnosticPlayerMessage(data.toJson())}",
                            )
                            InAppLogger.info("MPV/Android", "event=end-file")
                            latestOnSnapshot.value(snapshot)
                            nowPlayingController?.syncPlayback(snapshot)
                            view.keepScreenOn = snapshot.isPlaying || snapshot.isLoading
                        }
                    }
                }
            }
        }
        val logObserver = object : MPV.LogObserver {
            override fun logMessage(prefix: String, level: Int, text: String) {
                if (prefix == "af" || prefix == "lavfi" || prefix.startsWith("af/") || text.contains("acompressor")) {
                    InAppLogger.warn("Player/NightMode", "mpv $prefix: ${text.trim()}")
                }
                Log.w(
                    PLAYER_DIAGNOSTIC_TAG,
                    "mpv_log level=$level prefix=${diagnosticPlayerMessage(prefix)} " +
                        "message=${diagnosticPlayerMessage(text)}",
                )
            }
        }
        view.mpv.addObserver(observer)
        view.mpv.addLogObserver(logObserver)
        onDispose {
            view.mpv.removeObserver(observer)
            view.mpv.removeLogObserver(logObserver)
        }
    }

    DisposableEffect(playerViewRef) {
        val view = playerViewRef ?: return@DisposableEffect onDispose {}
        PlayerPictureInPictureManager.registerPausePlaybackCallback {
            view.setPaused(true)
        }
        onDispose {
            PlayerPictureInPictureManager.registerPausePlaybackCallback(null)
            view.keepScreenOn = false
        }
    }

    LaunchedEffect(playerViewRef, sourceUrl, sourceAudioUrl, sanitizedSourceHeaders, externalSubtitles) {
        val view = playerViewRef ?: return@LaunchedEffect
        playbackDiagnostics.attempt += 1
        playbackDiagnostics.prepareStartedAtMs = SystemClock.elapsedRealtime()
        Log.i(
            PLAYER_DIAGNOSTIC_TAG,
            "mpv_prepare_begin attempt=${playbackDiagnostics.attempt} " +
                "source=${diagnosticPlaybackSource(sourceUrl)} audioSource=${!sourceAudioUrl.isNullOrBlank()}",
        )
        val snapshot = PlayerPlaybackSnapshot()
        latestOnSnapshot.value(snapshot)
        nowPlayingController?.syncPlayback(snapshot)
        view.loadSource(
            sourceUrl = sourceUrl,
            sourceAudioUrl = sourceAudioUrl,
            requestHeaders = sanitizedSourceHeaders,
            externalSubtitles = externalSubtitles,
            playWhenReady = latestPlayWhenReady.value,
        )
    }

    LaunchedEffect(playerViewRef, playWhenReady) {
        val view = playerViewRef ?: return@LaunchedEffect
        view.setPaused(!latestPlayWhenReady.value)
        val snapshot = view.snapshot()
        // snapshot() reads mpv on its dedicated worker. UI publication must be
        // explicitly main-confined, including under intercepted Compose continuations.
        withContext(Dispatchers.Main.immediate) {
            view.keepScreenOn = snapshot.isPlaying || snapshot.isLoading
            latestOnSnapshot.value(snapshot)
            nowPlayingController?.syncPlayback(snapshot)
        }
    }

    val liveAnimeSettings by PlayerSettingsRepository.uiState.collectAsStateWithLifecycle()
    LaunchedEffect(playerViewRef, animeContent, liveAnimeSettings.androidAnimeUpscaleEnabled, liveAnimeSettings.androidAnimeLineSharpenEnabled) {
        val view = playerViewRef ?: return@LaunchedEffect
        val paths = com.nuvio.app.features.player.anime.AnimeShaders.mpvShaderPaths(
            context = context,
            upscaleEnabled = animeContent && liveAnimeSettings.androidAnimeUpscaleEnabled,
            lineSharpenEnabled = animeContent && liveAnimeSettings.androidAnimeLineSharpenEnabled,
        )
        view.setAnimeShaderPaths(paths)
    }

    LaunchedEffect(playerViewRef, resizeMode) {
        playerViewRef?.applyResizeMode(resizeMode)
    }

    LaunchedEffect(playerViewRef) {
        val view = playerViewRef ?: return@LaunchedEffect
        PlayerSettingsRepository.uiState
            .map { it.effectiveNightMode }
            .distinctUntilChanged()
            .collect { view.applyNightMode(it) }
    }

    LaunchedEffect(playerViewRef, sourceUrl, sourceAudioUrl, sanitizedSourceHeaders, externalSubtitles) {
        val view = playerViewRef ?: return@LaunchedEffect
        val wrappedController = autoSyncCoordinator.wrap( // AutoSync hook
            view.controller(context, nowPlayingController),
            view::replaceExternalSubtitle,
        )
        onControllerReady(
            object : PlayerEngineController by wrappedController {
                override fun requestSeekPreviewFrame(
                    positionMs: Long,
                    onResult: (PlayerSeekPreview?) -> Unit,
                ) {
                    seekPreviewJob?.cancel()
                    seekPreviewExtractor.cancel()
                    seekPreviewJob = coroutineScope.launch {
                        delay(90L)
                        val preview = withContext(Dispatchers.IO) {
                            seekPreviewExtractor.extract(positionMs)
                        }
                        if (isActive) {
                            onResult(preview)
                        }
                    }
                }
            },
        )
    }

    LaunchedEffect(playerViewRef) {
        val view = playerViewRef ?: return@LaunchedEffect
        while (isActive) {
            val snapshot = view.snapshot()
            val failure = view.takeRuntimeFailure()
            withContext(Dispatchers.Main.immediate) {
                failure?.let { latestOnError.value(it) }
                latestOnSnapshot.value(snapshot)
                nowPlayingController?.syncPlayback(snapshot)
                view.keepScreenOn = snapshot.isPlaying || snapshot.isLoading
            }
            delay(250L)
        }
    }

    Box(modifier = modifier) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { viewContext ->
                NuvioLibmpvView(
                    context = viewContext,
                    videoOutput = videoOutput,
                    hardwareDecodingEnabled = hardwareDecodingEnabled,
                    yuv420pEnabled = yuv420pEnabled,
                ).apply {
                    layoutParams = android.view.ViewGroup.LayoutParams(MATCH_PARENT, MATCH_PARENT)
                    keepScreenOn = false
                    runCatching {
                        Utils.copyAssets(viewContext)
                        initialize(viewContext.filesDir.path, viewContext.cacheDir.path)
                    }.onFailure { error ->
                        Log.e(TAG, "Failed to initialize libmpv", error)
                        InAppLogger.error("MPV/Android", "Failed to initialize libmpv: ${error.localizedMessage ?: error::class.simpleName.orEmpty()}")
                        latestOnError.value(error.localizedMessage ?: "libmpv unavailable")
                    }
                    playerViewRef = this
                }
            },
            update = { view ->
                playerViewRef = view
                view.applyResizeMode(resizeMode)
            },
            onRelease = { view ->
                if (playerViewRef === view) playerViewRef = null
                view.releaseMpv()
            },
        )
        playerViewRef?.let { view ->
            StyledSubtitleOverlay(
                view.subtitleCues,
                view.subtitleStyle,
                videoAspectRatio = view.subtitleVideoAspectRatio,
                videoResizeMode = resizeMode,
            )
        }
    }
}

private tailrec fun Context.findActivity(): Activity? =
    when (this) {
        is Activity -> this
        is ContextWrapper -> baseContext.findActivity()
        else -> null
    }

private class NuvioLibmpvView(
    context: Context,
    private val videoOutput: AndroidLibmpvVideoOutput,
    private val hardwareDecodingEnabled: Boolean,
    private val yuv420pEnabled: Boolean,
    attrs: AttributeSet? = null,
) : BaseMPVView(context, attrs), MpvAudioSyncHost {
    private val mpvDispatcher = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "NuvioLibmpv").apply { isDaemon = true }
    }.asCoroutineDispatcher()
    private val mpvScope = CoroutineScope(SupervisorJob() + mpvDispatcher)
    private val surfaceReady = CompletableDeferred<Unit>()
    private val released = AtomicBoolean(false)
    @Volatile private var fileLoaded = false
    @Volatile private var activeAnimeShaderPaths: List<String> = emptyList()
    @Volatile private var nativeProgress = PlaybackStartupProgress(playbackSessionIds.incrementAndGet(), SystemClock::elapsedRealtime)
    private var nativeStartupScope = PlaybackCallScope()
    fun onFileStarted() { fileLoaded = false; nativeProgress.stage(PlaybackStartupStage.READING_MEDIA_HEADER) }
    fun onFileLoaded() { fileLoaded = true; nativeProgress.tracks(); nativeProgress.stage(PlaybackStartupStage.WAITING_FOR_FIRST_FRAME) }
    fun onFileEnded(event: MPVNode): String? {
        val failed = event.nodeInt("reason") == 4 || event.nodeString("reason") == "error"
        if (!failed) {
            if (event.nodeInt("reason") == 0 || event.nodeString("reason") == "eof") {
                nativeProgress.stage(PlaybackStartupStage.COMPLETED)
                nativeStartupScope.close()
            }
            return null
        }
        nativeProgress.stage(PlaybackStartupStage.FAILED)
        nativeStartupScope.close()
        val failure = nativeBridges.firstNotNullOfOrNull { it.failureMessage } ?: when (val code = event.nodeInt("error")) {
            -14 -> "Audio output initialization failed"
            -15 -> "Video renderer initialization failed"
            -17 -> "Media container format is unsupported or corrupt"
            -18 -> "Unsupported video/audio format in libmpv"
            else -> "libmpv source playback failed (error=${code ?: "unknown"})"
        }
        nativeBridges.forEach { it.close() }
        return failure
    }
    fun onPlaybackRestarted() {
        // libmpv reports playback resumption, not a presentation timestamp; first-frame stays unknown.
        nativeProgress.audioStarted()
        nativeStartupScope.playing()
    }
    fun setAnimeShaderPaths(paths: List<String>) {
        if (paths == activeAnimeShaderPaths) return
        activeAnimeShaderPaths = paths
        executeMpv { mpv.setPropertyString("glsl-shaders", paths.joinToString(":")) }
    }

    private val nativeBridges = java.util.concurrent.CopyOnWriteArrayList<NativePlaybackHttpBridge>()
    private val runtimeFailure = java.util.concurrent.atomic.AtomicReference<String?>()
    fun takeRuntimeFailure(): String? = runtimeFailure.getAndSet(null)
    private var avSyncBadSince = 0L
    private var avSyncRecoveries = 0
    private data class NativeRecoveryState(
        val positionSeconds: Double,
        val audio: String?,
        val subtitle: String?,
        val secondarySubtitle: String?,
        val selectedExternalSubtitles: Map<Int, String>,
        val numericPreferences: Map<String, Double>,
    )
    private var pendingRecovery: NativeRecoveryState? = null
    private var activeNativeCacheBytes = 0
    private var currentSourceUrl: String? = null
    private var currentSourceAudioUrl: String? = null
    private var pendingAudioSource: String? = null
    private var currentRequestHeaders: Map<String, String> = emptyMap()
    private var currentExternalSubtitles: List<com.nuvio.app.features.streams.StreamSubtitle> = emptyList()
    @Volatile
    private var latestSnapshot = PlayerPlaybackSnapshot()

    val subtitleVideoAspectRatio: Float
        get() = latestSnapshot.let { snapshot ->
            if (snapshot.videoWidth > 0 && snapshot.videoHeight > 0) {
                snapshot.videoWidth.toFloat() / snapshot.videoHeight.toFloat()
            } else {
                0f
            }
        }

    @Volatile
    private var libmpvVolumeLevel = 1f
    @Volatile
    private var latestAudioTracks: List<LibmpvTrack> = emptyList()
    @Volatile
    private var latestSubtitleTracks: List<LibmpvTrack> = emptyList()

    var subtitleCues by mutableStateOf(StyledSubtitleCues())
        private set
    var subtitleStyle by mutableStateOf(SubtitleStyleState.DEFAULT)
        private set
    private var appliedSubtitleStyle = SubtitleStyleState.DEFAULT
    private var styledSubtitleVisible = false

    fun updateStyledSubtitle() {
        executeMpv {
            val styled = appliedSubtitleStyle.requiresComposeStyledOverlay &&
                SubtitleRendering.supportsTextOverlay(
                    mpv.getPropertyString("current-tracks/sub/codec").orEmpty(),
                )
            if (styled != styledSubtitleVisible) {
                mpv.setPropertyBoolean("sub-visibility", !styled)
                styledSubtitleVisible = styled
            }
            val text = if (styled) {
                mpv.getPropertyString("sub-text/ass") ?: mpv.getPropertyString("sub-text").orEmpty()
            } else {
                ""
            }
            val cues = parseMpvSubtitleText(text)
            val style = appliedSubtitleStyle
            post {
                if (!released.get()) {
                    subtitleCues = cues
                    subtitleStyle = style
                }
            }
        }
    }

    override fun initOptions() {
        InAppLogger.info(
            "MPV/Android",
            "Initializing libmpv vo=${videoOutput.mpvValue} hwdec=${if (hardwareDecodingEnabled) "auto" else "no"} yuv420p=$yuv420pEnabled",
        )
        setVo(videoOutput.mpvValue)
        mpv.setOptionString("profile", "fast")
        mpv.setOptionString("hwdec", if (hardwareDecodingEnabled) "auto" else "no")
        if (yuv420pEnabled) {
            mpv.setOptionString("vf", "format=yuv420p")
        }
        mpv.setOptionString("msg-level", "all=warn")
        mpv.setOptionString("volume-max", "$LIBMPV_VOLUME_MAX").logIfMpvError("volume-max")
        mpv.setOptionString("tls-verify", "yes")
        mpv.setOptionString("tls-ca-file", "${context.filesDir.path}/cacert.pem")
        mpv.setOptionString("demuxer-lavf-o", "protocol_whitelist=[file,crypto,data,http,https,tcp,tls]").logIfMpvError("demuxer-lavf-o")
        // Let MPV build a bounded initial cache instead of repeatedly starving the decoder.
        mpv.setOptionString("cache-pause-initial", "yes").logIfMpvError("cache-pause-initial")
        mpv.setOptionString("cache-pause-wait", "1").logIfMpvError("cache-pause-wait")
        mpv.setOptionString("demuxer-max-bytes", "${libmpvCacheBytes()}").logIfMpvError("demuxer-max-bytes")
        mpv.setOptionString("demuxer-max-back-bytes", "${libmpvCacheBytes()}").logIfMpvError("demuxer-max-back-bytes")
        mpv.setOptionString("vd-lavc-film-grain", "cpu")
        mpv.setPropertyBoolean("keep-open", true)
        mpv.setPropertyBoolean("input-default-bindings", true)
        mpv.setPropertyBoolean("audio-fallback-to-null", true)
        mpv.setOptionString("volume-max", "200")
    }

    override fun postInitOptions() = Unit

    override fun surfaceCreated(holder: SurfaceHolder) {
        super.surfaceCreated(holder)
        surfaceReady.complete(Unit)
    }

    override fun observeProperties() {
        val props = mapOf(
            "pause" to MPV.mpvFormat.MPV_FORMAT_FLAG,
            "paused-for-cache" to MPV.mpvFormat.MPV_FORMAT_FLAG,
            "core-idle" to MPV.mpvFormat.MPV_FORMAT_FLAG,
            "eof-reached" to MPV.mpvFormat.MPV_FORMAT_FLAG,
            "seeking" to MPV.mpvFormat.MPV_FORMAT_FLAG,
            "cache-buffering-state" to MPV.mpvFormat.MPV_FORMAT_INT64,
            "duration" to MPV.mpvFormat.MPV_FORMAT_DOUBLE,
            "time-pos" to MPV.mpvFormat.MPV_FORMAT_DOUBLE,
            "demuxer-cache-time" to MPV.mpvFormat.MPV_FORMAT_DOUBLE,
            "speed" to MPV.mpvFormat.MPV_FORMAT_DOUBLE,
            "video-params/w" to MPV.mpvFormat.MPV_FORMAT_INT64,
            "video-params/h" to MPV.mpvFormat.MPV_FORMAT_INT64,
            "video-out-params/w" to MPV.mpvFormat.MPV_FORMAT_INT64,
            "video-out-params/h" to MPV.mpvFormat.MPV_FORMAT_INT64,
            "track-list" to MPV.mpvFormat.MPV_FORMAT_NODE,
            "video-codec" to MPV.mpvFormat.MPV_FORMAT_STRING,
            "audio-codec" to MPV.mpvFormat.MPV_FORMAT_STRING,
            "hwdec-current" to MPV.mpvFormat.MPV_FORMAT_STRING,
            "video-params" to MPV.mpvFormat.MPV_FORMAT_NODE,
            "audio-params" to MPV.mpvFormat.MPV_FORMAT_NODE,
            "sid" to MPV.mpvFormat.MPV_FORMAT_INT64,
            "sub-text" to MPV.mpvFormat.MPV_FORMAT_STRING,
        )
        props.forEach { (name, format) -> mpv.observeProperty(name, format) }
    }

    suspend fun loadSource(
        sourceUrl: String,
        sourceAudioUrl: String?,
        requestHeaders: Map<String, String>,
        externalSubtitles: List<com.nuvio.app.features.streams.StreamSubtitle>,
        playWhenReady: Boolean,
    ) {
        surfaceReady.await()
        withContext(mpvDispatcher) {
            if (!released.get()) {
                val sameSource =
                    currentSourceUrl == sourceUrl &&
                        currentSourceAudioUrl == sourceAudioUrl &&
                        currentRequestHeaders == requestHeaders &&
                        currentExternalSubtitles == externalSubtitles
                currentSourceUrl = sourceUrl
                currentSourceAudioUrl = sourceAudioUrl
                currentRequestHeaders = requestHeaders
                currentExternalSubtitles = externalSubtitles
                if (!sameSource) {
                    pendingRecovery = null
                    InAppLogger.info(
                        "MPV/Android",
                        "loadfile url=${sourceUrl.redactedPlaybackUrlForLogs()} audio=${!sourceAudioUrl.isNullOrBlank()} subtitles=${externalSubtitles.size} playWhenReady=$playWhenReady",
                    )
                    loadCurrentSourceNow(playWhenReady = playWhenReady)
                } else {
                    applyDrmNow(sourceUrl)
                    applyRequestHeadersNow(requestHeaders)
                    setPausedNow(!playWhenReady)
                }
            }
        }
    }

    private fun loadCurrentSourceNow(playWhenReady: Boolean) {
        val sourceUrl = currentSourceUrl ?: return
        nativeStartupScope.close()
        nativeProgress = PlaybackStartupProgress(playbackSessionIds.incrementAndGet(), SystemClock::elapsedRealtime)
        nativeProgress.stage(PlaybackStartupStage.CONNECTING)
        avSyncBadSince = 0L; avSyncRecoveries = 0; runtimeFailure.set(null)
        nativeStartupScope = PlaybackCallScope(startup = true)
        applyDrmNow(sourceUrl)
        applyRequestHeadersNow(currentRequestHeaders)
        setPausedNow(!playWhenReady)
        mpv.setPropertyString("aid", "auto")
        fileLoaded = false
        nativeBridges.forEach { it.close() }; nativeBridges.clear()
        fun commonSource(url: String): String {
            if (Uri.parse(url).scheme !in setOf("http", "https")) return url.toMpvSource()
            return NativePlaybackHttpBridge(context, url, currentRequestHeaders, nativeProgress).also { nativeBridges.add(it) }.url
        }
        pendingAudioSource = currentSourceAudioUrl?.takeIf { it.isNotBlank() }?.let(::commonSource)
        mpv.command("loadfile", commonSource(sourceUrl), "replace")
        setPausedNow(!playWhenReady)
    }

    fun attachStartupSubtitles() {
        executeMpv {
            // loadfile is asynchronous; audio-add requires the replacement file to be loaded.
            pendingAudioSource?.let { mpv.command("audio-add", it, "auto") }
            pendingAudioSource = null
            currentExternalSubtitles.filter { it.url.isLocalSubtitleUri() }.forEachIndexed { index, subtitle ->
                val flag = if (index == 0) "auto" else "cached"
                mpv.command("sub-add", subtitle.url.toMpvSource(), flag, subtitle.name ?: subtitle.language, subtitle.language)
            }
            val restore = pendingRecovery
            pendingRecovery = null
            if (restore != null) {
                val remappedSubtitles = restore.selectedExternalSubtitles.mapValues { (_, path) ->
                    var existing = mpv.getPropertyNode("track-list")?.asArray()?.toList().orEmpty()
                        .firstOrNull { it.nodeString("external-filename") == path }?.nodeInt("id")
                    if (existing == null) {
                        mpv.command("sub-add", path, "cached")
                        existing = mpv.getPropertyNode("track-list")?.asArray()?.toList().orEmpty()
                            .firstOrNull { it.nodeString("external-filename") == path }?.nodeInt("id")
                    }
                    existing
                }
                fun restoredId(id: String?): String? = id?.let { original ->
                    val numeric = original.toIntOrNull()
                    if (numeric != null && numeric in restore.selectedExternalSubtitles) remappedSubtitles[numeric]?.toString() ?: "no" else original
                }
                restore.audio?.let { mpv.setPropertyString("aid", it) }
                restoredId(restore.subtitle)?.let { mpv.setPropertyString("sid", it) }
                restoredId(restore.secondarySubtitle)?.let { mpv.setPropertyString("secondary-sid", it) }
                restore.numericPreferences.forEach { (property, value) -> mpv.setPropertyDouble(property, value) }
                if (restore.positionSeconds > 0.0) mpv.command("seek", restore.positionSeconds.toString(), "absolute+exact")
            }
        }
    }

    private fun captureRecoveryNow(): NativeRecoveryState {
        val sid = mpv.getPropertyString("sid")
        val secondary = mpv.getPropertyString("secondary-sid")
        val selected = setOfNotNull(sid?.toIntOrNull(), secondary?.toIntOrNull())
        val external = mpv.getPropertyNode("track-list")?.asArray()?.toList().orEmpty().mapNotNull { node ->
            val id = node.nodeInt("id") ?: return@mapNotNull null
            val path = node.nodeString("external-filename") ?: return@mapNotNull null
            if (node.nodeString("type") == "sub" && id in selected) id to path else null
        }.toMap()
        val preferences = listOf("speed", "audio-delay", "sub-delay", "sub-scale", "sub-pos", "volume")
            .mapNotNull { property -> mpv.getPropertyDouble(property)?.takeIf { it.isFinite() }?.let { property to it } }.toMap()
        return NativeRecoveryState(mpv.getPropertyDouble("time-pos")?.takeIf { it.isFinite() && it >= 0 } ?: 0.0,
            mpv.getPropertyString("aid"), sid, secondary, external, preferences)
    }

    private fun String.toMpvSource(): String =
        if (!startsWith("file:", ignoreCase = true)) {
            this
        } else {
            runCatching { File(URI(this)).absolutePath }.getOrDefault(this)
        }

    fun setPaused(paused: Boolean) {
        executeMpv { setPausedNow(paused) }
    }

    fun setBoostVolume(volumePercent: Double) {
        executeMpv {
            mpv.setPropertyDouble("volume", volumePercent)
        }
    }

    fun seekToMs(positionMs: Long) {
        nativeProgress.stage(PlaybackStartupStage.SEEKING)
        executeMpv {
            val obsolete = nativeBridges.map { it.obsoleteReadsCancellation() }
            mpv.command("seek", (positionMs.coerceAtLeast(0L) / 1000.0).toString(), "absolute")
            obsolete.forEach { it() }
        }
    }

    suspend fun snapshot(): PlayerPlaybackSnapshot {
        if (released.get()) return latestSnapshot
        return withContext(mpvDispatcher) {
            if (released.get()) {
                latestSnapshot
            } else {
                runCatching { readSnapshotNow() }
                    .onSuccess { latestSnapshot = it }
                    .getOrDefault(latestSnapshot)
            }
        }
    }

    /** mpv lists the chapters of the loaded file itself. */
    suspend fun readChapters(): List<PlayerChapter> {
        if (released.get()) return emptyList()
        return runCatching {
            withContext(mpvDispatcher) {
                if (released.get()) return@withContext emptyList()
                val count = mpv.getPropertyInt("chapter-list/count") ?: 0
                (0 until count).mapNotNull { i ->
                    val seconds = mpv.getPropertyDouble("chapter-list/$i/time") ?: return@mapNotNull null
                    PlayerChapter(
                        startMs = (seconds * 1000.0).toLong(),
                        title = mpv.getPropertyString("chapter-list/$i/title")?.trim().orEmpty(),
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    suspend fun mediaInfo(): PlayerMediaInfo {
        if (released.get()) return PlayerMediaInfo()
        return withContext(mpvDispatcher) {
            if (released.get()) {
                PlayerMediaInfo()
            } else {
                runCatching { mpvMediaInfo(mpv::getPropertyString) }.getOrDefault(PlayerMediaInfo())
            }
        }
    }

    @Volatile
    private var cacheSpeedBytesPerSecond: Long? = null

    private var cachedChapters: List<PlayerChapter> = emptyList()
    private var cachedChaptersKey: String? = null

    private fun readSnapshotNow(): PlayerPlaybackSnapshot {
        PlaybackTransferStats.refreshMemoryState()
        val nativeBudget = libmpvCacheBytes()
        if (nativeBudget != activeNativeCacheBytes) {
            mpv.setPropertyString("demuxer-max-bytes", nativeBudget.toString())
            mpv.setPropertyString("demuxer-max-back-bytes", (nativeBudget / 4).toString())
            activeNativeCacheBytes = nativeBudget
        }
        val paused = mpv.getPropertyBoolean("pause") ?: true
        val pausedForCache = mpv.getPropertyBoolean("paused-for-cache") ?: false
        val idle = mpv.getPropertyBoolean("core-idle") ?: false
        val ended = mpv.getPropertyBoolean("eof-reached") ?: false
        val seeking = mpv.getPropertyBoolean("seeking") ?: false
        val cacheBufferingState = mpv.getPropertyInt("cache-buffering-state")
        cacheSpeedBytesPerSecond = mpv.getPropertyInt("cache-speed")
            ?.takeIf { it >= 0 }
            ?.toLong()
        val durationMs = mpv.getPropertyDouble("duration").toMillis()
        val positionMs = mpv.getPropertyDouble("time-pos")?.let { timePos ->
            mpvPlaybackPositionSec(timePos, mpv.getPropertyDouble("audio-pts"), seeking,
                mpv.getPropertyDouble("audio-delay") ?: 0.0)
        }.toMillis()
        val cachePositionMs = mpv.getPropertyDouble("demuxer-cache-time").toMillis()
        nativeBridges.forEach { it.buffer((cachePositionMs - positionMs).coerceAtLeast(0L)) }
        val isCacheBuffering = cacheBufferingState != null && cacheBufferingState in 0 until 100
        val isLoading = pausedForCache ||
            (!paused && !ended && (seeking || isCacheBuffering || (idle && durationMs <= 0L)))
        val videoWidth = mpv.getPropertyInt("video-params/dw")
            ?: mpv.getPropertyInt("video-params/w")
            ?: 0
        val videoHeight = mpv.getPropertyInt("video-params/dh")
            ?: mpv.getPropertyInt("video-params/h")
            ?: 0
        val avSync = mpv.getPropertyDouble("avsync")
        val explicitDelay = mpv.getPropertyDouble("audio-delay") ?: 0.0
        val now = SystemClock.elapsedRealtime()
        val syncBad = avSync != null && avSync.isFinite() && kotlin.math.abs(avSync) > 1.5 &&
            kotlin.math.abs(explicitDelay) < .001 && !paused && !pausedForCache && !seeking && !idle && !ended && positionMs > 3_000
        if (!syncBad) avSyncBadSince = 0
        else if (avSyncBadSince == 0L) avSyncBadSince = now
        else if (now - avSyncBadSince > 10_000) {
            PlaybackTransferStats.event("av_sync_diverged", durationMs = now - avSyncBadSince)
            avSyncBadSince = 0
            if (avSyncRecoveries++ == 0) {
                nativeProgress.stage(PlaybackStartupStage.RECOVERING)
                mpv.command("seek", (positionMs / 1000.0).toString(), "absolute+exact")
            } else {
                nativeProgress.stage(PlaybackStartupStage.FAILED)
                mpv.setPropertyBoolean("pause", true)
                runtimeFailure.set("Persistent audio/video synchronization divergence; automatic recovery exhausted")
            }
        }
        return PlayerPlaybackSnapshot(
            isLoading = isLoading,
            isOpening = !fileLoaded,
            isPlaying = !paused && !isLoading && !idle && !ended,
            isEnded = ended,
            durationMs = durationMs,
            positionMs = positionMs,
            bufferedPositionMs = maxOf(positionMs, cachePositionMs),
            playbackSpeed = (mpv.getPropertyDouble("speed") ?: 1.0).toFloat(),
            videoWidth = videoWidth,
            videoHeight = videoHeight,
            startupProgress = nativeProgress.snapshot(),
            mediaInfoJson = PlaybackTransferStats.append(buildLibmpvMediaInfoJson(), nativeProgress.snapshot()),
            chapters = chaptersFor(durationMs),
            animeEnhancement = com.nuvio.app.features.player.anime.AnimeShaders.mpvStatus(
                context = context, shaderPaths = activeAnimeShaderPaths,
                videoWidth = mpv.getPropertyInt("video-params/w") ?: 0,
                videoHeight = mpv.getPropertyInt("video-params/h") ?: 0,
                outputWidth = mpv.getPropertyInt("osd-width") ?: width,
                outputHeight = mpv.getPropertyInt("osd-height") ?: height,
            ),
        )
    }

    private fun chaptersFor(durationMs: Long): List<PlayerChapter> {
        if (durationMs <= 0L) return emptyList()
        val key = "$currentSourceUrl|$durationMs"
        if (key != cachedChaptersKey) {
            cachedChaptersKey = key
            cachedChapters = runCatching { mpvChapters(mpv::getPropertyString) }.getOrDefault(emptyList())
        }
        return cachedChapters
    }


    private fun buildLibmpvMediaInfoJson(): String {
        return try {
            val nodes = mpv.getPropertyNode("track-list")?.asArray()?.toList().orEmpty()
            var videoCodec = mpv.getPropertyString("video-codec").orEmpty()
            var videoDecoder = ""
            var dvProfile = ""
            var codecProfile = ""
            val filename = currentSourceUrl?.substringBefore('?')?.substringAfterLast('/').orEmpty()
            val gamma = mpv.getPropertyString("video-params/gamma").orEmpty()
            val primaries = mpv.getPropertyString("video-params/primaries").orEmpty()
            val colorLevels = mpv.getPropertyString("video-params/colorlevels").orEmpty()
            val pixelFormat = mpv.getPropertyString("video-out-params/pixelformat").orEmpty()
            val videoWidth = mpv.getPropertyInt("video-params/w") ?: 0
            val videoHeight = mpv.getPropertyInt("video-params/h") ?: 0
            val fps = mpv.getPropertyDouble("container-fps") ?: 0.0
            val hwdecCurrent = mpv.getPropertyString("hwdec-current").orEmpty()
            var hdrFormat = ""

            for (node in nodes) {
                if (node.nodeString("type") == "video" && node.nodeBoolean("selected") != false) {
                    videoCodec = node.nodeString("codec") ?: videoCodec
                    videoDecoder = node.nodeString("decoder-desc").orEmpty()
                    dvProfile = node.nodeString("dolby-vision-profile")
                        ?: node.nodeString("dv_profile")
                        ?: ""
                    codecProfile = node.nodeString("codec-profile").orEmpty()
                    val dvLower = dvProfile.lowercase()
                    val isDolbyVision = dvProfile.isNotBlank() &&
                        dvLower != "none" &&
                        dvLower != "unknown" &&
                        dvLower != "0" &&
                        dvLower != "false"
                    if (
                        isDolbyVision ||
                        videoCodec.contains("dovi", ignoreCase = true) ||
                        videoCodec.contains("dvhe", ignoreCase = true) ||
                        videoCodec.contains("dvh1", ignoreCase = true) ||
                        videoDecoder.contains("dovi", ignoreCase = true) ||
                        codecProfile.contains("dovi", ignoreCase = true)
                    ) {
                        hdrFormat = "dolby_vision"
                    }
                    break
                }
            }

            if (hdrFormat.isEmpty()) {
                hdrFormat = when {
                    gamma.equals("hlg", ignoreCase = true) -> "hlg"
                    gamma.equals("pq", ignoreCase = true) -> "hdr"
                    primaries.equals("bt.2020", ignoreCase = true) ||
                        primaries.equals("bt.2020nc", ignoreCase = true) -> "hdr"
                    gamma.equals("sdr", ignoreCase = true) -> "sdr"
                    else -> ""
                }
            }

            var audioCodec = mpv.getPropertyString("audio-codec").orEmpty()
            var audioDecoder = ""
            var audioChannels = ""
            var audioSampleRate = ""
            var audioLang = ""
            for (node in nodes) {
                if (node.nodeString("type") == "audio" && node.nodeBoolean("selected") == true) {
                    audioCodec = node.nodeString("codec") ?: audioCodec
                    audioDecoder = node.nodeString("decoder-desc").orEmpty()
                    val channelCount = node.nodeInt("demux-channel-count") ?: 0
                    audioChannels = if (channelCount > 0) channelCount.toString() else ""
                    val sampleRate = node.nodeInt("demux-samplerate") ?: 0
                    audioSampleRate = if (sampleRate > 0) sampleRate.toString() else ""
                    audioLang = node.nodeString("lang").orEmpty()
                    break
                }
            }

            val videoBitrate = mpv.getPropertyDouble("video-bitrate") ?: 0.0
            val audioBitrate = mpv.getPropertyDouble("audio-bitrate") ?: 0.0
            val videoBitrateKbps = if (videoBitrate.isFinite() && videoBitrate > 0) (videoBitrate / 1000.0).toInt() else 0
            val audioBitrateKbps = if (audioBitrate.isFinite() && audioBitrate > 0) (audioBitrate / 1000.0).toInt() else 0

            buildString {
                append('{')
                appendJsonString("engine", "libmpv")
                append(',')
                appendJsonString("filename", filename)
                append(',')
                appendJsonString("videoCodec", videoCodec)
                append(',')
                appendJsonString("videoDecoder", videoDecoder)
                append(',')
                appendJsonString("dvProfile", dvProfile)
                append(',')
                appendJsonString("codecProfile", codecProfile)
                append(',')
                appendJsonString("hdrFormat", hdrFormat)
                append(',')
                appendJsonString("gamma", gamma)
                append(',')
                appendJsonString("primaries", primaries)
                append(',')
                appendJsonString("colorLevels", colorLevels)
                append(',')
                appendJsonString("pixelFormat", pixelFormat)
                append(',')
                append("\"videoWidth\":").append(videoWidth).append(',')
                append("\"videoHeight\":").append(videoHeight).append(',')
                append("\"fps\":").append(if (fps.isFinite()) fps else 0.0).append(',')
                appendJsonString("hwdecCurrent", hwdecCurrent)
                append(',')
                appendJsonString("audioCodec", audioCodec)
                append(',')
                appendJsonString("audioDecoder", audioDecoder)
                append(',')
                appendJsonString("audioChannels", audioChannels)
                append(',')
                appendJsonString("audioSampleRate", audioSampleRate)
                append(',')
                appendJsonString("audioLang", audioLang)
                append(',')
                append("\"videoBitrateKbps\":").append(videoBitrateKbps).append(',')
                append("\"audioBitrateKbps\":").append(audioBitrateKbps)
                append('}')
            }
        } catch (error: Throwable) {
            InAppLogger.warn("MPV/Android", "Failed to build playback info: ${InAppLogger.throwableSummary(error)}")
            "{}"
        }
    }

    suspend fun playbackDiagnosticsForLogs(): String {
        if (released.get()) return "released"
        return withContext(mpvDispatcher) {
            if (released.get()) {
                "released"
            } else {
                runCatching {
                    buildString {
                        append("videoCodec=")
                        append(mpv.getPropertyString("video-codec") ?: "unknown")
                        append(" audioCodec=")
                        append(mpv.getPropertyString("audio-codec") ?: "unknown")
                        append(" hwdec=")
                        append(mpv.getPropertyString("hwdec-current") ?: "unknown")
                        append(" videoParams=")
                        append(mpv.getPropertyNode("video-params")?.toMpvNodeSummary() ?: "unknown")
                        append(" audioParams=")
                        append(mpv.getPropertyNode("audio-params")?.toMpvNodeSummary() ?: "unknown")
                    }
                }.getOrDefault("unavailable")
            }
        }
    }

    private var nightFilterApplied = false
    fun applyNightMode(mode: NightMode) {
        executeMpv {
            if (nightFilterApplied) {
                mpv.command("af", "remove", PlayerNightMode.MPV_FILTER_LABEL)
                nightFilterApplied = false
            }
            if (mode != NightMode.OFF) {
                mpv.command("af", "add", PlayerNightMode.mpvFilter(mode))
                nightFilterApplied = true
            }
        }
    }

    fun applyResizeMode(resizeMode: PlayerResizeMode) {
        executeMpv {
            mpv.setPropertyString("video-unscaled", if (resizeMode == PlayerResizeMode.Original) "yes" else "no")
            when (resizeMode) {
                PlayerResizeMode.Fit, PlayerResizeMode.Original -> {
                    mpv.setPropertyString("keepaspect", "yes")
                    mpv.setPropertyDouble("panscan", 0.0)
                    mpv.setPropertyString("video-aspect-override", "no")
                }
                PlayerResizeMode.Fill -> {
                    mpv.setPropertyString("keepaspect", "no")
                    mpv.setPropertyDouble("panscan", 0.0)
                    mpv.setPropertyString("video-aspect-override", "no")
                }
                PlayerResizeMode.Zoom -> {
                    mpv.setPropertyString("keepaspect", "yes")
                    mpv.setPropertyDouble("panscan", 1.0)
                    mpv.setPropertyString("video-aspect-override", "no")
                }
            }
        }
    }

    fun seekByMs(offsetMs: Long) {
        nativeProgress.stage(PlaybackStartupStage.SEEKING)
        executeMpv {
            val obsolete = nativeBridges.map { it.obsoleteReadsCancellation() }
            mpv.command("seek", (offsetMs / 1000.0).toString(), "relative")
            obsolete.forEach { it() }
        }
    }

    fun controller(
        context: Context,
        nowPlayingController: AndroidPlayerNowPlayingController?,
    ): PlayerEngineController =
        object : PlayerEngineController {
            override fun readVideoOutputGeometry(onResult: (PlayerVideoOutputGeometry?) -> Unit) {
                if (released.get()) { onResult(null); return }
                executeMpv {
                    val geometry = runCatching {
                        val vw = mpv.getPropertyInt("osd-dimensions/w") ?: return@runCatching null
                        val vh = mpv.getPropertyInt("osd-dimensions/h") ?: return@runCatching null
                        val ml = mpv.getPropertyInt("osd-dimensions/ml") ?: return@runCatching null
                        val mr = mpv.getPropertyInt("osd-dimensions/mr") ?: return@runCatching null
                        val mt = mpv.getPropertyInt("osd-dimensions/mt") ?: return@runCatching null
                        val mb = mpv.getPropertyInt("osd-dimensions/mb") ?: return@runCatching null
                        if (vw <= 0 || vh <= 0) null else PlayerVideoOutputGeometry(vw.toFloat(), vh.toFloat(),
                            (vw - ml - mr).toFloat(), (vh - mt - mb).toFloat(), "libmpv VO/OSD margins")
                    }.getOrNull()
                    onResult(geometry)
                }
            }

            override val playbackEngine = AndroidPlaybackEngine.Libmpv

            override fun networkSpeedBytesPerSecond(): Long? = cacheSpeedBytesPerSecond

            private var lastAppliedVolume: Float? = null
            private var lastLoggedAudioTracks: String? = null
            private var lastLoggedSubtitleTracks: String? = null

            override fun play() {
                InAppLogger.debug("MPV/Android", "control play positionMs=${latestSnapshot.positionMs}")
                setPaused(false)
            }

            override fun pause() {
                InAppLogger.debug("MPV/Android", "control pause positionMs=${latestSnapshot.positionMs}")
                setPaused(true)
            }

            override fun seekTo(positionMs: Long) {
                val targetMs = positionMs.coerceAtLeast(0L)
                InAppLogger.info("MPV/Android", "control seekTo targetMs=$targetMs")
                this@NuvioLibmpvView.seekToMs(targetMs)
            }

            override fun seekBy(offsetMs: Long) {
                InAppLogger.info("MPV/Android", "control seekBy offsetMs=$offsetMs")
                this@NuvioLibmpvView.seekByMs(offsetMs)
            }

            override fun startupProgress(): PlaybackStartupSnapshot = nativeProgress.snapshot()
            override fun startupDeadline(): PlaybackStartupDeadline? = nativeProgress.deadline()
            override fun abortStartup() {
                nativeProgress.stage(PlaybackStartupStage.FAILED)
                nativeStartupScope.close()
                nativeBridges.forEach { it.close() }
                executeMpv { mpv.command("stop") }
            }

            override fun retry() {
                InAppLogger.info("MPV/Android", "control retry url=${InAppLogger.redactUrl(currentSourceUrl)}")
                executeMpv {
                    pendingRecovery = captureRecoveryNow()
                    loadCurrentSourceNow(playWhenReady = true)
                }
            }

            override suspend fun getChapters(): List<PlayerChapter> = this@NuvioLibmpvView.readChapters()

            override suspend fun getMediaInfo(): PlayerMediaInfo = mediaInfo()

            override fun setPlaybackSpeed(speed: Float) {
                val target = speed.coerceIn(0.25f, 4f)
                InAppLogger.info("MPV/Android", "control speed=$target")
                executeMpv { mpv.setPropertyDouble("speed", target.toDouble()) }
            }

            override fun setResizeMode(mode: PlayerResizeMode) {
                this@NuvioLibmpvView.applyResizeMode(mode)
            }

            override fun setVideoZoom(scale: Float) {
                val zoom = kotlin.math.ln(scale.coerceIn(0.25f, 4f).toDouble()) / kotlin.math.ln(2.0)
                executeMpv { mpv.setPropertyDouble("video-zoom", zoom) }
            }

            override fun updateNowPlayingMetadata(info: PlayerNowPlayingInfo) {
                nowPlayingController?.updateMetadata(info)
            }

            override fun clearNowPlayingInfo() {
                nowPlayingController?.clear()
            }

            override fun setMuted(muted: Boolean) {
                InAppLogger.debug("MPV/Android", "control muted=$muted")
                executeMpv { mpv.setPropertyBoolean("mute", muted) }
            }

            override fun currentPlayerVolume(): PlayerAudioLevel = PlayerAudioLevel(
                fraction = libmpvVolumeLevel,
                isMuted = libmpvVolumeLevel <= 0.001f,
            )

            override fun setPlayerVolume(level: Float): PlayerAudioLevel {
                val target = level.coerceIn(0f, 2f)
                libmpvVolumeLevel = target
                if (target != lastAppliedVolume) {
                    lastAppliedVolume = target
                    val mpvVolume = (100.0 * playerBoostLinearGain(target).toDouble().pow(1.0 / 3.0))
                        .coerceIn(0.0, LIBMPV_VOLUME_MAX.toDouble())
                    executeMpv { mpv.setPropertyDouble("volume", mpvVolume) }
                }
                return PlayerAudioLevel(
                    fraction = target,
                    isMuted = target <= 0.001f,
                )
            }

            override fun getAudioTracks(): List<AudioTrack> {
                val tracks = latestAudioTracks.mapIndexed { index, track ->
                    AudioTrack(
                        index = index,
                        id = track.id.toString(),
                        label = track.label,
                        language = track.language,
                        isSelected = track.isSelected,
                    )
                }
                val tracksLog =
                    "getAudioTracks count=${tracks.size} selected=${tracks.firstOrNull { it.isSelected }?.index ?: -1}"
                if (tracksLog != lastLoggedAudioTracks) {
                    lastLoggedAudioTracks = tracksLog
                    InAppLogger.debug("MPV/Android", tracksLog)
                }
                return tracks
            }

            override fun getSubtitleTracks(): List<SubtitleTrack> {
                val tracks = latestSubtitleTracks.mapIndexed { index, track ->
                    SubtitleTrack(
                        index = index,
                        id = track.id.toString(),
                        label = track.label,
                        language = track.language,
                        isSelected = track.isSelected,
                        isForced = track.isForced,
                        formatBadge = track.formatBadge,
                    )
                }
                val tracksLog =
                    "getSubtitleTracks count=${tracks.size} selected=${tracks.firstOrNull { it.isSelected }?.index ?: -1}"
                if (tracksLog != lastLoggedSubtitleTracks) {
                    lastLoggedSubtitleTracks = tracksLog
                    InAppLogger.debug("MPV/Android", tracksLog)
                }
                return tracks
            }

            override fun selectAudioTrack(index: Int) {
                InAppLogger.info("MPV/Android", "select audio track index=$index")
                if (index < 0) {
                    executeMpv { mpv.setPropertyString("aid", "no") }
                } else {
                    latestAudioTracks.getOrNull(index)?.let { track ->
                        InAppLogger.debug("MPV/Android", "select audio track mpvId=${track.id} label=${track.label}")
                        executeMpv { mpv.setPropertyInt("aid", track.id) }
                    }
                }
            }

            override fun applyAudioLanguagePreferences(languages: List<String>) {
                executeMpv {
                    mpv.setPropertyString("alang", languages.joinToString(","))
                    mpv.getPropertyString("aid")?.takeIf { it.toIntOrNull() != null }?.let { currentId ->
                        mpv.setPropertyString("aid", currentId)
                    }
                    mpv.setPropertyString("aid", "auto")
                }
            }

            override fun selectSubtitleTrack(index: Int) {
                InAppLogger.info("MPV/Android", "select subtitle track index=$index")
                if (index < 0) {
                    executeMpv { mpv.setPropertyString("sid", "no") }
                } else {
                    latestSubtitleTracks.getOrNull(index)?.let { track ->
                        InAppLogger.debug("MPV/Android", "select subtitle track mpvId=${track.id} label=${track.label}")
                        executeMpv { mpv.setPropertyInt("sid", track.id) }
                    }
                }
            }

            override fun setSubtitleUri(url: String) {
                InAppLogger.info("MPV/Android", "set external subtitle url=${InAppLogger.redactUrl(url)}")
                executeMpv { mpv.command("sub-add", url, "select") }
            }

            override fun clearExternalSubtitle() {
                InAppLogger.info("MPV/Android", "clear external subtitle")
                executeMpv { mpv.setPropertyString("sid", "no") }
            }

            override fun clearExternalSubtitleAndSelect(trackIndex: Int) {
                InAppLogger.info("MPV/Android", "clear external subtitle and select builtInIndex=$trackIndex")
                selectSubtitleTrack(trackIndex)
            }

            override fun applySubtitlePreferences(
                preferredLanguage: String,
                secondaryPreferredLanguage: String?,
                useForcedSubtitles: Boolean,
                autoSelectionApplied: Boolean,
                hasActiveSubtitle: Boolean,
                useCustomSubtitles: Boolean,
            ) {
                if ((hasActiveSubtitle || useCustomSubtitles) && autoSelectionApplied) {
                    return
                }
                val languages = listOfNotNull(
                    preferredLanguage.takeIf { language ->
                        language.isNotBlank() &&
                            !language.equals(SubtitleLanguageOption.NONE, ignoreCase = true) &&
                            !language.equals(SubtitleLanguageOption.FORCED, ignoreCase = true)
                    },
                    secondaryPreferredLanguage?.takeIf { language ->
                        language.isNotBlank() &&
                            !language.equals(SubtitleLanguageOption.NONE, ignoreCase = true) &&
                            !language.equals(SubtitleLanguageOption.FORCED, ignoreCase = true)
                    },
                )
                if (languages.isEmpty()) {
                    mpv.setPropertyString("sid", "no")
                    return
                }
                runCatching {
                    mpv.setPropertyString("slang", languages.joinToString(","))
                }
            }

            override val supportsAudioDelay = true
            override fun setAudioDelayMs(delayMs: Int) {
                executeMpv { mpv.setPropertyDouble("audio-delay", delayMs.coerceIn(AUDIO_DELAY_MIN_MS, AUDIO_DELAY_MAX_MS) / 1000.0) }
            }
            override val supportsAudioAmplification = true
            override fun setAudioAmplificationDb(db: Int) {
                executeMpv { mpv.setPropertyDouble("volume", 100.0 * audioAmplificationGain(db)) }
            }
            override val supportsAssStyleCustomization = true
            override val rendersAssNatively = true
            override fun setNightMode(mode: NightMode) { applyNightMode(mode) }
            override fun releaseForExit() { releaseMpv() }

            override fun applySubtitleStyle(style: SubtitleStyleState) {
                InAppLogger.debug(
                    "MPV/Android",
                    "apply subtitle style font=${style.fontSizeSp} bold=${style.bold} outline=${style.outlineEnabled}:${style.outlineWidth} bottom=${style.bottomOffset}",
                )
                executeMpv {
                    appliedSubtitleStyle = style
                    mpv.setPropertyBoolean("sub-ass-force-margins", style.appearance.customizeAss)
                    val codec = mpv.getPropertyString("current-tracks/sub/codec").orEmpty()
                    val override = SubtitleRendering.assOverride(codec, style.appearance.customizeAss, style.assScale)
                    mpv.setPropertyString("sub-ass-override", override)
                    mpv.setPropertyDouble("sub-scale", if (override == "scale") style.assScale else 1.0)
                    mpv.setPropertyString("sub-color", style.textColor.toMpvColor())
                    mpv.setPropertyString("sub-back-color", style.backgroundColor.toMpvColor())
                    mpv.setPropertyString("sub-outline-color", style.outlineColor.toMpvColor())
                    mpv.setPropertyString("sub-border-color", style.outlineColor.toMpvColor())
                    mpv.setPropertyString("sub-border-style", style.toMpvSubtitleBorderStyle())
                    mpv.setPropertyString("sub-bold", if (style.bold) "yes" else "no")
                    mpv.setPropertyInt("sub-font-size", style.toMpvSubtitleFontSize())
                    mpv.setPropertyInt("sub-outline-size", style.toMpvSubtitleOutlineSize())
                    mpv.setPropertyInt("sub-border-size", style.toMpvSubtitleOutlineSize())
                    // Use mpv/libass's native Gaussian border blur, matching Umbra's sub-blur path.
                    mpv.setPropertyString("sub-blur", style.mpvNativeOutlineBlurLevel.toString())
                    mpv.setPropertyBoolean("sub-use-margins", true)
                    mpv.setPropertyInt("sub-margin-y", style.subtitleBottomMarginDp.coerceIn(0, 96))
                    mpv.setPropertyInt("sub-pos", style.appearance.verticalPosition.takeIf { it >= 0 } ?: 96)
                    mpv.setPropertyBoolean("sub-filter-sdh", style.stripSdh)
                    mpv.setPropertyBoolean("sub-filter-sdh-harder", style.stripSdh)
                    updateStyledSubtitle()
                }
            }

            override fun setSubtitleDelayMs(delayMs: Int) {
                val targetMs = delayMs.coerceIn(SUBTITLE_DELAY_MIN_MS, SUBTITLE_DELAY_MAX_MS)
                InAppLogger.info("MPV/Android", "set subtitle delay ms=$targetMs")
                executeMpv {
                    mpv.setPropertyDouble("sub-delay", targetMs / 1000.0)
                }
            }
        }

    /**
     * Loads the local subtitle file at [path] in place of the external track loaded from
     * [replacedUrl], under that track's label and language. Earlier AutoSync copies are dropped too.
     */
    fun replaceExternalSubtitle(replacedUrl: String, path: String) {
        executeMpv {
            fun externalSubtitleTracks() = mpv.getPropertyNode("track-list")?.asArray()?.toList().orEmpty()
                .filter { node -> node.nodeString("type") == "sub" && node.nodeBoolean("external") == true }

            val replacedSource = replacedUrl.toMpvSource()
            val earlierCopyPrefix = "${path.substringBeforeLast('/')}/$LIBMPV_AUTOSYNC_FILE_PREFIX"
            val replaced = externalSubtitleTracks()
                .lastOrNull { node -> node.nodeString("external-filename") == replacedSource }
            val title = replaced?.let { node ->
                node.nodeString("title") ?: node.nodeString("external-filename")?.substringAfterLast('/')
            }
            val language = replaced?.nodeString("lang")
            when {
                title != null && language != null -> mpv.command("sub-add", path, "cached", title, language)
                title != null -> mpv.command("sub-add", path, "cached", title)
                else -> mpv.command("sub-add", path, "cached")
            }
            externalSubtitleTracks()
                .filter { node ->
                    val filename = node.nodeString("external-filename") ?: return@filter false
                    filename != path &&
                        (filename == replacedSource || filename.startsWith(earlierCopyPrefix))
                }
                .mapNotNull { node -> node.nodeInt("id") }
                .forEach { id -> mpv.command("sub-remove", id.toString()) }
        }
    }

    override fun currentPlaybackSnapshot(): PlayerPlaybackSnapshot = latestSnapshot

    override fun selectedAudioLanguage(): String? =
        latestAudioTracks.firstOrNull { it.isSelected }?.language

    fun setSubtitleDelayMs(delayMs: Int) {
        executeMpv {
            mpv.setPropertyDouble(
                "sub-delay",
                delayMs.coerceIn(SUBTITLE_DELAY_MIN_MS, SUBTITLE_DELAY_MAX_MS) / 1000.0,
            )
        }
    }

    /**
     * Adds [path] (a retimed copy of a subtitle) as a new external track and selects it, then
     * removes [replaceTrackId], an earlier copy, so repeated retiming doesn't pile up tracks.
     * Returns the new track's id, or null when it could not be added.
     */
    override suspend fun replaceAudioSyncSubtitle(
        replacedUrl: String?,
        path: String,
        title: String?,
        language: String?,
        replaceTrackId: Int?,
    ): Int? {
        if (released.get() || path.isBlank()) return null
        return withContext(mpvDispatcher) {
            if (released.get()) return@withContext null
            runCatching {
                fun externalSubtitleTracks() = mpv.getPropertyNode("track-list")?.asArray()?.toList().orEmpty()
                    .filter { node -> node.nodeString("type") == "sub" && node.nodeBoolean("external") == true }

                val wasPaused = mpv.getPropertyBoolean("pause") ?: false
                val replacedSource = replacedUrl?.toMpvSource()
                val replaced = replacedSource?.let { source ->
                    externalSubtitleTracks()
                        .lastOrNull { node -> node.nodeString("external-filename") == source }
                }
                val safeTitle = title?.takeIf { it.isNotBlank() }
                    ?: replaced?.let { node ->
                        node.nodeString("title") ?: node.nodeString("external-filename")?.substringAfterLast('/')
                    }
                val safeLanguage = language?.takeIf { it.isNotBlank() } ?: replaced?.nodeString("lang")
                when {
                    safeTitle != null && safeLanguage != null ->
                        mpv.command("sub-add", path, "select", safeTitle, safeLanguage)
                    safeTitle != null -> mpv.command("sub-add", path, "select", safeTitle)
                    else -> mpv.command("sub-add", path, "select")
                }
                mpv.setPropertyBoolean("sub-visibility", !styledSubtitleVisible)
                val added = mpv.getPropertyString("sid")?.toIntOrNull()
                if (replaceTrackId != null && replaceTrackId != added) {
                    runCatching { mpv.command("sub-remove", replaceTrackId.toString()) }
                }
                // Drop the original URL track so libmpv's track-list doesn't show a duplicate entry.
                if (replacedSource != null) {
                    externalSubtitleTracks()
                        .filter { node ->
                            val id = node.nodeInt("id") ?: return@filter false
                            val filename = node.nodeString("external-filename") ?: return@filter false
                            id != added && filename == replacedSource
                        }
                        .mapNotNull { node -> node.nodeInt("id") }
                        .forEach { id -> runCatching { mpv.command("sub-remove", id.toString()) } }
                }
                if (!wasPaused) mpv.setPropertyBoolean("pause", false)
                latestAudioTracks = extractLibmpvTracks(context, type = "audio")
                latestSubtitleTracks = extractLibmpvTracks(context, type = "sub")
                updateStyledSubtitle()
                added
            }.getOrElse {
                Log.w(TAG, "Failed to replace audio-synced external subtitle: ${it.message}")
                null
            }
        }
    }

    override suspend fun restoreOriginalAudioSyncSubtitle(
        trackId: Int,
        originalUrl: String?,
        title: String?,
        language: String?,
    ) {
        if (released.get()) return
        withContext(mpvDispatcher) {
            if (released.get()) return@withContext
            runCatching {
                if (originalUrl != null && mpv.getPropertyString("sid")?.toIntOrNull() == trackId) {
                    val safeTitle = title?.takeIf { it.isNotBlank() }
                    val safeLanguage = language?.takeIf { it.isNotBlank() }
                    val source = originalUrl.toMpvSource()
                    when {
                        safeTitle != null && safeLanguage != null ->
                            mpv.command("sub-add", source, "select", safeTitle, safeLanguage)
                        safeTitle != null -> mpv.command("sub-add", source, "select", safeTitle)
                        else -> mpv.command("sub-add", source, "select")
                    }
                    mpv.setPropertyBoolean("sub-visibility", !styledSubtitleVisible)
                }
                mpv.command("sub-remove", trackId.toString())
                latestAudioTracks = extractLibmpvTracks(context, type = "audio")
                latestSubtitleTracks = extractLibmpvTracks(context, type = "sub")
                updateStyledSubtitle()
            }.onFailure {
                Log.w(TAG, "Failed to restore original external subtitle: ${it.message}")
            }
        }
    }

    fun refreshTracks(context: Context) {
        executeMpv {
            latestAudioTracks = extractLibmpvTracks(context, type = "audio")
            latestSubtitleTracks = extractLibmpvTracks(context, type = "sub")
        }
    }

    fun releaseMpv() {
        if (!released.compareAndSet(false, true)) return
        nativeProgress.stage(PlaybackStartupStage.CANCELLED)
        nativeStartupScope.close()
        nativeBridges.forEach { it.close() }; nativeBridges.clear()
        holder.removeCallback(this)
        mpvScope.launch {
            runCatching { mpv.close() }
            mpvDispatcher.close()
        }
    }

    private fun setPausedNow(paused: Boolean) {
        runCatching { mpv.setPropertyBoolean("pause", paused) }
    }

    private fun executeMpv(block: () -> Unit) {
        if (released.get()) return
        mpvScope.launch {
            if (released.get()) return@launch
            runCatching(block).onFailure { error ->
                Log.w(TAG, "libmpv operation failed type=${error.javaClass.simpleName}")
            }
        }
    }

    private fun applyDrmNow(sourceUrl: String) {
        val drm = PlaybackDrmRegistry.forUrl(sourceUrl)
        if (drm.isUnsupportedByMpv()) {
            InAppLogger.warn("MPV/Android", "drm=${drm?.logDescription} needs ExoPlayer; libmpv only decrypts ClearKey keys from the playlist")
        }
        mpv.setPropertyString("demuxer-lavf-o", drm.mpvDemuxerLavfOptions())
    }

    private fun applyRequestHeadersNow(headers: Map<String, String>) {
        val userAgent = headers.entries.firstOrNull { it.key.equals("User-Agent", ignoreCase = true) }?.value
        if (!userAgent.isNullOrBlank()) {
            InAppLogger.debug("MPV/Android", "Applying User-Agent header")
            mpv.setPropertyString("user-agent", userAgent)
        }
        val serialized = headers
            .filterKeys { !it.equals("User-Agent", ignoreCase = true) }
            .map { (key, value) -> "${key}: ${value.replace(",", "\\,")}" }
            .joinToString(",")
        if (headers.isNotEmpty()) {
            InAppLogger.debug(
                "MPV/Android",
                "Applying request header keys=${InAppLogger.headerKeys(headers)}",
            )
        }
        mpv.setPropertyString("http-header-fields", serialized)
    }

    private fun extractLibmpvTracks(context: Context, type: String): List<LibmpvTrack> {
        val nodes = mpv.getPropertyNode("track-list")?.asArray()?.toList().orEmpty()
        return nodes
            .filter { node -> node.nodeString("type") == type }
            .mapIndexedNotNull { index, node ->
                val id = node.nodeInt("id") ?: return@mapIndexedNotNull null
                val codec = node.nodeString("codec")
                val isSubtitle = type == "sub"
                val rawLabel = node.nodeString("title")
                    ?: node.nodeString("external-filename")?.substringAfterLast('/')
                    ?: codec.takeUnless { isSubtitle }
                val language = node.nodeString("lang") ?: normalizeLanguageCode(rawLabel)
                val languageLabel = language.takeIf { isSubtitle }?.let(::languageLabelResForCode)
                val label = rawLabel?.takeIf { it.isNotBlank() }
                    ?: languageLabel?.let { runBlocking { getString(it) } }
                    ?: runBlocking { getString(Res.string.compose_player_track_number, index + 1) }
                LibmpvTrack(
                    id = id,
                    label = label,
                    language = language,
                    isSelected = node.nodeBoolean("selected") ?: false,
                    isForced = inferForcedSubtitleTrack(
                        label = label,
                        language = language,
                        trackId = id.toString(),
                        hasForcedSelectionFlag = node.nodeBoolean("forced") ?: false,
                    ),
                    formatBadge = if (isSubtitle) subtitleFormatBadgeForCodec(codec) else null,
                )
            }
    }
}

private data class LibmpvTrack(
    val id: Int,
    val label: String,
    val language: String?,
    val isSelected: Boolean,
    val isForced: Boolean,
    val formatBadge: SubtitleFormatBadge? = null,
)


private fun ExoPlayer.logSelectedPlaybackDetails(context: String) {
    val selectedVideo = selectedFormatFor(C.TRACK_TYPE_VIDEO)
    val selectedAudio = selectedFormatFor(C.TRACK_TYPE_AUDIO)
    val selectedText = selectedFormatFor(C.TRACK_TYPE_TEXT)

    InAppLogger.info(
        "ExoPlayer/Android",
        "selectedTracks context=$context " +
            "video=${selectedVideo?.toTrackLogSummary(C.TRACK_TYPE_VIDEO) ?: "none"} " +
            "audio=${selectedAudio?.toTrackLogSummary(C.TRACK_TYPE_AUDIO) ?: "none"} " +
            "subtitle=${selectedText?.toTrackLogSummary(C.TRACK_TYPE_TEXT) ?: "none"}",
    )
}

private fun ExoPlayer.selectedFormatFor(trackType: Int): Format? =
    currentTracks.groups.firstOrNull { group ->
        group.type == trackType && group.isSelected && group.mediaTrackGroup.length > 0
    }?.mediaTrackGroup?.getFormat(0)

private fun Format.toTrackLogSummary(trackType: Int): String =
    buildString {
        append("mime=")
        append(sampleMimeType ?: "unknown")
        append(" codec=")
        append(codecs ?: "unknown")
        if (!id.isNullOrBlank()) append(" id=$id")
        if (!label.isNullOrBlank()) append(" label=$label")
        if (!language.isNullOrBlank()) append(" lang=$language")
        when (trackType) {
            C.TRACK_TYPE_VIDEO -> {
                append(" resolution=")
                append(if (width > 0 && height > 0) "${width}x$height" else "unknown")
                if (frameRate > 0f) append(" fps=${frameRate.formatOneDecimal()}")
                if (bitrate > 0) append(" bitrate=${bitrate.toLong().formatBitrate()}")
                append(" dynamicRange=${dynamicRangeSummary()}")
            }
            C.TRACK_TYPE_AUDIO -> {
                if (channelCount > 0) append(" channels=$channelCount")
                if (sampleRate > 0) append(" sampleRate=${sampleRate}Hz")
                if (bitrate > 0) append(" bitrate=${bitrate.toLong().formatBitrate()}")
            }
        }
    }

private fun Format.dynamicRangeSummary(): String {
    val codecString = codecs.orEmpty().lowercase()
    if (sampleMimeType == MimeTypes.VIDEO_DOLBY_VISION || codecString.contains("dvhe") || codecString.contains("dvh1")) {
        return "DolbyVision"
    }
    val info = colorInfo ?: return "unknown"
    return when (info.colorTransfer) {
        C.COLOR_TRANSFER_ST2084 -> {
            if (codecString.contains("hdr10+")) "HDR10+" else "HDR10/PQ"
        }
        C.COLOR_TRANSFER_HLG -> "HLG"
        C.COLOR_TRANSFER_SDR -> "SDR"
        else -> "transfer=${info.colorTransfer} space=${info.colorSpace} range=${info.colorRange}"
    }
}

private fun VideoSize.toLogSummary(): String =
    buildString {
        append(width)
        append('x')
        append(height)
        if (unappliedRotationDegrees != 0) append(" rotation=$unappliedRotationDegrees")
        if (pixelWidthHeightRatio != 1f) append(" pixelRatio=${pixelWidthHeightRatio.formatOneDecimal()}")
    }

private fun Int.decoderPriorityName(): String =
    when (this) {
        DefaultRenderersFactory.EXTENSION_RENDERER_MODE_OFF -> "OFF"
        DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON -> "ON"
        DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER -> "PREFER"
        else -> toString()
    }

private fun String.decoderAccelerationHint(): String {
    val value = lowercase()
    return when {
        value.contains("omx.google") || value.contains("c2.android") || value.contains("ffmpeg") || value.contains("software") -> "software"
        value.contains("omx.") || value.contains("c2.") || value.contains("mediacodec") -> "hardware"
        else -> "unknown"
    }
}

private fun Long.formatBitrate(): String =
    when {
        this <= 0L -> "unknown"
        this >= 1_000_000L -> "${(this / 1_000_000.0).formatOneDecimal()}Mbps"
        this >= 1_000L -> "${(this / 1_000.0).formatOneDecimal()}Kbps"
        else -> "${this}bps"
    }

private fun Long.formatBytes(): String =
    when {
        this >= 1024L * 1024L -> "${(this / (1024.0 * 1024.0)).formatOneDecimal()}MiB"
        this >= 1024L -> "${(this / 1024.0).formatOneDecimal()}KiB"
        else -> "${this}B"
    }

private fun Float.formatOneDecimal(): String =
    ((this * 10f).toInt() / 10f).toString()

private fun Double.formatOneDecimal(): String =
    ((this * 10.0).toInt() / 10.0).toString()

private fun MPVNode.toMpvNodeSummary(): String =
    runCatching { toString() }
        .getOrElse { "<unavailable>" }
        .let { if (it.length <= 240) it else it.take(240) + "…" }

private fun libmpvCacheBytes(): Int {
    val settings = PlayerSettingsRepository.uiState.value
    val safeMb = PlaybackMemoryInfo.safeBufferLimitMb().coerceAtLeast(16)
    val requested = if (settings.customPlaybackBuffersEnabled) settings.playbackTargetBufferMb else 64
    val capped = if (PlaybackTransferStats.memoryLow || PlaybackTransferStats.thermalStatus >= 3) minOf(requested, 32) else requested
    return minOf(capped.coerceAtLeast(16), safeMb, 256).toInt() * 1024 * 1024
}

private fun Int.logIfMpvError(option: String) {
    if (this < 0) {
        Log.w(TAG, "libmpv option failed: $option status=$this")
        InAppLogger.warn("MPV/Android", "libmpv option failed: $option status=$this")
    }
}

private fun String.redactedPlaybackUrlForLogs(maxLength: Int = 180): String =
    InAppLogger.redactUrl(this, maxLength)


private fun Double?.toMillis(): Long =
    this?.takeIf { it.isFinite() && it > 0.0 }?.let { (it * 1000.0).toLong() } ?: 0L

private fun MPVNode.nodeString(key: String): String? =
    runCatching { this[key]?.asString() }.getOrNull()?.takeIf { it.isNotBlank() }

private fun MPVNode.nodeInt(key: String): Int? =
    runCatching { this[key]?.asInt()?.toInt() }.getOrNull()

private fun MPVNode.nodeBoolean(key: String): Boolean? =
    runCatching { this[key]?.asBoolean() }.getOrNull()

private fun androidx.compose.ui.graphics.Color.toMpvColor(): String {
    val argb = toArgb()
    val alpha = (argb ushr 24) and 0xff
    val red = (argb shr 16) and 0xff
    val green = (argb shr 8) and 0xff
    val blue = argb and 0xff
    return "#%02X%02X%02X%02X".format(alpha, red, green, blue)
}

private fun androidx.compose.ui.graphics.Color.alphaByte(): Int =
    (toArgb() ushr 24) and 0xff

private fun SubtitleStyleState.toMpvSubtitleFontSize(): Int =
    (fontSizeSp * MPV_SUBTITLE_FONT_SIZE_SCALE).toInt().coerceIn(
        MPV_SUBTITLE_FONT_SIZE_MIN,
        MPV_SUBTITLE_FONT_SIZE_MAX,
    )

private fun SubtitleStyleState.toMpvSubtitleOutlineSize(): Int =
    if (!outlineEnabled) 0 else (outlineWidth * MPV_SUBTITLE_OUTLINE_SIZE_SCALE).toInt().coerceAtLeast(1)

private fun SubtitleStyleState.toMpvSubtitleBorderStyle(): String =
    if (outlineEnabled) {
        "outline-and-shadow"
    } else if (backgroundColor.alphaByte() > 0) {
        "opaque-box"
    } else {
        "outline-and-shadow"
    }

private const val MPV_SUBTITLE_FONT_SIZE_SCALE = 55.0 / 18.0
private const val MPV_SUBTITLE_FONT_SIZE_MIN = 36
private const val MPV_SUBTITLE_FONT_SIZE_MAX = 122
private const val MPV_SUBTITLE_OUTLINE_SIZE_SCALE = 1.5

private class ExoMediaInfoCache {
    private var tracks: androidx.media3.common.Tracks? = null
    private var mediaItem: MediaItem? = null
    private var videoFormat: androidx.media3.common.Format? = null
    private var audioFormat: androidx.media3.common.Format? = null
    private var videoDecoder: String? = null
    private var audioDecoder: String? = null
    private var json: String? = null

    fun get(player: ExoPlayer, videoDecoder: String?, audioDecoder: String?): String {
        val currentTracks = player.currentTracks
        val currentMediaItem = player.currentMediaItem
        val currentVideoFormat = player.videoFormat
        val currentAudioFormat = player.audioFormat
        val cached = json
        if (
            cached != null &&
            currentTracks === tracks &&
            currentMediaItem === mediaItem &&
            currentVideoFormat === videoFormat &&
            currentAudioFormat === audioFormat &&
            videoDecoder == this.videoDecoder &&
            audioDecoder == this.audioDecoder
        ) {
            return cached
        }
        val built = player.buildExoPlayerMediaInfoJson(videoDecoder, audioDecoder)
        tracks = currentTracks
        mediaItem = currentMediaItem
        videoFormat = currentVideoFormat
        audioFormat = currentAudioFormat
        this.videoDecoder = videoDecoder
        this.audioDecoder = audioDecoder
        json = built
        return built
    }
}

private fun ExoPlayer.snapshot(
    videoDecoder: String?,
    audioDecoder: String?,
    chapters: List<PlayerChapter> = emptyList(),
    mediaInfoCache: ExoMediaInfoCache? = null,
): PlayerPlaybackSnapshot {
    val (videoWidth, videoHeight) = videoDimensions()
    return PlayerPlaybackSnapshot(
        seekable = isCurrentMediaItemSeekable,
        isLoading = playbackState == Player.STATE_IDLE || playbackState == Player.STATE_BUFFERING,
        isPlaying = isPlaying,
        isEnded = playbackState == Player.STATE_ENDED,
        durationMs = duration.coerceAtLeast(0L),
        positionMs = currentPosition.coerceAtLeast(0L),
        bufferedPositionMs = bufferedPosition.coerceAtLeast(0L),
        playbackSpeed = playbackParameters.speed,
        videoWidth = videoWidth,
        videoHeight = videoHeight,
        mediaInfoJson = mediaInfoCache?.get(this, videoDecoder, audioDecoder)
            ?: buildExoPlayerMediaInfoJson(videoDecoder, audioDecoder),
        chapters = chapters,
    )
}

private fun ExoPlayer.videoDimensions(): Pair<Int, Int> {
    // The renderer can still be displaying a different adaptive rendition from the next input.
    val rendered = videoSize
    if (rendered.width > 0 && rendered.height > 0) {
        val scale = rendered.pixelWidthHeightRatio.takeIf { it.isFinite() && it > 0f } ?: 1f
        return (rendered.width * scale).roundToInt() to rendered.height
    }
    val format = videoFormat ?: return videoSize.width to videoSize.height
    val hasCrop = format.decodedWidth != Format.NO_VALUE &&
        format.decodedHeight != Format.NO_VALUE &&
        (format.decodedWidth > format.width || format.decodedHeight > format.height)
    val baseWidth = if (hasCrop) format.width else (format.width.takeIf { it > 0 } ?: videoSize.width)
    val baseHeight = if (hasCrop) format.height else (format.height.takeIf { it > 0 } ?: videoSize.height)
    val ratio = format.pixelWidthHeightRatio
    return if (ratio != 1f) (baseWidth * ratio).roundToInt() to baseHeight else baseWidth to baseHeight
}


private fun ExoPlayer.buildExoPlayerMediaInfoJson(videoDecoder: String?, audioDecoder: String?): String {
    return try {
        val videoFormat = selectedPlaybackInfoFormat(C.TRACK_TYPE_VIDEO)
        val audioFormat = selectedPlaybackInfoFormat(C.TRACK_TYPE_AUDIO)
        val filename = currentMediaItem
            ?.localConfiguration
            ?.uri
            ?.toString()
            ?.substringBefore('?')
            ?.substringAfterLast('/')
            .orEmpty()

        buildString {
            append('{')
            appendJsonString("engine", "ExoPlayer")
            append(',')
            appendJsonString("filename", filename)
            append(',')

            if (videoFormat != null) {
                val videoCodec = videoFormat.codecs ?: videoFormat.sampleMimeType.orEmpty()
                appendJsonString("videoCodec", videoCodec)
                append(',')
                append("\"videoWidth\":").append(videoFormat.width.coerceAtLeast(0)).append(',')
                append("\"videoHeight\":").append(videoFormat.height.coerceAtLeast(0)).append(',')
                append("\"fps\":").append(if (videoFormat.frameRate > 0f) videoFormat.frameRate else 0f).append(',')
                append("\"videoBitrateKbps\":").append(if (videoFormat.bitrate > 0) videoFormat.bitrate / 1000 else 0).append(',')
                appendJsonString("videoDecoder", videoDecoder.orEmpty())
                append(',')
                appendJsonString("hwdecCurrent", videoDecoder?.decoderAccelerationHint().orEmpty())
                append(',')
                appendJsonString("hdrFormat", videoFormat.hdrFormatForPlaybackInfo())
                append(',')
                appendJsonString("dvProfile", videoFormat.dolbyVisionProfileForPlaybackInfo())
                append(',')
                appendJsonString("codecProfile", videoFormat.sampleMimeType.orEmpty())
                append(',')
                appendJsonString("gamma", videoFormat.transferFunctionForPlaybackInfo())
                append(',')
                appendJsonString("primaries", videoFormat.colorPrimariesForPlaybackInfo())
                append(',')
                appendJsonString("pixelFormat", "")
                append(',')
            } else {
                appendJsonString("videoCodec", "")
                append(',')
                append("\"videoWidth\":0,\"videoHeight\":0,\"fps\":0,\"videoBitrateKbps\":0,")
                appendJsonString("videoDecoder", "")
                append(',')
                appendJsonString("hwdecCurrent", "")
                append(',')
                appendJsonString("hdrFormat", "")
                append(',')
                appendJsonString("dvProfile", "")
                append(',')
                appendJsonString("codecProfile", "")
                append(',')
                appendJsonString("gamma", "")
                append(',')
                appendJsonString("primaries", "")
                append(',')
                appendJsonString("pixelFormat", "")
                append(',')
            }

            if (audioFormat != null) {
                val audioCodec = audioFormat.codecs ?: audioFormat.sampleMimeType.orEmpty()
                appendJsonString("audioCodec", audioCodec)
                append(',')
                appendJsonString("audioDecoder", audioDecoder.orEmpty())
                append(',')
                appendJsonString("audioChannels", audioFormat.channelCount.takeIf { it > 0 }?.toString().orEmpty())
                append(',')
                appendJsonString("audioSampleRate", audioFormat.sampleRate.takeIf { it > 0 }?.toString().orEmpty())
                append(',')
                appendJsonString("audioLang", audioFormat.language.orEmpty())
                append(',')
                append("\"audioBitrateKbps\":").append(if (audioFormat.bitrate > 0) audioFormat.bitrate / 1000 else 0)
            } else {
                appendJsonString("audioCodec", "")
                append(',')
                appendJsonString("audioDecoder", "")
                append(',')
                appendJsonString("audioChannels", "")
                append(',')
                appendJsonString("audioSampleRate", "")
                append(',')
                appendJsonString("audioLang", "")
                append(',')
                append("\"audioBitrateKbps\":0")
            }
            append('}')
        }
    } catch (error: Throwable) {
        InAppLogger.warn("ExoPlayer/Android", "Failed to build playback info: ${InAppLogger.throwableSummary(error)}")
        "{}"
    }
}

private fun ExoPlayer.selectedPlaybackInfoFormat(trackType: Int): Format? {
    for (group in currentTracks.groups) {
        if (group.type != trackType || !group.isSelected) continue
        for (index in 0 until group.length) {
            if (group.isTrackSelected(index)) {
                return group.mediaTrackGroup.getFormat(index)
            }
        }
    }
    return null
}

private fun Format.hdrFormatForPlaybackInfo(): String {
    val codecString = codecs.orEmpty().lowercase()
    if (sampleMimeType == MimeTypes.VIDEO_DOLBY_VISION || codecString.contains("dvhe") || codecString.contains("dvh1")) {
        return "dolby_vision"
    }
    val info = colorInfo ?: return ""
    return when (info.colorTransfer) {
        C.COLOR_TRANSFER_ST2084 -> if (codecString.contains("hdr10+")) "hdr10_plus" else "hdr"
        C.COLOR_TRANSFER_HLG -> "hlg"
        C.COLOR_TRANSFER_SDR -> "sdr"
        else -> ""
    }
}

private fun Format.dolbyVisionProfileForPlaybackInfo(): String {
    val codecString = codecs.orEmpty().lowercase()
    val prefix = when {
        codecString.contains("dvhe") -> "dvhe"
        codecString.contains("dvh1") -> "dvh1"
        else -> return ""
    }
    val profile = codecString.substringAfter("$prefix.", missingDelimiterValue = "")
        .substringBefore('.')
        .takeIf { it.isNotBlank() }
    return profile?.toIntOrNull()?.let { "Profile $it" } ?: profile.orEmpty()
}

private fun Format.transferFunctionForPlaybackInfo(): String =
    when (colorInfo?.colorTransfer) {
        C.COLOR_TRANSFER_ST2084 -> "pq"
        C.COLOR_TRANSFER_HLG -> "hlg"
        C.COLOR_TRANSFER_SDR -> "sdr"
        else -> ""
    }

private fun Format.colorPrimariesForPlaybackInfo(): String =
    when (colorInfo?.colorSpace) {
        C.COLOR_SPACE_BT2020 -> "bt.2020"
        C.COLOR_SPACE_BT709 -> "bt.709"
        C.COLOR_SPACE_BT601 -> "bt.601"
        else -> ""
    }

private fun StringBuilder.appendJsonString(key: String, value: String) {
    append('"').append(key).append("\":\"").append(value.escapeJson()).append('"')
}

private fun String.escapeJson(): String =
    replace("\\", "\\\\")
        .replace("\"", "\\\"")
        .replace("\n", "\\n")
        .replace("\r", "\\r")
        .replace("\t", "\\t")

private fun ExoPlayer.shouldKeepPlayerScreenOn(): Boolean =
    playerError == null &&
        playWhenReady &&
        playbackState in setOf(Player.STATE_BUFFERING, Player.STATE_READY)

private data class TrackSelectionSnapshot(
    val trackType: Int,
    val index: Int,
    val id: String?,
    val language: String?,
    val label: String?,
    val sampleMimeType: String?,
    val codecs: String?,
    val channelCount: Int,
    val roleFlags: Int,
)

private fun ExoPlayer.captureSelectedTrack(trackType: Int): TrackSelectionSnapshot? {
    var idx = 0
    for (group in currentTracks.groups) {
        if (group.type != trackType) continue
        if (group.isSelected) {
            val format = group.mediaTrackGroup.getFormat(0)
            return TrackSelectionSnapshot(
                trackType = trackType,
                index = idx,
                id = format.id,
                language = format.language,
                label = format.label,
                sampleMimeType = format.sampleMimeType,
                codecs = format.codecs,
                channelCount = format.channelCount,
                roleFlags = format.roleFlags,
            )
        }
        idx++
    }
    return null
}

private fun ExoPlayer.restoreTrackSelection(selection: TrackSelectionSnapshot): Boolean {
    selection.id?.takeIf { it.isNotBlank() }?.let { id ->
        val restored = selectTrackByPredicate(selection.trackType, "id=$id") { _, format ->
            format.id == id
        }
        if (restored) {
            return true
        }
    }

    selection.label?.takeIf { it.isNotBlank() }?.let { label ->
        val restored = selectTrackByPredicate(selection.trackType, "label=$label") { _, format ->
            format.label.equals(label, ignoreCase = true) &&
                (selection.language.isNullOrBlank() ||
                    format.language.equals(selection.language, ignoreCase = true))
        }
        if (restored) {
            return true
        }
    }

    val technicalMatchIndexes = mutableListOf<Int>()
    var idx = 0
    for (group in currentTracks.groups) {
        if (group.type != selection.trackType) continue
        val format = group.mediaTrackGroup.getFormat(0)
        if (
            !selection.language.isNullOrBlank() &&
            format.language.equals(selection.language, ignoreCase = true) &&
            format.sampleMimeType == selection.sampleMimeType &&
            format.codecs == selection.codecs &&
            format.channelCount == selection.channelCount &&
            format.roleFlags == selection.roleFlags
        ) {
            technicalMatchIndexes.add(idx)
        }
        idx++
    }
    if (technicalMatchIndexes.size == 1) {
        return selectTrackByIndex(selection.trackType, technicalMatchIndexes.first())
    }

    return selectTrackByIndex(selection.trackType, selection.index)
}

private fun PlaybackException.isDecoderFailure(): Boolean =
    errorCode in setOf(
        PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
        PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED,
        PlaybackException.ERROR_CODE_DECODING_FAILED,
        PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
        PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
        PlaybackException.ERROR_CODE_DECODING_RESOURCES_RECLAIMED,
    )

private fun PlayerResizeMode.toExoResizeMode(): Int =
    when (this) {
        PlayerResizeMode.Fit, PlayerResizeMode.Original -> AspectRatioFrameLayout.RESIZE_MODE_FIT
        PlayerResizeMode.Fill -> AspectRatioFrameLayout.RESIZE_MODE_FILL
        PlayerResizeMode.Zoom -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM
    }

private fun PlayerView.syncLibassOverlay(
    player: ExoPlayer,
    enabled: Boolean,
    renderMode: String = "VIDEO_EFFECT",
    tunnelingEnabled: Boolean = false,
) {
    // Atlas pipeline always draws through AssSubtitleSurfaceView in the top-level overlay container.
    val containerId = R.id.libass_overlay_container_gl
    val overlayContainer = findViewById<android.widget.FrameLayout>(containerId) ?: return
    // Overlay is needed only in OVERLAY render mode or tunneled playback.
    // VIDEO_EFFECT draws subtitles directly onto each video frame - no overlay needed.
    val needsOverlay = enabled && (renderMode == "OVERLAY" || tunnelingEnabled)
    val boundPlayer = getTag(R.id.libass_overlay_bound_player) as? ExoPlayer
    val hasOverlayChild = overlayContainer.hasAssOverlayChild()

    if (!needsOverlay) {
        if (hasOverlayChild) {
            overlayContainer.removeAssOverlayChildren()
        }
        if (boundPlayer != null) {
            boundPlayer.getAssHandlerCompat()?.videoFrameCallback = null
            setTag(R.id.libass_overlay_bound_player, null)
        }
        return
    }

    val assHandler = player.getAssHandlerCompat() ?: return
    if (boundPlayer === player && hasOverlayChild) {
        return
    }

    overlayContainer.removeAssOverlayChildren()
    val assSubtitleView = AssSubtitleSurfaceView(overlayContainer.context, assHandler)
    // Wire video frame callback to drive subtitle rendering.
    // The primary path (VideoFrameMetadataListener) provides vsync-pinned timing.
    // When it doesn't fire (tunneled playback), AssPositionRenderer in the
    // RenderersFactory provides position-based fallback on every render loop.
    assHandler.videoFrameCallback = { presentationTimeUs, releaseTimeNs ->
        assSubtitleView.requestRender(presentationTimeUs, releaseTimeNs)
    }
    overlayContainer.addView(
        assSubtitleView,
        android.widget.FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT)
    )
    setTag(R.id.libass_overlay_bound_player, player)
    ensureLibassOverlayLayoutSync()
    post { syncLibassOverlayGeometry() }
}
private fun android.widget.FrameLayout.hasAssOverlayChild(): Boolean {
    for (index in 0 until childCount) {
        if (getChildAt(index) is AssSubtitleSurfaceView) {
            return true
        }
    }
    return false
}

private fun android.widget.FrameLayout.removeAssOverlayChildren() {
    for (index in childCount - 1 downTo 0) {
        if (getChildAt(index) is AssSubtitleSurfaceView) {
            removeViewAt(index)
        }
    }
}

private fun PlayerView.releaseLibassOverlay() {
    findViewById<android.widget.FrameLayout>(R.id.libass_overlay_container_gl)
        ?.removeAssOverlayChildren()
    setTag(R.id.libass_overlay_bound_player, null)
}

private const val PIP_FALLBACK_SUBTITLE_SCALE = 0.4f

/** Height of a fitted video inside [viewSize], or null if either size is unknown. */
private fun displayedVideoHeightPx(viewSize: IntSize, videoSize: VideoSize): Float? {
    if (viewSize.width <= 0 || viewSize.height <= 0 || videoSize.width <= 0 || videoSize.height <= 0) return null
    val videoAspect = videoSize.width * videoSize.pixelWidthHeightRatio / videoSize.height
    return minOf(viewSize.height.toFloat(), viewSize.width / videoAspect)
}

/**
 * Remembers the last subtitle style applied to a [PlayerView] so the style is not set again on
 * every snapshot.
 */
private class SubtitleStyleGuard {
    private var view: PlayerView? = null
    private var style: SubtitleStyleState? = null
    private var pipVideoHeightPx: Float? = null

    fun shouldApply(view: PlayerView, style: SubtitleStyleState, pipVideoHeightPx: Float?): Boolean {
        if (this.view === view && this.style == style && this.pipVideoHeightPx == pipVideoHeightPx) {
            return false
        }
        this.view = view
        this.style = style
        this.pipVideoHeightPx = pipVideoHeightPx
        return true
    }
}

/**
 * [pipVideoHeightPx] is null outside PiP. In PiP it is the video height outside PiP (0 if unknown),
 * so subtitles shrink and grow with the video exactly as it is shown full screen.
 */

private fun transformedChildBoundsInParent(child: View): android.graphics.RectF? {
    if (child.width <= 0 || child.height <= 0) return null
    return android.graphics.RectF(0f, 0f, child.width.toFloat(), child.height.toFloat()).also { bounds ->
        child.matrix.mapRect(bounds)
        bounds.offset(child.left.toFloat(), child.top.toFloat())
    }
}

private data class LibassOverlayMargins(
    val top: Int,
    val bottom: Int,
    val left: Int,
    val right: Int
)

private fun libassOverlayMargins(
    overlayWidth: Int,
    overlayHeight: Int,
    videoBounds: android.graphics.RectF
): LibassOverlayMargins? {
    if (
        overlayWidth <= 0 || overlayHeight <= 0 ||
        !videoBounds.left.isFinite() || !videoBounds.top.isFinite() ||
        !videoBounds.right.isFinite() || !videoBounds.bottom.isFinite() ||
        videoBounds.width() <= 0f || videoBounds.height() <= 0f
    ) {
        return null
    }
    return LibassOverlayMargins(
        top = videoBounds.top.roundToInt(),
        bottom = (overlayHeight - videoBounds.bottom).roundToInt(),
        left = videoBounds.left.roundToInt(),
        right = (overlayWidth - videoBounds.right).roundToInt()
    )
}

/**
 * Computes the distance from the libass overlay frame to the visible video rectangle
 * using the actual transformed bounds of exo_content_frame, then applies them to
 * AssHandler. Only runs when the overlay SurfaceView exists (OVERLAY render mode).
 */
private fun PlayerView.syncLibassOverlayGeometry() {
    val overlay = findViewById<android.widget.FrameLayout>(R.id.libass_overlay_container_gl)
    val assOverlayView = overlay?.findAssOverlayChild()
    val contentFrame = findViewById<AspectRatioFrameLayout>(androidx.media3.ui.R.id.exo_content_frame)
    val exoPlayer = player as? ExoPlayer
    val assHandler = exoPlayer?.getAssHandlerCompat()

    if (assOverlayView == null || assHandler == null || contentFrame == null) return

    val overlayWidth = overlay?.width ?: 0
    val overlayHeight = overlay?.height ?: 0
    val rendered = transformedChildBoundsInParent(contentFrame) ?: return
    // Clamp only subtitle layout to the visible viewport, never the video frame.
    val videoBounds = androidSubtitleVisibleRect(this, rendered)
    val margins = libassOverlayMargins(overlayWidth, overlayHeight, videoBounds) ?: return

    assHandler.setMargins(margins.top, margins.bottom, margins.left, margins.right)
    assHandler.setUseMargins(false)
    assOverlayView.invalidateSubtitles()
}

private fun android.widget.FrameLayout.findAssOverlayChild(): AssSubtitleSurfaceView? {
    for (index in 0 until childCount) {
        val child = getChildAt(index)
        if (child is AssSubtitleSurfaceView) {
            return child
        }
    }
    return null
}

/**
 * [pipVideoHeightPx] is null outside PiP. In PiP it is the video height outside PiP (0 if unknown),
 * so subtitles shrink and grow with the video exactly as it is shown full screen.
 */
private fun PlayerView.applySafeSubtitlePadding(style: SubtitleStyleState, controlsBottomPx: Int) {
    if (width <= 0 || height <= 0) return
    val safe = androidSubtitleVisibleRect(this)
    val density = resources.displayMetrics.density
    val horizontal = (style.appearance.horizontalMarginDp.coerceIn(0, 96) * density).roundToInt()
    val margin = (style.subtitleBottomMarginDp.coerceAtLeast(24) * density).roundToInt()
    val left = (safe.left.roundToInt() + horizontal).coerceIn(0, width / 3)
    val right = ((width - safe.right).roundToInt() + horizontal).coerceIn(0, width / 3)
    val top = safe.top.roundToInt().coerceIn(0, height / 4)
    val bottom = maxOf(controlsBottomPx, (height - safe.bottom).roundToInt() + margin)
        .coerceIn(0, (height - top) / 2)
    subtitleView?.apply {
        if (paddingLeft != left || paddingTop != top || paddingRight != right || paddingBottom != bottom) {
            setPadding(left, top, right, bottom)
        }
    }
}

private fun PlayerView.applySubtitleStyle(style: SubtitleStyleState, pipVideoHeightPx: Float? = null) {
    subtitleView?.apply {
        val bottomPaddingFraction = if (pipVideoHeightPx == null) 0f else SubtitleView.DEFAULT_BOTTOM_PADDING_FRACTION

        setApplyEmbeddedStyles(style.appearance.textRenderer == "Original")
        setApplyEmbeddedFontSizes(style.appearance.textRenderer == "Original")
        setBottomPaddingFraction(bottomPaddingFraction)
        setStyle(
            CaptionStyleCompat(
                style.textColor.toArgb(),
                style.backgroundColor.toArgb(),
                android.graphics.Color.TRANSPARENT,
                when {
                    style.appearance.textRenderer == "Original" -> CaptionStyleCompat.EDGE_TYPE_NONE
                    style.outlineEnabled && style.outlineWidth>0 -> CaptionStyleCompat.EDGE_TYPE_OUTLINE
                    style.appearance.shadowEnabled -> CaptionStyleCompat.EDGE_TYPE_DROP_SHADOW
                    else -> CaptionStyleCompat.EDGE_TYPE_NONE
                },
                if (style.outlineEnabled) style.outlineColor.toArgb() else android.graphics.Color.argb(style.appearance.shadowOpacity*255/100,0,0,0),
                android.graphics.Typeface.create(when (style.appearance.fontId) {
                    "sans" -> "sans-serif"
                    "serif" -> "serif"
                    "mono" -> "monospace"
                    else -> "sans-serif"
                }, if (style.bold) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL),
            )
        )
        val fontSizeSp = style.fontSizeSp.toFloat()
        when {
            pipVideoHeightPx == null -> setFixedTextSize(TypedValue.COMPLEX_UNIT_SP, fontSizeSp)
            // The PiP window matches the video, so a fraction of its height follows window resizes.
            pipVideoHeightPx > 0f -> setFractionalTextSize(
                TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, fontSizeSp, resources.displayMetrics) /
                    pipVideoHeightPx,
            )
            // Full-screen size unknown: fall back to a fixed PiP scale.
            else -> setFixedTextSize(TypedValue.COMPLEX_UNIT_SP, fontSizeSp * PIP_FALLBACK_SUBTITLE_SCALE)
        }
    }
}

/** Match DefaultDataSource URI dispatch, not the document provider's name. */
internal fun MediaItem.isLocalFileSource(): Boolean =
    localConfiguration?.uri?.toString()?.let(::isLocalPlaybackUri) == true

/**
 * Cheap fingerprint of the player's audio groups and their selection. The full track list is
 * only rebuilt when this signature changes, so the runtime tick does not allocate a new list.
 */
private fun ExoPlayer.audioTrackSignature(): String {
    val signature = StringBuilder()
    for (group in currentTracks.groups) {
        if (group.type != C.TRACK_TYPE_AUDIO) continue
        signature.append(group.length).append(':')
            .append(group.isSelected).append(':')
        val trackCount = group.mediaTrackGroup.length
        if (trackCount > 0) {
            val format = group.mediaTrackGroup.getFormat(0)
            signature.append(format.id).append(':').append(format.language)
        }
        signature.append(';')
    }
    return signature.toString()
}

/** Caches the audio track list and rebuilds it only when the track signature changes. */
private class AudioTrackCache {
    private var signature: String? = null
    private var tracks: List<AudioTrack> = emptyList()

    fun tracks(player: ExoPlayer, context: Context): List<AudioTrack> {
        val currentSignature = player.audioTrackSignature()
        if (currentSignature != signature) {
            signature = currentSignature
            tracks = player.extractAudioTracks(context)
        }
        return tracks
    }
}

private fun ExoPlayer.extractAudioTracks(context: Context): List<AudioTrack> {
    val tracks = mutableListOf<AudioTrack>()
    val trackNameProvider = CustomDefaultTrackNameProvider(context.resources)
    var idx = 0
    for (group in currentTracks.groups) {
        if (group.type != C.TRACK_TYPE_AUDIO) continue
        val format = group.mediaTrackGroup.getFormat(0)
        val label = trackNameProvider.getTrackName(format).takeIf { it.isNotBlank() }
            ?: runBlocking { getString(Res.string.compose_player_track_number, idx + 1) }
        tracks.add(
            AudioTrack(
                index = idx,
                id = format.id ?: idx.toString(),
                label = label,
                language = format.language,
                isSelected = group.isSelected,
            )
        )
        idx++
    }
    return tracks
}

private fun ExoPlayer.applySubtitleTrackPreferences(
    preferredLanguage: String,
    useForcedSubtitles: Boolean,
    autoSelectionApplied: Boolean,
    hasActiveSubtitle: Boolean,
    useCustomSubtitles: Boolean,
) {
    if ((hasActiveSubtitle || useCustomSubtitles) && autoSelectionApplied) {
        return
    }

    val builder = trackSelectionParameters.buildUpon()
    val resolvedPreferred = exoPreferredTextLanguage(preferredLanguage)

    if (resolvedPreferred == null) {
        builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
        builder.setPreferredTextLanguage(null)
    } else {
        val userDisabledSubtitles = autoSelectionApplied && !hasActiveSubtitle
        val shouldSuppressExoAutoSelect = useForcedSubtitles && !autoSelectionApplied
        if (!userDisabledSubtitles && !shouldSuppressExoAutoSelect) {
            builder.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
        }
        if (!shouldSuppressExoAutoSelect) {
            builder.setPreferredTextLanguage(resolvedPreferred)
        }
    }

    val currentFlags = trackSelectionParameters.ignoredTextSelectionFlags
    val newFlags = if (!useForcedSubtitles) {
        currentFlags or C.SELECTION_FLAG_FORCED
    } else {
        currentFlags and C.SELECTION_FLAG_FORCED.inv()
    }
    builder.setIgnoredTextSelectionFlags(newFlags)
    trackSelectionParameters = builder.build()
}

private fun exoPreferredTextLanguage(preferredLanguage: String): String? {
    val normalized = normalizeLanguageCode(preferredLanguage) ?: return null
    return when (normalized) {
        SubtitleLanguageOption.NONE,
        SubtitleLanguageOption.FORCED,
        -> null
        SubtitleLanguageOption.DEVICE ->
            DeviceLanguagePreferences.preferredLanguageCodes().firstOrNull()
        else -> normalized
    }
}

private fun ExoPlayer.extractSubtitleTracks(context: Context): List<SubtitleTrack> {
    val tracks = mutableListOf<SubtitleTrack>()
    val trackNameProvider = CustomDefaultTrackNameProvider(context.resources)
    var idx = 0
    for (group in currentTracks.groups) {
        if (group.type != C.TRACK_TYPE_TEXT) continue
        val format = group.mediaTrackGroup.getFormat(0)
        val hasForcedSelectionFlag = (format.selectionFlags and C.SELECTION_FLAG_FORCED) != 0
        tracks.add(
            SubtitleTrack(
                index = idx,
                id = format.id ?: idx.toString(),
                label = trackNameProvider.getTrackName(format),
                language = format.language,
                isSelected = group.isSelected,
                formatBadge = format.subtitleFormatBadge(),
                isForced = inferForcedSubtitleTrack(
                    label = format.label,
                    language = format.language,
                    trackId = format.id,
                    hasForcedSelectionFlag = hasForcedSelectionFlag,
                ),
            )
        )
        idx++
    }
    return tracks
}

private fun ExoPlayer.selectTrackByIndex(trackType: Int, targetIndex: Int): Boolean {
    return selectTrackByPredicate(trackType, "index=$targetIndex") { idx, _ ->
        idx == targetIndex
    }
}

private fun ExoPlayer.selectTrackByPredicate(
    trackType: Int,
    targetDescription: String,
    predicate: (index: Int, format: Format) -> Boolean,
): Boolean {
    val typeName = if (trackType == C.TRACK_TYPE_AUDIO) "AUDIO" else "TEXT"
    Log.d(TAG, "selectTrack: type=$typeName target=$targetDescription")
    var idx = 0
    for (group in currentTracks.groups) {
        if (group.type != trackType) continue
        val format = group.mediaTrackGroup.getFormat(0)
        if (!predicate(idx, format)) {
            idx++
            continue
        }
        Log.d(TAG, "selectTrack: found group at idx=$idx, format.id=${format.id}, lang=${format.language}, label=${format.label}")
        trackSelectionParameters = trackSelectionParameters
            .buildUpon()
            .setTrackTypeDisabled(trackType, false)
            .setOverrideForType(
                TrackSelectionOverride(group.mediaTrackGroup, listOf(0))
            )
            .build()
        Log.d(TAG, "selectTrack: override applied")
        return true
    }
    Log.w(TAG, "selectTrack: no group found for type=$typeName target=$targetDescription (total groups scanned=$idx)")
    return false
}

private val lastInAppTrackDump = java.util.WeakHashMap<ExoPlayer, String>()

private fun ExoPlayer.logCurrentTracks(context: String) {
    Log.d(TAG, "--- logCurrentTracks ($context) ---")
    val textDisabled = trackSelectionParameters.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT)
    Log.d(TAG, "  textDisabled=$textDisabled")

    val groupLines = mutableListOf<Pair<Boolean, String>>()
    for (group in currentTracks.groups) {
        val typeName = when (group.type) {
            C.TRACK_TYPE_AUDIO -> "AUDIO"
            C.TRACK_TYPE_TEXT -> "TEXT"
            C.TRACK_TYPE_VIDEO -> "VIDEO"
            else -> "OTHER(${group.type})"
        }
        if (group.mediaTrackGroup.length <= 0) continue
        val format = group.mediaTrackGroup.getFormat(0)
        val message = "group type=$typeName selected=${group.isSelected} supported=${group.isSupported} " +
            format.toTrackLogSummary(group.type)
        Log.d(TAG, "  $message")
        if (group.type == C.TRACK_TYPE_VIDEO || group.type == C.TRACK_TYPE_AUDIO || group.type == C.TRACK_TYPE_TEXT) {
            groupLines += group.isSelected to message
        }
    }
    Log.d(TAG, "--- end logCurrentTracks ---")

    val dump = "textDisabled=$textDisabled\n" + groupLines.joinToString("\n") { it.second }
    val unchanged = synchronized(lastInAppTrackDump) {
        (lastInAppTrackDump[this] == dump).also { if (!it) lastInAppTrackDump[this] = dump }
    }
    if (unchanged) {
        InAppLogger.debug("ExoPlayer/Android", "tracks context=$context unchanged")
        return
    }
    InAppLogger.debug("ExoPlayer/Android", "tracks context=$context textDisabled=$textDisabled groups=${currentTracks.groups.size}")
    for ((selected, message) in groupLines) {
        if (selected) {
            InAppLogger.info("ExoPlayer/Android", message)
        } else {
            InAppLogger.debug("ExoPlayer/Android", message)
        }
    }
}

@androidx.annotation.OptIn(UnstableApi::class)
internal fun playerBoostLinearGain(level: Float): Float {
    val clamped = level.coerceIn(0f, 2f)
    if (clamped <= 1f) return clamped
    return 10f.pow((clamped - 1f) * PLAYER_MAX_BOOST_DB / 20f)
}

private const val PLAYER_MAX_BOOST_DB = 12f
private const val LIBMPV_VOLUME_MAX = 200

private class PlayerOutputAudioProcessor(
    private val stereoDownmixEnabled: Boolean,
) : BaseAudioProcessor() {
    @Volatile
    var level: Float = 1f
        set(value) {
            field = value.coerceIn(0f, 2f)
        }

    private var downmix = false
    private var limiterGain = 1f
    private var releaseCoefficient = 0f
    private val frame = FloatArray(MAX_CHANNELS)

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) return AudioProcessor.AudioFormat.NOT_SET
        val channels = inputAudioFormat.channelCount
        if (channels <= 0 || channels > MAX_CHANNELS) return AudioProcessor.AudioFormat.NOT_SET
        downmix = stereoDownmixEnabled && (channels == 6 || channels == 8)
        releaseCoefficient = 1f - exp(-1f / (LIMITER_RELEASE_SECONDS * inputAudioFormat.sampleRate))
        return if (downmix) {
            AudioProcessor.AudioFormat(inputAudioFormat.sampleRate, 2, C.ENCODING_PCM_16BIT)
        } else {
            inputAudioFormat
        }
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val inputChannels = inputAudioFormat.channelCount
        val outputChannels = outputAudioFormat.channelCount
        val input = inputBuffer.order(ByteOrder.nativeOrder())
        val frames = input.remaining() / (2 * inputChannels)
        val output = replaceOutputBuffer(frames * outputChannels * 2).order(ByteOrder.nativeOrder())
        val gain = playerBoostLinearGain(level)

        if (!downmix && gain == 1f && limiterGain >= 1f) {
            val bytes = frames * inputChannels * 2
            val slice = input.duplicate()
            slice.limit(slice.position() + bytes)
            output.put(slice)
        } else {
            repeat(frames) {
                if (downmix) {
                    readFrame(input, inputChannels)
                    downmixToStereo(inputChannels)
                } else {
                    readFrame(input, inputChannels)
                }
                var peak = 0f
                for (channel in 0 until outputChannels) {
                    val boosted = frame[channel] * gain
                    frame[channel] = boosted
                    val magnitude = abs(boosted)
                    if (magnitude > peak) peak = magnitude
                }
                if (peak * limiterGain > LIMITER_CEILING) {
                    limiterGain = LIMITER_CEILING / peak
                } else {
                    limiterGain += (1f - limiterGain) * releaseCoefficient
                    if (limiterGain > 0.9999f) limiterGain = 1f
                }
                for (channel in 0 until outputChannels) {
                    val sample = (frame[channel] * limiterGain * Short.MAX_VALUE)
                        .roundToInt()
                        .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                    output.putShort(sample.toShort())
                }
            }
        }

        input.position(input.limit())
        output.flip()
    }

    private fun readFrame(input: ByteBuffer, channels: Int) {
        for (channel in 0 until channels) {
            frame[channel] = input.short / SHORT_SCALE
        }
    }

    private fun downmixToStereo(channels: Int) {
        val frontLeft = frame[0]
        val frontRight = frame[1]
        val center = frame[2]
        var surroundLeft = frame[4]
        var surroundRight = frame[5]
        if (channels == 8) {
            surroundLeft += frame[6]
            surroundRight += frame[7]
        }
        frame[0] = DOWNMIX_SCALE * (frontLeft + center + SURROUND_COEFFICIENT * surroundLeft)
        frame[1] = DOWNMIX_SCALE * (frontRight + center + SURROUND_COEFFICIENT * surroundRight)
    }

    override fun onFlush() {
        limiterGain = 1f
    }

    override fun onReset() {
        limiterGain = 1f
        downmix = false
    }

    private companion object {
        const val MAX_CHANNELS = 8
        const val SHORT_SCALE = 32768f
        const val LIMITER_CEILING = 0.94f
        const val LIMITER_RELEASE_SECONDS = 0.15f
        const val SURROUND_COEFFICIENT = 0.707f
        const val DOWNMIX_SCALE = 0.8f
    }
}

@androidx.annotation.OptIn(UnstableApi::class)
private class PcmOnlyAudioSink(sink: AudioSink) : ForwardingAudioSink(sink) {
    override fun supportsFormat(format: Format): Boolean =
        getFormatSupport(format) != AudioSink.SINK_FORMAT_UNSUPPORTED

    override fun getFormatSupport(format: Format): Int {
        if (format.sampleMimeType != MimeTypes.AUDIO_RAW) return AudioSink.SINK_FORMAT_UNSUPPORTED
        return super.getFormatSupport(format)
    }
}

private fun PlayerView.videoBoundsFraction(aspectRatio: Float): RectF? {
    val subtitleView = this.subtitleView ?: return null
    val viewWidth = subtitleView.width.toFloat()
    val viewHeight = subtitleView.height.toFloat()
    if (viewWidth <= 0f || viewHeight <= 0f) return null

    if (aspectRatio > 0f) {
        val parentRatio = viewWidth / viewHeight
        return if (parentRatio > aspectRatio) {
            val fitW = viewHeight * aspectRatio
            val leftPx = (viewWidth - fitW) / 2f
            RectF(leftPx / viewWidth, 0f, (leftPx + fitW) / viewWidth, 1f)
        } else {
            val fitH = viewWidth / aspectRatio
            val topPx = (viewHeight - fitH) / 2f
            RectF(0f, topPx / viewHeight, 1f, (topPx + fitH) / viewHeight)
        }
    }

    val contentFrame = getTag(androidx.media3.ui.R.id.exo_content_frame) as? AspectRatioFrameLayout
        ?: findViewById<AspectRatioFrameLayout>(androidx.media3.ui.R.id.exo_content_frame)
            ?.also { setTag(androidx.media3.ui.R.id.exo_content_frame, it) }
        ?: return null
    val frameWidth = contentFrame.width.toFloat()
    val frameHeight = contentFrame.height.toFloat()
    if (frameWidth <= 0f || frameHeight <= 0f) return null
    if (frameWidth > viewWidth || frameHeight > viewHeight) return null
    val left = contentFrame.x / viewWidth
    val top = contentFrame.y / viewHeight
    return RectF(
        left,
        top,
        left + frameWidth / viewWidth,
        top + frameHeight / viewHeight,
    )
}

private data class FfmpegAudioDownmix(
    val channels: AudioOutputChannels,
    val normalize: Boolean,
)

@androidx.annotation.OptIn(UnstableApi::class)
private class SubtitleOffsetRenderersFactory(
    context: Context,
    private val subtitleDelayUsProvider: () -> Long,
    private val audioDelayUsProvider: () -> Long,
    private val audioAmplificationDbProvider: () -> Int,
    private val nightModeProvider: () -> NightMode,
    private val audioDownmix: FfmpegAudioDownmix?,
    private val preferAppAudioDecoder: Boolean,
    private val forceSoftwareVideo: Boolean,
    private val centerMixLevelDbProvider: () -> Int,
    private val onFfmpegAudioRenderer: (FfmpegAudioRenderer?) -> Unit,
    private val shouldNormalizeCuePositionProvider: () -> Boolean,
    private val shouldStripSdhProvider: () -> Boolean,
    private val volumeBoostAudioProcessor: PlayerOutputAudioProcessor,
    private val audioPassthroughEnabled: Boolean,
    private val presentCues: (List<Cue>) -> List<Cue>,
    private val videoBoundsFractionProvider: () -> RectF?,
) : DefaultRenderersFactory(context) {
    override fun buildAudioSink(
        context: Context,
        enableFloatOutput: Boolean,
        enableAudioTrackPlaybackParams: Boolean,
    ): AudioSink {
        val sink = DefaultAudioSink.Builder(context)
            .setEnableFloatOutput(false)
            .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
            .setAudioProcessors(
                arrayOf(
                    GainAudioProcessor(audioAmplificationDbProvider),
                    NightModeAudioProcessor(nightModeProvider),
                    volumeBoostAudioProcessor,
                ),
            )
            .build()
        return AudioSyncTaps.wrapAudioSink(if (audioPassthroughEnabled) sink else PcmOnlyAudioSink(sink))
    }

    override fun buildVideoRenderers(
        context: Context,
        extensionRendererMode: Int,
        mediaCodecSelector: MediaCodecSelector,
        enableDecoderFallback: Boolean,
        eventHandler: Handler,
        eventListener: VideoRendererEventListener,
        allowedVideoJoiningTimeMs: Long,
        out: ArrayList<Renderer>,
    ) {
        val firstVideoRenderer = out.size
        super.buildVideoRenderers(
            context,
            extensionRendererMode,
            mediaCodecSelector,
            enableDecoderFallback,
            eventHandler,
            eventListener,
            allowedVideoJoiningTimeMs,
            out,
        )
        if (extensionRendererMode == EXTENSION_RENDERER_MODE_OFF) return
        val software = SoftwareVideoRenderer(
            allowedVideoJoiningTimeMs, eventHandler, eventListener, MAX_DROPPED_VIDEO_FRAME_COUNT_TO_NOTIFY,
            hardwareSupportsFormat = { format ->
                runCatching {
                    val mime = format.sampleMimeType
                    mime != null && mediaCodecSelector.getDecoderInfos(mime, false, false).any {
                        it.hardwareAccelerated && it.isFormatSupported(format)
                    }
                }.getOrDefault(false)
            },
        ).apply { forceFallback = forceSoftwareVideo }
        // PREFER must mean before MediaCodec, not appended after a FORMAT_HANDLED
        // platform renderer. OFF leaves the original platform-only behavior intact.
        if (extensionRendererMode == EXTENSION_RENDERER_MODE_PREFER) out.add(firstVideoRenderer, software)
        else out.add(software)
    }

    override fun buildAudioRenderers(
        context: Context,
        extensionRendererMode: Int,
        mediaCodecSelector: MediaCodecSelector,
        enableDecoderFallback: Boolean,
        audioSink: AudioSink,
        eventHandler: Handler,
        eventListener: AudioRendererEventListener,
        out: ArrayList<Renderer>,
    ) {
        val startIndex = out.size
        super.buildAudioRenderers(
            context,
            if (preferAppAudioDecoder) DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER else extensionRendererMode,
            DolbyFreeMediaCodecSelector(mediaCodecSelector),
            enableDecoderFallback,
            audioSink,
            eventHandler,
            eventListener,
            out,
        )
        val ffmpegRenderer = out.subList(startIndex, out.size).filterIsInstance<FfmpegAudioRenderer>().firstOrNull()
        ffmpegRenderer?.run {
            if (audioDownmix != null) {
                setAudioOutputChannels(audioDownmix.channels.ffmpegLayoutName, audioDownmix.channels.channelCount)
                setDownmixNormalizationEnabled(audioDownmix.normalize)
            } else {
                setAudioOutputChannels(null, 0)
                setDownmixNormalizationEnabled(false)
            }
            setCenterMixLevelDb(centerMixLevelDbProvider())
        }
        onFfmpegAudioRenderer(ffmpegRenderer)
    }

    override fun buildTextRenderers(
        context: Context,
        output: TextOutput,
        outputLooper: android.os.Looper,
        extensionRendererMode: Int,
        out: ArrayList<Renderer>,
    ) {
        val normalizingOutput = CueNormalizingTextOutput(
            delegate = output,
            shouldNormalizeCuePositionProvider = shouldNormalizeCuePositionProvider,
            shouldStripSdhProvider = shouldStripSdhProvider,
            presentCues = presentCues,
            videoBoundsFractionProvider = videoBoundsFractionProvider,
        )
        val startIndex = out.size
        super.buildTextRenderers(context, normalizingOutput, outputLooper, extensionRendererMode, out)
        for (index in startIndex until out.size) {
            out[index] = SubtitleOffsetRenderer(
                baseRenderer = out[index],
                subtitleDelayUsProvider = subtitleDelayUsProvider,
                audioDelayUsProvider = audioDelayUsProvider,
            )
        }
    }
}

/**
 * Hides the crashing platform Dolby decoders (e.g. `c2.dolby.eac3.decoder.eac3`) from the
 * MediaCodec audio renderer so the bundled ffmpeg extension renderer handles AC-3/E-AC-3
 * (including E-AC-3 JOC) from the very first prepare attempt instead of failing once and retrying.
 */
@androidx.annotation.OptIn(UnstableApi::class)
private class DolbyFreeMediaCodecSelector(
    private val delegate: MediaCodecSelector,
) : MediaCodecSelector {
    override fun getDecoderInfos(
        mimeType: String,
        requiresSecureDecoder: Boolean,
        requiresTunnelingDecoder: Boolean,
    ): List<MediaCodecInfo> {
        val decoderInfos = delegate.getDecoderInfos(
            mimeType,
            requiresSecureDecoder,
            requiresTunnelingDecoder,
        )
        if (mimeType != MimeTypes.AUDIO_AC3 &&
            mimeType != MimeTypes.AUDIO_E_AC3 &&
            mimeType != MimeTypes.AUDIO_E_AC3_JOC
        ) {
            return decoderInfos
        }
        return decoderInfos.filterNot { it.name.contains("dolby", ignoreCase = true) }
    }
}

private class CueNormalizingTextOutput(
    private val delegate: TextOutput,
    private val shouldNormalizeCuePositionProvider: () -> Boolean,
    private val shouldStripSdhProvider: () -> Boolean,
    private val presentCues: (List<Cue>) -> List<Cue>,
    private val videoBoundsFractionProvider: () -> RectF?,
) : TextOutput {
    override fun onCues(cueGroup: CueGroup) {
        Observability.event("subtitles", "media3-cue-delivery", "DEBUG", mapOf("cueCount" to cueGroup.cues.size.toLong()))
        val processed = cueGroup.cues.mapNotNull(::processCue)
        delegate.onCues(CueGroup(presentCues(processed), cueGroup.presentationTimeUs))
    }

    @Deprecated("Uses the deprecated Media3 callback for text outputs.")
    override fun onCues(cues: List<Cue>) {
        delegate.onCues(presentCues(cues.mapNotNull(::processCue)))
    }

    private fun processCue(cue: Cue): Cue? {
        var processed = fixRtlCueText(cue)
        if (shouldStripSdhProvider()) {
            val text = processed.text?.toString() ?: return processed
            val filtered = SubtitleSdhFilter.filter(text) ?: return null
            if (filtered != text) {
                processed = processed.buildUpon().setText(filtered).build()
            }
        }
        if (shouldNormalizeCuePositionProvider()) {
            processed = normalizeCuePosition(processed)
        }
        if (processed.bitmap != null) {
            val bounds = videoBoundsFractionProvider()
            if (bounds != null && bounds.width() > 0f && bounds.height() > 0f) {
                val isIdentity = bounds.left == 0f && bounds.top == 0f
                    && bounds.width() == 1f && bounds.height() == 1f
                if (!isIdentity) {
                    processed = remapBitmapCueToVideoBounds(processed, bounds)
                }
            }
        }
        return processed
    }

    private fun remapBitmapCueToVideoBounds(cue: Cue, bounds: RectF): Cue {
        val builder = cue.buildUpon()
        if (cue.position != Cue.DIMEN_UNSET) {
            builder.setPosition(bounds.left + cue.position * bounds.width())
        }
        if (cue.size != Cue.DIMEN_UNSET) {
            builder.setSize(cue.size * bounds.width())
        }
        if (cue.lineType == Cue.LINE_TYPE_FRACTION && cue.line != Cue.DIMEN_UNSET) {
            builder.setLine(bounds.top + cue.line * bounds.height(), Cue.LINE_TYPE_FRACTION)
        }
        if (cue.bitmapHeight != Cue.DIMEN_UNSET) {
            builder.setBitmapHeight(cue.bitmapHeight * bounds.height())
        }
        return builder.build()
    }

    private fun normalizeCuePosition(cue: Cue): Cue {
        if (cue.bitmap != null || cue.verticalType != Cue.TYPE_UNSET || cue.line == Cue.DIMEN_UNSET) {
            return cue
        }
        return cue.buildUpon()
            .setLine(Cue.DIMEN_UNSET, Cue.TYPE_UNSET)
            .setLineAnchor(Cue.TYPE_UNSET)
            .build()
    }

    private fun fixRtlCueText(cue: Cue): Cue {
        val text = cue.text ?: return cue
        if (!containsRtlChars(text)) return cue
        val original = text.toString()
        val fixed = original.split('\n').joinToString("\n") { line ->
            moveLeadingRtlPunctuationToEnd(line)
        }
        if (fixed == original) return cue
        return cue.buildUpon().setText(SpannableString(fixed)).build()
    }

    private fun moveLeadingRtlPunctuationToEnd(line: String): String {
        if (line.isEmpty()) return line
        var end = 0
        while (end < line.length && line[end] in RTL_PUNCTUATION) end++
        if (end == 0) return line
        return line.substring(end) + line.substring(0, end)
    }

    private fun containsRtlChars(text: CharSequence): Boolean {
        for (char in text) {
            val directionality = Character.getDirectionality(char)
            if (
                directionality == Character.DIRECTIONALITY_RIGHT_TO_LEFT ||
                directionality == Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC
            ) {
                return true
            }
        }
        return false
    }

    companion object {
        private val RTL_PUNCTUATION = setOf('.', ',', '?', '!', '-', ':', ';', '…', ')', '(')
    }
}

@androidx.annotation.OptIn(UnstableApi::class)
private class SubtitleOffsetRenderer(
    baseRenderer: Renderer,
    private val subtitleDelayUsProvider: () -> Long,
    private val audioDelayUsProvider: () -> Long,
) : ForwardingRenderer(baseRenderer) {
    override fun render(positionUs: Long, elapsedRealtimeUs: Long) {
        val adjustedPositionUs = (positionUs + audioDelayUsProvider() - subtitleDelayUsProvider()).coerceAtLeast(0L)
        super.render(adjustedPositionUs, elapsedRealtimeUs)
    }
}

private fun diagnosticElapsedSince(startedAtMs: Long): Long =
    if (startedAtMs <= 0L) -1L else (SystemClock.elapsedRealtime() - startedAtMs).coerceAtLeast(0L)

private fun diagnosticPlaybackSource(value: String): String = runCatching {
    val uri = Uri.parse(value)
    val host = uri.host.orEmpty()
    val isLoopback = host == "127.0.0.1" || host == "localhost" || host == "::1"
    "scheme=${uri.scheme ?: "none"},host=${host.ifBlank { "none" }},port=${uri.port},loopback=$isLoopback"
}.getOrDefault("unparseable")

private fun isLoopbackPlaybackSource(value: String): Boolean = runCatching {
    when (Uri.parse(value).host.orEmpty().lowercase()) {
        "127.0.0.1", "localhost", "::1" -> true
        else -> false
    }
}.getOrDefault(false)

private fun diagnosticPlayerMessage(value: String?): String =
    value?.let(InAppLogger::sanitize)?.replace('\n', ' ')?.replace('\r', ' ')?.take(160) ?: "none"

private fun diagnosticThrowableChain(value: Throwable): String =
    generateSequence(value) { it.cause }
        .take(6)
        .joinToString(" -> ") { error ->
            "${error.javaClass.simpleName}:${diagnosticPlayerMessage(error.message)}"
        }
        .let(::diagnosticPlayerMessage)

internal class SubtitleRequestHeaderDataSourceFactory(
    private val upstreamFactory: DataSource.Factory,
    private val externalSubtitles: List<com.nuvio.app.features.streams.StreamSubtitle>,
) : DataSource.Factory {
    override fun createDataSource(): DataSource =
        SubtitleRequestHeaderDataSource(
            upstream = upstreamFactory.createDataSource(),
            externalSubtitles = externalSubtitles,
        )
}

internal class SubtitleRequestHeaderDataSource(
    private val upstream: DataSource,
    private val externalSubtitles: List<com.nuvio.app.features.streams.StreamSubtitle>,
) : DataSource {
    override fun addTransferListener(transferListener: TransferListener) {
        upstream.addTransferListener(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        val url = dataSpec.uri.toString()
        val subtitle = externalSubtitles.find { it.url == url }
        val headers = subtitle?.headers
        
        return if (headers.isNullOrEmpty()) {
            upstream.open(dataSpec)
        } else {
            val mergedHeaders = dataSpec.httpRequestHeaders.toMutableMap()
            headers.forEach { (key, value) ->
                mergedHeaders[key] = value
            }
            upstream.open(dataSpec.buildUpon().setHttpRequestHeaders(mergedHeaders).build())
        }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
        upstream.read(buffer, offset, length)

    override fun getUri(): Uri? = upstream.uri

    override fun getResponseHeaders(): Map<String, List<String>> = upstream.responseHeaders

    override fun close() {
        upstream.close()
    }
}

private fun exoVideoCodec(video: Format?): String? {
    if (video == null) return null
    val mime = video.sampleMimeType
    // For Dolby Vision the mime is always video/dolby-vision regardless of the base codec.
    // Resolve the actual base codec from the codecs string prefix.
    if (mime == MimeTypes.VIDEO_DOLBY_VISION) {
        val c = video.codecs.orEmpty().lowercase()
        return when {
            c.startsWith("dvhe") || c.startsWith("dvh1") -> "HEVC"
            c.startsWith("dvav") || c.startsWith("dva1") -> "AVC"
            c.startsWith("dav1") -> "AV1"
            else -> "HEVC" // safe default for unknown DV profiles
        }
    }
    return CustomDefaultTrackNameProvider.resolveCodecName(mime, video.codecs)
}

private fun Format.hdrFormats(): List<String> = buildList {
    val lowerCodecs = codecs.orEmpty().lowercase()
    if (sampleMimeType == MimeTypes.VIDEO_DOLBY_VISION
        || lowerCodecs.contains("dvhe") || lowerCodecs.contains("dvh1")
        || lowerCodecs.contains("dvav")
        || lowerCodecs.contains("dav1") || lowerCodecs.contains("dva1")
    ) {
        add("DV")
    }
    when (colorInfo?.colorTransfer) {
        C.COLOR_TRANSFER_ST2084 -> add("HDR10")
        C.COLOR_TRANSFER_HLG -> add("HLG")
    }
}

private val DTS_HD_MA_LABEL = Regex("""\b(ma|master audio)\b""")

private fun exoAudioProfiles(audio: Format?): List<String> {
    if (audio == null) return emptyList()
    val mime = audio.sampleMimeType.orEmpty().lowercase()
    val codecs = audio.codecs.orEmpty().lowercase()
    val label = audio.label.orEmpty().lowercase()
    val combined = "$codecs $label"
    return buildList {
        if (combined.contains("atmos")) add("Atmos")
        if (combined.contains("dts:x") || combined.contains("dtsx")
            || mime == MimeTypes.AUDIO_DTS_X) add("DTS:X")
        val isDtsHd = combined.contains("dts-hd") || combined.contains("dtshd")
            || codecs.startsWith("dtsh") || codecs.startsWith("dtsl")
        if (codecs.startsWith("dtsl") || (isDtsHd && DTS_HD_MA_LABEL.containsMatchIn(combined))) add("DTS-HD MA")
        else if (isDtsHd) add("DTS-HD")
    }
}

private fun Format.exoBitDepth(): Int? {
    colorInfo?.lumaBitdepth?.takeIf { it > 0 }?.let { return it }
    val c = codecs.orEmpty().lowercase()
    return when {
        c.startsWith("hev1.2.") || c.startsWith("hvc1.2.") -> 10
        c.contains("dvhe") || c.contains("dvh1") -> 10 // DV profile 5/7/8: 10-bit HEVC
        c.startsWith("dav1") -> 10 // DV profile 10: 10-bit AV1
        // dvav/dva1 (DV profile 9) is 8-bit AVC — no fallback needed
        else -> null
    }
}

private val LIVE_PROBE_ERROR_CODES = setOf(
    PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
    PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
    PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED,
    PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED,
)

private fun Format.subtitleFormatBadge(): SubtitleFormatBadge? {
    if (isAssSubtitleFormat()) return SubtitleFormatBadge.ASS
    val mimeTypes = listOfNotNull(sampleMimeType) +
        codecs?.split(',')?.map { it.trim().lowercase() }.orEmpty()
    return when {
        MimeTypes.APPLICATION_PGS in mimeTypes -> SubtitleFormatBadge.PGS
        MimeTypes.APPLICATION_VOBSUB in mimeTypes -> SubtitleFormatBadge.VOBSUB
        MimeTypes.APPLICATION_DVBSUBS in mimeTypes -> SubtitleFormatBadge.DVB
        else -> null
    }
}


private fun PlayerView.ensureLibassOverlayLayoutSync() {
    if (getTag(R.id.libass_overlay_layout_listener) != null) return
    val listener = View.OnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
        if (left != oldLeft || top != oldTop || right != oldRight || bottom != oldBottom) {
            syncLibassOverlayGeometry()
        }
    }
    findViewById<AspectRatioFrameLayout>(androidx.media3.ui.R.id.exo_content_frame)?.addOnLayoutChangeListener(listener)
    findViewById<android.widget.FrameLayout>(R.id.libass_overlay_container_gl)?.addOnLayoutChangeListener(listener)
    setTag(R.id.libass_overlay_layout_listener, listener)
}

private class ExoVideoEffectsHolder {
    @Volatile
    var pipelineConfigured = false
        private set
    @Volatile
    var animeBuilt = false
        private set
    @Volatile
    private var upscaleEnabled = false
    @Volatile
    private var lineSharpenEnabled = false

    fun update(
        pipelineConfigured: Boolean,
        animeBuilt: Boolean,
        upscaleEnabled: Boolean,
        lineSharpenEnabled: Boolean,
    ) {
        this.pipelineConfigured = pipelineConfigured
        this.animeBuilt = animeBuilt
        this.upscaleEnabled = upscaleEnabled
        this.lineSharpenEnabled = lineSharpenEnabled
    }

    fun matches(upscaleEnabled: Boolean, lineSharpenEnabled: Boolean): Boolean =
        this.upscaleEnabled == upscaleEnabled && this.lineSharpenEnabled == lineSharpenEnabled

    fun libassRenderMode(configuredMode: String): String =
        if (animeBuilt) "VIDEO_EFFECT" else configuredMode
}

private fun androidx.media3.common.Tracks.hasSelectedAssWithoutDolbyVision(): Boolean {
    val hasSelectedAss = groups.any { group ->
        group.isSelected && group.type == C.TRACK_TYPE_TEXT &&
            (0 until group.length).any { i ->
                group.isTrackSelected(i) && group.getTrackFormat(i).isAssSubtitleFormat()
            }
    }
    val hasDvVideo = groups.any { group ->
        group.isSelected && group.type == C.TRACK_TYPE_VIDEO &&
            (0 until group.length).any { i ->
                group.getTrackFormat(i).sampleMimeType == MimeTypes.VIDEO_DOLBY_VISION
            }
    }
    return hasSelectedAss && !hasDvVideo
}

private fun androidx.media3.common.Tracks.selectedTextTrackOrdinal(): Int {
    var ordinal = 0
    var selected = -1
    for (group in groups) {
        if (group.type != C.TRACK_TYPE_TEXT) continue
        for (i in 0 until group.length) {
            if (group.isTrackSelected(i)) selected = ordinal
            ordinal++
        }
    }
    return selected
}
