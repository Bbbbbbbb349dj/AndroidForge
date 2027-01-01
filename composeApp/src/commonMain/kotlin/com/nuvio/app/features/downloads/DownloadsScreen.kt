@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class, androidx.compose.animation.ExperimentalSharedTransitionApi::class)

package com.nuvio.app.features.downloads

import com.nuvio.app.core.ui.titleLineLimit

import com.nuvio.app.core.ui.NativeToolbarActionsEffect
import com.nuvio.app.core.ui.NativeToolbarAction
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.Surface
import androidx.compose.material3.Checkbox
import androidx.compose.material3.AlertDialog
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.TextButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import com.nuvio.app.core.ui.nuvio
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.ui.NuvioActionLabel
import com.nuvio.app.core.deeplink.AppDeepLinkRepository
import com.nuvio.app.core.ui.NuvioPosterCard
import com.nuvio.app.core.ui.NuvioScreen
import nuvio.composeapp.generated.resources.media_movie
import nuvio.composeapp.generated.resources.media_series
import com.nuvio.app.core.ui.NuvioScreenHeader
import com.nuvio.app.core.ui.NuvioSectionLabel
import com.nuvio.app.core.ui.NuvioStatusModal
import com.nuvio.app.core.ui.NuvioToastController
import com.nuvio.app.core.ui.NuvioTokens
import com.nuvio.app.core.ui.PlatformBackHandler
import com.nuvio.app.core.ui.nuvioTypeScale
import com.nuvio.app.features.watched.WatchedRepository
import com.nuvio.app.features.watchprogress.WatchProgressRepository
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.action_cancel
import nuvio.composeapp.generated.resources.action_delete
import nuvio.composeapp.generated.resources.action_delete_confirm_message
import nuvio.composeapp.generated.resources.compose_settings_page_root
import nuvio.composeapp.generated.resources.compose_settings_root_downloads_title
import nuvio.composeapp.generated.resources.downloads_delete_message
import nuvio.composeapp.generated.resources.downloads_delete_title
import nuvio.composeapp.generated.resources.downloads_empty_message
import nuvio.composeapp.generated.resources.downloads_empty_title
import nuvio.composeapp.generated.resources.downloads_episodes
import nuvio.composeapp.generated.resources.downloads_open_directory
import nuvio.composeapp.generated.resources.downloads_open_directory_failed
import nuvio.composeapp.generated.resources.downloads_pause_all
import nuvio.composeapp.generated.resources.downloads_resume_all
import nuvio.composeapp.generated.resources.downloads_section_active
import nuvio.composeapp.generated.resources.downloads_section_downloaded
import nuvio.composeapp.generated.resources.downloads_show_downloads
import nuvio.composeapp.generated.resources.downloads_titles
import nuvio.composeapp.generated.resources.downloads_watched_count
import nuvio.composeapp.generated.resources.episodes_season
import nuvio.composeapp.generated.resources.episodes_specials
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

