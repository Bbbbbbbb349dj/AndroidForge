#!/usr/bin/env python3
"""Targeted 1.34 follow-up for reported washed colors, floating button and instability."""
from pathlib import Path
C=Path("composeApp/src/commonMain/kotlin/com/nuvio/app/features/player")
A=Path("composeApp/src/androidMain/kotlin/com/nuvio/app/features/player")
def edit(p,a,b,n=1):
    s=p.read_text()
    if s.count(a)!=n: raise SystemExit(f"{p}: expected {n}, got {s.count(a)}: {a[:110]}")
    p.write_text(s.replace(a,b))

edit(Path("gradle.properties"),"nuvio.app.versionName=1.33","nuvio.app.versionName=1.34")
edit(Path("iosApp/Configuration/Version.xcconfig"),"CURRENT_PROJECT_VERSION=330","CURRENT_PROJECT_VERSION=340")
edit(Path("iosApp/Configuration/Version.xcconfig"),"MARKETING_VERSION=1.33","MARKETING_VERSION=1.34")
p=C/"PlayerScreenRuntimeUi.kt"
edit(p,'''        if (!isIos && !isInPip && controlsVisible && !playerControlsLocked && !isAnyOverlayVisible) {
            androidx.compose.material3.FilledTonalButton(
                onClick = { showFusionStudio = true; controlsActivityTick += 1 },
                modifier = Modifier.align(Alignment.CenterEnd).padding(end = horizontalSafePadding + 18.dp),
            ) { androidx.compose.material3.Text("Cinema Studio") }
        }
''',"")
# Do not send GPU/audio commands during engine creation, source replacement or first-frame startup.
edit(p,"""        LaunchedEffect(fusionController, currentPicture) {
            if (fusionController?.supportsFusionStudio == true) {""","""        val studioReady = !playbackSnapshot.isOpening && playbackSnapshot.videoWidth > 0 && playbackSnapshot.videoHeight > 0
        LaunchedEffect(fusionController, activeSourceUrl, studioReady, currentPicture) {
            if (studioReady && fusionController?.supportsFusionStudio == true) {""")
edit(p,"""        LaunchedEffect(fusionController, fusionSound) {
            if (fusionController?.supportsFusionStudio == true)""","""        LaunchedEffect(fusionController, activeSourceUrl, studioReady, fusionSound) {
            if (studioReady && fusionController?.supportsFusionStudio == true)""")
# Use existing customizable action map, not an overlay button. Respect explicit Hidden.
p=C/"PlayerControlActions.kt"
edit(p,'''            PlayerToolbarButton.VIDEO_SETTINGS to PlayerControlAction(
                stringResource(Res.string.player_action_video_settings), it,
                icon = Icons.Rounded.Build,
            )''','''            PlayerToolbarButton.VIDEO_SETTINGS to PlayerControlAction(
                if (com.nuvio.app.isIos) stringResource(Res.string.player_action_video_settings) else "Cinema",
                it, icon = Icons.Rounded.Build,
            )''')
edit(p,'''    val primaryActions = layout.visibleButtons.mapNotNull { availableActions[it] }
    val overflowActions = layout.overflowButtons.mapNotNull { availableActions[it] } + additionalOverflowActions''','''    val cinema = PlayerToolbarButton.VIDEO_SETTINGS
    val promoteCinema = !com.nuvio.app.isIos && cinema !in layout.hiddenButtons && availableActions.containsKey(cinema)
    val primaryButtons = if (promoteCinema) listOf(cinema) + layout.visibleButtons.filterNot { it == cinema } else layout.visibleButtons
    val primaryActions = primaryButtons.mapNotNull { availableActions[it] }
    val overflowActions = layout.overflowButtons.filterNot { promoteCinema && it == cinema }
        .mapNotNull { availableActions[it] } + additionalOverflowActions''')
p=C/"PlayerControls.kt"
edit(p,'''                    onLockToggle = onLockToggle,
                    onVideoSettingsClick = onVideoSettingsClick,
                    onCastClick = onCastClick,''','''                    onLockToggle = onLockToggle,
                    onVideoSettingsClick = if (com.nuvio.app.isIos) onVideoSettingsClick else null,
                    onCastClick = onCastClick,''')
p=C/"FoldControls.kt"
edit(p,'''        PlayerBottomActionRow(layout.visibleButtons.mapNotNull(actions::get),
            layout.hiddenButtons.mapNotNull(actions::get), onInteraction, extraActions)''','''        val cinema = PlayerToolbarButton.VIDEO_SETTINGS
        val promoteCinema = !com.nuvio.app.isIos && cinema !in layout.hiddenButtons && actions.containsKey(cinema)
        val primary = if (promoteCinema) listOf(cinema) + layout.visibleButtons.filterNot { it == cinema } else layout.visibleButtons
        PlayerBottomActionRow(primary.mapNotNull(actions::get),
            layout.overflowButtons.filterNot { promoteCinema && it == cinema }.mapNotNull(actions::get), onInteraction, extraActions)''')
