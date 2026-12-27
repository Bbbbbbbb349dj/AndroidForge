package com.nuvio.app.features.downloads

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.nuvio.app.features.library.LibraryStorage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString

@Serializable
internal data class MediaCorrection(val title: String, val year: Int? = null, val poster: String = "")
internal object MediaCorrections {
    private val _revision = MutableStateFlow(0L)
    val revision = _revision.asStateFlow()
    fun get(key: String): MediaCorrection? = runCatching { Json.decodeFromString<MediaCorrection>(LibraryStorage.option("media371.$key").orEmpty()) }.getOrNull()
    fun save(key: String, value: MediaCorrection?) {
        LibraryStorage.putOption("media371.$key", value?.let { Json.encodeToString(it) }.orEmpty())
        _revision.update { it + 1 }
    }
}
// Keep corrections profile-specific without touching the stable playback identity.
private fun correctionProfile() = com.nuvio.app.features.profiles.ProfileRepository.activeProfileId
internal fun DownloadItem.correctionKey() = "profile.${correctionProfile()}.managed.$parentMetaType.$parentMetaId"
internal fun LocalVideoFileItem.correctionKey() = "profile.${correctionProfile()}.local.$uri"
internal fun DownloadItem.withMediaCorrection(correction: MediaCorrection? = MediaCorrections.get(correctionKey())): DownloadItem {
    val corrected = correction ?: return this
    return copy(title=corrected.title, poster=corrected.poster.ifBlank { null },
        background=null, episodeThumbnail=null)
}
internal fun LocalVideoFileItem.withMediaCorrection(): LocalVideoFileItem {
    val corrected = MediaCorrections.get(correctionKey()) ?: return this
    return copy(title=corrected.title, year=corrected.year ?: year, posterUrl=corrected.poster.ifBlank { null },
        backgroundUrl=null, episodeThumbnailUrl=null)
}
internal data class MediaCorrectionTarget(val keys: List<String>, val title: String, val year: Int?, val poster: String?)
@Composable
internal fun MediaCorrectionDialog(target: MediaCorrectionTarget, close: () -> Unit, changed: () -> Unit) {
    val existing = remember(target) { MediaCorrections.get(target.keys.first()) }
    var title by remember(target) { mutableStateOf(existing?.title ?: target.title) }
    var year by remember(target) { mutableStateOf((existing?.year ?: target.year)?.toString().orEmpty()) }
    var image by remember(target) { mutableStateOf(existing?.poster ?: target.poster.orEmpty()) }
    val validImage = image.isBlank() || image.trim().matches(Regex("tt[0-9]+")) || image.trim().startsWith("https://") || image.trim().startsWith("content://")
    val validYear = year.isBlank() || year.toIntOrNull()?.let { it in 1800..2099 } == true
    AlertDialog(onDismissRequest=close,title={Text("Correct title & poster")},text={
        Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)){
            OutlinedTextField(title,{title=it},label={Text("Display title")},singleLine=true, modifier=Modifier.fillMaxWidth())
            OutlinedTextField(year,{year=it},label={Text("Release year (optional)")},singleLine=true,modifier=Modifier.fillMaxWidth())
            OutlinedTextField(image,{image=it},label={Text("IMDb ID or poster URL")},modifier=Modifier.fillMaxWidth())
            Text("Enter the correct IMDb ID (tt…) or HTTPS image URL. Leave blank for a neutral placeholder. This only changes display metadata; files and playback progress stay untouched.")
            TextButton(onClick={image=""}){Text("Use placeholder")}
            if(existing!=null) TextButton(onClick={target.keys.forEach { MediaCorrections.save(it,null) };changed();close()}){Text("Reset automatic match")}
        }
    }, confirmButton={TextButton(enabled=title.isNotBlank() && validYear && validImage,onClick={
        val poster=image.trim().let { if(it.matches(Regex("tt[0-9]+"))) "https://images.metahub.space/poster/medium/$it/img" else it }
        val value=MediaCorrection(title.trim(),year.toIntOrNull(),poster)
        target.keys.forEach { MediaCorrections.save(it,value) };changed();close()
    }){Text("Save")}}, dismissButton={TextButton(onClick=close){Text("Cancel")}})
}
