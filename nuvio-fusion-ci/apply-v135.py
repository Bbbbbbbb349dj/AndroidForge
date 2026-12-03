#!/usr/bin/env python3
"""Fusion 1.35: separate menu surfaces from video, explicit output-pixel grade and safe local startup."""
from pathlib import Path
C=Path("composeApp/src/commonMain/kotlin/com/nuvio/app/features/player")
A=Path("composeApp/src/androidMain/kotlin/com/nuvio/app/features/player")
def edit(p,a,b,n=1):
    s=p.read_text()
    if s.count(a)!=n: raise SystemExit(f"{p}: expected {n}, got {s.count(a)}: {a[:120]}")
    p.write_text(s.replace(a,b))
def add(p,s):
    if p.exists(): raise SystemExit(f"Refusing overwrite {p}")
    p.parent.mkdir(parents=True,exist_ok=True)
    p.write_text(s.lstrip("\n"))
edit(Path("gradle.properties"),"nuvio.app.versionName=1.34","nuvio.app.versionName=1.35")
edit(Path("iosApp/Configuration/Version.xcconfig"),"CURRENT_PROJECT_VERSION=340","CURRENT_PROJECT_VERSION=350")
edit(Path("iosApp/Configuration/Version.xcconfig"),"MARKETING_VERSION=1.34","MARKETING_VERSION=1.35")
# Menu background is a real surface, NOT a gradient or a tint on the movie.
# Original menu text is explicitly white, so use an opaque dark surface regardless of theme.
p=C/"PlayerOverlayScaffold.kt"
edit(p,"""                modifier = Modifier
                    .fillMaxSize()
                    .padding(contentPadding),
                content = content,""","""                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xFF18181C))
                    .padding(contentPadding),
                content = content,""")
# When a modal is shown, normal player controls must not compete for touch or draw on top.
p=C/"PlayerScreenRuntimeUi.kt"
edit(p,"        visible = (controlsVisible || showParentalGuide) && !playerControlsLocked && !isInPip,","        visible = (controlsVisible || showParentalGuide) && !playerControlsLocked && !isInPip && (!isAnyOverlayVisible || showParentalGuide),")
# Content provider URIs are supported directly by the Media3 Android data source.
# Avoid opening them via libmpv's raw path handler. Per-session file:// engine switching still works.
edit(p,"""                    playbackEngine = playbackEngineOverride ?: resolvedAutoEngine,""","""                    playbackEngine = if (!isIos && activeSourceUrl.startsWith("content:", ignoreCase = true)) {
                        // An Android document-provider URI is not an FFmpeg file path.
                        // Do not hand the URI to a native path-only engine.
                        AndroidPlaybackEngine.ExoPlayer
                    } else playbackEngineOverride ?: resolvedAutoEngine,""")
edit(p,"""                !isLiveTvPlayback &&
                activeTorrentInfoHash == null
        },
        headers = activeSourceHeaders,""","""                !isLiveTvPlayback &&
                activeTorrentInfoHash == null &&
                !activeSourceUrl.startsWith("file:", ignoreCase = true) &&
                !activeSourceUrl.startsWith("content:", ignoreCase = true)
        },
        headers = activeSourceHeaders,""")
p=C/"PlayerScreenRuntimePlaybackActions.kt"
edit(p,"""internal fun PlayerScreenRuntime.switchPlaybackEngineTo(target: AndroidPlaybackEngine) {
    if (playerController?.playbackEngine == target) return""","""internal fun PlayerScreenRuntime.switchPlaybackEngineTo(target: AndroidPlaybackEngine) {
    if (!com.nuvio.app.isIos && activeSourceUrl.startsWith("content:", ignoreCase = true) && target != AndroidPlaybackEngine.ExoPlayer) return
    if (playerController?.playbackEngine == target) return""")
edit(p,"""    if (!playerSettingsUiState.autoSwitchPlaybackEngineOnError) return false
    if (engineFailoverDisarmed) return false""","""    if (!playerSettingsUiState.autoSwitchPlaybackEngineOnError) return false
    if (engineFailoverDisarmed || (!com.nuvio.app.isIos && activeSourceUrl.startsWith("content:", ignoreCase = true))) return false""")
