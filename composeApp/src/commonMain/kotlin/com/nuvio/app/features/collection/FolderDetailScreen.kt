@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class, androidx.compose.animation.ExperimentalSharedTransitionApi::class)

package com.nuvio.app.features.collection

import com.nuvio.app.features.library.*
import androidx.compose.runtime.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.material3.TextButton
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.nuvio.app.core.ui.titleLineLimit
import com.nuvio.app.core.ui.rememberPosterCardStyleUiState
import com.nuvio.app.features.catalog.CatalogPosterTile
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.LocalRippleConfiguration
import com.nuvio.app.core.ui.NuvioLoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.nuvio.app.core.ui.NuvioPosterCard
import com.nuvio.app.core.ui.NuvioPosterShape
import com.nuvio.app.core.ui.platformPhysicalTopInset
import com.nuvio.app.features.home.components.rememberPosterGridColumnCount
import com.nuvio.app.core.ui.NuvioScreenHeader
import com.nuvio.app.core.ui.nuvioSafeBottomPadding
import com.nuvio.app.core.ui.withDuplicateSafeLazyKeys
import com.nuvio.app.features.home.HomeCatalogSection
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.home.PosterShape
import com.nuvio.app.features.home.canOpenCatalog
import com.nuvio.app.features.home.stableKey
import com.nuvio.app.features.home.components.HomeCatalogRowSection
import com.nuvio.app.features.watched.WatchedRepository
import com.nuvio.app.features.watching.application.WatchingState
import com.nuvio.app.navigation.LocalUseNativeNavigation
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.collections_folder_empty_items
import nuvio.composeapp.generated.resources.collections_folder_not_found
import nuvio.composeapp.generated.resources.collections_tab_all
import org.jetbrains.compose.resources.stringResource

private val FolderCoverHeight = 176.dp

@Composable
fun FolderDetailScreen(
    onBack: () -> Unit,
    onCatalogClick: (HomeCatalogSection) -> Unit,
    onPosterClick: (MetaPreview) -> Unit,
) {
    val uiState by FolderDetailRepository.uiState.collectAsState()
    val watchedUiState by remember {
        WatchedRepository.ensureLoaded()
        WatchedRepository.uiState
    }.collectAsState()
    val folder = uiState.folder
    var directoryMode by remember(uiState.collectionId, folder?.id) { mutableStateOf(false) }
    var collectionMenu by remember { mutableStateOf(false) }
    var storedLayout by browseOption("home.catalog.layout.v4", "3")
    val layout = storedLayout.takeIf { it in listOf("List", "2", "3", "4") } ?: "3"
    if (folder != null && directoryMode) {
        CollectionDirectory(uiState, folder, watchedUiState.watchedKeys, onBack, onPosterClick) { directoryMode = false }
        return
    }
    val useNativeNavigation = LocalUseNativeNavigation.current
    val coverImageUrl = folder?.coverImageUrl?.takeIf { it.isNotBlank() }
    val density = LocalDensity.current
    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val maxHeroHeightPx = with(density) { FolderCoverHeight.toPx() }
    var heroHeightPx by remember(coverImageUrl, maxHeroHeightPx) {
        mutableFloatStateOf(if (coverImageUrl != null) maxHeroHeightPx else 0f)
    }

    val heroScrollConnection = remember(coverImageUrl, maxHeroHeightPx) {
        object : NestedScrollConnection {
            fun consumeHeroDelta(deltaY: Float): Float {
                if (coverImageUrl == null || deltaY == 0f) return 0f
                val previousHeight = heroHeightPx
                val nextHeight = (previousHeight + deltaY).coerceIn(0f, maxHeroHeightPx)
                heroHeightPx = nextHeight
                return nextHeight - previousHeight
            }

            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (available.y >= 0f) return Offset.Zero
                return Offset(x = 0f, y = consumeHeroDelta(available.y))
            }

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (available.y <= 0f) return Offset.Zero
                return Offset(x = 0f, y = consumeHeroDelta(available.y))
            }
        }
    }

    val heroHeight = with(density) { heroHeightPx.toDp() }
    val heroCollapseFraction = if (coverImageUrl == null || maxHeroHeightPx == 0f) {
        1f
    } else {
        1f - (heroHeightPx / maxHeroHeightPx)
    }
    val contentModifier = if (coverImageUrl != null) {
        Modifier.nestedScroll(heroScrollConnection)
    } else {
        Modifier
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        if (coverImageUrl != null && heroHeight > 0.dp) {
            FolderCoverImage(
                imageUrl = coverImageUrl,
                title = folder.title,
                modifier = Modifier.height(heroHeight),
            )
        }

        if (useNativeNavigation) {
            val nativeBarSpace = maxOf(statusBarTop, platformPhysicalTopInset() + NativeNavigationBarHeight) *
                if (coverImageUrl != null) heroCollapseFraction else 1f
            if (nativeBarSpace > 0.dp) Spacer(modifier = Modifier.height(nativeBarSpace))
        } else {
            Row(Modifier.fillMaxWidth().padding(
                top = if (coverImageUrl != null) statusBarTop * heroCollapseFraction else statusBarTop,
            ).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                FolderIcon(Icons.AutoMirrored.Rounded.ArrowBack, "Back", onBack)
                Text(folder?.title ?: uiState.collectionTitle, Modifier.weight(1f), fontSize = 22.sp,
                    fontWeight = FontWeight.Bold, maxLines = titleLineLimit(), overflow = TextOverflow.Ellipsis)
                Box {
                    FolderIcon(Icons.Rounded.MoreVert, "Collection options") { collectionMenu = true }
                    DropdownMenu(collectionMenu, { collectionMenu = false }) {
                        if (uiState.viewMode == FolderViewMode.TABBED_GRID) {
                            listOf("List", "2", "3", "4").forEach { option ->
                                DropdownMenuItem(text = { Text((if (option == "List") "List" else "$option columns") + if (layout == option) " ✓" else "") },
                                    onClick = { storedLayout = option; collectionMenu = false })
                            }
                            uiState.tabs.takeIf { it.size > 1 }?.forEachIndexed { index, tab ->
                                DropdownMenuItem(text = { Text(tab.label + if (uiState.selectedTabIndex == index) " ✓" else "") },
                                    onClick = { FolderDetailRepository.selectTab(index); collectionMenu = false })
                            }
                        }
                        DropdownMenuItem(text = { Text("Advanced collection options") }, onClick = {
                            collectionMenu = false
                            directoryMode = true
                        })
                    }
                }
            }
        }

        if (folder == null && !uiState.isLoading) {
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(Res.string.collections_folder_not_found),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            return@Column
        }

        when (uiState.viewMode) {
            FolderViewMode.TABBED_GRID -> TabbedGridContent(
                uiState = uiState,
                watchedKeys = watchedUiState.watchedKeys,
                modifier = Modifier.weight(1f).then(contentModifier),
                layout = layout,
                onPosterClick = onPosterClick,
            )
            FolderViewMode.ROWS -> RowsContent(
                uiState = uiState,
                watchedKeys = watchedUiState.watchedKeys,
                modifier = Modifier.weight(1f).then(contentModifier),
                onCatalogClick = onCatalogClick,
                onPosterClick = onPosterClick,
            )
            FolderViewMode.FOLLOW_LAYOUT -> RowsContent(
                uiState = uiState,
                watchedKeys = watchedUiState.watchedKeys,
                modifier = Modifier.weight(1f).then(contentModifier),
                onCatalogClick = onCatalogClick,
                onPosterClick = onPosterClick,
            )
        }
    }
}