@Composable
fun DownloadsScreen(
    onBack: (() -> Unit)? = null,
    onOpenDownload: (DownloadItem) -> Unit,
    onOpenDetails: (DownloadItem) -> Unit,
    initialShowId: String? = null,
    onNavigateToShow: ((showId: String, title: String) -> Unit)? = null,
    onBackFromShow: (() -> Unit)? = null,
    onOpenSettings: (() -> Unit)? = null,
    nativeToolbarOwner: Any? = null,
) {
    val storedDownloads by remember {
        DownloadsRepository.ensureLoaded()
        DownloadsRepository.uiState
    }.collectAsStateWithLifecycle()
    val profile = com.nuvio.app.features.profiles.ProfileRepository.activeProfileId
    var correctionTarget by remember { mutableStateOf<MediaCorrectionTarget?>(null) }
    var folderMenu by remember { mutableStateOf(false) }
    val shows = remember(storedDownloads.items) { storedDownloads.items.distinctBy { it.parentMetaType to it.parentMetaId } }
    val showIdentities = remember(shows) { shows.map { Triple(it.parentMetaType, it.parentMetaId, it.title) } }
    val network by com.nuvio.app.core.network.NetworkStatusRepository.uiState.collectAsStateWithLifecycle()
    LaunchedEffect(profile, showIdentities, network.isOfflineLike) {
        if (network.isOfflineLike) return@LaunchedEffect
        for ((type, id, title) in showIdentities) {
            val marker = "art370safe2.$profile.$type.$id"
            val storage = com.nuvio.app.features.library.LibraryStorage
            val lastAttempt = storage.option("$marker.attempt")?.toLongOrNull()
            val now = com.nuvio.app.features.library.LibraryClock.nowEpochMs()
            if (storage.option(marker) == "ok" || (lastAttempt != null && (now - lastAttempt) in 0L until (15 * 60 * 1000L))) continue
            if (profile != com.nuvio.app.features.profiles.ProfileRepository.activeProfileId) break
            val details = try {
                kotlinx.coroutines.withTimeoutOrNull(12000L) {
                    com.nuvio.app.features.details.MetaDetailsRepository.fetch(type, id, cacheResult=false, useCache=false)
                }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { null }
            if (profile != com.nuvio.app.features.profiles.ProfileRepository.activeProfileId) break
            storage.putOption("$marker.attempt", now.toString())
            if (details == null || details.id != id || !details.type.equals(type,true) ||
                normalizedLocalTitle(details.name) != normalizedLocalTitle(title)) continue
            if (profile != com.nuvio.app.features.profiles.ProfileRepository.activeProfileId) break
            if (details.poster.isNullOrBlank()) continue
            OfflineMetadataRepository.merge(details)
            com.nuvio.app.features.library.LibraryStorage.putOption(marker,"ok")
        }
    }
    val offlineRevision by OfflineMetadataRepository.revision.collectAsStateWithLifecycle()
    val correctionRevision by MediaCorrections.revision.collectAsStateWithLifecycle()
    val artworkKeys = remember(storedDownloads.items, profile) {
        storedDownloads.items.map { it.artworkKey() }
    }
    val artworkByKey = remember(artworkKeys, offlineRevision, correctionRevision, profile) {
        val metadata = artworkKeys.map { it.parentMetaId }.distinct().associateWith { OfflineMetadataRepository[it] }
        val correctionByKey = artworkKeys.map { it.correctionKey }.distinct().associateWith { MediaCorrections.get(it) }
        artworkKeys.associateWith { key -> key.resolve(metadata[key.parentMetaId], correctionByKey[key.correctionKey]) }
    }
    val uiState = remember(storedDownloads, artworkByKey, artworkKeys) {
        storedDownloads.copy(items = storedDownloads.items.mapIndexed { index, item ->
            artworkByKey.getValue(artworkKeys[index]).applyTo(item)
        })
    }
    val watchProgressState by remember {
        WatchProgressRepository.ensureLoaded()
        WatchProgressRepository.uiState
    }.collectAsStateWithLifecycle()
    val watchedState by remember {
        WatchedRepository.ensureLoaded()
        WatchedRepository.uiState
    }.collectAsStateWithLifecycle()
    LaunchedEffect(uiState.completedItems.size) {
        DownloadsRepository.markCompletedSeen()
    }

    var selectionMode by rememberSaveable { mutableStateOf(false) }
    var selectedIds by rememberSaveable { mutableStateOf(listOf<String>()) }
    var confirmBatchDelete by rememberSaveable { mutableStateOf(false) }
    var queueExpanded by rememberSaveable { mutableStateOf(true) }
    var expandedQueueGroups by rememberSaveable { mutableStateOf(listOf<String>()) }
    var selectedSeason by rememberSaveable { mutableStateOf<Int?>(null) }
    fun toggleSelection(ids: List<String>) {
        selectedIds = if (ids.all { it in selectedIds }) selectedIds.filterNot { it in ids }
        else (selectedIds + ids).distinct()
    }
    var selectedShowId by rememberSaveable(initialShowId) { mutableStateOf(initialShowId) }
    var selectedLocalSeriesKey by rememberSaveable { mutableStateOf<String?>(null) }
    var actionsItemId by rememberSaveable { mutableStateOf<String?>(null) }
    var deleteItemId by rememberSaveable { mutableStateOf<String?>(null) }
    val localState by LocalFolderVideosPlatform.state.collectAsStateWithLifecycle()
    var viewFilter by rememberSaveable { mutableStateOf("all") }
    var selectedLocalFolderUri by rememberSaveable { mutableStateOf<String?>(null) }
    val recovered=remember(uiState.completedItems) { uiState.completedItems.filter {it.id.startsWith("portable-")}.mapNotNull {it.localFileUri}.toSet() }
    val visibleLocalVideos = remember(localState.videos, correctionRevision, selectedLocalFolderUri, profile,recovered,viewFilter) {
        localState.videos.filter { (selectedLocalFolderUri == null || it.folderUri == selectedLocalFolderUri) &&
            (viewFilter!="all" || it.uri !in recovered) }.map { it.withMediaCorrection() }
    }
    val (localSeriesGroups, localMovies) = remember(visibleLocalVideos) {
        LocalMediaParser.groupVideos(visibleLocalVideos)
    }
    val activeLocalSeries = remember(selectedLocalSeriesKey, localSeriesGroups) {
        selectedLocalSeriesKey?.let { key -> localSeriesGroups.firstOrNull { it.key == key } }
    }
    val playLocalVideo: (LocalVideoFileItem) -> Unit = { video ->
        // Metadata can improve while the local URI and its progress identity remain unchanged.
        val previousProgress = watchProgressState.progressForVideo(video.syntheticVideoId,video.effectiveParentMetaId)
            ?: watchProgressState.progressForVideo(video.syntheticVideoId)
        val playbackParentId = previousProgress?.parentMetaId ?: video.effectiveParentMetaId
        val matchingSeries = if (video.isSeries) {
            localSeriesGroups.firstOrNull { grp ->
                grp.key == (video.seriesKey ?: LocalMediaParser.canonicalSeriesKey(video.title)) ||
                    grp.episodes.any { it.uri == video.uri }
            }
        } else null
        if (matchingSeries != null) {
            LocalEpisodePlaylistRegistry.registerFromItems(playbackParentId, matchingSeries.episodes)
        }
        val resolvedEntry = matchingSeries?.let {
            LocalEpisodePlaylistRegistry.findEpisode(
                parentMetaId = playbackParentId,
                activeSourceUrl = video.uri,
                videoId = video.syntheticVideoId,
            )
        }
        AppDeepLinkRepository.openLocalVideo(
            uri = video.uri,
            title = video.title,
            filename = video.filename,
            subtitle = video.folderName,
            mimeType = video.mimeType,
            poster = video.posterUrl,
            background = video.backgroundUrl,
            seasonNumber = resolvedEntry?.seasonNumber ?: (if (video.isSeries) (video.seasonNumber ?: 1) else video.seasonNumber),
            episodeNumber = resolvedEntry?.episodeNumber ?: (if (video.isSeries) (video.episodeNumber ?: 1) else video.episodeNumber),
            episodeTitle = video.episodeTitle,
            episodeThumbnail = video.episodeThumbnailUrl,
            contentType = if (video.isSeries) "series" else "movie",
            parentMetaId = playbackParentId,
            parentMetaType = if (video.isSeries) "series" else "movie",
            sidecarSubtitles = video.sidecarSubtitles,
        )
    }
    val speeds = rememberDownloadSpeeds(uiState.items)
    val watchStatusOf = remember(watchProgressState, watchedState) {
        val statuses = mutableMapOf<Triple<Pair<String, String>, String, Pair<Int?, Int?>>, DownloadWatchStatus>()
        val lookup: (DownloadItem) -> DownloadWatchStatus = { item ->
            val key = Triple(item.parentMetaType to item.parentMetaId, item.videoId, item.seasonNumber to item.episodeNumber)
            statuses.getOrPut(key) {
                item.watchStatus(watchProgressState)
            }
        }
        lookup
    }
    val selectedShowTitle = remember(selectedShowId, uiState.items) {
        selectedShowId?.let { showId ->
            uiState.items.firstOrNull { it.isEpisode && it.parentMetaId == showId }?.title
        }
    }
    val onOpenActions: (DownloadItem) -> Unit = { actionsItemId = it.id }

    val openFolderLabel = stringResource(Res.string.downloads_open_directory)
    val openFolderFailedText = stringResource(Res.string.downloads_open_directory_failed)
    val settingsLabel = stringResource(Res.string.compose_settings_page_root)
    val showsSettingsAction = selectedShowId == null && onOpenSettings != null
    NativeToolbarActionsEffect(
        owner = nativeToolbarOwner,
        actions = buildList {
            add(NativeToolbarAction(id = "folder", systemImage = "folder", label = openFolderLabel))
            if (showsSettingsAction) {
                add(NativeToolbarAction(id = "settings", systemImage = "gearshape", label = settingsLabel))
            }
        },
        onAction = { actionId ->
            when (actionId) {
                "folder" -> if (!DownloadsPlatformDownloader.openDownloadsDirectory()) NuvioToastController.show(openFolderFailedText)
                "settings" -> onOpenSettings?.invoke()
            }
        },
    )

    PlatformBackHandler(enabled = selectionMode || selectedLocalSeriesKey != null || (selectedShowId != null && onBackFromShow == null)) {
        if (selectionMode) { selectionMode = false; selectedIds = emptyList() } else if (selectedLocalSeriesKey != null) {
            selectedLocalSeriesKey = null
        } else {
            selectedShowId = null
        }
    }


    NuvioScreen {
        stickyHeader {
            NuvioScreenHeader(
                title = when {
                    selectionMode -> "${selectedIds.size} selected"
                    activeLocalSeries != null -> activeLocalSeries.title
                    selectedShowId != null -> selectedShowTitle ?: stringResource(Res.string.downloads_show_downloads)
                    else -> stringResource(Res.string.compose_settings_root_downloads_title)
                },
                onBack = when {
                    selectionMode -> ({ selectionMode = false; selectedIds = emptyList() })
                    selectedLocalSeriesKey != null -> ({ selectedLocalSeriesKey = null })
                    selectedShowId != null -> ({ onBackFromShow?.invoke() ?: run { selectedShowId = null } })
                    else -> onBack
                },
                actions = {
                    if (nativeToolbarOwner != null) return@NuvioScreenHeader
                    if (selectionMode) {
                        val scopeIds = uiState.items.filter { item -> selectedShowId == null ||
                            (item.parentMetaId == selectedShowId && (selectedSeason == null || item.seasonNumber == selectedSeason)) }.map { it.id }
                        TextButton(onClick = { toggleSelection(scopeIds) }, enabled = scopeIds.isNotEmpty()) { Text("All") }
                        IconButton(onClick = { confirmBatchDelete = true }, enabled = selectedIds.isNotEmpty()) {
                            Icon(Icons.Rounded.Delete, "Delete selected")
                        }
                        return@NuvioScreenHeader
                    }
                    if (activeLocalSeries == null) IconButton(onClick = { selectionMode = true }) {
                        Icon(Icons.Rounded.Checklist, "Select downloads")
                    }
                    Box {
                        IconButton(onClick={folderMenu=true}) { Icon(Icons.Rounded.Folder,"Download & local media options",tint=MaterialTheme.nuvio.colors.textPrimary) }
                        DropdownMenu(expanded=folderMenu,onDismissRequest={folderMenu=false}) {
                            DropdownMenuItem(text={Text("${uiState.items.distinctBy { it.parentMetaId }.size} titles · ${formatBytes(uiState.items.sumOf { it.sizeOnDiskBytes })}")},onClick={},enabled=false)
                            DropdownMenuItem(text={Text("Open downloads folder")},onClick={folderMenu=false;if(!DownloadsPlatformDownloader.openDownloadsDirectory()) NuvioToastController.show(openFolderFailedText)})
                            if(localState.isSupported) {
                                listOf("all" to "All videos","app" to "App downloads","local" to "Local media").forEach { (key,label) ->
                                    DropdownMenuItem(text={Text(label + if(viewFilter==key) " ✓" else "")},onClick={viewFilter=key;selectedLocalFolderUri=null;folderMenu=false})
                                }
                                localState.folders.forEach { folder ->
                                    DropdownMenuItem(text={Text("Show ${folder.displayName}" + if(selectedLocalFolderUri==folder.treeUri) " ✓" else "")},onClick={viewFilter="local";selectedLocalFolderUri=folder.treeUri;folderMenu=false})
                                }
                                DropdownMenuItem(text={Text("Add local folder")},onClick={folderMenu=false;LocalFolderVideosPlatform.addFolder()})
                                DropdownMenuItem(text={Text("Open video")},onClick={folderMenu=false;LocalFolderVideosPlatform.pickAndPlaySingleVideo()})
                                DropdownMenuItem(text={Text("Refresh local media")},onClick={folderMenu=false;LocalFolderVideosPlatform.refresh()})
                                localState.folders.forEach { folder ->
                                    DropdownMenuItem(text={Text("Stop scanning ${folder.displayName}")},onClick={folderMenu=false;if(selectedLocalFolderUri==folder.treeUri) selectedLocalFolderUri=null;LocalFolderVideosPlatform.removeFolder(folder.treeUri)})
                                }
                            }
                        }
                    }
                    if (selectedShowId == null && activeLocalSeries == null && onOpenSettings != null) {
                        IconButton(onClick = onOpenSettings) {
                            Icon(
                                imageVector = Icons.Rounded.Settings,
                                contentDescription = stringResource(Res.string.compose_settings_page_root),
                                tint = MaterialTheme.nuvio.colors.textPrimary,
                            )
                        }
                    }
                },
            )
        }


        val showId = selectedShowId
        if (activeLocalSeries != null) {
            localSeriesShowContent(
                series = activeLocalSeries,
                watchProgressState = watchProgressState,
                onPlayEpisode = playLocalVideo,
            )
        } else if (showId == null) {
            downloadsRootContent(
                items = uiState.items,
                localState = localState,
                localSeriesGroups = localSeriesGroups,
                localMovies = localMovies,
                watchProgressState = watchProgressState,
                viewFilter = viewFilter,
                onViewFilterChange = { viewFilter = it },
                selectedLocalFolderUri = selectedLocalFolderUri,
                onSelectLocalFolderUri = { selectedLocalFolderUri = it },
                onAddLocalFolder = { LocalFolderVideosPlatform.addFolder() },
                onRemoveLocalFolder = { uri ->
                    if (selectedLocalFolderUri == uri) selectedLocalFolderUri = null
                    LocalFolderVideosPlatform.removeFolder(uri)
                },
                onPickSingleVideo = { LocalFolderVideosPlatform.pickAndPlaySingleVideo() },
                onRefreshLocalFolders = { LocalFolderVideosPlatform.refresh() },
                onOpenLocalSeries = { series -> selectedLocalSeriesKey = series.key },
                onPlayLocalVideo = playLocalVideo,
                onCorrectLocal = { videos ->
                    val first=videos.first()
                    correctionTarget=MediaCorrectionTarget(videos.map { it.correctionKey() },first.title,first.year,first.posterUrl)
                },
                speeds = speeds,
                watchStatusOf = watchStatusOf,
                onPlay = onOpenDownload,
                onOpenShow = { item ->
                    selectedSeason = null; onNavigateToShow?.invoke(item.parentMetaId, item.title) ?: run { selectedShowId = item.parentMetaId }
                },
                onOpenActions = onOpenActions,
                queueExpanded = queueExpanded, onToggleQueue = { queueExpanded = !queueExpanded },
                expandedQueueGroups = expandedQueueGroups,
                onToggleQueueGroup = { key -> expandedQueueGroups = if (key in expandedQueueGroups) expandedQueueGroups - key else expandedQueueGroups + key },
                selectionMode = selectionMode, selectedIds = selectedIds, onSelect = ::toggleSelection,
            )
        } else {
            downloadsShowContent(
                episodes = uiState.items
                    .filter { it.isEpisode && it.parentMetaId == showId }
                    .sortedForSeriesDownloads(),
                speeds = speeds,
                watchStatusOf = watchStatusOf,
                onPlay = onOpenDownload,
                onOpenActions = onOpenActions,
                selectedSeason = selectedSeason, onSeason = { selectedSeason = it },
                selectionMode = selectionMode, selectedIds = selectedIds, onSelect = ::toggleSelection,
            )
        }
        if (selectionMode && selectedIds.isNotEmpty()) item(key = "selection_footer") {
            SectionHeader(title = "${formatBytes(uiState.items.filter { it.id in selectedIds }.sumOf { it.sizeOnDiskBytes })} to free",
                actionText = "Delete selected", onAction = { confirmBatchDelete = true })
        }
    }

    val actionsItem = actionsItemId?.let { id -> uiState.items.firstOrNull { it.id == id } }
    DownloadActionSheet(
        item = actionsItem,
        watchStatus = actionsItem?.let(watchStatusOf) ?: DownloadWatchStatus(),
        onDismiss = { actionsItemId = null },
        onPlay = { actionsItem?.let(onOpenDownload) },
        onToggleTransfer = { actionsItem?.toggleTransfer() },
        onOpenDetails = { actionsItem?.let(onOpenDetails) },
        onDelete = { deleteItemId = actionsItem?.id },
        onSelectMultiple = { actionsItem?.let { selectedIds = listOf(it.id); selectionMode = true } },
        onCorrect = { actionsItem?.let { correctionTarget=MediaCorrectionTarget(listOf(it.correctionKey()),it.title,null,it.poster) } },
    )
    correctionTarget?.let { target ->
        MediaCorrectionDialog(target=target,close={correctionTarget=null},changed={})
    }

    if (confirmBatchDelete) {
        val targets = uiState.items.filter { it.id in selectedIds }
        AlertDialog(onDismissRequest = { confirmBatchDelete = false },
            title = { Text("Delete ${targets.size} downloads?") },
            text = { Text("${formatBytes(targets.sumOf { it.sizeOnDiskBytes })} of offline data will be removed. Active transfers will be cancelled. Library and watch history are preserved.") },
            confirmButton = { TextButton(onClick = { DownloadsRepository.cancelDownloads(targets.map { it.id }); selectedIds = emptyList(); selectionMode = false; confirmBatchDelete = false }) { Text("Delete permanently", color = MaterialTheme.nuvio.colors.danger) } },
            dismissButton = { TextButton(onClick = { confirmBatchDelete = false }) { Text("Keep") } })
    }
    val deleteItem = deleteItemId?.let { id -> uiState.items.firstOrNull { it.id == id } }
    if (deleteItem != null) {
        DeleteDownloadDialog(
            item = deleteItem,
            onConfirm = {
                DownloadsRepository.cancelDownload(deleteItem.id)
                deleteItemId = null
            },
            onDismiss = { deleteItemId = null },
        )
    }
}

private fun LazyListScope.downloadsRootContent(
    items: List<DownloadItem>,
    localState: LocalFolderVideosState,
    localSeriesGroups: List<LocalSeriesGroup>,
    localMovies: List<LocalVideoFileItem>,
    watchProgressState: com.nuvio.app.features.watchprogress.WatchProgressUiState,
    viewFilter: String,
    onViewFilterChange: (String) -> Unit,
    selectedLocalFolderUri: String?,
    onSelectLocalFolderUri: (String?) -> Unit,
    onAddLocalFolder: () -> Unit,
    onRemoveLocalFolder: (String) -> Unit,
    onPickSingleVideo: () -> Unit,
    onRefreshLocalFolders: () -> Unit,
    onOpenLocalSeries: (LocalSeriesGroup) -> Unit,
    onPlayLocalVideo: (LocalVideoFileItem) -> Unit,
    onCorrectLocal: (List<LocalVideoFileItem>) -> Unit,
    speeds: Map<String, Long>,
    watchStatusOf: (DownloadItem) -> DownloadWatchStatus,
    onPlay: (DownloadItem) -> Unit,
    onOpenShow: (DownloadItem) -> Unit,
    onOpenActions: (DownloadItem) -> Unit,
    queueExpanded: Boolean, onToggleQueue: () -> Unit,
    expandedQueueGroups: List<String>, onToggleQueueGroup: (String) -> Unit,
    selectionMode: Boolean, selectedIds: List<String>, onSelect: (List<String>) -> Unit,
) {
    val activeItems = items.filter { it.status != DownloadStatus.Completed }
    val entries = items.downloadedEntries()

    if (viewFilter != "local") {
        item(key = "notification_permission") { DownloadNotificationPermissionBanner(activeItems.isNotEmpty()) }
        item(key = "active_header") {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).clickable(onClick = onToggleQueue).padding(vertical = 8.dp)) {
                    Text("Download queue", style = MaterialTheme.typography.titleMedium)
                    val counts = activeItems.statusCounts()
                    Text("${counts.downloading} downloading · ${counts.queued} waiting · ${counts.failed} failed",
                        color = MaterialTheme.nuvio.colors.textSecondary, style = MaterialTheme.typography.bodySmall)
                    val speed = speeds.values.sum()
                    if (speed > 0) Text("${formatBytes(speed)}/s", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.nuvio.colors.accent)
                }
                if (activeItems.any { it.isActive }) TextButton(onClick = DownloadsRepository::pauseActiveDownloads) { Text("Pause all") }
                else if (activeItems.any { it.status == DownloadStatus.Paused }) TextButton(onClick = DownloadsRepository::resumePausedDownloads) { Text("Resume all") }
                IconButton(onClick = onToggleQueue) { Icon(if (queueExpanded) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown, "Expand queue") }
            }
        }
        if (queueExpanded) activeItems.groupBy { if (it.isEpisode) it.parentMetaId + ":" + it.seasonNumber else it.id }.forEach { (key, group) ->
            val first = group.first()
            if (first.isEpisode) item(key = "queue_group:$key") {
                SelectionDownloadRow(selectionMode, group.map { it.id }, selectedIds, onSelect) {
                    Row(Modifier.fillMaxWidth().clickable { onToggleQueueGroup(key) }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        DownloadPoster(item = first)
                        Column(Modifier.weight(1f)) {
                            Text(first.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("Season ${first.seasonNumber ?: 0} · ${group.size} pending", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.nuvio.colors.textSecondary)
                            val counts = group.statusCounts()
                            Text("${counts.downloading} downloading · ${counts.queued} waiting · ${counts.failed} failed", style = MaterialTheme.typography.bodySmall)
                        }
                        Icon(if (key in expandedQueueGroups) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown, "Expand batch")
                    }
                }
            }
            if (!first.isEpisode || key in expandedQueueGroups) items(group, key = { "queue:${it.id}" }) { item ->
                SelectionDownloadRow(selectionMode, listOf(item.id), selectedIds, onSelect) {
                    ActiveDownloadRow(item, speeds[item.id], first.isEpisode, item::toggleTransfer, { onOpenActions(item) })
                }
            }
        }
    }

    if (viewFilter != "local" && entries.isNotEmpty()) {
        item(key = "downloaded_header") {
            SectionHeader(title = stringResource(Res.string.downloads_section_downloaded), detail = "${entries.size} titles · ${formatBytes(items.filter { it.isPlayable }.sumOf { it.sizeOnDiskBytes })}")
        }
        items(items = entries, key = { it.key }) { entry ->
            when (entry) {
                is DownloadedEntry.Movie -> SelectionDownloadRow(selectionMode, listOf(entry.item.id), selectedIds, onSelect) { DownloadedMovieRow(
                    item = entry.item,
                    watchStatus = watchStatusOf(entry.item),
                    onPlay = { if (selectionMode) onSelect(listOf(entry.item.id)) else onPlay(entry.item) },
                    onOpenActions = { onOpenActions(entry.item) },
                ) }
                is DownloadedEntry.Show -> SelectionDownloadRow(selectionMode, entry.episodes.map { it.id }, selectedIds, onSelect) { DownloadedShowRow(
                    cover = entry.episodes.first(),
                    episodeCount = entry.episodes.size,
                    sizeBytes = entry.episodes.sumOf { it.sizeOnDiskBytes },
                    downloadingCount = entry.downloadingCount,
                    onOpen = { if (selectionMode) onSelect(entry.episodes.map { it.id }) else onOpenShow(entry.episodes.first()) },
                    onOpenActions = { onOpenActions(entry.episodes.first()) },
                ) }
            }
        }
    }

    if(localState.isSupported && viewFilter != "app" && localState.isScanning) item(key="local_scan") {
        Text("Scanning local media…",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.nuvio.colors.textSecondary)
    }
    if (viewFilter != "app" && localState.isSupported && (localSeriesGroups.isNotEmpty() || localMovies.isNotEmpty())) {
        if (localSeriesGroups.isNotEmpty()) {
            item(key = "header-local-series") {
                SectionHeader(
                    title = "Local Series",
                    detail = "${localSeriesGroups.size} ${if (localSeriesGroups.size == 1) "show" else "shows"}",
                )
            }
            items(localSeriesGroups, key = { "local_series:${it.key}" }) { series ->
                LocalSeriesRow(
                    series = series,
                    onOpen = { onOpenLocalSeries(series) },
                    onCorrect = { onCorrectLocal(series.episodes) },
                )
            }
        }

        if (localMovies.isNotEmpty()) {
            item(key = "header-local-movies") {
                SectionHeader(
                    title = "Local Movies",
                    detail = "${localMovies.size} ${if (localMovies.size == 1) "movie" else "movies"}",
                )
            }
            items(localMovies, key = { "local_movie:${it.id}" }) { movie ->
                val progress = watchProgressState.progressForVideo(
                    videoId = movie.syntheticVideoId,
                    parentMetaId = movie.effectiveParentMetaId,
                ) ?: watchProgressState.progressForVideo(movie.syntheticVideoId)
                LocalMovieRow(
                    movie = movie,
                    progressFraction = progress?.progressFraction ?: 0f,
                    isCompleted = progress?.isEffectivelyCompleted == true,
                    onPlay = { onPlayLocalVideo(movie) },
                    onCorrect = { onCorrectLocal(listOf(movie)) },
                )
            }
        }
    }
    if (items.isEmpty() && localSeriesGroups.isEmpty() && localMovies.isEmpty() && !localState.isScanning) {
        item(key="empty") { DownloadsEmptyState(title="No saved videos",message="Downloaded titles appear here. Use the folder menu to add your own videos.") }
    }

}

