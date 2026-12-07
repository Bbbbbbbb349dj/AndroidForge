package com.nuvio.app.features.player

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.DialogSurface
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.tmdb.TmdbService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Title lookup is independent of the playing URL, so file:// and content:// work too. */
@Composable
internal fun InternetSubtitleSearchButton(
    initialTitle: String,
    onSubtitleSelected: (AddonSubtitle) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    TextButton(onClick = { open = true }) { Text("Search internet subtitles") }
    if (!open) return
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf(initialTitle) }
    var season by remember { mutableStateOf("1") }
    var episode by remember { mutableStateOf("1") }
    var titles by remember { mutableStateOf<List<MetaPreview>>(emptyList()) }
    var internetCandidates by remember { mutableStateOf<List<InternetSubtitleCandidate>>(emptyList()) }
    var subtitles by remember { mutableStateOf<List<AddonSubtitle>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    DialogSurface(onDismissRequest = { open = false }, title = "Internet subtitles") {
        Column(Modifier.fillMaxWidth().heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Search a movie or series, then select its title. Includes built-in title and subtitle lookup; installed addons can provide additional languages. Works with local videos too.")
            OutlinedTextField(value = query, onValueChange = { query = it }, label = { Text("Title") },
                singleLine = true, modifier = Modifier.fillMaxWidth(), enabled = !loading)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = season, onValueChange = { season = it.filter(Char::isDigit).take(4) },
                    label = { Text("Season (series)") }, singleLine = true, modifier = Modifier.weight(1f), enabled = !loading)
                OutlinedTextField(value = episode, onValueChange = { episode = it.filter(Char::isDigit).take(4) },
                    label = { Text("Episode") }, singleLine = true, modifier = Modifier.weight(1f), enabled = !loading)
            }
            Button(enabled = !loading && query.isNotBlank(), onClick = {
                loading = true; message = null; titles = emptyList(); subtitles = emptyList()
                scope.launch {
                    try {
                        titles = searchInternetSubtitleTitles(query)
                        if (titles.isEmpty()) message = "No matching titles. Try another title or check your connection."
                    } catch (cancelled: CancellationException) { throw cancelled
                    } catch (_: Exception) { message = "Title search failed. Check your connection and try again."
                    } finally { loading = false }
                }
            }) { Text("Search titles") }
            if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            titles.forEach { title ->
                TextButton(enabled = !loading, onClick = {
                    val series = title.type == "series"
                    val seasonNumber = season.toIntOrNull()
                    val episodeNumber = episode.toIntOrNull()
                    if (series && (seasonNumber == null || seasonNumber < 0 || episodeNumber == null || episodeNumber < 1)) {
                        message = "Enter a valid season and episode for this series."
                    } else {
                        loading = true; message = null; subtitles = emptyList()
                        scope.launch {
                            try {
                                val imdb = title.id
                                val videoId = if (series) "$imdb:$seasonNumber:$episodeNumber" else imdb
                                internetCandidates = try { discoverInternetEnglish(InternetMediaIdentity(imdb, title.type, title.name,
                                    imdbId = imdb, season = if (series) seasonNumber else null, episode = if (series) episodeNumber else null,
                                    filename = initialTitle, releaseIdentity = initialTitle)) }
                                    catch (e: CancellationException) { throw e } catch (_: Exception) { emptyList() }
                                val requests = addonSubtitleRequests(title.type, videoId, SubtitleRequestExtras(filename = initialTitle))
                                if (requests.isEmpty()) {
                                    message = "Enable an addon that provides internet subtitles in Addons, then retry."
                                } else {
                                    subtitles = loadAddonSubtitles(requests).distinctBy { it.url }
                                    if (subtitles.isEmpty()) message = "No subtitles returned. Check the episode numbers or try another enabled subtitle addon."
                                }
                            } catch (cancelled: CancellationException) { throw cancelled
                            } catch (_: Exception) { message = "Could not load subtitles for this title. Check the connection, metadata match and enabled addons."
                            } finally { loading = false }
                        }
                    }
                }) { Text("${title.name} · ${title.releaseInfo.orEmpty()} · ${title.type}") }
            }
            internetCandidates.forEach { candidate ->
                TextButton(enabled = !loading, onClick = {
                    loading = true
                    scope.launch {
                        try { val subtitle = downloadInternetEnglish(candidate); SubtitleRepository.registerSubtitle(subtitle); onSubtitleSelected(subtitle); open = false }
                        catch (e: CancellationException) { throw e } catch (_: Exception) { message = "Subtitle provider unavailable. Check your API key/account or download quota." }
                        finally { loading = false }
                    }
                }) { Text("OpenSubtitles · ${candidate.name}${if (candidate.highConfidence) "" else " · release compatibility unconfirmed"}") }
            }
            subtitles.forEach { subtitle ->
                TextButton(onClick = { SubtitleRepository.registerSubtitle(subtitle); onSubtitleSelected(subtitle); open = false }) {
                    Text("${subtitle.display} · ${subtitle.label.orEmpty()}")
                }
            }
            TextButton(onClick = { open = false }) { Text("Close") }
        }
    }
}
