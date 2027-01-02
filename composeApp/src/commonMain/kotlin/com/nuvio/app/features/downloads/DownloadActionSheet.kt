package com.nuvio.app.features.downloads

import com.nuvio.app.features.player.ExternalPlayerPlatform
import com.nuvio.app.features.player.ExternalPlayerPlaybackRequest
import com.nuvio.app.features.player.ExternalPlayerOpenResult
import com.nuvio.app.core.ui.NuvioToastController
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import com.nuvio.app.core.ui.titleLineLimit

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.TextButton
import androidx.compose.material3.FilterChip
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import com.nuvio.app.core.ui.NuvioBottomSheetActionRow
import com.nuvio.app.core.ui.NuvioBottomSheetDivider
import com.nuvio.app.core.ui.NuvioModalBottomSheet
import com.nuvio.app.core.ui.NuvioTokens
import com.nuvio.app.core.ui.dismissNuvioBottomSheet
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.core.ui.nuvioSafeBottomPadding
import com.nuvio.app.core.ui.nuvioTypeScale
import kotlinx.coroutines.launch
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.action_delete
import nuvio.composeapp.generated.resources.action_play
import nuvio.composeapp.generated.resources.action_resume
import nuvio.composeapp.generated.resources.action_retry
import nuvio.composeapp.generated.resources.compose_action_pause
import nuvio.composeapp.generated.resources.cw_action_go_to_details
import org.jetbrains.compose.resources.stringResource

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DownloadActionSheet(
    item: DownloadItem?,
    watchStatus: DownloadWatchStatus,
    onDismiss: () -> Unit,
    onPlay: () -> Unit,
    onToggleTransfer: () -> Unit,
    onOpenDetails: () -> Unit,
    onDelete: () -> Unit,
    onCorrect: () -> Unit = {},
    onSelectMultiple: () -> Unit = {},
) {
    if (item == null) return
    val tokens = MaterialTheme.nuvio
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val coroutineScope = rememberCoroutineScope()

    fun dismissAfter(action: () -> Unit) {
        action()
        coroutineScope.launch {
            dismissNuvioBottomSheet(sheetState = sheetState, onDismiss = onDismiss)
        }
    }

    NuvioModalBottomSheet(
        onDismissRequest = {
            coroutineScope.launch {
                dismissNuvioBottomSheet(sheetState = sheetState, onDismiss = onDismiss)
            }
        },
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(bottom = nuvioSafeBottomPadding(tokens.spacing.screenHorizontal)),
        ) {
            DownloadSheetHeader(item = item, watchStatus = watchStatus)
            DownloadTechnicalDetails(item)
            if (item.status == DownloadStatus.Completed || item.status == DownloadStatus.Failed) DownloadRepairActions(item)
            NuvioBottomSheetDivider()
            when (item.status) {
                DownloadStatus.Completed -> {
                    NuvioBottomSheetActionRow(
                        icon = Icons.Rounded.PlayArrow,
                        title = stringResource(
                            if (watchStatus.progress > 0f) Res.string.action_resume else Res.string.action_play,
                        ),
                        onClick = { dismissAfter(onPlay) },
                    )
                    if (ExternalPlayerPlatform.defaultPlayerId() != null) {
                        NuvioBottomSheetActionRow(
                            icon = Icons.Rounded.PlayArrow,
                            title = "Open in external player",
                            onClick = {
                                coroutineScope.launch {
                                    val uri = withContext(Dispatchers.Default) {
                                        runCatching { DownloadsRepository.playableLocalFileUri(item) }.getOrNull()
                                    }
                                    val result = uri?.takeIf {
                                        it.startsWith("content://", true) || it.startsWith("file:/", true)
                                    }?.let {
                                        ExternalPlayerPlatform.open(ExternalPlayerPlaybackRequest(it, item.title), null)
                                    }
                                    if (result == ExternalPlayerOpenResult.Opened) onDismiss()
                                    else NuvioToastController.show("Cannot open this download. Check folder access and installed players.")
                                }
                            },
                        )
                    }
                }
                DownloadStatus.Downloading, DownloadStatus.Queued -> NuvioBottomSheetActionRow(
                    icon = Icons.Rounded.Pause,
                    title = stringResource(Res.string.compose_action_pause),
                    onClick = { dismissAfter(onToggleTransfer) },
                )
                DownloadStatus.Paused -> NuvioBottomSheetActionRow(
                    icon = Icons.Rounded.Download,
                    title = stringResource(Res.string.action_resume),
                    onClick = { dismissAfter(onToggleTransfer) },
                )
                DownloadStatus.Failed -> NuvioBottomSheetActionRow(
                    icon = Icons.Rounded.Refresh,
                    title = stringResource(Res.string.action_retry),
                    onClick = { dismissAfter(onToggleTransfer) },
                )
            }
            NuvioBottomSheetActionRow(
                icon = Icons.Rounded.Info,
                title = stringResource(Res.string.cw_action_go_to_details),
                onClick = { dismissAfter(onOpenDetails) },
            )
            NuvioBottomSheetActionRow(
                icon = Icons.Rounded.Info,
                title = "Correct title or poster",
                onClick = { dismissAfter(onCorrect) },
            )
            NuvioBottomSheetActionRow(icon = Icons.Rounded.Info, title = "Select multiple", onClick = { dismissAfter(onSelectMultiple) })
            NuvioBottomSheetActionRow(
                icon = Icons.Rounded.DeleteOutline,
                title = stringResource(Res.string.action_delete),
                onClick = { dismissAfter(onDelete) },
            )
        }
    }
}