private val NativeNavigationBarHeight = 44.dp

@Composable
private fun FolderCoverImage(
    imageUrl: String,
    title: String,
    modifier: Modifier = Modifier,
) {
    AsyncImage(
        model = imageUrl,
        contentDescription = title,
        modifier = modifier
            .fillMaxWidth()
            .height(FolderCoverHeight),
        contentScale = ContentScale.Crop,
    )
}

@Composable
private fun TabbedGridContent(
    uiState: FolderDetailUiState,
    watchedKeys: Set<String>,
    modifier: Modifier = Modifier,
    layout: String,
    onPosterClick: (MetaPreview) -> Unit,
) {
    val gridState = rememberLazyGridState()
    var type by remember(uiState.collectionId, uiState.folder?.id) { mutableStateOf("All titles") }
    var genre by remember(uiState.collectionId, uiState.folder?.id, uiState.selectedTabIndex) { mutableStateOf("All genres") }
    var shuffle by remember(uiState.collectionId, uiState.folder?.id) { mutableIntStateOf(0) }
    val selectedTab = uiState.selectedTab
    val entries = selectedTab?.items.orEmpty()
    val genres = remember(entries) { listOf("All genres") + entries.flatMap { it.genres }.distinct().sorted() }
    val filtered = remember(entries, type, genre, shuffle) {
        val list = entries.filter { item ->
            (type == "All titles" || when (type) {
                "Movies" -> item.type.equals("movie", true)
                "Series" -> item.type.equals("series", true)
                "Anime" -> item.type.equals("anime", true) || item.genres.any { it.equals("anime", true) }
                else -> true
            }) && (genre == "All genres" || genre in item.genres)
        }
        if (shuffle != 0) list.shuffled(kotlin.random.Random(shuffle)) else list
    }
    val filterActive = type != "All titles" || genre != "All genres" || shuffle != 0
    val style = rememberPosterCardStyleUiState()

    LaunchedEffect(gridState, uiState.selectedTabIndex, uiState.selectedTabCanLoadMore, uiState.selectedTabIsLoadingMore, filterActive) {
        if (filterActive) return@LaunchedEffect
        snapshotFlow { gridState.layoutInfo }
            .map { layoutInfo ->
                val lastVisible = layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
                lastVisible >= layoutInfo.totalItemsCount - 6
            }
            .distinctUntilChanged()
            .filter { it && uiState.selectedTabCanLoadMore && !uiState.selectedTabIsLoadingMore }
            .collect { FolderDetailRepository.loadMoreSelectedTab() }
    }

    Column(modifier = modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            BrowseFilterPill(type, listOf("All titles", "Movies", "Series", "Anime"), Modifier.weight(1f)) { type = it }
            BrowseFilterPill(genre, genres, Modifier.weight(1f), if (genre == "All genres") "Genre" else genre) { genre = it }
            FolderIcon(Icons.Rounded.Shuffle, "Shuffle titles") { shuffle = if (shuffle == Int.MAX_VALUE) 1 else shuffle + 1 }
        }
        Text("${filtered.size} titles", Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        when {
            selectedTab == null -> if (uiState.isLoading) LoadingIndicator() else EmptyMessage()
            selectedTab.isLoading && entries.isEmpty() -> LoadingIndicator()
            selectedTab.error != null && entries.isEmpty() -> ErrorMessage(selectedTab.error)
            else -> LazyVerticalGrid(
                columns = GridCells.Fixed(layout.toIntOrNull()?.coerceIn(2, 4) ?: 1),
                state = gridState, modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = nuvioSafeBottomPadding(18.dp)),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                if (filtered.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
                    Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text("No matching titles")
                        TextButton(onClick = { type = "All titles"; genre = "All genres"; shuffle = 0 }) { Text("Clear filters") }
                    }
                }
                items(filtered.withDuplicateSafeLazyKeys { it.stableKey() }, key = { it.lazyKey }, contentType = { layout }) { row ->
                    val item = row.value
                    CatalogPosterTile(item = item, cornerRadiusDp = style.cornerRadiusDp, hideLabels = style.hideLabelsEnabled,
                        isWatched = WatchingState.isPosterWatched(watchedKeys = watchedKeys, item = item),
                        list = layout == "List", onClick = { onPosterClick(item) })
                }
                if (uiState.selectedTabIsLoadingMore || uiState.selectedTabCanLoadMore) item(span = { GridItemSpan(maxLineSpan) }) {
                    if (uiState.selectedTabIsLoadingMore) PaginationLoadingFooter()
                    else TextButton(onClick = { FolderDetailRepository.loadMoreSelectedTab() }) { Text("Load more titles") }
                }
            }
        }
    }
}

