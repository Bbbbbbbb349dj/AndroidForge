@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class, androidx.compose.animation.ExperimentalSharedTransitionApi::class)

package com.nuvio.app.features.plugins

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.ui.draw.clip

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import com.nuvio.app.core.ui.DialogButton
import com.nuvio.app.core.ui.DialogButtonStyle
import com.nuvio.app.core.ui.DialogButtons
import com.nuvio.app.core.ui.DialogSurface
import com.nuvio.app.core.ui.NuvioTokens
import com.nuvio.app.core.ui.nuvio
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.nuvio.app.core.ui.NuvioIconActionButton
import com.nuvio.app.core.ui.NuvioInfoBadge
import com.nuvio.app.core.ui.NuvioInputField
import com.nuvio.app.core.ui.NuvioModalBottomSheet
import com.nuvio.app.core.ui.NuvioPrimaryButton
import com.nuvio.app.core.ui.NuvioSectionLabel
import com.nuvio.app.core.ui.NuvioSurfaceCard
import com.nuvio.app.core.ui.NuvioToastController
import com.nuvio.app.features.cloudstream.AddCloudStreamRepositoryResult
import com.nuvio.app.features.cloudstream.CloudStreamBulkInstallResult
import com.nuvio.app.features.cloudstream.CloudStreamInstallResult
import com.nuvio.app.features.cloudstream.CloudStreamPlatformSupport
import com.nuvio.app.features.cloudstream.CloudStreamExtensionConfigBridge
import com.nuvio.app.features.cloudstream.CloudStreamInternalSource
import com.nuvio.app.features.cloudstream.CloudStreamPluginConfigSnapshot
import com.nuvio.app.features.cloudstream.CloudStreamPluginItem
import com.nuvio.app.features.cloudstream.CloudStreamPreferenceEntry
import com.nuvio.app.features.cloudstream.CloudStreamSubProviderConfig
import kotlinx.coroutines.delay
import com.nuvio.app.features.cloudstream.CloudStreamRepository
import com.nuvio.app.features.settings.AppLanguage
import com.nuvio.app.features.settings.ThemeSettingsRepository
import com.nuvio.app.features.streams.StreamSourcePreferencesRepository
import com.nuvio.app.features.streams.cloudStreamAddonId
import kotlinx.coroutines.launch

private enum class CloudStreamStatusFilter(val key: String) {
    ALL("all"),
    INSTALLED("installed"),
    ENABLED("enabled"),
    UPDATES("updates"),
    PINNED("pinned"),
    AVAILABLE("available"),
}

