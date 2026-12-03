#!/usr/bin/env python3
"""Apply Fusion 1.32 on top of the checksum-verified 1.31 source. Fail closed on anchor drift."""
from pathlib import Path

root=Path.cwd()
C=Path("composeApp/src/commonMain/kotlin/com/nuvio/app/features/player")
A=Path("composeApp/src/androidMain/kotlin/com/nuvio/app/features/player")
def edit(path, old, new, count=1):
    p=root/path
    s=p.read_text()
    n=s.count(old)
    if n!=count: raise SystemExit(f"{p}: expected {count} anchor(s), found {n}: {old[:90]}")
    p.write_text(s.replace(old,new))
def add(path, content):
    p=root/path
    if p.exists(): raise SystemExit(f"Refusing overwrite: {p}")
    p.parent.mkdir(parents=True,exist_ok=True)
    p.write_text(content.lstrip("\n"))

edit(Path("gradle.properties"),"nuvio.app.versionName=1.31","nuvio.app.versionName=1.32")
edit(Path("iosApp/Configuration/Version.xcconfig"),"CURRENT_PROJECT_VERSION=310","CURRENT_PROJECT_VERSION=320")
edit(Path("iosApp/Configuration/Version.xcconfig"),"MARKETING_VERSION=1.31","MARKETING_VERSION=1.32")
# Default only: saved explicit user choices still win.
p=C/"PlayerSettingsRepository.kt"
edit(p,"AndroidPlaybackEngine.ExoPlayer","AndroidPlaybackEngine.Auto",4) if False else None
edit(p,"val androidPlaybackEngine: AndroidPlaybackEngine = AndroidPlaybackEngine.ExoPlayer","val androidPlaybackEngine: AndroidPlaybackEngine = AndroidPlaybackEngine.Auto")
edit(p,"private var androidPlaybackEngine = AndroidPlaybackEngine.ExoPlayer","private var androidPlaybackEngine = AndroidPlaybackEngine.Auto")
edit(p,"        androidPlaybackEngine = AndroidPlaybackEngine.ExoPlayer","        androidPlaybackEngine = AndroidPlaybackEngine.Auto")
edit(p,"            ?: AndroidPlaybackEngine.ExoPlayer\n        autoSwitchPlaybackEngineOnError","            ?: AndroidPlaybackEngine.Auto\n        autoSwitchPlaybackEngineOnError")
edit(p,"val androidLibmpvVideoOutput: AndroidLibmpvVideoOutput = AndroidLibmpvVideoOutput.GpuNext","val androidLibmpvVideoOutput: AndroidLibmpvVideoOutput = AndroidLibmpvVideoOutput.Cinema")
edit(p,"private var androidLibmpvVideoOutput = AndroidLibmpvVideoOutput.GpuNext","private var androidLibmpvVideoOutput = AndroidLibmpvVideoOutput.Cinema")
edit(p,"        androidLibmpvVideoOutput = AndroidLibmpvVideoOutput.GpuNext","        androidLibmpvVideoOutput = AndroidLibmpvVideoOutput.Cinema")
edit(p,"            ?: AndroidLibmpvVideoOutput.GpuNext\n        androidLibmpvHardwareDecodingEnabled","            ?: AndroidLibmpvVideoOutput.Cinema\n        androidLibmpvHardwareDecodingEnabled")
edit(C/"AutoPlaybackEngineResolver.kt","    return AndroidPlaybackEngine.ExoPlayer\n}\n\ninternal fun isAnimeContent","    // Normal SDR now actually uses the cinematic rendering pipeline.\n    return AndroidPlaybackEngine.Libmpv\n}\n\ninternal fun isAnimeContent")
edit(C/"PlayerModels.kt",'Auto("Auto"),\n    ExoPlayer("Nuvio (ExoPlayer)")','Auto("Fusion Auto"),\n    ExoPlayer("Nuvio (ExoPlayer)")')
edit(C/"PlayerModels.kt",'label = "Cinema Vision (GPU next)"','label = "Cinema Vision Pro (GPU next)"')
# Player studio contract. Unsupported engines return an explicit result, never fake effects.
edit(C/"PlayerEngine.kt","    suspend fun getMediaInfo(): PlayerMediaInfo = PlayerMediaInfo()","""    suspend fun getMediaInfo(): PlayerMediaInfo = PlayerMediaInfo()
    val supportsFusionStudio: Boolean get() = false
    suspend fun applyFusionPicture(picture: FusionPicture): String = "This renderer does not support Cinema Studio."
    suspend fun applyFusionSound(sound: FusionSound): String = "This audio pipeline does not support Cinema Sound."
    suspend fun fusionDiagnostics(): FusionDiagnostics = FusionDiagnostics(engine = playbackEngine?.label ?: "Unknown")""")