private fun LazyListScope.downloadsShowContent(
    episodes: List<DownloadItem>,
    speeds: Map<String, Long>,
    watchStatusOf: (DownloadItem) -> DownloadWatchStatus,
    onPlay: (DownloadItem) -> Unit,
    onOpenActions: (DownloadItem) -> Unit,
    selectedSeason: Int?, onSeason: (Int?) -> Unit,
    selectionMode: Boolean, selectedIds: List<String>, onSelect: (List<String>) -> Unit,
) {
    if (episodes.isEmpty()) {
        item(key = "empty") {
            DownloadsEmptyState(title = stringResource(Res.string.downloads_empty_title))
        }
        return
    }

    item(key = "summary") {
        val cover = episodes.first()
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            coil3.compose.AsyncImage(model = cover.background ?: cover.poster, contentDescription = null,
                modifier = Modifier.fillMaxWidth().then(Modifier.padding(vertical = 4.dp)).height(120.dp).clip(RoundedCornerShape(12.dp)),
                contentScale = androidx.compose.ui.layout.ContentScale.Crop)
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                var showSeasons by remember { mutableStateOf(false) }
                Box {
                    TextButton(onClick = { showSeasons = true }) { Text(selectedSeason?.let { "Season $it" } ?: "All seasons"); Icon(Icons.Rounded.KeyboardArrowDown, null) }
                    DropdownMenu(expanded = showSeasons, onDismissRequest = { showSeasons = false }) {
                        DropdownMenuItem(text = { Text("All seasons") }, onClick = { onSeason(null); showSeasons = false })
                        episodes.map { it.seasonNumber ?: 0 }.distinct().sorted().forEach { season ->
                            DropdownMenuItem(text = { Text("Season $season") }, onClick = { onSeason(season); showSeasons = false })
                        }
                    }
                }
                Spacer(Modifier.weight(1f))
                Text("${episodes.count { it.isPlayable }} downloaded", style = MaterialTheme.typography.bodySmall)
            }
        }
    }

    episodes.filter { selectedSeason == null || (it.seasonNumber ?: 0) == selectedSeason }
        .groupBy { it.seasonNumber ?: 0 }
        .toList()
        .sortedBy { (season, _) -> season }
        .forEach { (season, seasonEpisodes) ->
            item(key = "season_$season") {
                SectionHeader(
                    title = if (season == 0) {
                        stringResource(Res.string.episodes_specials)
                    } else {
                        stringResource(Res.string.episodes_season, season)
                    },
                    detail = listOf(
                        pluralStringResource(Res.plurals.downloads_episodes, seasonEpisodes.size, seasonEpisodes.size),
                        formatBytes(seasonEpisodes.sumOf { it.sizeOnDiskBytes }),
                    ).joinToString(DownloadTextSeparator),
                )
            }
            items(items = seasonEpisodes, key = { it.id }) { item ->
                SelectionDownloadRow(selectionMode, listOf(item.id), selectedIds, onSelect) {
                if (item.status == DownloadStatus.Completed) {
                    DownloadedEpisodeRow(
                        item = item,
                        watchStatus = watchStatusOf(item),
                        onPlay = { if (selectionMode) onSelect(listOf(item.id)) else onPlay(item) },
                        onOpenActions = { onOpenActions(item) },
                    )
                } else {
                    ActiveDownloadRow(
                        item = item,
                        speedBytesPerSecond = speeds[item.id],
                        inShowPage = true,
                        onToggle = item::toggleTransfer,
                        onOpenActions = { onOpenActions(item) },
                    )
                }
                }
            }
        }
}