private enum class CloudStreamSortOrder(val key: String) {
    SMART("smart"),
    ENABLED_FIRST("enabled_first"),
    INSTALLED_FIRST("installed_first"),
    NAME_ASC("name_asc"),
    NAME_DESC("name_desc"),
    VERSION_DESC("version_desc"),
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
internal fun CloudStreamAdvancedSettingsSection() {
    LaunchedEffect(Unit) {
        ThemeSettingsRepository.ensureLoaded()
        CloudStreamRepository.initialize()
    }
    val state by CloudStreamRepository.uiState.collectAsStateWithLifecycle()
    val selectedAppLanguage by ThemeSettingsRepository.selectedAppLanguage.collectAsStateWithLifecycle()
    val sourcePreferences by remember {
        StreamSourcePreferencesRepository.ensureLoaded()
        StreamSourcePreferencesRepository.uiState
    }.collectAsStateWithLifecycle()
    val copy = remember(selectedAppLanguage) { CloudStreamSettingsCopy.forLanguage(selectedAppLanguage) }
    val scope = rememberCoroutineScope()
    var repositoryUrl by rememberSaveable { mutableStateOf("") }
    var editingRepositoryUrl by rememberSaveable { mutableStateOf<String?>(null) }
    var isAddingRepository by remember { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var selectedLanguage by rememberSaveable { mutableStateOf<String?>(null) }
    var selectedType by rememberSaveable { mutableStateOf<String?>(null) }
    var statusFilterKey by rememberSaveable { mutableStateOf(CloudStreamStatusFilter.ALL.key) }
    var sortOrderKey by rememberSaveable { mutableStateOf(CloudStreamSortOrder.SMART.key) }
    val selectedStatusFilter = remember(statusFilterKey) {
        CloudStreamStatusFilter.entries.firstOrNull { it.key == statusFilterKey } ?: CloudStreamStatusFilter.ALL
    }
    val selectedSortOrder = remember(sortOrderKey) {
        CloudStreamSortOrder.entries.firstOrNull { it.key == sortOrderKey } ?: CloudStreamSortOrder.SMART
    }
    var showFilterSheet by remember { mutableStateOf(false) }
    val activeFilterCount =
        (if (selectedStatusFilter != CloudStreamStatusFilter.ALL) 1 else 0) +
            (if (selectedSortOrder != CloudStreamSortOrder.SMART) 1 else 0) +
            (if (selectedLanguage != null) 1 else 0) +
            (if (selectedType != null) 1 else 0)
    var message by rememberSaveable { mutableStateOf<String?>(null) }
    var bulkInstallMessage by rememberSaveable { mutableStateOf<String?>(null) }
    var isBulkInstalling by remember { mutableStateOf(false) }
    var configuringPluginId by rememberSaveable { mutableStateOf<String?>(null) }
    var useNuvioSettingsUi by remember {
        mutableStateOf(CloudStreamExtensionConfigBridge.preferNuvioSettingsUi())
    }

    val languages = remember(state.plugins) {
        state.plugins.mapNotNull { it.metadata.language }.distinct().sorted()
    }
    val types = remember(state.plugins) {
        state.plugins.flatMap { it.metadata.rawTvTypes }.distinct().sorted()
    }
    val pinnedSourceIds = remember(sourcePreferences.pinnedSources) {
        sourcePreferences.pinnedSources.map { it.id }.toSet()
    }
    val installedTotalCount = remember(state.plugins) { state.plugins.count { it.isInstalled } }
    val enabledTotalCount = remember(state.plugins) { state.plugins.count { it.isInstalled && it.enabled } }
    val updatesTotalCount = remember(state.plugins) { state.plugins.count { it.isInstalled && it.hasUpdate } }
    val pinnedTotalCount = remember(state.plugins, pinnedSourceIds) {
        state.plugins.count { cloudStreamAddonId(it.metadata.id.value) in pinnedSourceIds }
    }
    val availableNotInstalledCount = remember(state.plugins) { state.plugins.count { !it.isInstalled } }
    val updatableInstalledPlugins = remember(state.plugins) {
        state.plugins.filter { it.isInstalled && it.hasUpdate && !it.isInstalling }
    }
    val visiblePlugins = remember(
        state.plugins,
        query,
        selectedLanguage,
        selectedType,
        selectedStatusFilter,
        selectedSortOrder,
        pinnedSourceIds,
    ) {
        val normalizedQuery = query.trim().lowercase()
        val filtered = state.plugins.filter { item ->
            val matchesStatus = when (selectedStatusFilter) {
                CloudStreamStatusFilter.ALL -> true
                CloudStreamStatusFilter.INSTALLED -> item.isInstalled
                CloudStreamStatusFilter.ENABLED -> item.isInstalled && item.enabled
                CloudStreamStatusFilter.UPDATES -> item.isInstalled && item.hasUpdate
                CloudStreamStatusFilter.PINNED -> cloudStreamAddonId(item.metadata.id.value) in pinnedSourceIds
                CloudStreamStatusFilter.AVAILABLE -> !item.isInstalled
            }
            matchesStatus &&
                (normalizedQuery.isBlank() || listOf(
                    item.metadata.name,
                    item.metadata.internalName,
                    item.metadata.description.orEmpty(),
                    item.metadata.authors.joinToString(" "),
                ).any { it.lowercase().contains(normalizedQuery) }) &&
                (selectedLanguage == null || item.metadata.language == selectedLanguage) &&
                (selectedType == null || selectedType in item.metadata.rawTvTypes)
        }
        val comparator = when (selectedSortOrder) {
            CloudStreamSortOrder.SMART -> compareByDescending<CloudStreamPluginItem> {
                cloudStreamAddonId(it.metadata.id.value) in pinnedSourceIds
            }.thenByDescending { it.isInstalled && it.hasUpdate }
                .thenByDescending { it.isInstalled && it.enabled }
                .thenByDescending { it.isInstalled }
                .thenBy { it.metadata.name.lowercase() }
            CloudStreamSortOrder.ENABLED_FIRST -> compareByDescending<CloudStreamPluginItem> {
                it.isInstalled && it.enabled
            }.thenByDescending { it.isInstalled }
                .thenBy { it.metadata.name.lowercase() }
            CloudStreamSortOrder.INSTALLED_FIRST -> compareByDescending<CloudStreamPluginItem> {
                it.isInstalled
            }.thenByDescending { it.enabled }
                .thenBy { it.metadata.name.lowercase() }
            CloudStreamSortOrder.NAME_ASC -> compareBy<CloudStreamPluginItem> {
                it.metadata.name.lowercase()
            }
            CloudStreamSortOrder.NAME_DESC -> compareByDescending<CloudStreamPluginItem> {
                it.metadata.name.lowercase()
            }
            CloudStreamSortOrder.VERSION_DESC -> compareByDescending<CloudStreamPluginItem> {
                it.metadata.version
            }.thenBy { it.metadata.name.lowercase() }
        }
        filtered.sortedWith(comparator)
    }
    val bulkActionPlugins = remember(visiblePlugins) {
        visiblePlugins.filter { item ->
            !item.isInstalling &&
                item.metadata.status.canInstall &&
                item.compatibility.isRunnable &&
                (!item.isRunnable || item.hasUpdate || !item.isInstalled || !item.verified)
        }
    }

    NuvioSectionLabel(copy.sectionTitle)
    NuvioSurfaceCard {
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            NuvioInfoBadge(text = copy.repositoryCount(state.repositories.size))
            CloudStreamFilterChip(
                label = copy.installedCount(installedTotalCount),
                selected = selectedStatusFilter == CloudStreamStatusFilter.INSTALLED,
                onClick = {
                    statusFilterKey = if (selectedStatusFilter == CloudStreamStatusFilter.INSTALLED) {
                        CloudStreamStatusFilter.ALL.key
                    } else {
                        CloudStreamStatusFilter.INSTALLED.key
                    }
                },
            )
            CloudStreamFilterChip(
                label = copy.enabledProviderCount(enabledTotalCount),
                selected = selectedStatusFilter == CloudStreamStatusFilter.ENABLED,
                onClick = {
                    statusFilterKey = if (selectedStatusFilter == CloudStreamStatusFilter.ENABLED) {
                        CloudStreamStatusFilter.ALL.key
                    } else {
                        CloudStreamStatusFilter.ENABLED.key
                    }
                },
            )
        }
        Spacer(Modifier.height(12.dp))
        Text(
            text = copy.sectionDescription,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (CloudStreamExtensionConfigBridge.isSupported) {
            Spacer(Modifier.height(12.dp))
            CloudStreamSettingsUiModeSelector(
                useNuvioSettingsUi = useNuvioSettingsUi,
                onModeChange = { preferNuvio ->
                    useNuvioSettingsUi = preferNuvio
                    CloudStreamExtensionConfigBridge.setPreferNuvioSettingsUi(preferNuvio)
                },
            )
        }
    }

    if (!state.securityWarningAccepted) {
        NuvioSurfaceCard {
            Text(
                text = copy.securityWarningTitle,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.error,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = copy.securityWarningBody,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(12.dp))
            NuvioPrimaryButton(
                text = copy.acceptSecurityWarning,
                onClick = CloudStreamRepository::acceptSecurityWarning,
            )
        }
    }

    NuvioSurfaceCard {
        Text(
            text = if (editingRepositoryUrl == null) copy.addRepositoryTitle else copy.editRepositoryTitle,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.height(10.dp))
        NuvioInputField(
            value = repositoryUrl,
            onValueChange = {
                repositoryUrl = it
                message = null
            },
            placeholder = "Repository URL, MegaProvider, or MegaRepo",
        )
        Spacer(Modifier.height(12.dp))
        NuvioPrimaryButton(
            text = when {
                isAddingRepository -> copy.repositoryLoading
                editingRepositoryUrl != null -> copy.applyRepositoryChange
                else -> copy.addRepository
            },
            enabled = repositoryUrl.isNotBlank() && !isAddingRepository,
            onClick = {
                val requested = repositoryUrl.trim()
                val previous = editingRepositoryUrl
                isAddingRepository = true
                message = null
                scope.launch {
                    if (previous != null && requested == previous) {
                        CloudStreamRepository.refreshRepository(previous)
                        message = copy.repositoryRefreshing
                    } else if (
                        previous == null && (
                            requested.equals("MegaProvider", ignoreCase = true) ||
                                requested.equals("MegaRepo", ignoreCase = true) ||
                                requested.contains("self-similarity/MegaRepo", ignoreCase = true)
                            )
                    ) {
                        val result = CloudStreamRepository.discoverRepositories(requested)
                        message = if (result.isSuccess) {
                            copy.repositoriesDiscovered(result.getOrThrow())
                        } else {
                            result.exceptionOrNull()?.message ?: copy.repositoryDiscoveryFailed
                        }
                    } else {
                        when (val result = CloudStreamRepository.addRepository(requested)) {
                            is AddCloudStreamRepositoryResult.Success -> {
                                previous?.let(CloudStreamRepository::removeRepository)
                                repositoryUrl = ""
                                editingRepositoryUrl = null
                                message = copy.repositoryAdded(result.repository.name)
                            }
                            is AddCloudStreamRepositoryResult.Error -> message = result.message
                        }
                    }
                    isAddingRepository = false
                }
            },
        )
        message?.let {
            Spacer(Modifier.height(10.dp))
            Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }

    if (state.repositories.isNotEmpty()) {
        NuvioSectionLabel(copy.repositoriesSectionTitle)
        state.repositories.forEach { repository ->
            NuvioSurfaceCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                repository.manifest.name,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            if (!repository.enabled) {
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = copy.disabled,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.error,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                        }
                        Text(
                            repository.manifest.sourceUrl,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        repository.errorMessage?.let {
                            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        }
                    }
                    Switch(
                        checked = repository.enabled,
                        onCheckedChange = { isChecked ->
                            CloudStreamRepository.setRepositoryEnabled(repository.manifest.sourceUrl, isChecked)
                        },
                        modifier = Modifier.padding(end = 4.dp),
                    )
                    IconButton(
                        onClick = {
                            repositoryUrl = repository.manifest.sourceUrl
                            editingRepositoryUrl = repository.manifest.sourceUrl
                        },
                    ) {
                        Icon(Icons.Rounded.Edit, contentDescription = copy.editRepositoryContentDescription)
                    }
                    IconButton(onClick = { CloudStreamRepository.refreshRepository(repository.manifest.sourceUrl) }) {
                        Icon(Icons.Rounded.Refresh, contentDescription = copy.refreshRepositoryContentDescription)
                    }
                    IconButton(onClick = { CloudStreamRepository.removeRepository(repository.manifest.sourceUrl) }) {
                        Icon(Icons.Rounded.Delete, contentDescription = copy.removeRepositoryContentDescription)
                    }
                }
            }
        }
    }

    val installedRepositoryUrls = remember(state.repositories) {
        state.repositories.map { it.manifest.sourceUrl }.toSet()
    }
    val discoveredRepositories = remember(state.discoveredRepositories, installedRepositoryUrls) {
        state.discoveredRepositories.filterNot { it.sourceUrl in installedRepositoryUrls }
    }

    if (discoveredRepositories.isNotEmpty()) {
        NuvioSectionLabel(copy.discoveredRepositoriesSectionTitle)
        discoveredRepositories.forEach { repository ->
            NuvioSurfaceCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AsyncImage(
                        model = repository.iconUrl,
                        contentDescription = null,
                        modifier = Modifier.size(48.dp).clip(RoundedCornerShape(12.dp)),
                        contentScale = ContentScale.Crop,
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(repository.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text(
                            repository.sourceUrl,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    OutlinedButton(
                        enabled = !isAddingRepository,
                        onClick = {
                            isAddingRepository = true
                            message = null
                            scope.launch {
                                when (val result = CloudStreamRepository.addRepository(repository.sourceUrl)) {
                                    is AddCloudStreamRepositoryResult.Success -> message = copy.repositoryAdded(result.repository.name)
                                    is AddCloudStreamRepositoryResult.Error -> message = result.message
                                }
                                isAddingRepository = false
                            }
                        },
                    ) {
                        Text(copy.installRepository)
                    }
                }
            }
        }
    }

    if (state.plugins.isNotEmpty()) {
        NuvioSectionLabel(copy.providersSectionTitle)
        NuvioSurfaceCard {
            Text(copy.searchAndFilterTitle, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(10.dp))
            NuvioInputField(
                value = query,
                onValueChange = { query = it },
                placeholder = copy.searchPlaceholder,
                trailingContent = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { showFilterSheet = true }) {
                            if (activeFilterCount > 0) {
                                BadgedBox(
                                    badge = { Badge { Text(text = activeFilterCount.toString()) } },
                                ) {
                                    Icon(Icons.Rounded.Tune, contentDescription = "Sort and filter extensions")
                                }
                            } else {
                                Icon(Icons.Rounded.Tune, contentDescription = "Sort and filter extensions")
                            }
                        }
                        if (query.isNotEmpty()) {
                            IconButton(onClick = { query = "" }) {
                                Icon(Icons.Rounded.Close, contentDescription = "Clear search")
                            }
                        }
                    }
                },
            )
            if (showFilterSheet) {
                val filterSheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
                NuvioModalBottomSheet(
                    onDismissRequest = { showFilterSheet = false },
                    sheetState = filterSheetState,
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 20.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = "Extension Status",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            CloudStreamFilterChip(
                                label = "All (${state.plugins.size})",
                                selected = selectedStatusFilter == CloudStreamStatusFilter.ALL,
                            ) { statusFilterKey = CloudStreamStatusFilter.ALL.key }
                            CloudStreamFilterChip(
                                label = "Installed ($installedTotalCount)",
                                selected = selectedStatusFilter == CloudStreamStatusFilter.INSTALLED,
                            ) { statusFilterKey = CloudStreamStatusFilter.INSTALLED.key }
                            CloudStreamFilterChip(
                                label = "Enabled ($enabledTotalCount)",
                                selected = selectedStatusFilter == CloudStreamStatusFilter.ENABLED,
                            ) { statusFilterKey = CloudStreamStatusFilter.ENABLED.key }
                            if (updatesTotalCount > 0 || selectedStatusFilter == CloudStreamStatusFilter.UPDATES) {
                                CloudStreamFilterChip(
                                    label = "Updates ($updatesTotalCount)",
                                    selected = selectedStatusFilter == CloudStreamStatusFilter.UPDATES,
                                ) { statusFilterKey = CloudStreamStatusFilter.UPDATES.key }
                            }
                            if (pinnedTotalCount > 0 || selectedStatusFilter == CloudStreamStatusFilter.PINNED) {
                                CloudStreamFilterChip(
                                    label = "Pinned ($pinnedTotalCount)",
                                    selected = selectedStatusFilter == CloudStreamStatusFilter.PINNED,
                                ) { statusFilterKey = CloudStreamStatusFilter.PINNED.key }
                            }
                            CloudStreamFilterChip(
                                label = "Not Installed ($availableNotInstalledCount)",
                                selected = selectedStatusFilter == CloudStreamStatusFilter.AVAILABLE,
                            ) { statusFilterKey = CloudStreamStatusFilter.AVAILABLE.key }
                        }
                        Text(
                            text = "Sort Extensions",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            listOf(
                                CloudStreamSortOrder.SMART to "Smart Order",
                                CloudStreamSortOrder.ENABLED_FIRST to "Enabled First",
                                CloudStreamSortOrder.INSTALLED_FIRST to "Installed First",
                                CloudStreamSortOrder.NAME_ASC to "Name (A-Z)",
                                CloudStreamSortOrder.NAME_DESC to "Name (Z-A)",
                                CloudStreamSortOrder.VERSION_DESC to "Newest Version",
                            ).forEach { (order, label) ->
                                CloudStreamFilterChip(
                                    label = label,
                                    selected = selectedSortOrder == order,
                                ) { sortOrderKey = order.key }
                            }
                        }
                        Text(
                            text = "Languages & Types",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            CloudStreamFilterChip(copy.allLanguages, selectedLanguage == null) { selectedLanguage = null }
                            languages.forEach { language ->
                                CloudStreamFilterChip(language.uppercase(), selectedLanguage == language) {
                                    selectedLanguage = language.takeUnless { selectedLanguage == language }
                                }
                            }
                        }
                        if (types.isNotEmpty()) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                CloudStreamFilterChip(copy.allTypes, selectedType == null) { selectedType = null }
                                types.forEach { type ->
                                    CloudStreamFilterChip(type, selectedType == type) {
                                        selectedType = type.takeUnless { selectedType == type }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            Button(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.dp),
                enabled = state.securityWarningAccepted && !isBulkInstalling && bulkActionPlugins.isNotEmpty(),
                onClick = {
                    val targetIds = bulkActionPlugins.map { it.metadata.id.value }
                    isBulkInstalling = true
                    bulkInstallMessage = null
                    message = null
                    scope.launch {
                        bulkInstallMessage = runCatching {
                            CloudStreamRepository.installAndEnablePlugins(targetIds).toUserMessage(copy)
                        }.getOrElse { error ->
                            error.message ?: copy.bulkInstallFailed
                        }
                        isBulkInstalling = false
                    }
                },
            ) {
                Icon(Icons.Rounded.CloudDownload, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(
                    text = when {
                        isBulkInstalling -> copy.bulkInstalling
                        bulkActionPlugins.isEmpty() -> copy.allInstalledAndActive
                        else -> copy.installAndEnableAll(bulkActionPlugins.size)
                    },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (updatableInstalledPlugins.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(46.dp),
                    enabled = state.securityWarningAccepted && !isBulkInstalling,
                    onClick = {
                        val updateIds = updatableInstalledPlugins.map { it.metadata.id.value }
                        isBulkInstalling = true
                        bulkInstallMessage = null
                        scope.launch {
                            bulkInstallMessage = runCatching {
                                CloudStreamRepository.installAndEnablePlugins(updateIds).toUserMessage(copy)
                            }.getOrElse { err ->
                                err.message ?: copy.bulkInstallFailed
                            }
                            isBulkInstalling = false
                        }
                    },
                ) {
                    Icon(Icons.Rounded.Refresh, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = "Update all installed (${updatableInstalledPlugins.size})",
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
            val hasActiveFilters = query.isNotBlank() ||
                selectedLanguage != null ||
                selectedType != null ||
                selectedStatusFilter != CloudStreamStatusFilter.ALL ||
                selectedSortOrder != CloudStreamSortOrder.SMART
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "Showing ${visiblePlugins.size} of ${state.plugins.size} extensions",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (hasActiveFilters) {
                    Text(
                        text = "Reset filters",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.clickable {
                            query = ""
                            selectedLanguage = null
                            selectedType = null
                            statusFilterKey = CloudStreamStatusFilter.ALL.key
                            sortOrderKey = CloudStreamSortOrder.SMART.key
                        },
                    )
                }
            }
            bulkInstallMessage?.let {
                Spacer(Modifier.height(10.dp))
                Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }

    visiblePlugins.forEach { plugin ->
        CloudStreamPluginCard(
            plugin = plugin,
            securityWarningAccepted = state.securityWarningAccepted,
            pinnedSourceIds = pinnedSourceIds,
            copy = copy,
            useNuvioSettingsUi = useNuvioSettingsUi,
            onMessage = { message = it },
            onOpenConfig = { configuringPluginId = plugin.metadata.id.value },
        )
    }

    val configuringPlugin = configuringPluginId?.let { id ->
        state.plugins.firstOrNull { it.metadata.id.value == id }
    }
    if (configuringPlugin != null) {
        CloudStreamExtensionSettingsDialog(
            plugin = configuringPlugin,
            onDismiss = { configuringPluginId = null },
            onLaunchNativeSettings = {
                val targetId = configuringPlugin.metadata.id.value
                configuringPluginId = null
                scope.launch {
                    delay(140)
                    CloudStreamRepository.openPluginSettings(targetId)
                        .onFailure { error ->
                            val errText = error.message
                                ?: "Could not open CloudStream native settings"
                            message = errText
                            NuvioToastController.show(errText)
                        }
                }
            },
        )
    }
}

private fun CloudStreamBulkInstallResult.toUserMessage(copy: CloudStreamSettingsCopy): String {
    if (requestedCount == 0) return copy.noPluginsToInstall
    val enabledText = copy.enabledPluginCount(enabledCount)
    val installText = if (installedCount > 0) copy.installedOrUpdatedCount(installedCount) else ""
    val skippedText = if (skippedCount > 0) copy.pendingOperationCount(skippedCount) else ""
    val failureText = failures.firstOrNull()?.let { first ->
        copy.skippedFailureCount(failures.size, first.pluginName, first.message.localizedCloudStreamFailure(copy))
    }.orEmpty()
    return when {
        enabledCount > 0 -> "$enabledText$installText$skippedText$failureText."
        failures.isNotEmpty() -> {
            val first = failures.first()
            copy.noPluginEnabled(first.pluginName, first.message.localizedCloudStreamFailure(copy))
        }
        skippedCount > 0 -> copy.onlyPendingOperations(skippedCount)
        else -> copy.noPluginsToInstall
    }
}

@Composable
internal fun CloudStreamPluginCard(
    plugin: CloudStreamPluginItem,
    securityWarningAccepted: Boolean,
    pinnedSourceIds: Set<String>,
    copy: CloudStreamSettingsCopy,
    useNuvioSettingsUi: Boolean = false,
    onMessage: (String) -> Unit,
    onOpenConfig: () -> Unit = {},
) {
    if (com.nuvio.app.core.ui.isModernInterface) ModernCloudStreamPluginCard(plugin = plugin, securityWarningAccepted = securityWarningAccepted, pinnedSourceIds = pinnedSourceIds, copy = copy, useNuvioSettingsUi = useNuvioSettingsUi, onMessage = onMessage, onOpenConfig = onOpenConfig)
    else OriginalCloudStreamPluginCard(plugin = plugin, securityWarningAccepted = securityWarningAccepted, pinnedSourceIds = pinnedSourceIds, copy = copy, useNuvioSettingsUi = useNuvioSettingsUi, onMessage = onMessage, onOpenConfig = onOpenConfig)
}

@Composable
internal fun OriginalCloudStreamPluginCard(
    plugin: CloudStreamPluginItem,
    securityWarningAccepted: Boolean,
    pinnedSourceIds: Set<String>,
    copy: CloudStreamSettingsCopy,
    useNuvioSettingsUi: Boolean = false,
    onMessage: (String) -> Unit,
    onOpenConfig: () -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    val configurable = rememberExtensionConfigurationAvailable(plugin)
    val sourceId = remember(plugin.metadata.id.value) { cloudStreamAddonId(plugin.metadata.id.value) }
    val isPinnedSource = sourceId in pinnedSourceIds
    NuvioSurfaceCard {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            AsyncImage(
                model = plugin.metadata.iconUrl,
                contentDescription = null,
                modifier = Modifier.size(52.dp).clip(RoundedCornerShape(14.dp)),
                contentScale = ContentScale.Crop,
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(plugin.metadata.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text(
                    plugin.metadata.authors.joinToString().ifBlank { copy.unknownAuthor },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                NuvioIconActionButton(
                    icon = Icons.Rounded.PushPin,
                    contentDescription = if (isPinnedSource) copy.unpinSource else copy.pinSource,
                    tint = if (isPinnedSource) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    onClick = {
                        if (isPinnedSource) {
                            StreamSourcePreferencesRepository.unpinSource(sourceId)
                        } else {
                            StreamSourcePreferencesRepository.pinSource(sourceId, plugin.metadata.name)
                        }
                    },
                )
                if (plugin.isInstalled && configurable) {
                    IconButton(
                        enabled = plugin.enabled && plugin.verified && plugin.compatibility.isRunnable,
                        onClick = {
                            if (CloudStreamExtensionConfigBridge.isSupported && useNuvioSettingsUi) {
                                onOpenConfig()
                            } else {
                                scope.launch {
                                    CloudStreamRepository.openPluginSettings(plugin.metadata.id.value)
                                        .onFailure { error ->
                                            if (CloudStreamExtensionConfigBridge.isSupported) {
                                                NuvioToastController.show(
                                                    "Native CloudStream UI unavailable — opening Nuvio extension settings",
                                                )
                                                onOpenConfig()
                                            } else {
                                                val errText = error.message
                                                    ?: "This extension does not provide configurable settings"
                                                onMessage(errText)
                                                NuvioToastController.show(errText)
                                            }
                                        }
                                }
                            }
                        },
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Settings,
                            contentDescription = "Configure ${plugin.metadata.name}",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Switch(
                    checked = plugin.enabled,
                    enabled = plugin.isInstalled && plugin.verified && plugin.compatibility.isRunnable,
                    onCheckedChange = { CloudStreamRepository.setPluginEnabled(plugin.metadata.id.value, it) },
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(
            plugin.metadata.description ?: copy.noDescription,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(10.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            NuvioInfoBadge(text = copy.currentVersion(plugin.metadata.version))
            plugin.installedVersion?.let { NuvioInfoBadge(text = copy.installedVersion(it)) }
            plugin.metadata.language?.let { NuvioInfoBadge(text = it.uppercase()) }
            plugin.metadata.rawTvTypes.forEach { NuvioInfoBadge(text = it) }
            NuvioInfoBadge(
                text = when {
                    plugin.metadata.fileHash != null && plugin.verified -> copy.sha256Verified
                    plugin.metadata.fileHash != null -> copy.hashUnverified
                    plugin.verified -> copy.packageChecked
                    else -> copy.packageUnchecked
                },
            )
            NuvioInfoBadge(
                text = when (plugin.compatibility.platformSupport) {
                    CloudStreamPlatformSupport.AndroidAndIos -> copy.androidAndIosCompatible
                    CloudStreamPlatformSupport.AndroidOnly -> copy.androidCompatible
                    CloudStreamPlatformSupport.Unsupported -> copy.runtimeIncompatible
                },
            )
        }
        Spacer(Modifier.height(10.dp))
        Text(
            text = copy.compatibilityReason(plugin.compatibility.platformSupport),
            style = MaterialTheme.typography.bodySmall,
            color = if (plugin.compatibility.isRunnable) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
        )
        plugin.errorMessage?.let {
            Spacer(Modifier.height(6.dp))
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
        Spacer(Modifier.height(12.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                modifier = Modifier.weight(1f),
                enabled = securityWarningAccepted && !plugin.isInstalling,
                onClick = {
                    scope.launch {
                        val result = if (plugin.hasUpdate) {
                            CloudStreamRepository.updatePlugin(plugin.metadata.id.value)
                        } else {
                            CloudStreamRepository.installPlugin(plugin.metadata.id.value)
                        }
                        onMessage(
                            when (result) {
                                is CloudStreamInstallResult.Success -> copy.pluginInstalled(result.plugin.metadata.name)
                                is CloudStreamInstallResult.Error -> result.message.localizedCloudStreamFailure(copy)
                            },
                        )
                    }
                },
            ) {
                Text(
                    when {
                        plugin.isInstalling -> copy.downloading
                        plugin.hasUpdate -> copy.update
                        plugin.isInstalled -> copy.reinstall
                        else -> copy.install
                    },
                )
            }
            if (plugin.isInstalled) {
                OutlinedButton(
                    modifier = Modifier.weight(1f),
                    onClick = { CloudStreamRepository.removePlugin(plugin.metadata.id.value) },
                ) {
                    Text(copy.remove)
                }
            }
        }
    }
}

internal class CloudStreamSettingsCopy private constructor(
    private val turkish: Boolean,
) {
    val sectionTitle: String =
        if (turkish) "CloudStream / CS3" else "CloudStream / CS3"
    val repositoriesSectionTitle: String =
        if (turkish) "CS3 repositoryleri" else "CS3 repositories"
    val discoveredRepositoriesSectionTitle: String =
        if (turkish) "Bulunan repositoryler" else "Discovered repositories"
    val providersSectionTitle: String =
        if (turkish) "CS3 providerları" else "CS3 providers"
    val sectionDescription: String =
        if (turkish) {
            "Standart .cs3 paketleri indirilen üçüncü taraf kodudur. Android full sürümü bu paketleri CloudStream çalışma zamanı ile çalıştırabilir; iOS yalnızca uygulamaya derlenmiş uyumluluk adaptörlerini kullanabilir. Yalnızca güvendiğiniz depoları ve eklentileri kurun."
        } else {
            "Standard .cs3 packages are downloaded third-party code. Android full builds can run them with the embedded CloudStream runtime; iOS can only use compatibility adapters compiled into the app. Only install repositories and plugins you trust."
        }
    val securityWarningTitle: String =
        if (turkish) "Üçüncü taraf kod güvenlik uyarısı" else "Third-party code security warning"
    val securityWarningBody: String =
        if (turkish) {
            "Repository ve eklentiler Mew tarafından yönetilmez. Yalnızca güvendiğiniz kaynakları ekleyin. Paket denetlenmeden provider etkinleştirilemez."
        } else {
            "Repositories and plugins are not managed by Mew. Only add sources you trust. A provider cannot be enabled until its package is checked."
        }
    val acceptSecurityWarning: String =
        if (turkish) "Uyarıyı okudum ve kabul ediyorum" else "I have read and accept the warning"
    val addRepositoryTitle: String =
        if (turkish) "CloudStream repository ekle" else "Add CloudStream repository"
    val editRepositoryTitle: String =
        if (turkish) "Repository bağlantısını düzenle" else "Edit repository link"
    val repositoryLoading: String =
        if (turkish) "Repository okunuyor…" else "Reading repository..."
    val applyRepositoryChange: String =
        if (turkish) "Değişikliği uygula" else "Apply changes"
    val addRepository: String =
        if (turkish) "Repository ekle" else "Add repository"
    val repositoryRefreshing: String =
        if (turkish) "Repository yenileniyor." else "Refreshing repository."
    val repositoryDiscoveryFailed: String =
        if (turkish) "Repository listesi yüklenemedi." else "Repository list could not be loaded."
    val installRepository: String =
        if (turkish) "Kur" else "Install"
    val editRepositoryContentDescription: String =
        if (turkish) "Repository düzenle" else "Edit repository"
    val refreshRepositoryContentDescription: String =
        if (turkish) "Repository yenile" else "Refresh repository"
    val removeRepositoryContentDescription: String =
        if (turkish) "Repository kaldır" else "Remove repository"
    val toggleRepositoryContentDescription: String =
        if (turkish) "Repository aç/kapat" else "Toggle repository"
    val disabled: String =
        if (turkish) "Devre dışı" else "Disabled"
    val searchAndFilterTitle: String =
        if (turkish) "Eklenti ara ve filtrele" else "Search and filter plugins"
    val searchPlaceholder: String =
        if (turkish) "Eklenti, açıklama veya yazar ara" else "Search plugin, description, or author"
    val allLanguages: String =
        if (turkish) "Tüm diller" else "All languages"
    val allTypes: String =
        if (turkish) "Tüm türler" else "All types"
    val bulkInstallFailed: String =
        if (turkish) "Toplu kurulum tamamlanamadı." else "Bulk install could not be completed."
    val bulkInstalling: String =
        if (turkish) "Toplu kurulum yapılıyor…" else "Bulk install in progress..."
    val allInstalledAndActive: String =
        if (turkish) "Tümü kurulu ve aktif" else "Everything is installed and active"
    val noPluginsToInstall: String =
        if (turkish) "Kurulacak eklenti bulunamadı." else "No plugins to install."
    val unknownAuthor: String =
        if (turkish) "Yazar belirtilmemiş" else "Author not specified"
    val noDescription: String =
        if (turkish) "Açıklama yok." else "No description."
    val sha256Verified: String =
        if (turkish) "SHA-256 doğrulandı" else "SHA-256 verified"
    val hashUnverified: String =
        if (turkish) "Hash doğrulanmadı" else "Hash unverified"
    val packageChecked: String =
        if (turkish) "Paket denetlendi" else "Package checked"
    val packageUnchecked: String =
        if (turkish) "Paket denetlenmedi" else "Package unchecked"
    val androidAndIosCompatible: String =
        if (turkish) "Android + iOS uyumlu" else "Android + iOS compatible"
    val androidCompatible: String =
        if (turkish) "Android uyumlu" else "Android compatible"
    val runtimeIncompatible: String =
        if (turkish) "Runtime uyumsuz" else "Runtime incompatible"
    val downloading: String =
        if (turkish) "İndiriliyor…" else "Downloading..."
    val update: String =
        if (turkish) "Güncelle" else "Update"
    val reinstall: String =
        if (turkish) "Yeniden kur" else "Reinstall"
    val install: String =
        if (turkish) "Kur" else "Install"
    val remove: String =
        if (turkish) "Kaldır" else "Remove"
    val pinSource: String =
        if (turkish) "Kaynağı sabitle" else "Pin source"
    val unpinSource: String =
        if (turkish) "Kaynak sabitlemesini kaldır" else "Unpin source"
    val acceptSecurityWarningFailure: String =
        if (turkish) "Üçüncü taraf eklenti güvenlik uyarısını kabul edin." else "Accept the third-party plugin security warning."
    val pluginNotFoundFailure: String =
        if (turkish) "Eklenti bulunamadı." else "Plugin was not found."
    val pluginDownFailure: String =
        if (turkish) "Bu eklenti şu anda kapalı görünüyor." else "This plugin appears to be down."
    val packageEnableFailure: String =
        if (turkish) {
            "Paket kuruldu ama doğrulama/uyumluluk şartları nedeniyle aktif edilemedi."
        } else {
            "The package was installed, but could not be enabled because verification or compatibility checks failed."
        }

    fun repositoryCount(count: Int): String =
        if (turkish) "$count repository" else "$count repositories"

    fun installedCount(count: Int): String =
        if (turkish) "$count kurulu" else "$count installed"

    fun enabledProviderCount(count: Int): String =
        if (turkish) "$count etkin provider" else "$count enabled providers"

    fun repositoryAdded(name: String): String =
        if (turkish) "$name eklendi." else "$name added."

    fun repositoriesDiscovered(count: Int): String =
        if (turkish) "$count repository bulundu." else "Found $count repositories."

    fun installAndEnableAll(count: Int): String =
        if (turkish) "Tümünü kur ve aktif et ($count)" else "Install and enable all ($count)"

    fun enabledPluginCount(count: Int): String =
        if (turkish) "$count eklenti aktif edildi" else "$count plugins enabled"

    fun installedOrUpdatedCount(count: Int): String =
        if (turkish) ", $count paket kuruldu/güncellendi" else ", $count packages installed/updated"

    fun pendingOperationCount(count: Int): String =
        if (turkish) ", $count işlem zaten sürüyor" else ", $count operations already in progress"

    fun skippedFailureCount(count: Int, pluginName: String, message: String): String =
        if (turkish) {
            ". $count eklenti atlandı: $pluginName - $message"
        } else {
            ". $count plugins skipped: $pluginName - $message"
        }

    fun noPluginEnabled(pluginName: String, message: String): String =
        if (turkish) {
            "Hiçbir eklenti aktif edilemedi: $pluginName - $message"
        } else {
            "No plugins could be enabled: $pluginName - $message"
        }

    fun onlyPendingOperations(count: Int): String =
        if (turkish) "$count işlem zaten sürüyor." else "$count operations are already in progress."

    fun currentVersion(version: Int): String =
        if (turkish) "Güncel v$version" else "Current v$version"

    fun installedVersion(version: Int): String =
        if (turkish) "Kurulu v$version" else "Installed v$version"

    fun compatibilityReason(platformSupport: CloudStreamPlatformSupport): String =
        when (platformSupport) {
            CloudStreamPlatformSupport.AndroidAndIos -> {
                if (turkish) {
                    "Bu provider, Mew içine derlenmiş incelenmiş çapraz platform adaptörü kullanır."
                } else {
                    "This provider has a reviewed cross-platform adapter compiled into Mew."
                }
            }
            CloudStreamPlatformSupport.AndroidOnly -> {
                if (turkish) {
                    "Android full sürümü bu standart CloudStream .cs3 paketini gömülü CloudStream çalışma zamanı ile çalıştırır."
                } else {
                    "Android full builds execute this standard CloudStream .cs3 package with the embedded CloudStream runtime."
                }
            }
            CloudStreamPlatformSupport.Unsupported -> {
                if (turkish) {
                    "Bu standart .cs3 paketi Android DEX kodu içerir ve iOS üzerinde çalışamaz."
                } else {
                    "This standard .cs3 package contains Android DEX code, which cannot run on iOS."
                }
            }
        }

    fun pluginInstalled(name: String): String =
        if (turkish) "$name paketi denetlendi ve kuruldu." else "$name package was checked and installed."

    companion object {
        fun forLanguage(language: AppLanguage): CloudStreamSettingsCopy =
            CloudStreamSettingsCopy(turkish = language == AppLanguage.TURKISH)
    }
}

private fun String.localizedCloudStreamFailure(copy: CloudStreamSettingsCopy): String =
    when (this) {
        "Accept the third-party plugin security warning before installation",
        "Accept the third-party plugin security warning.",
        "Üçüncü taraf eklenti güvenlik uyarısını kabul edin." -> copy.acceptSecurityWarningFailure
        "CloudStream plugin was not found",
        "Plugin was not found.",
        "Eklenti bulunamadı." -> copy.pluginNotFoundFailure
        "This CloudStream plugin is marked as down",
        "This plugin appears to be down.",
        "Bu eklenti şu anda kapalı görünüyor." -> copy.pluginDownFailure
        "The package was installed, but could not be enabled because verification or compatibility checks failed.",
        "Paket kuruldu ama doğrulama/uyumluluk şartları nedeniyle aktif edilemedi." -> copy.packageEnableFailure
        else -> this
    }

@Composable
private fun CloudStreamFilterChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    if (com.nuvio.app.core.ui.isModernInterface) ModernCloudStreamFilterChip(label = label, selected = selected, onClick = onClick)
    else OriginalCloudStreamFilterChip(label = label, selected = selected, onClick = onClick)
}

@Composable
private fun OriginalCloudStreamFilterChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        modifier = Modifier.clickable(onClick = onClick),
        shape = RoundedCornerShape(999.dp),
        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
        contentColor = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
        border = BorderStroke(1.dp, if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant),
    ) {
        Text(
            label,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
        )
    }
}


@Composable
private fun CloudStreamSettingsUiModeSelector(
    useNuvioSettingsUi: Boolean,
    onModeChange: (Boolean) -> Unit,
) {
    val tokens = MaterialTheme.nuvio
    Surface(
        shape = RoundedCornerShape(NuvioTokens.Radius.md),
        color = tokens.colors.surfaceElevated,
        border = BorderStroke(1.dp, tokens.colors.borderSubtle),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Tune,
                    contentDescription = null,
                    tint = tokens.colors.accent,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    text = "Extension Gear Button UI",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = tokens.colors.textPrimary,
                )
            }
            Text(
                text = "CloudStream UI is the default. Switch to Nuvio UI if an extension's native settings screen doesn't work.",
                style = MaterialTheme.typography.bodySmall,
                color = tokens.colors.textSecondary,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                NuvioModeSegmentChip(
                    label = "CloudStream UI (Default)",
                    selected = !useNuvioSettingsUi,
                    onClick = { onModeChange(false) },
                    modifier = Modifier.weight(1f),
                )
                NuvioModeSegmentChip(
                    label = "Nuvio UI",
                    selected = useNuvioSettingsUi,
                    onClick = { onModeChange(true) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun NuvioModeSegmentChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tokens = MaterialTheme.nuvio
    Surface(
        shape = RoundedCornerShape(NuvioTokens.Radius.sm),
        color = if (selected) tokens.colors.accent.copy(alpha = 0.2f) else tokens.colors.surfaceCard,
        border = BorderStroke(
            width = 1.dp,
            color = if (selected) tokens.colors.accent else tokens.colors.borderSubtle,
        ),
        modifier = modifier.clickable(onClick = onClick),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = if (selected) tokens.colors.accent else tokens.colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private enum class NuvioExtConfigTab {
    Sources,
    Domains,
    Tokens,
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CloudStreamExtensionSettingsDialog(
    plugin: CloudStreamPluginItem,
    onDismiss: () -> Unit,
    onLaunchNativeSettings: () -> Unit,
) {
    val tokens = MaterialTheme.nuvio
    val scope = rememberCoroutineScope()
    var snapshot by remember(plugin.metadata.id.value) { mutableStateOf<CloudStreamPluginConfigSnapshot?>(null) }
    var loadError by remember(plugin.metadata.id.value) { mutableStateOf<String?>(null) }
    var isBusy by remember { mutableStateOf(true) }
    var activeTab by remember { mutableStateOf(NuvioExtConfigTab.Sources) }
    var sourceQuery by remember { mutableStateOf("") }
    var newKey by remember { mutableStateOf("") }
    var newValue by remember { mutableStateOf("") }
    var newType by remember { mutableStateOf("string") }

    LaunchedEffect(plugin.metadata.id.value) {
        isBusy = true
        loadError = null
        CloudStreamExtensionConfigBridge.inspect(plugin)
            .onSuccess { snapshot = it }
            .onFailure { loadError = it.message ?: "Failed to inspect extension settings" }
        isBusy = false
    }

    DialogSurface(
        onDismissRequest = onDismiss,
        modifier = Modifier.fillMaxWidth(0.95f),
        title = plugin.metadata.name.ifBlank { plugin.metadata.internalName },
        message = "Nuvio Extension Configuration",
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        val snap = snapshot

        if (snap != null) {
            val enabledSourcesCount = snap.internalSources.count { it.enabled }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                NuvioModeSegmentChip(
                    label = "Sources ($enabledSourcesCount/${snap.internalSources.size})",
                    selected = activeTab == NuvioExtConfigTab.Sources,
                    onClick = { activeTab = NuvioExtConfigTab.Sources },
                    modifier = Modifier.weight(1.25f),
                )
                NuvioModeSegmentChip(
                    label = "Domains (${snap.subProviders.size})",
                    selected = activeTab == NuvioExtConfigTab.Domains,
                    onClick = { activeTab = NuvioExtConfigTab.Domains },
                    modifier = Modifier.weight(0.9f),
                )
                NuvioModeSegmentChip(
                    label = "Tokens",
                    selected = activeTab == NuvioExtConfigTab.Tokens,
                    onClick = { activeTab = NuvioExtConfigTab.Tokens },
                    modifier = Modifier.weight(0.85f),
                )
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 440.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (isBusy && snap == null) {
                Text(
                    text = "Inspecting extension sources and settings...",
                    style = MaterialTheme.typography.bodyMedium,
                    color = tokens.colors.textSecondary,
                )
            }

            loadError?.let { err ->
                Text(
                    text = err,
                    style = MaterialTheme.typography.bodySmall,
                    color = tokens.colors.danger,
                )
            }

            if (snap != null) {
                if (snap.hasNativeSettings) {
                    Surface(
                        shape = RoundedCornerShape(NuvioTokens.Radius.md),
                        color = tokens.colors.surfaceCard,
                        border = BorderStroke(1.dp, tokens.colors.borderSubtle),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(onClick = onLaunchNativeSettings),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Open CloudStream Native UI",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = tokens.colors.textPrimary,
                                )
                                Text(
                                    text = "Launch ${plugin.metadata.name}'s built-in dialog directly",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = tokens.colors.textSecondary,
                                )
                            }
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.OpenInNew,
                                contentDescription = null,
                                tint = tokens.colors.accent,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }

                when (activeTab) {
                    NuvioExtConfigTab.Sources -> {
                        val filteredSources = remember(snap.internalSources, sourceQuery) {
                            val q = sourceQuery.trim().lowercase()
                            if (q.isEmpty()) {
                                snap.internalSources
                            } else {
                                snap.internalSources.filter { src ->
                                    src.name.lowercase().contains(q) ||
                                        src.id.lowercase().contains(q) ||
                                        src.kind.lowercase().contains(q)
                                }
                            }
                        }

                        if (snap.internalSources.size > 4) {
                            NuvioInputField(
                                value = sourceQuery,
                                onValueChange = { sourceQuery = it },
                                placeholder = "Search ${snap.internalSources.size} sources inside ${plugin.metadata.name}...",
                                trailingContent = if (sourceQuery.isNotEmpty()) {
                                    {
                                        IconButton(onClick = { sourceQuery = "" }) {
                                            Icon(
                                                imageVector = Icons.Rounded.Close,
                                                contentDescription = "Clear",
                                                tint = tokens.colors.textMuted,
                                            )
                                        }
                                    }
                                } else null,
                            )
                        }

                        val toggleableFiltered = remember(filteredSources) {
                            filteredSources.filter { it.canToggle }.map { it.id }
                        }
                        if (toggleableFiltered.size > 1) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                NuvioModeSegmentChip(
                                    label = "Enable All (${toggleableFiltered.size})",
                                    selected = false,
                                    onClick = {
                                        scope.launch {
                                            CloudStreamExtensionConfigBridge.setAllInternalSources(
                                                plugin = plugin,
                                                prefFile = snap.defaultPrefFile,
                                                sourceIds = toggleableFiltered,
                                                enabled = true,
                                            ).onSuccess { updated ->
                                                snapshot = updated
                                                NuvioToastController.show("Enabled ${toggleableFiltered.size} sources")
                                            }
                                        }
                                    },
                                    modifier = Modifier.weight(1f),
                                )
                                NuvioModeSegmentChip(
                                    label = "Disable All",
                                    selected = false,
                                    onClick = {
                                        scope.launch {
                                            CloudStreamExtensionConfigBridge.setAllInternalSources(
                                                plugin = plugin,
                                                prefFile = snap.defaultPrefFile,
                                                sourceIds = toggleableFiltered,
                                                enabled = false,
                                            ).onSuccess { updated ->
                                                snapshot = updated
                                                NuvioToastController.show("Disabled ${toggleableFiltered.size} sources")
                                            }
                                        }
                                    },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }

                        if (filteredSources.isEmpty()) {
                            Text(
                                text = "No matching sources found inside this extension.",
                                style = MaterialTheme.typography.bodySmall,
                                color = tokens.colors.textMuted,
                                modifier = Modifier.padding(vertical = 8.dp),
                            )
                        } else {
                            filteredSources.forEach { src ->
                                InternalSourceRowCard(
                                    source = src,
                                    onToggle = { checked ->
                                        scope.launch {
                                            CloudStreamExtensionConfigBridge.toggleInternalSource(
                                                plugin = plugin,
                                                prefFile = snap.defaultPrefFile,
                                                sourceId = src.id,
                                                enabled = checked,
                                            ).onSuccess { updated ->
                                                snapshot = updated
                                            }.onFailure { err ->
                                                NuvioToastController.show(err.message ?: "Could not update source")
                                            }
                                        }
                                    },
                                )
                            }
                        }
                    }

                    NuvioExtConfigTab.Domains -> {
                        if (snap.subProviders.isEmpty()) {
                            Text(
                                text = "This extension does not register separate MainAPI domains.",
                                style = MaterialTheme.typography.bodySmall,
                                color = tokens.colors.textMuted,
                            )
                        } else {
                            snap.subProviders.forEach { sub ->
                                SubProviderConfigCard(
                                    sub = sub,
                                    onSave = { enabled, overrideUrl ->
                                        scope.launch {
                                            CloudStreamExtensionConfigBridge.updateSubProvider(
                                                plugin = plugin,
                                                apiClassName = sub.apiClassName,
                                                enabled = enabled,
                                                overrideMainUrl = overrideUrl,
                                            ).onSuccess { updated ->
                                                snapshot = updated
                                                NuvioToastController.show("Saved ${sub.name}")
                                            }.onFailure { err ->
                                                NuvioToastController.show(err.message ?: "Could not save provider config")
                                            }
                                        }
                                    },
                                )
                            }
                        }
                    }

                    NuvioExtConfigTab.Tokens -> {
                        Text(
                            text = "Configure FebBox/SuperStream UI token, Wyzie subtitles key, concurrency, cookies, or custom extension flags (${snap.defaultPrefFile}).",
                            style = MaterialTheme.typography.bodySmall,
                            color = tokens.colors.textSecondary,
                        )

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            listOf(
                                Triple("token", "string", "FebBox Token"),
                                Triple("wyzie_key", "string", "Wyzie Key"),
                                Triple("provider_concurrency", "int", "Concurrency"),
                                Triple("tmdb_language_code", "string", "TMDB Lang"),
                                Triple("cookie", "string", "Cookie"),
                            ).forEach { (presetKey, presetType, label) ->
                                NuvioModeSegmentChip(
                                    label = "+ $label",
                                    selected = newKey == presetKey,
                                    onClick = {
                                        newKey = presetKey
                                        newType = presetType
                                        if (presetKey == "provider_concurrency" && newValue.isBlank()) {
                                            newValue = "8"
                                        } else if (presetKey == "tmdb_language_code" && newValue.isBlank()) {
                                            newValue = "en-US"
                                        }
                                    },
                                )
                            }
                        }

                        snap.preferences.forEach { entry ->
                            PreferenceEntryCard(
                                entry = entry,
                                onSave = { updatedVal ->
                                    scope.launch {
                                        CloudStreamExtensionConfigBridge.savePreference(
                                            plugin = plugin,
                                            prefFile = entry.prefFile,
                                            key = entry.key,
                                            value = updatedVal,
                                            valueType = entry.valueType,
                                        ).onSuccess { updated ->
                                            snapshot = updated
                                            NuvioToastController.show("Saved ${entry.key}")
                                        }.onFailure { err ->
                                            NuvioToastController.show(err.message ?: "Failed saving ${entry.key}")
                                        }
                                    }
                                },
                                onDelete = {
                                    scope.launch {
                                        CloudStreamExtensionConfigBridge.deletePreference(
                                            plugin = plugin,
                                            prefFile = entry.prefFile,
                                            key = entry.key,
                                        ).onSuccess { updated ->
                                            snapshot = updated
                                            NuvioToastController.show("Removed ${entry.key}")
                                        }
                                    }
                                },
                            )
                        }

                        Surface(
                            shape = RoundedCornerShape(NuvioTokens.Radius.md),
                            color = tokens.colors.surfaceCard,
                            border = BorderStroke(1.dp, tokens.colors.borderSubtle),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    text = "Add / Set Preference Key",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = tokens.colors.textPrimary,
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    listOf("string", "boolean", "int").forEach { t ->
                                        NuvioModeSegmentChip(
                                            label = t.uppercase(),
                                            selected = newType == t,
                                            onClick = {
                                                newType = t
                                                if (t == "boolean" && newValue !in listOf("true", "false")) {
                                                    newValue = "true"
                                                }
                                            },
                                            modifier = Modifier.weight(1f),
                                        )
                                    }
                                }
                                NuvioInputField(
                                    value = newKey,
                                    onValueChange = { newKey = it },
                                    placeholder = "Key name (e.g. token, wyzie_key, cookie)",
                                )
                                NuvioInputField(
                                    value = newValue,
                                    onValueChange = { newValue = it },
                                    placeholder = if (newType == "boolean") "true or false" else "Value",
                                )
                                DialogButton(
                                    text = "Save Key",
                                    enabled = newKey.isNotBlank(),
                                    style = DialogButtonStyle.Primary,
                                    onClick = {
                                        val k = newKey.trim()
                                        val v = newValue
                                        val vt = newType
                                        scope.launch {
                                            CloudStreamExtensionConfigBridge.savePreference(
                                                plugin = plugin,
                                                prefFile = snap.defaultPrefFile,
                                                key = k,
                                                value = v,
                                                valueType = vt,
                                            ).onSuccess { updated ->
                                                snapshot = updated
                                                newKey = ""
                                                newValue = ""
                                                NuvioToastController.show("Saved $k")
                                            }.onFailure { err ->
                                                NuvioToastController.show(err.message ?: "Failed saving key")
                                            }
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }
                    }
                }
            }
        }

        DialogButtons {
            DialogButton(
                text = "Reload",
                onClick = {
                    scope.launch {
                        CloudStreamExtensionConfigBridge.reloadPlugin(plugin)
                            .onSuccess {
                                snapshot = it
                                NuvioToastController.show("Reloaded ${plugin.metadata.name}")
                            }
                    }
                },
                style = DialogButtonStyle.Secondary,
            )
            DialogButton(
                text = "Done",
                onClick = onDismiss,
                style = DialogButtonStyle.Primary,
            )
        }
    }
}

@Composable
private fun InternalSourceRowCard(
    source: CloudStreamInternalSource,
    onToggle: (Boolean) -> Unit,
) {
    if (com.nuvio.app.core.ui.isModernInterface) ModernInternalSourceRowCard(source = source, onToggle = onToggle)
    else OriginalInternalSourceRowCard(source = source, onToggle = onToggle)
}

@Composable
private fun OriginalInternalSourceRowCard(
    source: CloudStreamInternalSource,
    onToggle: (Boolean) -> Unit,
) {
    val tokens = MaterialTheme.nuvio
    Surface(
        shape = RoundedCornerShape(NuvioTokens.Radius.md),
        color = tokens.colors.surfaceCard,
        border = BorderStroke(
            width = 1.dp,
            color = if (source.enabled) tokens.colors.borderSubtle else tokens.colors.borderSubtle.copy(alpha = 0.45f),
        ),
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (source.canToggle) Modifier.clickable { onToggle(!source.enabled) } else Modifier,
            ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = source.name,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = if (source.enabled) tokens.colors.textPrimary else tokens.colors.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .background(
                                color = tokens.colors.accent.copy(alpha = 0.16f),
                                shape = RoundedCornerShape(4.dp),
                            )
                            .padding(horizontal = 6.dp, vertical = 1.dp),
                    ) {
                        Text(
                            text = source.kind.uppercase(),
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                            fontWeight = FontWeight.Bold,
                            color = tokens.colors.accent,
                        )
                    }
                    if (!source.id.contains("::")) {
                        Text(
                            text = source.id,
                            style = MaterialTheme.typography.labelSmall,
                            color = tokens.colors.textMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            if (source.canToggle) {
                Switch(
                    checked = source.enabled,
                    onCheckedChange = onToggle,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = tokens.colors.onAccent,
                        checkedTrackColor = tokens.colors.accent,
                        uncheckedThumbColor = tokens.colors.textSecondary,
                        uncheckedTrackColor = tokens.colors.surfaceElevated,
                    ),
                )
            } else {
                Text(
                    text = "ACTIVE",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = tokens.colors.accent,
                )
            }
        }
    }
}

@Composable
private fun SubProviderConfigCard(
    sub: CloudStreamSubProviderConfig,
    onSave: (enabled: Boolean, overrideUrl: String) -> Unit,
) {
    if (com.nuvio.app.core.ui.isModernInterface) ModernSubProviderConfigCard(sub = sub, onSave = onSave)
    else OriginalSubProviderConfigCard(sub = sub, onSave = onSave)
}

@Composable
private fun OriginalSubProviderConfigCard(
    sub: CloudStreamSubProviderConfig,
    onSave: (enabled: Boolean, overrideUrl: String) -> Unit,
) {
    val tokens = MaterialTheme.nuvio
    var urlDraft by remember(sub.apiClassName, sub.overrideMainUrl) {
        mutableStateOf(sub.overrideMainUrl)
    }
    Surface(
        shape = RoundedCornerShape(NuvioTokens.Radius.md),
        color = tokens.colors.surfaceCard,
        border = BorderStroke(1.dp, tokens.colors.borderSubtle),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = sub.name,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = tokens.colors.textPrimary,
                    )
                    Text(
                        text = "${sub.lang.uppercase()} • ${sub.defaultMainUrl}",
                        style = MaterialTheme.typography.bodySmall,
                        color = tokens.colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Switch(
                    checked = sub.enabled,
                    onCheckedChange = { checked -> onSave(checked, urlDraft) },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = tokens.colors.onAccent,
                        checkedTrackColor = tokens.colors.accent,
                        uncheckedThumbColor = tokens.colors.textSecondary,
                        uncheckedTrackColor = tokens.colors.surfaceElevated,
                    ),
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    NuvioInputField(
                        value = urlDraft,
                        onValueChange = { urlDraft = it },
                        placeholder = "Custom domain override (${sub.defaultMainUrl})",
                    )
                }
                IconButton(
                    onClick = { onSave(sub.enabled, urlDraft) },
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Check,
                        contentDescription = "Save domain",
                        tint = tokens.colors.accent,
                    )
                }
                if (urlDraft.isNotBlank()) {
                    IconButton(
                        onClick = {
                            urlDraft = ""
                            onSave(sub.enabled, "")
                        },
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "Reset domain",
                            tint = tokens.colors.textSecondary,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PreferenceEntryCard(
    entry: CloudStreamPreferenceEntry,
    onSave: (String) -> Unit,
    onDelete: () -> Unit,
) {
    if (com.nuvio.app.core.ui.isModernInterface) ModernPreferenceEntryCard(entry = entry, onSave = onSave, onDelete = onDelete)
    else OriginalPreferenceEntryCard(entry = entry, onSave = onSave, onDelete = onDelete)
}

@Composable
private fun OriginalPreferenceEntryCard(
    entry: CloudStreamPreferenceEntry,
    onSave: (String) -> Unit,
    onDelete: () -> Unit,
) {
    val tokens = MaterialTheme.nuvio
    var draft by remember(entry.prefFile, entry.key, entry.value) { mutableStateOf(entry.value) }
    val friendlyTitle = when (entry.key) {
        "token" -> "FebBox / SuperStream UI Token (token)"
        "wyzie_key" -> "Wyzie Subtitles API Key (wyzie_key)"
        "provider_concurrency" -> "Scraper Concurrency (provider_concurrency)"
        "tmdb_language_code" -> "TMDB Metadata Language (tmdb_language_code)"
        "streamplay_stremio_saved_links" -> "Stremio Addon Links"
        else -> entry.key
    }
    Surface(
        shape = RoundedCornerShape(NuvioTokens.Radius.md),
        color = tokens.colors.surfaceCard,
        border = BorderStroke(1.dp, tokens.colors.borderSubtle),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = friendlyTitle,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = tokens.colors.textPrimary,
                    )
                    Text(
                        text = if (entry.isDiscoveredHint) "Available key (${entry.valueType}) — not set" else "${entry.prefFile} (${entry.valueType})",
                        style = MaterialTheme.typography.bodySmall,
                        color = tokens.colors.textMuted,
                    )
                }
                if (entry.valueType == "boolean") {
                    Switch(
                        checked = draft.equals("true", ignoreCase = true),
                        onCheckedChange = { checked ->
                            val next = checked.toString()
                            draft = next
                            onSave(next)
                        },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = tokens.colors.onAccent,
                            checkedTrackColor = tokens.colors.accent,
                            uncheckedThumbColor = tokens.colors.textSecondary,
                            uncheckedTrackColor = tokens.colors.surfaceElevated,
                        ),
                    )
                }
                if (!entry.isDiscoveredHint) {
                    IconButton(onClick = onDelete) {
                        Icon(
                            imageVector = Icons.Rounded.Delete,
                            contentDescription = "Delete ${entry.key}",
                            tint = tokens.colors.danger,
                        )
                    }
                }
            }
            if (entry.valueType != "boolean") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        NuvioInputField(
                            value = draft,
                            onValueChange = { draft = it },
                            placeholder = "Enter ${entry.key}...",
                        )
                    }
                    IconButton(onClick = { onSave(draft) }) {
                        Icon(
                            imageVector = Icons.Rounded.Check,
                            contentDescription = "Save ${entry.key}",
                            tint = tokens.colors.accent,
                        )
                    }
                }
            }
        }
    }
}


@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.foundation.ExperimentalFoundationApi::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun ModernInternalSourceRowCard(
    source: CloudStreamInternalSource,
    onToggle: (Boolean) -> Unit,
) {
    val tokens = MaterialTheme.nuvio
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = tokens.colors.surfaceCard,
        border = BorderStroke(
            width = 1.dp,
            color = if (source.enabled) tokens.colors.borderSubtle else tokens.colors.borderSubtle.copy(alpha = 0.45f),
        ),
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (source.canToggle) Modifier.clickable { onToggle(!source.enabled) } else Modifier,
            ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = source.name,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = if (source.enabled) tokens.colors.textPrimary else tokens.colors.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .background(
                                color = tokens.colors.accent.copy(alpha = 0.16f),
                                shape = RoundedCornerShape(4.dp),
                            )
                            .padding(horizontal = 6.dp, vertical = 1.dp),
                    ) {
                        Text(
                            text = source.kind.uppercase(),
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                            fontWeight = FontWeight.Bold,
                            color = tokens.colors.accent,
                        )
                    }
                    if (!source.id.contains("::")) {
                        Text(
                            text = source.id,
                            style = MaterialTheme.typography.labelSmall,
                            color = tokens.colors.textMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            if (source.canToggle) {
                Switch(
                    checked = source.enabled,
                    onCheckedChange = onToggle,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = tokens.colors.onAccent,
                        checkedTrackColor = tokens.colors.accent,
                        uncheckedThumbColor = tokens.colors.textSecondary,
                        uncheckedTrackColor = tokens.colors.surfaceElevated,
                    ),
                )
            } else {
                Text(
                    text = "ACTIVE",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = tokens.colors.accent,
                )
            }
        }
    }
}


@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.foundation.ExperimentalFoundationApi::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun ModernSubProviderConfigCard(
    sub: CloudStreamSubProviderConfig,
    onSave: (enabled: Boolean, overrideUrl: String) -> Unit,
) {
    val tokens = MaterialTheme.nuvio
    var urlDraft by remember(sub.apiClassName, sub.overrideMainUrl) {
        mutableStateOf(sub.overrideMainUrl)
    }
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = tokens.colors.surfaceCard,
        border = BorderStroke(1.dp, tokens.colors.borderSubtle),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = sub.name,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = tokens.colors.textPrimary,
                    )
                    Text(
                        text = "${sub.lang.uppercase()} • ${sub.defaultMainUrl}",
                        style = MaterialTheme.typography.bodySmall,
                        color = tokens.colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Switch(
                    checked = sub.enabled,
                    onCheckedChange = { checked -> onSave(checked, urlDraft) },
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = tokens.colors.onAccent,
                        checkedTrackColor = tokens.colors.accent,
                        uncheckedThumbColor = tokens.colors.textSecondary,
                        uncheckedTrackColor = tokens.colors.surfaceElevated,
                    ),
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    NuvioInputField(
                        value = urlDraft,
                        onValueChange = { urlDraft = it },
                        placeholder = "Custom domain override (${sub.defaultMainUrl})",
                    )
                }
                IconButton(
                    onClick = { onSave(sub.enabled, urlDraft) },
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Check,
                        contentDescription = "Save domain",
                        tint = tokens.colors.accent,
                    )
                }
                if (urlDraft.isNotBlank()) {
                    IconButton(
                        onClick = {
                            urlDraft = ""
                            onSave(sub.enabled, "")
                        },
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "Reset domain",
                            tint = tokens.colors.textSecondary,
                        )
                    }
                }
            }
        }
    }
}


@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.foundation.ExperimentalFoundationApi::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun ModernPreferenceEntryCard(
    entry: CloudStreamPreferenceEntry,
    onSave: (String) -> Unit,
    onDelete: () -> Unit,
) {
    val tokens = MaterialTheme.nuvio
    var draft by remember(entry.prefFile, entry.key, entry.value) { mutableStateOf(entry.value) }
    val friendlyTitle = when (entry.key) {
        "token" -> "FebBox / SuperStream UI Token (token)"
        "wyzie_key" -> "Wyzie Subtitles API Key (wyzie_key)"
        "provider_concurrency" -> "Scraper Concurrency (provider_concurrency)"
        "tmdb_language_code" -> "TMDB Metadata Language (tmdb_language_code)"
        "streamplay_stremio_saved_links" -> "Stremio Addon Links"
        else -> entry.key
    }
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = tokens.colors.surfaceCard,
        border = BorderStroke(1.dp, tokens.colors.borderSubtle),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = friendlyTitle,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = tokens.colors.textPrimary,
                    )
                    Text(
                        text = if (entry.isDiscoveredHint) "Available key (${entry.valueType}) — not set" else "${entry.prefFile} (${entry.valueType})",
                        style = MaterialTheme.typography.bodySmall,
                        color = tokens.colors.textMuted,
                    )
                }
                if (entry.valueType == "boolean") {
                    Switch(
                        checked = draft.equals("true", ignoreCase = true),
                        onCheckedChange = { checked ->
                            val next = checked.toString()
                            draft = next
                            onSave(next)
                        },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = tokens.colors.onAccent,
                            checkedTrackColor = tokens.colors.accent,
                            uncheckedThumbColor = tokens.colors.textSecondary,
                            uncheckedTrackColor = tokens.colors.surfaceElevated,
                        ),
                    )
                }
                if (!entry.isDiscoveredHint) {
                    IconButton(onClick = onDelete) {
                        Icon(
                            imageVector = Icons.Rounded.Delete,
                            contentDescription = "Delete ${entry.key}",
                            tint = tokens.colors.danger,
                        )
                    }
                }
            }
            if (entry.valueType != "boolean") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        NuvioInputField(
                            value = draft,
                            onValueChange = { draft = it },
                            placeholder = "Enter ${entry.key}...",
                        )
                    }
                    IconButton(onClick = { onSave(draft) }) {
                        Icon(
                            imageVector = Icons.Rounded.Check,
                            contentDescription = "Save ${entry.key}",
                            tint = tokens.colors.accent,
                        )
                    }
                }
            }
        }
    }
}