add(C/"FusionStudio.kt",'''
package com.nuvio.app.features.player

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.delay

data class FusionPicture(
    val brightness: Int = 0, val contrast: Int = 8, val saturation: Int = 18,
    val gamma: Int = 0, val neural: Boolean = false,
) {
    companion object {
        val Original = FusionPicture(contrast = 0, saturation = 0)
        val Cinema = FusionPicture()
        val Vivid = FusionPicture(contrast = 12, saturation = 28, gamma = 2)
        val Night = FusionPicture(brightness = 3, contrast = 3, saturation = 8, gamma = 9)
    }
}
enum class FusionSound(val title: String) {
    Original("Original"), Cinema("Cinema EQ"), Dialogue("Dialogue"), Headphones("Headphone crossfeed")
}
data class FusionDiagnostics(
    val engine: String = "Unknown", val renderer: String = "Unavailable",
    val hardwareDecoder: String = "Unavailable", val decodedSize: String = "Unavailable",
    val sourceFps: String = "Unavailable", val dropped: String = "Unavailable",
    val cacheSeconds: String = "Unavailable", val bandwidth: String = "Unavailable",
    val processingTier: String = "Unavailable", val neuralState: String = "Unavailable",
)

@Composable
internal fun FusionStudio(
    controller: PlayerEngineController?, snapshot: PlayerPlaybackSnapshot,
    picture: FusionPicture, sound: FusionSound,
    onPicture: (FusionPicture) -> Unit, onSound: (FusionSound) -> Unit,
    pictureStatus: String, soundStatus: String,
    onCinemaEngine: () -> Unit, onAnime: (() -> Unit)?, onDismiss: () -> Unit,
) {
    var stats by remember(controller) { mutableStateOf(FusionDiagnostics()) }
    var compare by remember { mutableStateOf(false) }
    LaunchedEffect(controller) {
        while (true) {
            stats = try { controller?.fusionDiagnostics() ?: FusionDiagnostics() }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: Exception) { FusionDiagnostics(engine = "Unavailable") }
            delay(1000)
        }
    }
    Dialog(onDismissRequest = onDismiss) {
        Surface(shape = MaterialTheme.shapes.extraLarge, tonalElevation = 6.dp) {
            Column(Modifier.widthIn(max = 540.dp).heightIn(max = 620.dp).padding(18.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Column(Modifier.weight(1f)) {
                        Text("FUSION / 1.32", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                        Text("Cinema Studio", style = MaterialTheme.typography.headlineSmall)
                    }
                    TextButton(onClick = onDismiss) { Text("Close") }
                }
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    Text(stats.engine + "  |  " + stats.renderer, style = MaterialTheme.typography.titleMedium)
                    if (controller?.supportsFusionStudio != true) {
                        Text("This engine is not running the Cinema renderer. Switch to libmpv to adjust the live picture and sound.")
                        Button(onClick = onCinemaEngine, modifier = Modifier.fillMaxWidth()) { Text("Activate Cinema engine") }
                    } else {
                        Text("Live picture", style = MaterialTheme.typography.titleMedium)
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            listOf("Original" to FusionPicture.Original, "Cinema" to FusionPicture.Cinema,
                                "Vivid" to FusionPicture.Vivid, "Night" to FusionPicture.Night).forEach { (name, value) ->
                                FilterChip(selected = picture == value, onClick = { compare = false; onPicture(value) }, label = { Text(name) })
                            }
                        }
                        // A/B leaves the chosen controls intact and temporarily sends a neutral picture.
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Compare original colors")
                            Switch(checked = compare, onCheckedChange = {
                                compare = it
                                onPicture(if (it) FusionPicture.Original else picture)
                            })
                        }
                        FusionSlider("Brightness", picture.brightness, { compare = false; onPicture(picture.copy(brightness = it)) })
                        FusionSlider("Contrast", picture.contrast, { compare = false; onPicture(picture.copy(contrast = it)) })
                        FusionSlider("Vibrance", picture.saturation, { compare = false; onPicture(picture.copy(saturation = it)) })
                        FusionSlider("Gamma", picture.gamma, { compare = false; onPicture(picture.copy(gamma = it)) })
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Column(Modifier.weight(1f)) {
                                Text("Neural super-resolution")
                                Text("FSRCNNX · suitable lower-resolution sources only", style = MaterialTheme.typography.bodySmall)
                            }
                            Switch(checked = picture.neural, onCheckedChange = { compare = false; onPicture(picture.copy(neural = it)) })
                        }
                        Text(pictureStatus, style = MaterialTheme.typography.bodySmall)
                        HorizontalDivider()
                        Text("Cinema Sound", style = MaterialTheme.typography.titleMedium)
                        FusionSound.entries.forEach { mode ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(mode.title)
                                RadioButton(selected = sound == mode, onClick = { onSound(mode) })
                            }
                        }
                        Text(soundStatus, style = MaterialTheme.typography.bodySmall)
                    }
                    if (onAnime != null) TextButton(onClick = onAnime) { Text("Anime enhancement settings") }
                    HorizontalDivider()
                    Text("Live playback diagnostics", style = MaterialTheme.typography.titleMedium)
                    listOf("Video" to stats.decodedSize, "Source FPS" to stats.sourceFps,
                        "Hardware decoder" to stats.hardwareDecoder, "Dropped frames" to stats.dropped,
                        "Cache ahead" to stats.cacheSeconds, "Network" to stats.bandwidth,
                        "Render tier" to stats.processingTier, "Neural shader" to stats.neuralState,
                        "Player" to (if (snapshot.isLoading) "Buffering" else if (snapshot.isPlaying) "Playing" else "Paused")
                    ).forEach { (label, value) ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(label, style = MaterialTheme.typography.bodyMedium)
                            Text(value, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                        }
                    }
                    Text("Display enhancements are not native 4K or licensed spatial audio.", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@Composable private fun FusionSlider(label: String, value: Int, onChange: (Int) -> Unit) {
    Text("$label: $value", style = MaterialTheme.typography.labelLarge)
    Slider(value = value.toFloat(), onValueChange = { onChange(it.toInt()) }, valueRange = -30f..40f)
}
''')
# Make comparison preserve selected preset: UI applies a separate temporary override.
p=C/"FusionStudio.kt"
edit(p,"    onPicture: (FusionPicture) -> Unit, onSound: (FusionSound) -> Unit,","    onPicture: (FusionPicture) -> Unit, onCompare: (Boolean) -> Unit, onSound: (FusionSound) -> Unit,")
edit(p,"                                onPicture(if (it) FusionPicture.Original else picture)","                                onCompare(it)")
edit(p,"    var compare by remember { mutableStateOf(false) }\n    LaunchedEffect(controller)","    var compare by remember { mutableStateOf(false) }\n    DisposableEffect(Unit) { onDispose { onCompare(false) } }\n    LaunchedEffect(controller)")
# Persist preferences for the active playback session and keep them across engine failover.
edit(C/"PlayerScreenRuntimeState.kt","    var showVideoSettingsModal by mutableStateOf(false)","""    var showVideoSettingsModal by mutableStateOf(false)
    var showFusionStudio by mutableStateOf(false)
    var fusionPicture by mutableStateOf(FusionPicture.Cinema)
    var fusionSound by mutableStateOf(FusionSound.Original)
    var fusionCompare by mutableStateOf(false)""")