@Composable
private fun DownloadBatchOverview(episodes: List<DownloadItem>) {
    val tokens = MaterialTheme.nuvio
    val completed = episodes.count { it.status == DownloadStatus.Completed }
    val active = episodes.count { it.status == DownloadStatus.Downloading }
    val queued = episodes.count { it.status == DownloadStatus.Queued }
    val failed = episodes.filter { it.status == DownloadStatus.Failed }
    val paused = episodes.filter { it.status == DownloadStatus.Paused }
    Surface(shape = RoundedCornerShape(20.dp), color = tokens.colors.surfaceCard,
        border = BorderStroke(1.dp, tokens.colors.borderSubtle)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("$completed / ${episodes.size} episodes saved", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            LinearProgressIndicator(progress = { completed.toFloat() / episodes.size.coerceAtLeast(1) }, modifier = Modifier.fillMaxWidth(), color = tokens.colors.accent)
            Text("$active downloading · $queued queued · ${paused.size} paused · ${failed.size} failed",
                style = MaterialTheme.typography.bodySmall, color = tokens.colors.textSecondary)
            if (failed.isNotEmpty()) Text("Failed episodes keep their partial files. Retry them without restarting completed episodes.",
                style = MaterialTheme.typography.bodySmall, color = tokens.colors.textSecondary)
            androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (active > 0 || queued > 0) TextButton(onClick = { DownloadsRepository.pauseDownloads(episodes.filter { it.isActive }.map { it.id }) }) { Text("Pause batch") }
                if (paused.isNotEmpty()) TextButton(onClick = { DownloadsRepository.resumeDownloads(paused.map { it.id }) }) { Text("Resume paused") }
                if (failed.isNotEmpty()) TextButton(onClick = { DownloadsRepository.resumeDownloads(failed.map { it.id }) }) { Text("Retry failed (${failed.size})") }
            }
        }
    }
}