@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.foundation.ExperimentalFoundationApi::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun ModernCloudStreamFilterChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    com.nuvio.app.core.ui.ModernTag(label, selected, onClick)
}


@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.foundation.ExperimentalFoundationApi::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun ModernCloudStreamPluginCard(
    plugin: CloudStreamPluginItem,
    securityWarningAccepted: Boolean,
    pinnedSourceIds: Set<String>,
    copy: CloudStreamSettingsCopy,
    useNuvioSettingsUi: Boolean = false,
    onMessage: (String) -> Unit,
    onOpenConfig: () -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    val configurable = rememberExtensionConfigurationAvailable(plugin)
    val sourceId = remember(plugin.metadata.id.value) { cloudStreamAddonId(plugin.metadata.id.value) }
    val isPinnedSource = sourceId in pinnedSourceIds
    com.nuvio.app.core.ui.ModernPanel {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            AsyncImage(
                model = plugin.metadata.iconUrl,
                contentDescription = null,
                modifier = Modifier.size(64.dp).clip(RoundedCornerShape(20.dp)),
                contentScale = ContentScale.Crop,
            )
            Spacer(Modifier.width(18.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(plugin.metadata.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                Text(
                    plugin.metadata.authors.joinToString().ifBlank { copy.unknownAuthor },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                NuvioIconActionButton(
                    icon = Icons.Rounded.PushPin,
                    contentDescription = if (isPinnedSource) copy.unpinSource else copy.pinSource,
                    tint = if (isPinnedSource) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    onClick = {
                        if (isPinnedSource) {
                            StreamSourcePreferencesRepository.unpinSource(sourceId)
                        } else {
                            StreamSourcePreferencesRepository.pinSource(sourceId, plugin.metadata.name)
                        }
                    },
                )
                if (plugin.isInstalled && configurable) {
                    IconButton(
                        enabled = plugin.enabled && plugin.verified && plugin.compatibility.isRunnable,
                        onClick = {
                            if (CloudStreamExtensionConfigBridge.isSupported && useNuvioSettingsUi) {
                                onOpenConfig()
                            } else {
                                scope.launch {
                                    CloudStreamRepository.openPluginSettings(plugin.metadata.id.value)
                                        .onFailure { error ->
                                            if (CloudStreamExtensionConfigBridge.isSupported) {
                                                NuvioToastController.show(
                                                    "Native CloudStream UI unavailable — opening Nuvio extension settings",
                                                )
                                                onOpenConfig()
                                            } else {
                                                val errText = error.message
                                                    ?: "This extension does not provide configurable settings"
                                                onMessage(errText)
                                                NuvioToastController.show(errText)
                                            }
                                        }
                                }
                            }
                        },
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Settings,
                            contentDescription = "Configure ${plugin.metadata.name}",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Switch(
                    checked = plugin.enabled,
                    enabled = plugin.isInstalled && plugin.verified && plugin.compatibility.isRunnable,
                    onCheckedChange = { CloudStreamRepository.setPluginEnabled(plugin.metadata.id.value, it) },
                )
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(
            plugin.metadata.description ?: copy.noDescription,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(10.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            NuvioInfoBadge(text = copy.currentVersion(plugin.metadata.version))
            plugin.installedVersion?.let { NuvioInfoBadge(text = copy.installedVersion(it)) }
            plugin.metadata.language?.let { NuvioInfoBadge(text = it.uppercase()) }
            plugin.metadata.rawTvTypes.forEach { NuvioInfoBadge(text = it) }
            NuvioInfoBadge(
                text = when {
                    plugin.metadata.fileHash != null && plugin.verified -> copy.sha256Verified
                    plugin.metadata.fileHash != null -> copy.hashUnverified
                    plugin.verified -> copy.packageChecked
                    else -> copy.packageUnchecked
                },
            )
            NuvioInfoBadge(
                text = when (plugin.compatibility.platformSupport) {
                    CloudStreamPlatformSupport.AndroidAndIos -> copy.androidAndIosCompatible
                    CloudStreamPlatformSupport.AndroidOnly -> copy.androidCompatible
                    CloudStreamPlatformSupport.Unsupported -> copy.runtimeIncompatible
                },
            )
        }
        Spacer(Modifier.height(10.dp))
        Text(
            text = copy.compatibilityReason(plugin.compatibility.platformSupport),
            style = MaterialTheme.typography.bodySmall,
            color = if (plugin.compatibility.isRunnable) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
        )
        plugin.errorMessage?.let {
            Spacer(Modifier.height(6.dp))
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
        Spacer(Modifier.height(12.dp))
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            OutlinedButton(
                modifier = Modifier.weight(1f),
                enabled = securityWarningAccepted && !plugin.isInstalling,
                onClick = {
                    scope.launch {
                        val result = if (plugin.hasUpdate) {
                            CloudStreamRepository.updatePlugin(plugin.metadata.id.value)
                        } else {
                            CloudStreamRepository.installPlugin(plugin.metadata.id.value)
                        }
                        onMessage(
                            when (result) {
                                is CloudStreamInstallResult.Success -> copy.pluginInstalled(result.plugin.metadata.name)
                                is CloudStreamInstallResult.Error -> result.message.localizedCloudStreamFailure(copy)
                            },
                        )
                    }
                },
            ) {
                Text(
                    when {
                        plugin.isInstalling -> copy.downloading
                        plugin.hasUpdate -> copy.update
                        plugin.isInstalled -> copy.reinstall
                        else -> copy.install
                    },
                )
            }
            if (plugin.isInstalled) {
                OutlinedButton(
                    modifier = Modifier.weight(1f),
                    onClick = { CloudStreamRepository.removePlugin(plugin.metadata.id.value) },
                ) {
                    Text(copy.remove)
                }
            }
        }
    }
}