# Studio shows a same-frame comparison that remains visible when the panel closes.
p=C/"FusionStudio.kt"
edit(p,'Text("FUSION / 1.34"','Text("FUSION / 1.35"')
edit(p,"    val gamma: Int = 0, val neural: Boolean = false, val sdrCorrection: Boolean = false,","    val gamma: Int = 0, val neural: Boolean = false, val sdrCorrection: Boolean = false, val splitComparison: Boolean = false,")
edit(p,"val Original = FusionPicture(contrast = 0, saturation = 0)","val Original = FusionPicture(contrast = 0, saturation = 0)")
edit(p,"val Cinema = FusionPicture()","val Cinema = FusionPicture(contrast = 18, saturation = 24, gamma = -2)")
edit(p,"val Vivid = FusionPicture(contrast = 12, saturation = 28, gamma = 2)","val Vivid = FusionPicture(contrast = 30, saturation = 40, gamma = -4)")
edit(p,"    picture: FusionPicture, sound: FusionSound,","    picture: FusionPicture, sound: FusionSound, comparisonEnabled: Boolean, canActivateCinema: Boolean,")
edit(p,"    var compare by remember { mutableStateOf(false) }\n    DisposableEffect(Unit) { onDispose { onCompare(false) } }","    var compare by remember(comparisonEnabled) { mutableStateOf(comparisonEnabled) }")
edit(p,'Text("Compare original colors")','Text("Split preview · left original / right enhanced")')
edit(p,"                                onCompare(it)\n                            })","                                onCompare(it)\n                            })")
edit(p,'                        Text(pictureStatus, style = MaterialTheme.typography.bodySmall)','''                        Text("Close the panel to see both halves of the same frame. Turn split preview off in Studio to return to normal viewing.", style = MaterialTheme.typography.bodySmall)
                        Text(pictureStatus, style = MaterialTheme.typography.bodySmall)''')
p=C/"PlayerScreenRuntimeUi.kt"
edit(p,"        val currentPicture = if (fusionCompare) FusionPicture.Original else fusionPicture","        val currentPicture = fusionPicture.copy(splitComparison = fusionCompare)")
edit(p,"                picture = fusionPicture, sound = fusionSound,","                picture = fusionPicture, sound = fusionSound, comparisonEnabled = fusionCompare,\n                canActivateCinema = !activeSourceUrl.startsWith("content:", ignoreCase = true),")
edit(p,"                onDismiss = { fusionCompare = false; showFusionStudio = false },","                onDismiss = { showFusionStudio = false },")
# Grade the final output, after native color management and before dithering. No overlay
# drawing, no forced changes to artistic intent, no shader reload every slider movement.
add(Path("composeApp/src/androidMain/assets/fusion/FusionGrade.glsl"),r'''
// Nuvio Fusion output-grade shader. Operates on managed SDR output.
// The left half bypasses grading in split mode; a thin divider is drawn by this shader,
// not by Compose, so it is a visible check that the output hook actually executes.
//!PARAM fusion_brightness
//!TYPE float
//!MINIMUM -50
//!MAXIMUM 100
0
//!PARAM fusion_contrast
//!TYPE float
//!MINIMUM -30
//!MAXIMUM 40
18
//!PARAM fusion_saturation
//!TYPE float
//!MINIMUM -30
//!MAXIMUM 40
24
//!PARAM fusion_gamma
//!TYPE float
//!MINIMUM -30
//!MAXIMUM 40
-2
//!PARAM fusion_split
//!TYPE float
//!MINIMUM 0
//!MAXIMUM 1
0
//!HOOK OUTPUT
//!BIND HOOKED
//!DESC Fusion output color grade
vec4 hook() {
    vec4 p = HOOKED_tex(HOOKED_pos);
    if (fusion_split > 0.5) {
        if (abs(HOOKED_pos.x - 0.5) < 1.0 / max(HOOKED_size.x, 1.0))
            return vec4(1.0, 1.0, 1.0, p.a);
        if (HOOKED_pos.x < 0.5) return p;
    }
    vec3 c = clamp(p.rgb, 0.0, 1.0);
    float y = dot(c, vec3(0.2126, 0.7152, 0.0722));
    // Soft S-curve anchors blacks and whites and boosts midtone separation.
    float yc = clamp(y + (fusion_contrast / 40.0) * (y - 0.5) * 4.0 * y * (1.0 - y), 0.0, 1.0);
    float exponent = exp2(-fusion_gamma / 50.0);
    float ye = pow(yc, exponent);
    float gain = exp2(fusion_brightness / 65.0);
    // Rational shoulder: brighten while preserving highlight headroom.
    float outY = (gain * ye) / max(1.0 + (gain - 1.0) * ye, 0.0001);
    vec3 chroma = c - vec3(y);
    float sat = 1.0 + fusion_saturation / 38.0;
    // Scale chroma only as far as the target RGB gamut permits, avoiding clipped channels.
    vec3 d = chroma * sat;
    float mx = max(max(d.r, d.g), d.b);
    float mn = min(min(d.r, d.g), d.b);
    float limit = min(1.0, min((1.0 - outY) / max(mx, 0.0001), outY / max(-mn, 0.0001)));
    return vec4(clamp(vec3(outY) + d * limit, 0.0, 1.0), p.a);
}
''')
p=A/"PlayerEngine.android.kt"
edit(p,'                "saturation" to "18", "contrast" to "8",','                "saturation" to "0", "contrast" to "0",')
edit(p,"    private var fusionLastColorCorrection: Boolean? = false","""    private var fusionLastColorCorrection: Boolean? = false
    private var fusionGradePath: String? = null
    private var fusionGradeRequested = false
    private var fusionLastGradeOptions: String? = null""")
