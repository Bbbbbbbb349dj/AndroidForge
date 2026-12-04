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
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class FusionPicture(
    val brightness: Int = 0, val contrast: Int = 8, val saturation: Int = 18,
    val shadows: Int = 0, val highlights: Int = 0, val temperature: Int = 0,
    val gamma: Int = 0, val neural: Boolean = false, val sdrCorrection: Boolean = false, @kotlinx.serialization.Transient val splitComparison: Boolean = false,
) {
    companion object {
        val Natural = FusionPicture(contrast = 4, saturation = 4)
        val Theater = FusionPicture(contrast = 16, saturation = 9, shadows = -5, temperature = 5)
        val CinemaOled = FusionPicture(contrast = 19, saturation = 12, shadows = -9, highlights = -5)
        val UltraVivid = FusionPicture(contrast = 32, saturation = 36, shadows = 6)
        val AnimeUltra = FusionPicture(contrast = 13, saturation = 17, neural = true)
        val Original = FusionPicture(contrast = 0, saturation = 0)
        val Cinema = FusionPicture(contrast = 18, saturation = 24, gamma = -2)
        val Vivid = FusionPicture(contrast = 30, saturation = 40, gamma = -4)
        val Night = FusionPicture(brightness = 3, contrast = 3, saturation = 8, gamma = 9)
    }
}
@Serializable
enum class FusionSound(val title: String) {
    Original("Original"), Cinema("Cinema EQ"), Dialogue("Dialogue"), Headphones("Headphone crossfeed")
}
@Serializable
internal data class CinemaStudioPreferences(
    val picture: FusionPicture = FusionPicture.Cinema,
    val sound: FusionSound = FusionSound.Original,
    val bypass: Boolean = false,
) {
    fun save() = PlayerSettingsStorage.saveCinemaSettings(Json.encodeToString(serializer(), this))

    companion object {
        fun load(): CinemaStudioPreferences = PlayerSettingsStorage.loadCinemaSettings()?.let {
            runCatching { Json.decodeFromString(serializer(), it) }.getOrNull()
        } ?: CinemaStudioPreferences()
    }
}

data class FusionDiagnostics(
    val engine: String = "Unknown", val renderer: String = "Unavailable",
    val hardwareDecoder: String = "Unavailable", val decodedSize: String = "Unavailable",
    val sourceFps: String = "Unavailable", val dropped: String = "Unavailable",
    val cacheSeconds: String = "Unavailable", val bandwidth: String = "Unavailable",
    val processingTier: String = "Unavailable", val neuralState: String = "Unavailable",
    val sourceColor: String = "Unavailable", val outputColor: String = "Unavailable",
)

@Composable
internal fun FusionStudio(
    controller: PlayerEngineController?, snapshot: PlayerPlaybackSnapshot,
    picture: FusionPicture, sound: FusionSound, comparisonEnabled: Boolean, bypass: Boolean,
    onBypass: (Boolean) -> Unit, onPicture: (FusionPicture) -> Unit, onCompare: (Boolean) -> Unit, onSound: (FusionSound) -> Unit,
    pictureStatus: String, soundStatus: String,
    onCinemaEngine: () -> Unit, onAnime: (() -> Unit)?, onDismiss: () -> Unit,
) {
    var stats by remember(controller) { mutableStateOf(FusionDiagnostics()) }
    var compare by remember(comparisonEnabled) { mutableStateOf(comparisonEnabled) }
    LaunchedEffect(controller) {
        while (true) {
            stats = try { controller?.fusionDiagnostics() ?: FusionDiagnostics() }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: Exception) { FusionDiagnostics(engine = "Unavailable") }
            delay(1000)
        }
    }
    Dialog(onDismissRequest = onDismiss) {
        DisableFusionStudioWindowDim()
        Surface(shape = MaterialTheme.shapes.extraLarge, tonalElevation = 6.dp) {
            Column(Modifier.widthIn(max = 540.dp).heightIn(max = 620.dp).padding(18.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Column(Modifier.weight(1f)) {
                        Text("FUSION / 1.35", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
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
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Bypass Cinema grade")
                            Switch(checked = bypass, onCheckedChange = onBypass)
                        }
                        Text("Live picture", style = MaterialTheme.typography.titleMedium)
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            listOf("Original" to FusionPicture.Original, "Cinema" to FusionPicture.Cinema,
                                "Cinema OLED" to FusionPicture.CinemaOled, "Theater" to FusionPicture.Theater,
                                "Vivid" to FusionPicture.Vivid, "Ultra Vivid" to FusionPicture.UltraVivid,
                                "Natural" to FusionPicture.Natural, "Night" to FusionPicture.Night,
                                "Anime Ultra" to FusionPicture.AnimeUltra).forEach { (name, value) ->
                                FilterChip(selected = picture == value, onClick = { compare = false; onPicture(value) }, label = { Text(name) })
                            }
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Split grade · left ungraded / right enhanced")
                            Switch(checked = compare, onCheckedChange = {
                                compare = it
                                onCompare(it)
                            })
                        }
                        Text("Digital brightness: " + (100 + picture.brightness * 2) + "%", style = MaterialTheme.typography.labelLarge)
                        Slider(value = picture.brightness.toFloat().coerceIn(-50f, 100f),
                            onValueChange = { compare = false; onPicture(picture.copy(brightness = it.toInt())) },
                            valueRange = -50f..100f)
                        Text("Above 100% is software picture enhancement, not additional panel brightness.", style = MaterialTheme.typography.bodySmall)
                        FusionSlider("Contrast", picture.contrast, { compare = false; onPicture(picture.copy(contrast = it)) })
                        FusionSlider("Saturation", picture.saturation, { compare = false; onPicture(picture.copy(saturation = it)) })
                        FusionSlider("Gamma", picture.gamma, { compare = false; onPicture(picture.copy(gamma = it)) })
                        FusionSlider("Shadow detail · GPU", picture.shadows, { onPicture(picture.copy(shadows = it)) })
                        FusionSlider("Highlights · GPU", picture.highlights, { onPicture(picture.copy(highlights = it)) })
                        FusionSlider("Temperature · GPU", picture.temperature, { onPicture(picture.copy(temperature = it)) })
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Column(Modifier.weight(1f)) {
                                Text("Neural super-resolution")
                                Text("FSRCNNX · suitable lower-resolution sources only", style = MaterialTheme.typography.bodySmall)
                            }
                            Switch(checked = picture.neural, onCheckedChange = { compare = false; onPicture(picture.copy(neural = it)) })
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Column(Modifier.weight(1f)) {
                                Text("Washed-out color correction")
                                Text("Convert to BT.709 / sRGB output. Try if HDR looks grey or faded.", style = MaterialTheme.typography.bodySmall)
                            }
                            Switch(checked = picture.sdrCorrection, onCheckedChange = {
                                compare = false
                                onPicture(picture.copy(sdrCorrection = it))
                            })
                        }
                        Text("Close the panel to see both halves of the same frame. Turn split preview off in Studio to return to normal viewing.", style = MaterialTheme.typography.bodySmall)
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
                        "Input color" to stats.sourceColor, "Output color" to stats.outputColor,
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