@Composable
private fun SummaryText(parts: List<String>) {
    Text(
        text = parts.joinToString(DownloadTextSeparator),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.nuvio.colors.textSecondary,
    )
}

@Composable
private fun SectionHeader(
    title: String,
    detail: String? = null,
    actionText: String? = null,
    onAction: () -> Unit = {},
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = NuvioTokens.Space.s8),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        NuvioSectionLabel(text = title)
        when {
            actionText != null -> NuvioActionLabel(text = actionText, onClick = onAction)
            detail != null -> Text(
                text = detail,
                style = MaterialTheme.nuvioTypeScale.bodySm,
                color = MaterialTheme.nuvio.colors.textMuted,
            )
        }
    }
}

@Composable
private fun DownloadsEmptyState(
    title: String,
    message: String? = null,
) {

    val tokens = MaterialTheme.nuvio
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = NuvioTokens.Space.s24, vertical = NuvioTokens.Space.s64),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s8),
    ) {
        Box(
            modifier = Modifier
                .padding(bottom = NuvioTokens.Space.s8)
                .size(NuvioTokens.Space.s64)
                .clip(tokens.shapes.avatar)
                .background(tokens.colors.surfaceCard),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.Download,
                contentDescription = null,
                tint = tokens.colors.textMuted,
                modifier = Modifier.size(NuvioTokens.Icon.xl),
            )
        }
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = tokens.colors.textPrimary,
            textAlign = TextAlign.Center,
        )
        if (message != null) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = tokens.colors.textMuted,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun DeleteDownloadDialog(
    item: DownloadItem,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val name = listOfNotNull(item.title, item.episodeCode()).joinToString(" ")
    val sizeBytes = item.sizeOnDiskBytes
    NuvioStatusModal(
        title = stringResource(Res.string.downloads_delete_title, name),
        message = if (sizeBytes > 0L) {
            stringResource(Res.string.downloads_delete_message, formatBytes(sizeBytes))
        } else {
            stringResource(Res.string.action_delete_confirm_message)
        },
        isVisible = true,
        destructive = true,
        confirmText = stringResource(Res.string.action_delete),
        dismissText = stringResource(Res.string.action_cancel),
        onConfirm = onConfirm,
        onDismiss = onDismiss,
    )
}