edit(p,"        val selected = if (path != null) listOf(path) else activeAnimeShaderPaths","""        val grade = if (fusionGradeRequested) fusionGradePath else null
        val selected = (if (path != null) listOf(path) else activeAnimeShaderPaths) + listOfNotNull(grade)""")
edit(p,'''                for ((key, value) in mapOf("brightness" to picture.brightness, "contrast" to picture.contrast,
                    "saturation" to picture.saturation, "gamma" to picture.gamma)) {
                    val target = if (key == "brightness") value.coerceIn(-50, 100) else value.coerceIn(-30, 40)
                    mpv.setPropertyString(key, target.toString())
                    if (mpv.getPropertyInt(key) != target) failed.add(key)
                }
                fusionNeuralRequested = picture.neural
                updateFusionShadersNow()
                if (failed.isEmpty()) "Picture controls accepted by renderer. " + fusionShaderStatus
                else "Renderer rejected: " + failed.joinToString(", ")''','''                // Avoid applying the same grade in the native equalizer and custom shader.
                // Only gpu-next supports runtime custom shader parameters.
                val vo = mpv.getPropertyString("current-vo") ?: videoOutput.mpvValue
                val transfer = mpv.getPropertyString("video-params/gamma").orEmpty().lowercase()
                val sdrInput = transfer in setOf("bt.1886", "bt1886", "bt.709", "bt709", "srgb", "gamma1.8", "gamma2.0", "gamma2.2", "gamma2.4", "gamma2.6", "gamma2.8", "bt.470m", "bt.470bg")
                val mayGrade = vo == "gpu-next" && (sdrInput || picture.sdrCorrection && fusionLastColorCorrection == true)
                val nonNeutral = picture.brightness != 0 || picture.contrast != 0 || picture.saturation != 0 || picture.gamma != 0 || picture.splitComparison
                fusionGradeRequested = mayGrade && nonNeutral
                if (fusionGradeRequested && fusionGradePath == null) {
                    fusionGradePath = runCatching {
                        File(context.filesDir, "fusion-shaders/FusionGrade.glsl").let { f ->
                            f.parentFile?.mkdirs()
                            context.assets.open("fusion/FusionGrade.glsl").use { input ->
                                f.outputStream().use { output -> input.copyTo(output) }
                            }
                            f.absolutePath
                        }
                    }.getOrNull()
                }
                if (fusionGradePath == null) fusionGradeRequested = false
                if (fusionGradeRequested) {
                    val opts = listOf(
                        "fusion_brightness" to picture.brightness.coerceIn(-50, 100),
                        "fusion_contrast" to picture.contrast.coerceIn(-30, 40),
                        "fusion_saturation" to picture.saturation.coerceIn(-30, 40),
                        "fusion_gamma" to picture.gamma.coerceIn(-30, 40),
                        "fusion_split" to if (picture.splitComparison) 1 else 0
                    ).joinToString(",") { (name, value) -> "FusionGrade/$name=$value" }
                    if (opts != fusionLastGradeOptions) {
                        val rc = mpv.setPropertyString("glsl-shader-opts", opts)
                        if (rc < 0) {
                            failed.add("shader parameters")
                            fusionGradeRequested = false
                        } else fusionLastGradeOptions = opts
                    }
                }
                for ((key, value) in mapOf("brightness" to picture.brightness, "contrast" to picture.contrast,
                    "saturation" to picture.saturation, "gamma" to picture.gamma)) {
                    val target = if (fusionGradeRequested || !sdrInput && !picture.sdrCorrection) 0
                        else if (key == "brightness") value.coerceIn(-50, 100) else value.coerceIn(-30, 40)
                    mpv.setPropertyString(key, target.toString())
                    if (mpv.getPropertyInt(key) != target) failed.add(key)
                }
                fusionNeuralRequested = picture.neural
                updateFusionShadersNow()
                val gradeRequested = fusionGradeRequested &&
                    fusionGradePath?.let { mpv.getPropertyString("glsl-shaders").orEmpty().contains(it) } == true
                when {
                    failed.isNotEmpty() -> "Renderer rejected: " + failed.joinToString(", ")
                    gradeRequested && picture.splitComparison -> "Output shader requested. A white center divider and two different halves confirm visible execution."
                    gradeRequested -> "Output shader requested. Use split preview to confirm visible execution."
                    nonNeutral && !sdrInput && !picture.sdrCorrection -> "Input transfer unknown or HDR; enable SDR correction before grading. Native color preserved."
                    nonNeutral -> "Native equalizer fallback. Output-stage shader unavailable."
                    else -> "Neutral grade (native color conversion retained)."
                }''')