# Optional explicit SDR output correction instead of merely increasing saturation.
p=C/"FusionStudio.kt"
edit(p,'Text("FUSION / 1.33"','Text("FUSION / 1.34"')
edit(p,"    val gamma: Int = 0, val neural: Boolean = false,","    val gamma: Int = 0, val neural: Boolean = false, val sdrCorrection: Boolean = false,")
edit(p,'    val processingTier: String = "Unavailable", val neuralState: String = "Unavailable",','    val processingTier: String = "Unavailable", val neuralState: String = "Unavailable",\n    val sourceColor: String = "Unavailable", val outputColor: String = "Unavailable",')
edit(p,'                        Text(pictureStatus, style = MaterialTheme.typography.bodySmall)','''                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Column(Modifier.weight(1f)) {
                                Text("Washed-out color correction")
                                Text("Convert to BT.709 / sRGB output. Try if HDR looks grey or faded.", style = MaterialTheme.typography.bodySmall)
                            }
                            Switch(checked = picture.sdrCorrection, onCheckedChange = {
                                compare = false
                                onPicture(picture.copy(sdrCorrection = it))
                            })
                        }
                        Text(pictureStatus, style = MaterialTheme.typography.bodySmall)''')
edit(p,'"Render tier" to stats.processingTier, "Neural shader" to stats.neuralState,','"Render tier" to stats.processingTier, "Neural shader" to stats.neuralState,\n                        "Input color" to stats.sourceColor, "Output color" to stats.outputColor,')
# Avoid native shader reload on every slider tick; keep shader changes on the existing MPV dispatcher.
p=A/"PlayerEngine.android.kt"
edit(p,'    private var fusionAudioApplied = false','    private var fusionAudioApplied = false\n    private var fusionLastShaderRequest: String? = null')
edit(p,'''        mpv.setPropertyString("glsl-shaders", selected.joinToString(":"))
        val activeShaders = mpv.getPropertyString("glsl-shaders").orEmpty()''','''        val request = selected.joinToString(":")
        if (fusionLastShaderRequest != request) {
            mpv.setPropertyString("glsl-shaders", request)
            fusionLastShaderRequest = request
        }
        val activeShaders = mpv.getPropertyString("glsl-shaders").orEmpty()''')
edit(p,'''                if (released.get()) return@withContext "Renderer released"
                val failed = mutableListOf<String>()''','''                if (released.get() || !fileLoaded || !holder.surface.isValid) return@withContext "Renderer not ready"
                val failed = mutableListOf<String>()
                val outputOptions = if (picture.sdrCorrection) mapOf(
                    "target-prim" to "bt.709", "target-trc" to "srgb",
                    "target-peak" to "100", "tone-mapping" to "bt.2390"
                ) else mapOf("target-prim" to "auto", "target-trc" to "auto",
                    "target-peak" to "auto", "tone-mapping" to "auto")
                if (fusionLastColorCorrection != picture.sdrCorrection) {
                    for ((key, value) in outputOptions) {
                        // Native property readback is not a guarantee of downstream display output.
                        runCatching {
                            mpv.setPropertyString(key, value)
                            if (mpv.getPropertyString(key) != value) failed.add(key)
                        }.onFailure { failed.add(key) }
                    }
                    if (failed.isEmpty()) fusionLastColorCorrection = picture.sdrCorrection
                }''')
edit(p,"    private var fusionLastShaderRequest: String? = null","    private var fusionLastShaderRequest: String? = null\n    private var fusionLastColorCorrection: Boolean? = false")
edit(p,'''                if (released.get()) return@withContext "Renderer released"
                if (fusionAudioApplied) {''','''                if (released.get() || !fileLoaded || !holder.surface.isValid) return@withContext "Audio pipeline not ready"
                if (fusionAudioApplied) {''')
edit(p,'                        neuralState = fusionShaderStatus,','''                        neuralState = fusionShaderStatus,
                        sourceColor = listOf("primaries", "gamma", "colorlevels").joinToString(" / ") {
                            mpv.getPropertyString("video-params/$it") ?: "Unknown"
                        },
                        outputColor = listOf("target-prim", "target-trc", "target-peak").joinToString(" / ") {
                            mpv.getPropertyString(it) ?: "Unknown"
                        },''')
# Do not force experimental MPV route on all SDR sources. Native is the compatibility default.
# Cinema remains a direct, intentional choice from the bottom row.
edit(C/"AutoPlaybackEngineResolver.kt","    // Normal SDR now actually uses the cinematic rendering pipeline.\n    return AndroidPlaybackEngine.Libmpv","    // Native compatibility first; Cinema Studio can explicitly activate libmpv.\n    return AndroidPlaybackEngine.ExoPlayer")
print("Fusion 1.34 targeted stability, toolbar and color controls applied")