private sealed interface DownloadedEntry {
    val key: String
    val addedAtEpochMs: Long

    data class Movie(val item: DownloadItem) : DownloadedEntry {
        override val key: String get() = item.id
        override val addedAtEpochMs: Long get() = item.createdAtEpochMs
    }

    data class Show(
        val episodes: List<DownloadItem>,
        val downloadingCount: Int,
    ) : DownloadedEntry {
        override val key: String get() = "show:${episodes.first().parentMetaId}"
        override val addedAtEpochMs: Long get() = episodes.maxOf { it.createdAtEpochMs }
    }
}

private fun List<DownloadItem>.downloadedEntries(): List<DownloadedEntry> {
    val completed = filter { it.status == DownloadStatus.Completed }
    val downloadingByShow = filter { it.isEpisode && it.status == DownloadStatus.Downloading }
        .groupingBy { it.parentMetaId }
        .eachCount()
    val movies = completed
        .filterNot { it.isEpisode }
        .map { DownloadedEntry.Movie(it) }
    val shows = completed
        .filter { it.isEpisode }
        .groupBy { it.parentMetaId }
        .map { (showId, episodes) ->
            DownloadedEntry.Show(
                episodes = episodes.sortedForSeriesDownloads(),
                downloadingCount = downloadingByShow[showId] ?: 0,
            )
        }
    return (movies + shows).sortedByDescending { it.addedAtEpochMs }
}

private fun DownloadItem.toggleTransfer() {
    when (status) {
        DownloadStatus.Downloading, DownloadStatus.Queued -> DownloadsRepository.pauseDownload(id)
        DownloadStatus.Paused, DownloadStatus.Failed -> DownloadsRepository.resumeDownload(id)
        DownloadStatus.Completed -> Unit
    }
}


