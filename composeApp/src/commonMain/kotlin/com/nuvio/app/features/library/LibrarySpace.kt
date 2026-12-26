package com.nuvio.app.features.library

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.style.TextOverflow
import com.nuvio.app.core.ui.NuvioAsyncImage
import com.nuvio.app.core.ui.nuvioSafeBottomPadding
import com.nuvio.app.features.profiles.*

private fun grantKey(p: NuvioProfile, kind: String) = "share.${p.userId}.${p.id}.$kind"
internal fun spaceOwner(target: Int, kind: String): NuvioProfile? {
    val profiles = ProfileRepository.state.value.profiles
    val to = profiles.firstOrNull { it.profileIndex == target && it.id.isNotBlank() } ?: return null
    val owner = LibraryStorage.option(grantKey(to, kind))
    return profiles.firstOrNull { it.userId == to.userId && it.id == owner && it.id.isNotBlank() && it.id != to.id }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LibrarySpace(items: List<LibraryItem>, query: String, classic: () -> Unit,
    open: ((LibraryItem) -> Unit)?, edit: ((LibraryItem, LibrarySection) -> Unit)?) {
    val profiles by ProfileRepository.state.collectAsState()
    val id = ProfileRepository.activeProfileId
    val me = profiles.profiles.firstOrNull { it.profileIndex == id }
    val owner = spaceOwner(id, "library")
    var sheet by remember(id) { mutableStateOf("") }
    var category by remember(id) { mutableStateOf<LocalLibraryCategory?>(null) }
    var mode by browseOption("library.mode", "Grid")
    var columns by browseOption("library.columns", "3")
    var sort by browseOption("library.order", "Recently added")
    var scope by remember(id) { mutableStateOf("All") }
    val shared = remember(owner, id) {
        owner?.let { LibraryStorage.loadPayload(it.profileIndex) }?.let { LibraryStoragePayloadCodec.decode(it).items }
            .orEmpty().map { it.copy(addonBaseUrl = null, trackingSourceUrl = null, trackingProviderId = null, trackingProviderItemId = null) }
    }
    val library = remember(items, shared, scope, query) {
        val source = when (scope) {
            "Personal" -> items
            "Shared" -> shared
            else -> items + shared
        }
        source.distinctBy { it.type to it.id }.filter { title ->
            title.name.contains(query.trim(), true) || title.genres.any { it.contains(query.trim(), true) }
        }
    }
    val visible = remember(library, category, sort) {
        val filtered = library.filter { category == null || category?.key in it.effectiveLocalCategoryKeys() }
        when (sort) {
            "A–Z" -> filtered.sortedBy { it.name.lowercase() }
            "Year" -> filtered.sortedByDescending { it.releaseInfo }
            else -> filtered.sortedByDescending { it.savedAtEpochMs }
        }
    }
    val card: @Composable (Int) -> Unit = { i ->
        val title = visible[i]
        val own = items.any { it === title }
        Column(Modifier.fillMaxWidth()) {
            Box(Modifier.fillMaxWidth().aspectRatio(2f/3f)) {
                Surface(onClick = { open?.invoke(title) }, modifier = Modifier.fillMaxSize(), shape = RoundedCornerShape(12.dp)) {
                    NuvioAsyncImage(imageUrl = title.poster ?: title.rawPosterUrl.orEmpty(), contentDescription = title.name,
                        modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                }
                Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.padding(4.dp).clickable {
                        if (own) edit?.invoke(title, LibrarySection(category?.key ?: title.effectiveLocalCategoryKeys().firstOrNull().orEmpty(),
                            category?.label ?: "Library", listOf(title))) else sheet = "Spaces"
                    }) {
                    Text(if (own) title.localCategorySummaryLabel() else "Shared", Modifier.padding(horizontal = 7.dp, vertical = 4.dp),
                        style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Text(title.name, Modifier.padding(top = 4.dp), maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.labelMedium)
        }
    }
    Column(Modifier.fillMaxSize().padding(bottom = nuvioSafeBottomPadding(12.dp))) {
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp)) {
            TextButton(onClick = { sheet = "Collections" }) { Text("${category?.label ?: "Collections"} · ${visible.size} ⌄") }
            TextButton(onClick = { sheet = "Spaces" }) { Text(if (owner == null) "Personal space" else "$scope · Spaces") }
            TextButton(onClick = { sheet = "Display" }) { Text("$mode ⌄") }
            TextButton(onClick = { sort = when (sort) { "Recently added" -> "A–Z"; "A–Z" -> "Year"; else -> "Recently added" } }) { Text("$sort ↕") }
        }
        if (visible.isEmpty()) Text("No titles in this view", Modifier.padding(24.dp))
        else key(category, scope, query, sort) {
            if (mode == "Canvas") BrowseCanvas("library.${category?.key}.$scope", visible.size, cell = card)
            else LazyVerticalGrid(GridCells.Fixed(columns.toInt()), contentPadding = PaddingValues(12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                items(visible.size) { card(it) }
            }
        }
    }
    if (sheet.isNotBlank()) ModalBottomSheet(onDismissRequest = { sheet = "" }) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp)) {
            Text(sheet, style = MaterialTheme.typography.headlineSmall)
            when (sheet) {
                "Collections" -> {
                    TextButton(onClick = { category = null; sheet = "" }) { Text("All titles · ${library.size}") }
                    LocalLibraryCategory.entries.forEach { c ->
                        TextButton(onClick = { category = c; sheet = "" }) {
                            Text("${c.label} · ${library.count { c.key in it.effectiveLocalCategoryKeys() }}")
                        }
                    }
                }
                "Display" -> {
                    listOf("Grid","Canvas").forEach { style ->
                        TextButton(onClick = { mode = style }) { Text(if (mode == style) "✓ $style" else style) }
                    }
                    if (mode == "Grid") Row(Modifier.horizontalScroll(rememberScrollState())) {
                        listOf(2,3,4,5,6,8,10).forEach { n ->
                            FilterChip(columns == n.toString(), { columns = n.toString() }, { Text("$n") })
                        }
                    }
                    TextButton(onClick = classic) { Text("Classic library") }
                }
                "Spaces" -> {
                    if (owner != null) {
                        Text("Shared by ${owner.name}")
                        listOf("All", "Personal", "Shared").forEach { option ->
                            TextButton(onClick = { scope = option; sheet = "" }) { Text(option) }
                        }
                    }
                    Text("Share from ${me?.name.orEmpty()} on this device", style = MaterialTheme.typography.titleMedium)
                    Text("Library access is read-only. CloudStream lets both profiles manage the same repositories and extensions. Switch profiles to apply. Turn off to restore private lists.")
                    if (me != null && me.id.isNotBlank()) profiles.profiles.filter {
                        it.id.isNotBlank() && it.userId == me.userId && it.id != me.id
                    }.forEach { to ->
                        Text(to.name, Modifier.padding(top = 16.dp), style = MaterialTheme.typography.titleMedium)
                        listOf("library", "CloudStream").forEach { kind ->
                            val k = grantKey(to, kind)
                            var granted by remember(k) { mutableStateOf(LibraryStorage.option(k).orEmpty()) }
                            val enabled = granted == me.id
                            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                Text(kind.replaceFirstChar { it.uppercase() }, Modifier.weight(1f))
                                Switch(enabled, { checked ->
                                    granted = if (checked) me.id else ""
                                    LibraryStorage.putOption(k, granted)
                                }, enabled = enabled || (spaceOwner(to.profileIndex, kind) == null && spaceOwner(id, kind) == null))
                            }
                        }
                    }
                }
            }
            TextButton(onClick = { sheet = "" }) { Text("Done") }
        }
    }
}