edit(C/"PlayerScreenRuntimeState.kt","            showVideoSettingsModal ||","            showVideoSettingsModal || showFusionStudio ||")
edit(C/"PlayerScreenRuntimeGestureActions.kt","    showVideoSettingsModal = false","    showVideoSettingsModal = false\n    showFusionStudio = false\n    fusionCompare = false")
edit(C/"PlayerScreenRuntimePlaybackActions.kt","internal fun PlayerScreenRuntime.switchPlaybackEngine() {\n    val target = playerController?.playbackEngine?.switchTarget ?: return","""internal fun PlayerScreenRuntime.switchPlaybackEngine() {
    val target = playerController?.playbackEngine?.switchTarget ?: return
    switchPlaybackEngineTo(target)
}
internal fun PlayerScreenRuntime.switchPlaybackEngineTo(target: AndroidPlaybackEngine) {
    if (playerController?.playbackEngine == target) return""")
p=C/"PlayerScreenRuntimeUi.kt"
edit(p,"        RenderPlayerControls(isEpisode = isEpisode)","""        // Keep existing controls, but expose the new studio for ordinary Android movies too.
        val fusionController = playerController
        val currentPicture = if (fusionCompare) FusionPicture.Original else fusionPicture
        var pictureStatus = androidx.compose.runtime.remember(fusionController) { mutableStateOf("Waiting for renderer") }
        var soundStatus = androidx.compose.runtime.remember(fusionController) { mutableStateOf("Original audio") }
        LaunchedEffect(fusionController, currentPicture) {
            if (fusionController?.supportsFusionStudio == true) {
                kotlinx.coroutines.delay(70)
                pictureStatus.value = try { fusionController.applyFusionPicture(currentPicture) }
                catch (e: kotlinx.coroutines.CancellationException) { throw e }
                catch (_: Exception) { "Renderer no longer available" }
            }
        }
        LaunchedEffect(fusionController, fusionSound) {
            if (fusionController?.supportsFusionStudio == true)
                soundStatus.value = try { fusionController.applyFusionSound(fusionSound) }
                catch (e: kotlinx.coroutines.CancellationException) { throw e }
                catch (_: Exception) { "Audio pipeline no longer available" }
        }
        RenderPlayerControls(isEpisode = isEpisode)
        if (!isIos && !isInPip && controlsVisible && !playerControlsLocked && !isAnyOverlayVisible) {
            androidx.compose.material3.FilledTonalButton(
                onClick = { showFusionStudio = true; controlsActivityTick += 1 },
                modifier = Modifier.align(Alignment.CenterEnd).padding(end = horizontalSafePadding + 18.dp),
            ) { androidx.compose.material3.Text("Cinema Studio") }
        }
        if (showFusionStudio && !isInPip && !isIos) {
            FusionStudio(
                controller = fusionController, snapshot = playbackSnapshot,
                picture = fusionPicture, sound = fusionSound,
                onPicture = { fusionCompare = false; fusionPicture = it },
                onCompare = { fusionCompare = it },
                onSound = { if (it != FusionSound.Original) setNightMode(NightMode.OFF); fusionSound = it },
                pictureStatus = pictureStatus.value, soundStatus = soundStatus.value,
                onCinemaEngine = {
                    PlayerSettingsRepository.setAndroidLibmpvVideoOutput(AndroidLibmpvVideoOutput.Cinema)
                    switchPlaybackEngineTo(AndroidPlaybackEngine.Libmpv)
                },
                onAnime = if (isAnimePlayback) { { showFusionStudio = false; showVideoSettingsModal = true } } else null,
                onDismiss = { fusionCompare = false; showFusionStudio = false },
            )
        }""")