private fun LazyListScope.localSeriesShowContent(
    series: LocalSeriesGroup,
    watchProgressState: com.nuvio.app.features.watchprogress.WatchProgressUiState,
    onPlayEpisode: (LocalVideoFileItem) -> Unit,
) {
    val episodes = series.episodes
    val watchedCount = episodes.count { ep ->
        watchProgressState.progressForVideo(
            videoId = ep.syntheticVideoId,
            parentMetaId = ep.effectiveParentMetaId,
            seasonNumber = ep.seasonNumber,
            episodeNumber = ep.episodeNumber,
        )?.isEffectivelyCompleted == true || watchProgressState.progressForVideo(ep.syntheticVideoId)?.isEffectivelyCompleted == true
    }

    item(key = "local_series_summary") {
        SummaryText(
            listOfNotNull(
                series.year?.toString(),
                pluralStringResource(Res.plurals.downloads_episodes, episodes.size, episodes.size),
                formatBytes(series.totalSizeBytes).takeIf { series.totalSizeBytes > 0L },
                stringResource(Res.string.downloads_watched_count, watchedCount).takeIf { watchedCount > 0 },
            ),
        )
    }

    episodes
        .groupBy { it.seasonNumber ?: 1 }
        .toList()
        .sortedBy { (season, _) -> season }
        .forEach { (season, seasonEpisodes) ->
            item(key = "local_season_$season") {
                SectionHeader(
                    title = if (season == 0) {
                        stringResource(Res.string.episodes_specials)
                    } else {
                        stringResource(Res.string.episodes_season, season)
                    },
                    detail = listOfNotNull(
                        pluralStringResource(Res.plurals.downloads_episodes, seasonEpisodes.size, seasonEpisodes.size),
                        seasonEpisodes.sumOf { it.sizeBytes }.takeIf { it > 0L }?.let(::formatBytes),
                    ).joinToString(DownloadTextSeparator),
                )
            }
            items(
                items = seasonEpisodes,
                key = { "local_ep:${it.id}" },
            ) { episode ->
                val progress = watchProgressState.progressForVideo(
                    videoId = episode.syntheticVideoId,
                    parentMetaId = episode.effectiveParentMetaId,
                    seasonNumber = episode.seasonNumber,
                    episodeNumber = episode.episodeNumber,
                ) ?: watchProgressState.progressForVideo(episode.syntheticVideoId)
                LocalSeriesEpisodeRow(
                    episode = episode,
                    fallbackLandscapeUrl = series.backgroundUrl ?: series.posterUrl,
                    progressFraction = progress?.progressFraction ?: 0f,
                    isCompleted = progress?.isEffectivelyCompleted == true,
                    onPlay = { onPlayEpisode(episode) },
                )
            }
        }
}

@Composable
private fun LocalFoldersToolbar(
    viewFilter: String,
    appDownloadsCount: Int,
    localTitlesCount: Int,
    folders: List<LocalVideoFolder>,
    selectedFolderUri: String?,
    isScanning: Boolean,
    onViewFilterChange: (String) -> Unit,
    onSelectFolderUri: (String?) -> Unit,
    onAddFolder: () -> Unit,
    onRemoveFolder: (String) -> Unit,
    onPickSingleVideo: () -> Unit,
    onRefresh: () -> Unit,
) {
    val tokens = MaterialTheme.nuvio
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            listOf(
                "all" to "All (${appDownloadsCount + localTitlesCount})",
                "app" to "App Downloads ($appDownloadsCount)",
                "local" to "Local Media ($localTitlesCount)",
            ).forEach { (key, label) ->
                val selected = viewFilter == key
                Surface(
                    shape = RoundedCornerShape(NuvioTokens.Radius.full),
                    color = if (selected) tokens.colors.accent.copy(alpha = 0.2f) else tokens.colors.surfaceCard,
                    border = BorderStroke(
                        width = 1.dp,
                        color = if (selected) tokens.colors.accent else tokens.colors.borderSubtle,
                    ),
                    modifier = Modifier.clickable { onViewFilterChange(key) },
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        color = com.nuvio.app.core.ui.neutralAndroidTextColor(if (selected) tokens.colors.accent else tokens.colors.textSecondary),
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                    )
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                shape = RoundedCornerShape(NuvioTokens.Radius.md),
                color = tokens.colors.surfaceCard,
                border = BorderStroke(1.dp, tokens.colors.borderSubtle),
                modifier = Modifier.clickable(onClick = onAddFolder),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Add,
                        contentDescription = null,
                        tint = tokens.colors.accent,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(Modifier.width(5.dp))
                    Icon(
                        imageVector = Icons.Rounded.Folder,
                        contentDescription = null,
                        tint = tokens.colors.textPrimary,
                        modifier = Modifier.size(15.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "Add Folder",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = tokens.colors.textPrimary,
                    )
                }
            }

            Surface(
                shape = RoundedCornerShape(NuvioTokens.Radius.md),
                color = tokens.colors.surfaceCard,
                border = BorderStroke(1.dp, tokens.colors.borderSubtle),
                modifier = Modifier.clickable(onClick = onPickSingleVideo),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Movie,
                        contentDescription = null,
                        tint = tokens.colors.accent,
                        modifier = Modifier.size(15.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "Open Video",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = tokens.colors.textPrimary,
                    )
                }
            }

            if (folders.isNotEmpty() || isScanning) {
                Surface(
                    shape = RoundedCornerShape(NuvioTokens.Radius.md),
                    color = tokens.colors.surfaceCard,
                    border = BorderStroke(1.dp, tokens.colors.borderSubtle),
                    modifier = Modifier.clickable(onClick = onRefresh),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "Refresh local folders",
                            tint = tokens.colors.textSecondary,
                            modifier = Modifier.size(15.dp),
                        )
                        Spacer(Modifier.width(5.dp))
                        Text(
                            text = if (isScanning) "Syncing Posters..." else "Refresh",
                            style = MaterialTheme.typography.labelMedium,
                            color = tokens.colors.textSecondary,
                        )
                    }
                }
            }
        }

        if (folders.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (folders.size > 1) {
                    val allSelected = selectedFolderUri == null
                    Surface(
                        shape = RoundedCornerShape(NuvioTokens.Radius.sm),
                        color = if (allSelected) tokens.colors.accent.copy(alpha = 0.18f) else tokens.colors.surfaceCard,
                        border = BorderStroke(1.dp, if (allSelected) tokens.colors.accent else tokens.colors.borderSubtle),
                        modifier = Modifier.clickable { onSelectFolderUri(null) },
                    ) {
                        Text(
                            text = "All Folders",
                            style = MaterialTheme.typography.labelSmall,
                            color = com.nuvio.app.core.ui.neutralAndroidTextColor(if (allSelected) tokens.colors.accent else tokens.colors.textPrimary),
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                        )
                    }
                }
                folders.forEach { folder ->
                    val selected = selectedFolderUri == folder.treeUri
                    Surface(
                        shape = RoundedCornerShape(NuvioTokens.Radius.sm),
                        color = if (selected) tokens.colors.accent.copy(alpha = 0.18f) else tokens.colors.surfaceCard,
                        border = BorderStroke(1.dp, if (selected) tokens.colors.accent else tokens.colors.borderSubtle),
                        modifier = Modifier.clickable {
                            onSelectFolderUri(if (selected) null else folder.treeUri)
                        },
                    ) {
                        Row(
                            modifier = Modifier.padding(start = 9.dp, end = 6.dp, top = 5.dp, bottom = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Folder,
                                contentDescription = null,
                                tint = tokens.colors.textSecondary,
                                modifier = Modifier.size(13.dp),
                            )
                            Spacer(Modifier.width(5.dp))
                            Text(
                                text = folder.displayName,
                                style = MaterialTheme.typography.labelSmall,
                                color = tokens.colors.textPrimary,
                            )
                            Spacer(Modifier.width(4.dp))
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "Remove ${folder.displayName}",
                                tint = tokens.colors.textMuted,
                                modifier = Modifier
                                    .size(14.dp)
                                    .clickable { onRemoveFolder(folder.treeUri) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LocalMovieRow(
    movie: LocalVideoFileItem,
    progressFraction: Float,
    isCompleted: Boolean,
    onPlay: () -> Unit,
    onCorrect: () -> Unit,
) {
    OriginalLocalMovieRow(movie = movie, progressFraction = progressFraction, isCompleted = isCompleted, onPlay = onPlay,onCorrect=onCorrect)
}

@Composable
private fun OriginalLocalMovieRow(
    movie: LocalVideoFileItem,
    progressFraction: Float,
    isCompleted: Boolean,
    onPlay: () -> Unit,
    onCorrect: () -> Unit,
) {
    val tokens = MaterialTheme.nuvio
    val subtitle = listOfNotNull(
        stringResource(Res.string.media_movie),
        movie.year?.toString(),
        movie.extensionLabel,
        movie.sizeBytes.takeIf { it > 0L }?.let(::formatBytes),
    ).joinToString(DownloadTextSeparator)

    val statusLabel = when {
        isCompleted -> "Watched"
        progressFraction > 0.02f -> "${(progressFraction * 100).toInt()}% watched • ${movie.folderName}"
        else -> movie.folderName
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onPlay),
        horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s12),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CompactMediaPoster(movie.posterUrl, movie.title)
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s2),
        ) {
            Text(
                text = movie.title,
                style = MaterialTheme.typography.titleMedium,
                color = tokens.colors.textPrimary,
                maxLines = titleLineLimit(),
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.nuvioTypeScale.bodySm,
                color = tokens.colors.textSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = statusLabel,
                style = MaterialTheme.nuvioTypeScale.bodySm,
                color = com.nuvio.app.core.ui.neutralAndroidTextColor(if (isCompleted || progressFraction > 0.02f) tokens.colors.accent else tokens.colors.textMuted),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        IconButton(onClick=onCorrect){Icon(Icons.Rounded.MoreVert,"Correct title or artwork")}
    }
}

@Composable
private fun LocalSeriesRow(
    series: LocalSeriesGroup,
    onOpen: () -> Unit,
    onCorrect: () -> Unit,
) {
    OriginalLocalSeriesRow(series = series, onOpen = onOpen,onCorrect=onCorrect)
}

@Composable
private fun OriginalLocalSeriesRow(
    series: LocalSeriesGroup,
    onOpen: () -> Unit,
    onCorrect: () -> Unit,
) {
    val tokens = MaterialTheme.nuvio
    val seasonsLabel = "${series.seasonCount} ${if (series.seasonCount == 1) "Season" else "Seasons"}"
    val subtitle = listOfNotNull(
        stringResource(Res.string.media_series),
        series.year?.toString(),
        seasonsLabel,
        pluralStringResource(Res.plurals.downloads_episodes, series.episodes.size, series.episodes.size),
        series.totalSizeBytes.takeIf { it > 0L }?.let(::formatBytes),
    ).joinToString(DownloadTextSeparator)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen),
        horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s12),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CompactMediaPoster(series.posterUrl, series.title)
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s2),
        ) {
            Text(
                text = series.title,
                style = MaterialTheme.typography.titleMedium,
                color = tokens.colors.textPrimary,
                maxLines = titleLineLimit(),
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.nuvioTypeScale.bodySm,
                color = tokens.colors.textSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        IconButton(onClick=onCorrect){Icon(Icons.Rounded.MoreVert,"Correct title or artwork")}
    }
}