@Composable
private fun RowsContent(
    uiState: FolderDetailUiState,
    watchedKeys: Set<String>,
    modifier: Modifier = Modifier,
    onCatalogClick: (HomeCatalogSection) -> Unit,
    onPosterClick: (MetaPreview) -> Unit,
) {
    val sections = FolderDetailRepository.getCatalogSectionsForRows()

    if (uiState.isLoading && sections.isEmpty()) {
        LoadingIndicator()
        return
    }

    if (sections.isEmpty() && !uiState.isLoading) {
        EmptyMessage()
        return
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            bottom = nuvioSafeBottomPadding(18.dp),
        ),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        items(
            items = sections.withDuplicateSafeLazyKeys { it.key },
            key = { it.lazyKey },
        ) { keyedSection ->
            val section = keyedSection.value
            HomeCatalogRowSection(
                section = section,
                entries = section.items.take(18),
                onViewAllClick = if (section.canOpenCatalog(18)) {
                    { onCatalogClick(section) }
                } else {
                    null
                },
                watchedKeys = watchedKeys,
                onPosterClick = { onPosterClick(it) },
            )
        }
    }
}

@Composable
private fun PaginationLoadingFooter() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        NuvioLoadingIndicator(
            modifier = Modifier.size(28.dp),
        )
    }
}

@Composable
private fun LoadingIndicator() {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        NuvioLoadingIndicator(
            modifier = Modifier.size(32.dp),
        )
    }
}

@Composable
private fun ErrorMessage(error: String) {
    OriginalErrorMessage(error = error)
}

@Composable
private fun OriginalErrorMessage(error: String) {
    Box(
        modifier = Modifier.fillMaxSize().padding(32.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = error,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.error,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun EmptyMessage() {
    OriginalEmptyMessage()
}

@Composable
private fun OriginalEmptyMessage() {
    Box(
        modifier = Modifier.fillMaxSize().padding(32.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = stringResource(Res.string.collections_folder_empty_items),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

private fun PosterShape.toNuvioPosterShape(): NuvioPosterShape =
    when (this) {
        PosterShape.Poster -> NuvioPosterShape.Poster
        PosterShape.Square -> NuvioPosterShape.Square
        PosterShape.Landscape -> NuvioPosterShape.Landscape
    }