edit(p,"""            onVideoSettingsClick = if (isIos || isAnimePlayback) {
                {
                    showVideoSettingsModal = true
                    controlsVisible = true
                }
            } else {
                null
            },""","""            onVideoSettingsClick = {
                if (isIos) showVideoSettingsModal = true else showFusionStudio = true
                controlsVisible = true
            },""")
# Actual decoder-side property changes with rejection status and filter-labelled teardown.
p=A/"PlayerEngine.android.kt"
edit(p,'                "saturation" to "8", "contrast" to "4",','                "saturation" to "18", "contrast" to "8",')
edit(p,"    @Volatile private var activeAnimeShaderPaths: List<String> = emptyList()","""    @Volatile private var activeAnimeShaderPaths: List<String> = emptyList()
    private var fusionNeuralRequested = false
    private var fusionShaderFile: String? = null
    private var fusionShaderStatus = "Off"
    private var fusionAudioApplied = false

    private fun updateFusionShadersNow() {
        val neural = fusionNeuralRequested && appliedCinemaTier >= 2
        val path = if (neural) runCatching {
            fusionShaderFile ?: File(context.filesDir, "fusion-shaders/FSRCNNX.glsl").let { file ->
                file.parentFile?.mkdirs()
                context.assets.open("fusion/FSRCNNX.glsl").use { input ->
                    file.outputStream().use { output -> input.copyTo(output) }
                }
                file.absolutePath.also { fusionShaderFile = it }
            }
        }.getOrNull() else null
        val selected = if (path != null) listOf(path) else activeAnimeShaderPaths
        mpv.setPropertyString("glsl-shaders", selected.joinToString(":"))
        val activeShaders = mpv.getPropertyString("glsl-shaders").orEmpty()
        fusionShaderStatus = when {
            path != null && !activeShaders.contains(path) -> "Shader request not confirmed"
            !fusionNeuralRequested -> "Off"
            !neural -> "Suspended by governor"
            path == null -> "Shader asset unavailable"
            else -> "FSRCNNX loaded; shader decides when scaling is useful"
        }
    }""")