@Composable
private fun LocalSeriesEpisodeRow(
    episode: LocalVideoFileItem,
    fallbackLandscapeUrl: String?,
    progressFraction: Float,
    isCompleted: Boolean,
    onPlay: () -> Unit,
) {
    OriginalLocalSeriesEpisodeRow(episode = episode, fallbackLandscapeUrl = fallbackLandscapeUrl, progressFraction = progressFraction, isCompleted = isCompleted, onPlay = onPlay)
}

@Composable
private fun OriginalLocalSeriesEpisodeRow(
    episode: LocalVideoFileItem,
    fallbackLandscapeUrl: String?,
    progressFraction: Float,
    isCompleted: Boolean,
    onPlay: () -> Unit,
) {
    val tokens = MaterialTheme.nuvio
    val epCode = buildString {
        if (episode.seasonNumber != null && episode.episodeNumber != null) {
            append("S").append(episode.seasonNumber).append(":E").append(episode.episodeNumber)
        } else if (episode.episodeNumber != null) {
            append("E").append(episode.episodeNumber)
        }
    }
    val rowTitle = when {
        epCode.isNotBlank() && !episode.episodeTitle.isNullOrBlank() -> "$epCode • ${episode.episodeTitle}"
        epCode.isNotBlank() -> "$epCode • Episode ${episode.episodeNumber}"
        else -> episode.title
    }
    val subtitle = listOfNotNull(
        episode.extensionLabel,
        episode.sizeBytes.takeIf { it > 0L }?.let(::formatBytes),
        when {
            isCompleted -> "Watched"
            progressFraction > 0.02f -> "${(progressFraction * 100).toInt()}%"
            else -> null
        },
        if (episode.sidecarSubtitles.isNotEmpty()) "CC" else null,
    ).joinToString(DownloadTextSeparator)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onPlay),
        horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s12),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        DownloadThumbnail(
            imageUrl = episode.episodeThumbnailUrl ?: fallbackLandscapeUrl,
            watchProgress = if (isCompleted) 1f else progressFraction,
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s2),
        ) {
            Text(
                text = rowTitle,
                style = MaterialTheme.typography.titleMedium,
                color = tokens.colors.textPrimary,
                maxLines = titleLineLimit(),
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.nuvioTypeScale.bodySm,
                color = tokens.colors.textSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        IconButton(onClick = onPlay) {
            Icon(
                imageVector = Icons.Rounded.PlayArrow,
                contentDescription = "Play $rowTitle",
                tint = tokens.colors.accent,
            )
        }
    }
}

@Composable
private fun SelectionDownloadRow(mode: Boolean, ids: List<String>, selected: List<String>, onSelect: (List<String>) -> Unit, content: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (mode) Checkbox(checked = ids.all { it in selected }, onCheckedChange = { onSelect(ids) })
        Box(Modifier.weight(1f)) { content() }
    }
}