# Native setter signatures vary; this project's wrapper exposes Unit for some
# property setters. Use the same read-back strategy as the existing source.
edit(p,'''                        val rc = mpv.setPropertyString("glsl-shader-opts", opts)
                        if (rc < 0) {
                            failed.add("shader parameters")
                            fusionGradeRequested = false
                        } else fusionLastGradeOptions = opts''','''                        mpv.setPropertyString("glsl-shader-opts", opts)
                        val current = mpv.getPropertyString("glsl-shader-opts").orEmpty()
                        // The option may be normalized by MPV; do not claim pixel execution.
                        if (!current.contains("fusion_contrast")) {
                            failed.add("shader parameters not confirmed")
                            fusionGradeRequested = false
                        } else fusionLastGradeOptions = opts''')
# Avoid reusing stale option caches on a fresh file load.
edit(p,"        fileLoaded = false\n        cinemaPolicy.reset()","        fileLoaded = false\n        fusionLastGradeOptions = null\n        fusionLastShaderRequest = null\n        fusionGradeRequested = false\n        fusionLastColorCorrection = null\n        cinemaPolicy.reset()")
# Preserve UI source ownership during live native adjustments.
p=C/"PlayerScreenRuntimeUi.kt"
edit(p,"        val studioReady = !playbackSnapshot.isOpening && playbackSnapshot.videoWidth > 0 && playbackSnapshot.videoHeight > 0","        val studioReady = playerControllerSourceUrl == playerSurfaceSourceUrl && playerSurfaceSourceUrl != null && !playbackSnapshot.isOpening && playbackSnapshot.videoWidth > 0 && playbackSnapshot.videoHeight > 0")
add(Path("docs/fusion35/STATUS.md"),'''
# v1.35 feedback fixes
- Opaque menu content surface, hide regular playback controls while menus open. No playback-wide gradient.
- Document-provider content:// playback explicitly uses Media3. Local seek-preview warm-up disabled to reduce concurrent native extraction. This is a targeted mitigation; crash stack trace remains necessary to establish the local-file crash root cause.
- Dedicated GPU-next post-color-management shader, with adjustable brightness, contrast, saturation, gamma and same-frame split preview. Original left half bypasses the grade; visible divider is drawn by the shader. Does not imply native HDR support, AI enhancement or successful pixel rendering merely because native properties were accepted. HDR/unknown transfer bypasses custom grade unless SDR output correction is accepted. Native equalizer fallback if shader is not supported.
- Device playback, shader execution, local URI behavior and crash regression remain unverified until tested on a physical phone.
''')
edit(C/"FusionStudio.kt", 'Button(onClick = onCinemaEngine, modifier = Modifier.fillMaxWidth()) { Text("Activate Cinema engine") }', '''Button(onClick = onCinemaEngine, enabled = canActivateCinema, modifier = Modifier.fillMaxWidth()) { Text("Activate Cinema engine") }
                        if (!canActivateCinema) Text("Document-provider playback uses the native Android engine.", style = MaterialTheme.typography.bodySmall)''')
edit(C/"PlayerScreenRuntimeUi.kt", "                kotlinx.coroutines.delay(70)", "                kotlinx.coroutines.delay(180)")
print("Fusion 1.35 menu, local URI and visible output shader overlay applied")
