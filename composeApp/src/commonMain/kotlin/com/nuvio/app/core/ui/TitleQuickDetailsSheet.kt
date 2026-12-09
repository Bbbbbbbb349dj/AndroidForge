package com.nuvio.app.core.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.nuvio.app.core.format.extractReleaseYearForDisplay
import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.details.MetaDetailsRepository
import com.nuvio.app.features.details.formatRuntimeForDisplay
import com.nuvio.app.features.discovery.*
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.library.LocalLibraryCategory
import com.nuvio.app.features.library.normalizeLocalCategoryKeys
import com.nuvio.app.features.queue.watchNextEntry
import com.nuvio.app.features.queue.WatchNextController
import com.nuvio.app.features.ratings.*

/** Eclipse compact action sheet. Existing folder/collection management stays outside this surface. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun TitleQuickDetailsSheet(
    item: MetaPreview, isSaved: Boolean, savedCategoryKeys: List<String>, isWatched: Boolean,
    isRemoteLibrarySource: Boolean, onOpenDetails: () -> Unit,
    onSelectLocalCategory: (LocalLibraryCategory) -> Unit, onOpenRemoteListPicker: () -> Unit,
    onRemoveFromLibrary: () -> Unit, onToggleWatched: () -> Unit,
    onPlay: (PosterPlaybackTarget) -> Unit, onDownload: (PosterPlaybackTarget) -> Unit, onDismiss: () -> Unit,
) {
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val share = rememberTitleShare()
    val progress by com.nuvio.app.features.watchprogress.WatchProgressRepository.uiState.collectAsStateWithLifecycle()
    val watched by com.nuvio.app.features.watched.WatchedRepository.uiState.collectAsStateWithLifecycle()
    val cw by com.nuvio.app.features.watchprogress.ContinueWatchingPreferencesRepository.uiState.collectAsStateWithLifecycle()
    val discovery by DiscoveryRepository.stored.collectAsStateWithLifecycle()
    val error by DiscoveryRepository.lastError.collectAsStateWithLifecycle()
    var metadataLoading by remember(item.type, item.id) { mutableStateOf(true) }
    var details by remember(item.type, item.id) { mutableStateOf<MetaDetails?>(null) }
    var expanded by remember(item.type, item.id) { mutableStateOf(false) }
    var showRating by remember(item.type, item.id) { mutableStateOf(false) }
    var showProviderRating by remember(item.type, item.id) { mutableStateOf(false) }
    LaunchedEffect(item.type, item.id) {
        val profileId = com.nuvio.app.features.profiles.ProfileRepository.activeProfileId
        try { details = MetaDetailsRepository.fetch(item.type, item.id) }
        catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
        catch (_: Exception) { details = null }
        metadataLoading = false
        details?.let { meta -> kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { DiscoveryRepository.recordMetadata(meta, profileId) } }
    }
    val target = posterPlaybackTarget(item, details, progress.entries, watched.items, watched.watchedKeys,
        com.nuvio.app.features.watchprogress.CurrentDateProvider.todayIsoDate(), cw.upNextFromFurthestEpisode)
    val memberships = rememberLibraryMemberships(com.nuvio.app.features.library.LibraryContentIdentity(item.id, item.type), respectAppearance = false)
    val title = details?.name?.takeIf(String::isNotBlank) ?: item.name
    val synopsis = details?.description?.takeIf(String::isNotBlank) ?: item.description?.takeIf(String::isNotBlank)
    val selected = if (isSaved) normalizeLocalCategoryKeys(savedCategoryKeys).toSet() else emptySet()
    val latest = progress.entries.filter { it.parentMetaId == item.id && it.parentMetaType.equals(item.type, true) }.maxByOrNull { it.lastUpdatedEpochMs }
    val providerRatingTarget = details?.userRatingTarget()
    val canRateProvider = rememberCanRate(providerRatingTarget)
    NuvioModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet) {
        Column(Modifier.fillMaxWidth().heightIn(max = 680.dp).verticalScroll(rememberScrollState()).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Quick actions", Modifier.weight(1f), style = MaterialTheme.typography.headlineLarge)
                IconButton(onClick = onDismiss) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Close quick actions") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.Top) {
                Box(Modifier.width(90.dp).aspectRatio(2f / 3f).clip(RoundedCornerShape(9.dp)).background(MaterialTheme.colorScheme.surfaceVariant)) {
                    AsyncImage(details?.poster ?: item.poster, title, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text(listOfNotNull((details?.releaseInfo ?: item.releaseInfo)?.let(::extractReleaseYearForDisplay)?.toString(), item.type.replaceFirstChar { it.uppercase() },
                        (details?.runtime ?: item.runtime)?.let(::formatRuntimeForDisplay)).joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                    (details?.imdbRating ?: item.imdbRating)?.takeIf { it.isNotBlank() && it != "0" }?.let { Text("★ $it", color = MaterialTheme.colorScheme.primary) }
                    Text(((details?.genres?.takeIf { it.isNotEmpty() } ?: item.genres).take(3) + listOfNotNull(details?.language ?: item.language)).joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) { memberships.forEach { Badge { Text(it.title) } } }
                }
            }
            if (synopsis != null) {
                Text(synopsis, maxLines = if (expanded) Int.MAX_VALUE else 3, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                TextButton(onClick = { expanded = !expanded }) { Text(if (expanded) "Show less" else "Read more") }
            }
            latest?.let { entry ->
                LinearProgressIndicator(progress = { entry.progressFraction }, modifier = Modifier.fillMaxWidth())
                Text("${(entry.progressFraction * 100).toInt()}% watched" + if (entry.durationMs > 0) " · ${(entry.durationMs - entry.lastPositionMs).coerceAtLeast(0L) / 60000L} min remaining" else "", style = MaterialTheme.typography.bodySmall)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { target?.let(onPlay) }, enabled = target != null, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text(target?.label ?: if (metadataLoading) "Loading…" else "Choose episode") }
                FilledTonalButton(onClick = onOpenDetails, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text("Full details") }
            }
            if (target == null && !metadataLoading) Text("Open Full details to select a released episode or retry metadata.", style = MaterialTheme.typography.bodySmall)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                QuickAction("Download", Icons.Rounded.Download, target != null) { target?.let(onDownload) }
                QuickAction(if (isWatched) "Unwatched" else "Watched", Icons.Rounded.Check, true, onToggleWatched)
                QuickAction("Watch Next", Icons.Rounded.QueuePlayNext, target != null) { target?.let { resolved -> DiscoveryRepository.dispatch { DiscoveryRepository.enqueue(watchNextEntry(item, resolved)) } } }
                QuickAction("Share", Icons.Rounded.Share, true) { share(titleShareText(item, details?.imdbId)) }
            }
            target?.let { resolved ->
                val queued = discovery.watchNext.any { it.key == watchNextEntry(item, resolved).key }
                if (queued) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = WatchNextController::open) { Text("View queue") }
                    TextButton(onClick = { DiscoveryRepository.dispatch { DiscoveryRepository.enqueue(watchNextEntry(item, resolved), playNext = true) } }) { Text("Move to next") }
                }
            }
            HorizontalDivider()
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Library status", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                TextButton(onClick = { showRating = true }) { Text("★ Rate") }
            }
            if (!isRemoteLibrarySource) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                LocalLibraryCategory.entries.forEach { category ->
                    FilterChip(category.key in selected, { onSelectLocalCategory(category) }, label = { Text(category.label) }, modifier = Modifier.heightIn(min = 48.dp))
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = onOpenRemoteListPicker) { Text("Library lists") }
                if (isSaved && !isRemoteLibrarySource) TextButton(onClick = onRemoveFromLibrary) { Text("Remove from Library") }
                if (canRateProvider) TextButton(onClick = { showProviderRating = true }) { Text("Provider rating") }
            }
            HorizontalDivider()
            Text("IMPROVE RECOMMENDATIONS", style = MaterialTheme.typography.labelMedium)
            RecommendationFeedback.entries.chunked(2).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { row.forEach { kind ->
                    FilledTonalButton(onClick = { DiscoveryRepository.dispatch { DiscoveryRepository.giveFeedback(item, kind) } }, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) { Text(kind.label()) }
                } }
            }
            if (DiscoveryRepository.isExcluded(item)) Text("Excluded from recommendations. Restore explicitly in Discover → Preferences.", style = MaterialTheme.typography.bodySmall)
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
    }
    if (showRating) PersonalReviewDialog(item) { showRating = false }
    if (showProviderRating && providerRatingTarget != null && canRateProvider) UserRatingSheet(providerRatingTarget, title, onDismiss = { showProviderRating = false })
}

@Composable
private fun QuickAction(label: String, icon: ImageVector, enabled: Boolean, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.widthIn(max = 78.dp)) {
        FilledTonalIconButton(onClick = onClick, enabled = enabled, modifier = Modifier.size(48.dp)) { Icon(icon, label) }
        Text(label, style = MaterialTheme.typography.labelSmall)
    }
}