edit(p,'        executeMpv { mpv.setPropertyString("glsl-shaders", paths.joinToString(":")) }','        executeMpv { updateFusionShadersNow() }')
edit(p,'            appliedCinemaTier = decision.tier\n        }','            appliedCinemaTier = decision.tier\n            updateFusionShadersNow()\n        }')
# Make native cache and render telemetry visible from the live engine, not guessed from filename.
edit(p,"            override suspend fun getMediaInfo(): PlayerMediaInfo = mediaInfo()","""            override suspend fun getMediaInfo(): PlayerMediaInfo = mediaInfo()
            override val supportsFusionStudio = true

            override suspend fun applyFusionPicture(picture: FusionPicture): String = withContext(mpvDispatcher) {
                if (released.get()) return@withContext "Renderer released"
                val failed = mutableListOf<String>()
                for ((key, value) in mapOf("brightness" to picture.brightness, "contrast" to picture.contrast,
                    "saturation" to picture.saturation, "gamma" to picture.gamma)) {
                    val target = value.coerceIn(-30, 40)
                    mpv.setPropertyString(key, target.toString())
                    if (mpv.getPropertyInt(key) != target) failed.add(key)
                }
                fusionNeuralRequested = picture.neural
                updateFusionShadersNow()
                if (failed.isEmpty()) "Picture controls accepted by renderer. " + fusionShaderStatus
                else "Renderer rejected: " + failed.joinToString(", ")
            }

            override suspend fun applyFusionSound(sound: FusionSound): String = withContext(mpvDispatcher) {
                if (released.get()) return@withContext "Renderer released"
                if (fusionAudioApplied) {
                    mpv.command("af", "remove", "@fusion_sound")
                    fusionAudioApplied = false
                }
                val chain = when (sound) {
                    FusionSound.Original -> null
                    FusionSound.Cinema -> "bass=g=3:f=100,treble=g=2:f=6000,alimiter=limit=0.92:level=0"
                    FusionSound.Dialogue -> "equalizer=f=1800:t=q:w=1:g=3,acompressor=threshold=0.1:ratio=3:attack=15:release=250,alimiter=limit=0.92:level=0"
                    FusionSound.Headphones -> "aformat=channel_layouts=stereo,crossfeed=strength=0.25:range=0.4,alimiter=limit=0.92:level=0"
                }
                if (chain == null) return@withContext "Original audio"
                runCatching {
                    mpv.command("af", "add", "@fusion_sound:lavfi=[$chain]")
                    fusionAudioApplied = true
                    val filters = mpv.getPropertyString("af").orEmpty()
                    if (filters.contains("fusion_sound")) "Filter installed: " + sound.title
                    else "Filter requested; native acceptance could not be confirmed"
                }.getOrElse { "Audio filter unavailable: " + (it.message ?: "native error") }
            }

            override suspend fun fusionDiagnostics(): FusionDiagnostics = withContext(mpvDispatcher) {
                if (released.get()) return@withContext FusionDiagnostics(engine = "libmpv (released)")
                runCatching {
                    val w = mpv.getPropertyInt("video-params/w")
                    val h = mpv.getPropertyInt("video-params/h")
                    val bytes = mpv.getPropertyInt("cache-speed")
                    FusionDiagnostics(
                        engine = "libmpv", renderer = mpv.getPropertyString("current-vo") ?: videoOutput.mpvValue,
                        hardwareDecoder = mpv.getPropertyString("hwdec-current") ?: "Software / unknown",
                        decodedSize = if (w != null && h != null) "$w × $h" else "Unavailable",
                        sourceFps = mpv.getPropertyString("container-fps") ?: "Unavailable",
                        dropped = mpv.getPropertyInt("frame-drop-count")?.toString() ?: "Unavailable",
                        cacheSeconds = mpv.getPropertyDouble("demuxer-cache-duration")?.let { "%.1f s".format(it) } ?: "Unavailable",
                        bandwidth = bytes?.let { "%.1f Mbps".format(it * 8.0 / 1000000) } ?: "Unavailable",
                        processingTier = when (appliedCinemaTier) { 2 -> "High"; 1 -> "Balanced"; 0 -> "Performance"; else -> "Not sampled" },
                        neuralState = fusionShaderStatus,
                    )
                }.getOrDefault(FusionDiagnostics(engine = "libmpv"))
            }""")