@Composable
private fun DownloadSheetHeader(
    item: DownloadItem,
    watchStatus: DownloadWatchStatus,
) {
    val tokens = MaterialTheme.nuvio
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = tokens.spacing.screenHorizontal, vertical = NuvioTokens.Space.s14),
        horizontalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s14),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        DownloadPoster(item = item)
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(NuvioTokens.Space.s4),
        ) {
            Text(
                text = item.title,
                style = MaterialTheme.typography.titleLarge,
                color = tokens.colors.textPrimary,
                maxLines = titleLineLimit(),
                overflow = TextOverflow.Ellipsis,
            )
            item.episodeLabel()?.let { label ->
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodyMedium,
                    color = tokens.colors.textSecondary,
                    maxLines = titleLineLimit(),
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                text = listOfNotNull(
                    formatBytes(item.sizeOnDiskBytes).takeIf { item.sizeOnDiskBytes > 0L },
                    item.providerName.takeIf { it.isNotBlank() },
                ).joinToString(DownloadTextSeparator),
                style = MaterialTheme.nuvioTypeScale.bodySm,
                color = tokens.colors.textMuted,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun DownloadTechnicalDetails(item: DownloadItem) {
    var section by remember(item.id) { mutableStateOf("Source") }
    val clipboard = LocalClipboardManager.current
    val unknown = "Not available"
    // Expose source metadata, never signed URL, tokens, cookies or headers.
    val source = listOf(
        "Provider" to item.providerName,
        "Source label" to item.streamTitle,
        "Transport" to (item.streamFormat ?: "Unknown"),
        "Advertised quality" to (item.sourceRefreshPreference?.quality ?: unknown),
        "Audio edition" to (item.audioVariant ?: unknown),
        "Audio language" to (item.selectedAudioLanguage ?: item.recoveryLanguages.joinToString().ifBlank { unknown }),
        "Original provider" to (item.originalProviderName ?: item.providerName),
        "Original source" to (item.originalStreamTitle ?: item.streamTitle),
        "Automatic recovery" to if (item.replacementSelected) "Replacement selected · 1/1" else if (item.recoveryAttempted) "Used · 1/1" else "Available · 0/1"
    )
    val download = listOf(
        "Status" to item.status.name, "Downloaded" to formatBytes(item.downloadedBytes),
        "Expected size" to (item.totalBytes?.let(::formatBytes) ?: unknown),
        "Stored size" to formatBytes(item.sizeOnDiskBytes),
        "Current phase" to (item.transferMessage ?: unknown),
        "Failure" to (item.errorMessage?.let { "See download diagnostics in Settings" } ?: "None recorded"),
        "Integrity" to if (item.isPlayable) "Offline file registered" else "Not yet complete"
    )
    val uri = item.localFileUri
    var savedSubtitles by remember(uri) { mutableStateOf<Int?>(null) }
    androidx.compose.runtime.LaunchedEffect(uri) {
        savedSubtitles = uri?.let { local -> kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            runCatching { DownloadSubtitles.localSubtitles(local).size }.getOrNull()
        } }
    }
    val media = listOf(
        "Selected video height" to (item.selectedVideoHeight?.let { "${it}p" } ?: unknown),
        "Verified file resolution" to (item.verifiedMedia?.let { facts -> if (facts.width != null && facts.height != null) "${facts.width} × ${facts.height}" else null } ?: unknown),
        "Video codec" to (item.verifiedMedia?.videoMime ?: unknown),
        "Audio codec" to (item.verifiedMedia?.audioMime ?: unknown),
        "Verified audio languages" to (item.verifiedMedia?.audioLanguages?.joinToString()?.ifBlank { unknown } ?: unknown),
        "Duration" to (item.verifiedMedia?.durationMs?.let { duration ->
            val seconds = (duration / 1_000L).coerceAtLeast(0L)
            listOf(seconds / 3600, (seconds / 60) % 60, seconds % 60)
                .joinToString(":") { it.toString().padStart(2, '0') }
        } ?: unknown),
        "Audio track" to (item.selectedAudioLanguage ?: unknown),
        "Advertised subtitles" to item.sourceSubtitles.size.toString(),
        "Saved subtitle tracks" to (savedSubtitles?.toString() ?: "Pending"),
        "Saved skip markers" to (item.offlineSkip?.segments?.size?.toString() ?: unknown)
    )
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("Source", "Download", "Media").forEach { name ->
                FilterChip(selected = section == name, onClick = { section = name }, label = { Text(name) })
            }
        }
        val fields = when (section) { "Source" -> source; "Download" -> download; else -> media }
        fields.forEach { (label, value) ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.nuvio.colors.textSecondary)
                Text(value.ifBlank { unknown }, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
        }
        TextButton(onClick = {
            clipboard.setText(AnnotatedString(listOf("Download: ${item.title}", "Status: ${item.status}", "Recovery used: ${item.recoveryAttempted}",
                "Replacement selected: ${item.replacementSelected}", "Bytes: ${item.downloadedBytes}", "Quality: ${item.sourceRefreshPreference?.quality ?: unknown}").joinToString("\n")))
        }) { Text("Copy safe diagnostics") }
    }
}
