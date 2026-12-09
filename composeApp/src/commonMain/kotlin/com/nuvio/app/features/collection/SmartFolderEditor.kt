@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
package com.nuvio.app.features.collection

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.features.discovery.discoveryKey
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.library.toLibraryItem
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun SmartFolderEditor(folder: CollectionFolder) {
    var enabled by remember(folder.id, folder.smartRules) { mutableStateOf(folder.smartRules != null) }
    var draft by remember(folder.id, folder.smartRules) { mutableStateOf(folder.smartRules ?: SmartFolderRules(conditions = listOf(SmartFolderCondition()))) }
    val snapshot by LocalFolderRepository.snapshot.collectAsStateWithLifecycle()
    val preview by produceState<List<SmartFolderCandidate>>(emptyList(), draft, enabled, snapshot) {
        value = if (enabled) withContext(Dispatchers.Default) { draft.select(snapshot.candidates) } else emptyList()
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Smart folder rules", style = MaterialTheme.typography.titleMedium)
        Text("Filter loaded Home and Library metadata locally. Unknown metadata never satisfies a rule, including ‘does not equal’. No background catalogue crawl. Explicitly pinned titles remain until you remove them.", style = MaterialTheme.typography.bodySmall)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Switch(checked = enabled, onCheckedChange = { enabled = it })
            Text("Enable automatic membership", Modifier.padding(top = 12.dp))
        }
        if (enabled) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(draft.matchAll, onClick = { draft = draft.copy(matchAll = true) }, label = { Text("AND • all rules") })
                FilterChip(!draft.matchAll, onClick = { draft = draft.copy(matchAll = false) }, label = { Text("OR • any rule") })
            }
            draft.conditions.forEachIndexed { index, rule ->
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    EnumPicker("Rule ${index + 1}: ${rule.field.label}", SmartFolderField.entries, { it.label }) { field ->
                        draft = draft.copy(conditions = draft.conditions.mapIndexed { i, old -> if (i == index) old.copy(field = field, operator = SmartFolderOperator.EQUALS) else old })
                    }
                    val operators = if (rule.field in setOf(SmartFolderField.TYPE, SmartFolderField.GENRE, SmartFolderField.LANGUAGE, SmartFolderField.COUNTRY, SmartFolderField.ACTOR, SmartFolderField.DIRECTOR, SmartFolderField.MEMBERSHIP, SmartFolderField.CATALOGUE, SmartFolderField.PLATFORM))
                        listOf(SmartFolderOperator.EQUALS, SmartFolderOperator.NOT_EQUALS, SmartFolderOperator.CONTAINS)
                    else if (rule.field == SmartFolderField.WATCHED) listOf(SmartFolderOperator.EQUALS, SmartFolderOperator.NOT_EQUALS)
                    else listOf(SmartFolderOperator.EQUALS, SmartFolderOperator.NOT_EQUALS, SmartFolderOperator.AT_LEAST, SmartFolderOperator.AT_MOST)
                    EnumPicker(rule.operator.label, operators, { it.label }) { op ->
                        draft = draft.copy(conditions = draft.conditions.mapIndexed { i, old -> if (i == index) old.copy(operator = op) else old })
                    }
                    OutlinedTextField(rule.value, { value -> draft = draft.copy(conditions = draft.conditions.mapIndexed { i, old -> if (i == index) old.copy(value = value) else old }) },
                        label = { Text(rule.field.label) }, isError = rule.validationError() != null, modifier = Modifier.fillMaxWidth())
                    TextButton(onClick = { draft = draft.copy(conditions = draft.conditions.filterIndexed { i, _ -> i != index }) }) { Text("Remove rule") }
                    HorizontalDivider()
                }
            }
            TextButton(enabled = draft.conditions.size < 32, onClick = { draft = draft.copy(conditions = draft.conditions + SmartFolderCondition()) }) { Text("Add rule") }
            EnumPicker("Sort: ${draft.sort.label}", SmartFolderSort.entries, { it.label }) { draft = draft.copy(sort = it) }
            OutlinedTextField(draft.limit.toString(), { draft = draft.copy(limit = it.toIntOrNull() ?: 0) }, label = { Text("Maximum results (1–1000)") }, isError = draft.limit !in 1..1000)
            draft.validationError()?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            Text("Preview: ${preview.size} matching loaded titles. Rules update when metadata, watched status or Library memberships change.", style = MaterialTheme.typography.bodySmall)
            preview.take(8).forEach { Text(it.item.name, style = MaterialTheme.typography.bodyMedium) }
            Text("Library membership uses stable list keys (for example local:favourites or folder:collectionId:folderId). Catalogue rules use catalogue IDs; platform rules require reported network metadata.", style = MaterialTheme.typography.bodySmall)
        }
        Button(enabled = !enabled || draft.validationError() == null, onClick = { CollectionEditorRepository.updateSmartRules(if (enabled) draft else null) }) { Text("Apply rules to folder draft") }
        Text("Save this folder and then save the collection to persist changes.", style = MaterialTheme.typography.bodySmall)
        if (folder.excludedTitles.isNotEmpty()) {
            Text("Explicit exclusions (${folder.excludedTitles.size})", style = MaterialTheme.typography.titleSmall)
            folder.excludedTitles.forEach { title ->
                Row {
                    Text("${title.type} • ${title.id}", Modifier.weight(1f))
                    TextButton(onClick = { CollectionEditorRepository.removeFolderExclusion(title) }) { Text("Restore") }
                }
            }
        }
    }
}