# More headroom for high bitrate sources while keeping explicit custom/low-memory modes unchanged.
edit(A/"PlaybackBuffering.android.kt","""        else -> builder
            .setBackBuffer(10_000, true)
            .setBufferDurationsMs(
                DefaultLoadControl.DEFAULT_MIN_BUFFER_MS,
                50_000,
                PlaybackStartupPolicy.startBufferMs,
                PlaybackStartupPolicy.networkRebufferMs,
            )""","""        else -> builder
            .setBackBuffer(5_000, true)
            .setBufferDurationsMs(
                25_000,
                75_000,
                PlaybackStartupPolicy.startBufferMs,
                PlaybackStartupPolicy.networkRebufferMs,
            )
            .setTargetBufferBytes(minOf(96 * MB, heapLimitBytes).toInt())
            .setPrioritizeTimeOverSizeThresholds(false)""")
edit(C/"PlaybackStartupPolicy.kt","const val startBufferMs = 1_500","const val startBufferMs = 900")
# MPV read-ahead is time + memory bounded, not an unbounded cache.
edit(A/"PlayerEngine.android.kt",'        mpv.setOptionString("cache-pause-wait", "1").logIfMpvError("cache-pause-wait")','''        mpv.setOptionString("cache-pause-wait", "1").logIfMpvError("cache-pause-wait")
        mpv.setOptionString("demuxer-readahead-secs", "45").logIfMpvError("demuxer-readahead-secs")
        mpv.setOptionString("cache-secs", "45").logIfMpvError("cache-secs")''')
add(Path("docs/fusion32/STATUS.md"),'''
# Nuvio Fusion 1.32
Real source changes: default Auto prefers libmpv for normal SDR; native HDR and anime effects routing retained. Cinema Studio accessible from player tool icon on Android; immediate picture properties with A/B comparison; optional FSRCNNX GPU shader with render-tier gating; labelled audio EQ, compression and headphone crossfeed; live native diagnostics. Existing explicit engine settings preserved. Adaptive cache and 900 ms startup threshold on Media3 defaults. No external transcoding.

Not a replacement for the shared libmpv native binary; standalone FFmpeg build retained. Universal Dolby Vision, licensed Atmos/DTS:X, real-time transcoding, parallel progressive streaming and persistent batch redesign remain unverified or unimplemented. No claim of zero buffering or smooth playback on all hardware. Source, native build and signed APK assembly are separate from on-device feature acceptance. FSRCNNX upstream release 1.1 is optional and must retain its license; its shader activation depends on renderer support and source/display ratio. Audio settings and picture controls are session-scoped. No full UI redesign.
''')
edit(A/"PlayerEngine.android.kt", "if (videoOutput == AndroidLibmpvVideoOutput.Cinema && appliedCinemaTier != decision.tier)", "if ((videoOutput == AndroidLibmpvVideoOutput.Cinema || fusionNeuralRequested && videoOutput == AndroidLibmpvVideoOutput.GpuNext) && appliedCinemaTier != decision.tier)")
edit(A/"PlayerEngine.android.kt", 'val decision = cinemaPolicy.sample(mpv.getPropertyInt("frame-drop-count")?.toLong(), playing, buffering, thermal)', '''val renderDrops = mpv.getPropertyInt("frame-drop-count")
        val decoderDrops = mpv.getPropertyInt("decoder-frame-drop-count")
        val totalDrops = if (renderDrops == null && decoderDrops == null) null else (renderDrops ?: 0).toLong() + (decoderDrops ?: 0)
        val decision = cinemaPolicy.sample(totalDrops, playing, buffering, thermal)''')
print("Fusion 1.32 overlay applied")
