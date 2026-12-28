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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Sort
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.core.ui.nuvioSafeBottomPadding

@Immutable
internal data class NuvioLibraryFolderCardModel(
    val id: String,
    val title: String,
    val subtitle: String? = null,
    val count: Int,
    val coverUrl: String? = null,
    val tint: Color,
    val isCategory: Boolean,
    val animateCover: Boolean = true,
)

private enum class LibraryFilterTab(val label: String) {
    All("All"),
    Categories("Categories"),
    Collections("Collections"),
}

/**
 * Cinema-first, flat 2-column Library overview designed for Nuvio 1.70.
 * Zero 3D stacked folders, zero dashboard clutter, stable LazyVerticalGrid keys,
 * and smooth render-layer-only motion via [StackedCover].
 */
@Composable
internal fun NuvioLibraryOverviewScreen(
    folders: List<NuvioLibraryFolderCardModel>,
    animateCovers: Boolean,
    onFolderClick: (NuvioLibraryFolderCardModel) -> Unit,
    onCreateCollection: () -> Unit,
    onOpenDownloads: () -> Unit,
    onOpenSort: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var selectedTab by rememberSaveable { mutableStateOf(LibraryFilterTab.All) }

    val totalTitles = remember(folders) { folders.sumOf { it.count } }
    val filteredFolders = remember(folders, selectedTab) {
        when (selectedTab) {
            LibraryFilterTab.All -> folders
            LibraryFilterTab.Categories -> folders.filter { it.isCategory }
            LibraryFilterTab.Collections -> folders.filter { !it.isCategory }
        }
    }

    LazyVerticalGrid(
        columns = GridCells.Fixed(2),
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(
            start = 16.dp,
            end = 16.dp,
            top = 12.dp,
            bottom = nuvioSafeBottomPadding() + 24.dp,
        ),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        item(key = "library_header", span = { GridItemSpan(maxLineSpan) }) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Library",
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold,
                        color = Color.White,
                    )
                    Text(
                        text = "$totalTitles titles · ${folders.size} folders",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LibraryHeaderAction(
                        icon = Icons.Rounded.Add,
                        contentDescription = "New collection",
                        onClick = onCreateCollection,
                    )
                    LibraryHeaderAction(
                        icon = Icons.Rounded.Download,
                        contentDescription = "Downloads",
                        onClick = onOpenDownloads,
                    )
                    LibraryHeaderAction(
                        icon = Icons.Rounded.Sort,
                        contentDescription = "Sort & display",
                        onClick = onOpenSort,
                    )
                }
            }
        }

        item(key = "library_filters", span = { GridItemSpan(maxLineSpan) }) {
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(vertical = 2.dp),
            ) {
                items(LibraryFilterTab.entries, key = { it.name }) { tab ->
                    val selected = tab == selectedTab
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(
                                if (selected) Color.White
                                else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                            )
                            .border(
                                width = 0.5.dp,
                                color = if (selected) Color.White else Color.White.copy(alpha = 0.12f),
                                shape = RoundedCornerShape(8.dp),
                            )
                            .clickable { selectedTab = tab }
                            .padding(horizontal = 14.dp, vertical = 7.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = tab.label,
                            fontSize = 13.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            color = if (selected) Color.Black else Color.White.copy(alpha = 0.88f),
                            maxLines = 1,
                        )
                    }
                }
            }
        }

        if (filteredFolders.isEmpty()) {
            item(key = "library_empty", span = { GridItemSpan(maxLineSpan) }) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 48.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.FolderOpen,
                        contentDescription = null,
                        modifier = Modifier.size(40.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = if (selectedTab == LibraryFilterTab.Collections) {
                            "No custom collections yet"
                        } else {
                            "Your library is empty"
                        },
                        style = MaterialTheme.typography.titleMedium,
                        color = Color.White,
                    )
                    Text(
                        text = "Tap + to create a collection.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        } else {
            items(filteredFolders, key = { it.id }) { folder ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onFolderClick(folder) },
                ) {
                    StackedCover(
                        title = folder.title,
                        url = folder.coverUrl,
                        count = folder.count.toString(),
                        tint = folder.tint,
                        stacked = false,
                        animateCover = animateCovers && folder.animateCover,
                    )
                    Spacer(Modifier.height(7.dp))
                    Text(
                        text = folder.title,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    folder.subtitle?.takeIf { it.isNotBlank() }?.let { subtitle ->
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LibraryHeaderAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
) {
    IconButton(
        onClick = onClick,
        modifier = Modifier
            .size(38.dp)
            .clip(CircleShape)
            .background(Color.White.copy(alpha = 0.07f)),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = Color.White,
            modifier = Modifier.size(20.dp),
        )
    }
}
