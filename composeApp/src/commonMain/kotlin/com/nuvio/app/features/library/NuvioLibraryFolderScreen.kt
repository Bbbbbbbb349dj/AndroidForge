package com.nuvio.app.features.library

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.List
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FilterList
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.Sort
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.nuvio.app.core.ui.nuvioSafeBottomPadding
import com.nuvio.app.core.ui.titleLineLimit

@Immutable
internal data class NuvioLibraryItemModel(
    val id: String,
    val title: String,
    val posterUrl: String?,
    val year: Int? = null,
    val description: String? = null,
    val progress: Float? = null,
    val inLibrary: Boolean = true,
)

internal enum class NuvioLibraryLayoutMode(val columns: Int) {
    List(1),
    Two(2),
    Three(3),
    Four(4);

    fun next(): NuvioLibraryLayoutMode = when (this) {
        List -> Two
        Two -> Three
        Three -> Four
        Four -> List
    }

    val label: String
        get() = when (this) {
            List -> "List"
            Two -> "2 col"
            Three -> "3 col"
            Four -> "4 col"
        }
}

/**
 * Blank-canvas Library Folder interior screen.
 * Exact vertical order:
 * 1. Header (Back, Title, Edit)
 * 2. Widescreen 16:9 animated folder cover
 * 3. Search bar with adjacent Filter & Shuffle controls (always below the cover)
 * 4. Title count, Sort & Layout cycle control (List / 2 / 3 / 4, default 3)
 * 5. Media grid or list (no redundant Movie/Series labels under titles)
 */
@Composable
internal fun NuvioLibraryFolderScreen(
    folderTitle: String,
    coverUrl: String?,
    folderTint: Color,
    items: List<NuvioLibraryItemModel>,
    animateCover: Boolean,
    sortLabel: String,
    onBack: () -> Unit,
    onEdit: () -> Unit,
    onFilterClick: () -> Unit,
    onSortClick: () -> Unit,
    onShuffleClick: () -> Unit,
    onItemClick: (NuvioLibraryItemModel) -> Unit,
    modifier: Modifier = Modifier,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var layout by rememberSaveable { mutableStateOf(NuvioLibraryLayoutMode.Three) }

    val filteredItems = remember(items, query) {
        val needle = query.trim().lowercase()
        if (needle.isEmpty()) items
        else items.filter { it.title.lowercase().contains(needle) }
    }

    val maxLines = titleLineLimit()

    LazyVerticalGrid(
        columns = GridCells.Fixed(layout.columns),
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(
            start = 16.dp,
            end = 16.dp,
            top = 8.dp,
            bottom = nuvioSafeBottomPadding() + 24.dp,
        ),
        horizontalArrangement = Arrangement.spacedBy(if (layout == NuvioLibraryLayoutMode.List) 0.dp else 10.dp),
        verticalArrangement = Arrangement.spacedBy(if (layout == NuvioLibraryLayoutMode.List) 12.dp else 16.dp),
    ) {
        // 1. Header: Back, Folder Title, Edit
        item(key = "folder_header", span = { GridItemSpan(maxLineSpan) }) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "Back",
                        tint = Color.White,
                    )
                }
                Text(
                    text = folderTitle,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                IconButton(onClick = onEdit) {
                    Icon(
                        imageVector = Icons.Rounded.Edit,
                        contentDescription = "Edit folder",
                        tint = Color.White,
                    )
                }
            }
        }

        // 2. Widescreen 16:9 animated cover
        item(key = "folder_cover", span = { GridItemSpan(maxLineSpan) }) {
            StackedCover(
                title = folderTitle,
                url = coverUrl,
                count = items.size.toString(),
                tint = folderTint,
                stacked = false,
                animateCover = animateCover,
            )
        }

        // 3. Search bar with adjacent Filter and Shuffle controls (ALWAYS BELOW cover)
        item(key = "folder_search_row", span = { GridItemSpan(maxLineSpan) }) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FolderSearch(
                    query = query,
                    hint = "Search in $folderTitle",
                    modifier = Modifier.weight(1f),
                    change = { query = it },
                )
                CompactFolderAction(
                    icon = Icons.Rounded.FilterList,
                    contentDescription = "Filter",
                    onClick = onFilterClick,
                )
                CompactFolderAction(
                    icon = Icons.Rounded.Shuffle,
                    contentDescription = "Shuffle",
                    onClick = onShuffleClick,
                )
            }
        }

        // 4. Title count, Sorting, and Layout cycle control (List / 2 / 3 / 4)
        item(key = "folder_meta_bar", span = { GridItemSpan(maxLineSpan) }) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "${filteredItems.size} ${if (filteredItems.size == 1) "title" else "titles"}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = FontWeight.Medium,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color.White.copy(alpha = 0.06f))
                            .clickable(onClick = onSortClick)
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Sort,
                            contentDescription = "Sort",
                            tint = Color.White,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = sortLabel,
                            fontSize = 12.sp,
                            color = Color.White,
                            maxLines = 1,
                        )
                    }
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color.White.copy(alpha = 0.06f))
                            .clickable { layout = layout.next() }
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Icon(
                            imageVector = if (layout == NuvioLibraryLayoutMode.List) {
                                Icons.AutoMirrored.Rounded.List
                            } else {
                                Icons.Rounded.GridView
                            },
                            contentDescription = "Change layout",
                            tint = Color.White,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = layout.label,
                            fontSize = 12.sp,
                            color = Color.White,
                            maxLines = 1,
                        )
                    }
                }
            }
        }

        // 5. Media grid or list
        items(filteredItems, key = { it.id }) { item ->
            if (layout == NuvioLibraryLayoutMode.List) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onItemClick(item) },
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.Top,
                ) {
                    Box(
                        modifier = Modifier
                            .width(72.dp)
                            .aspectRatio(2f / 3f)
                            .clip(RoundedCornerShape(8.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant),
                    ) {
                        AsyncImage(
                            model = item.posterUrl,
                            contentDescription = item.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = item.title,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White,
                            maxLines = maxLines,
                            overflow = TextOverflow.Ellipsis,
                        )
                        item.year?.let { year ->
                            Text(
                                text = year.toString(),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        item.description?.takeIf { it.isNotBlank() }?.let { desc ->
                            Text(
                                text = desc,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.85f),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        item.progress?.takeIf { it > 0f }?.let { progress ->
                            Spacer(Modifier.height(2.dp))
                            LinearProgressIndicator(
                                progress = { progress.coerceIn(0f, 1f) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(3.dp)
                                    .clip(RoundedCornerShape(2.dp)),
                                color = Color.White,
                                trackColor = Color.White.copy(alpha = 0.16f),
                            )
                        }
                    }
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onItemClick(item) },
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .aspectRatio(2f / 3f)
                            .clip(RoundedCornerShape(8.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant),
                    ) {
                        AsyncImage(
                            model = item.posterUrl,
                            contentDescription = item.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                        item.progress?.takeIf { it > 0f }?.let { progress ->
                            LinearProgressIndicator(
                                progress = { progress.coerceIn(0f, 1f) },
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .fillMaxWidth()
                                    .height(3.dp),
                                color = Color.White,
                                trackColor = Color.Black.copy(alpha = 0.45f),
                            )
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = item.title,
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                        color = Color.White,
                        maxLines = maxLines,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun CompactFolderAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
) {
    IconButton(
        onClick = onClick,
        modifier = Modifier
            .size(48.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.48f))
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp)),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = Color.White,
            modifier = Modifier.size(20.dp),
        )
    }
}