@Composable
private fun <T> EnumPicker(label: String, options: List<T>, title: (T) -> String, onSelect: (T) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { expanded = true }) { Text(label) }
        DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
            options.forEach { option -> DropdownMenuItem(text = { Text(title(option)) }, onClick = { expanded = false; onSelect(option) }) }
        }
    }
}

@Composable
internal fun PosterFolderMembershipActions(item: MetaPreview) {
    val collections by CollectionRepository.collections.collectAsStateWithLifecycle()
    val memberships by com.nuvio.app.features.library.LibraryRepository.posterMemberships.collectAsStateWithLifecycle()
    var expanded by remember(item.id, item.type) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val profile = com.nuvio.app.features.profiles.ProfileRepository.activeProfileId
    var failure by remember { mutableStateOf<String?>(null) }
    var newCollection by remember { mutableStateOf("") }
    var newFolder by remember { mutableStateOf("") }
    val identityKey = discoveryKey(item.type, item.id)
    Column {
        OutlinedButton(onClick = { expanded = !expanded }) { Text(if (expanded) "Close collections & folders" else "Add/remove from collections & folders") }
        if (expanded) {
            Text("Pinned titles are saved locally alongside existing catalogue sources. Removing a title excludes that exact typed ID from this folder; it does not delete it from your Library or downloads.", style = MaterialTheme.typography.bodySmall)
            val badges = memberships.badgesFor(com.nuvio.app.features.library.LibraryContentIdentity(item.id, item.type)).mapTo(mutableSetOf()) { it.key }
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 260.dp)) {
                collections.forEach { collection ->
                    item(key = "heading:${collection.id}") { Text(collection.title, style = MaterialTheme.typography.titleSmall) }
                    items(collection.folders, key = { "${collection.id}:${it.id}" }) { folder ->
                        val selected = (folder.manualItems.any { discoveryKey(it.type, it.id) == identityKey } || "folder:${collection.id}:${folder.id}" in badges) && folder.excludedTitles.none { it.key == identityKey }
                        Row {
                            Checkbox(checked = selected, onCheckedChange = { checked ->
                                scope.launch(kotlinx.coroutines.Dispatchers.Default) {
                                    if (profile == com.nuvio.app.features.profiles.ProfileRepository.activeProfileId) {
                                        runCatching { LocalFolderRepository.setMembership(collection.id, folder.id, item, checked, profile) }
                                            .onFailure { withContext(Dispatchers.Main) { failure = "Folder changes could not be saved." } }
                                    }
                                }
                            })
                            Text(folder.title, Modifier.padding(top = 14.dp))
                        }
                    }
                }
            }
            OutlinedTextField(newCollection, { newCollection = it }, label = { Text("New collection name") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(newFolder, { newFolder = it }, label = { Text("New folder name") }, modifier = Modifier.fillMaxWidth())
            Button(enabled = newCollection.isNotBlank() && newFolder.isNotBlank(), onClick = {
                val name = newCollection.trim(); val folderName = newFolder.trim()
                scope.launch(Dispatchers.Default) {
                    if (profile != com.nuvio.app.features.profiles.ProfileRepository.activeProfileId) return@launch
                    val collectionId = CollectionRepository.generateId(); val folderId = CollectionRepository.generateId()
                    runCatching {
                        CollectionRepository.addCollectionLocally(Collection(collectionId, name, folders = listOf(CollectionFolder(folderId, folderName,
                            manualItems = listOf(item.toLibraryItem(kotlin.time.Clock.System.now().toEpochMilliseconds()))))), expectedProfile = profile).getOrThrow()
                    }.onSuccess { withContext(Dispatchers.Main) { newCollection = ""; newFolder = "" } }
                        .onFailure { withContext(Dispatchers.Main) { failure = "Collection could not be saved." } }
                }
            }) { Text("Create collection/folder and add title") }
            failure?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
    }
}
