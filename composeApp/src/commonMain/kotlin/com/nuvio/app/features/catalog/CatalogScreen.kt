@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class, androidx.compose.animation.ExperimentalSharedTransitionApi::class)

package com.nuvio.app.features.catalog

import com.nuvio.app.core.ui.background.appBackgroundCover
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.TextButton
import androidx.compose.runtime.saveable.rememberSaveable
import com.nuvio.app.features.library.BrowseFilterPill
import com.nuvio.app.features.library.FolderIcon
import com.nuvio.app.features.library.browseOption
import com.nuvio.app.core.ui.titleLineLimit
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import com.nuvio.app.core.ui.NuvioBackButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.core.network.NetworkCondition
import com.nuvio.app.core.network.NetworkStatusRepository
import com.nuvio.app.core.ui.NuvioCardDepthSurface
import coil3.compose.AsyncImage
import com.nuvio.app.core.format.formatReleaseDateForDisplay
import com.nuvio.app.core.ui.NuvioLoadingIndicator
import com.nuvio.app.core.ui.NuvioNetworkOfflineCard
import com.nuvio.app.core.ui.NuvioPosterWatchedOverlay
import com.nuvio.app.core.ui.SkeletonPoster
import com.nuvio.app.core.ui.nuvioCardDepth
import com.nuvio.app.core.ui.nuvioSafeBottomPadding
import com.nuvio.app.core.ui.posterCardClickable
import com.nuvio.app.core.ui.rememberPosterCardStyleUiState
import com.nuvio.app.core.ui.withDuplicateSafeLazyKeys
import com.nuvio.app.features.home.MetaPreview
import com.nuvio.app.features.home.HomeCatalogSettingsRepository
import com.nuvio.app.features.home.PosterShape
import com.nuvio.app.features.home.components.HomeEmptyStateCard
import com.nuvio.app.features.home.stableKey
import com.nuvio.app.features.watched.WatchedRepository
import com.nuvio.app.features.watching.application.WatchingState
import com.nuvio.app.navigation.LocalUseNativeNavigation
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

@Composable
fun CatalogScreen(
    title: String,
    subtitle: String,
    target: CatalogTarget,
    onBack: () -> Unit,
    onPosterClick: ((MetaPreview) -> Unit)? = null,
    onPosterLongClick: ((MetaPreview) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val uiState by CatalogRepository.uiState.collectAsStateWithLifecycle()
    val homeCatalogSettingsUiState by HomeCatalogSettingsRepository.uiState.collectAsStateWithLifecycle()
    val posterCardStyle = rememberPosterCardStyleUiState()
    val networkStatusUiState by NetworkStatusRepository.uiState.collectAsStateWithLifecycle()
    val watchedUiState by remember {
        WatchedRepository.ensureLoaded()
        WatchedRepository.uiState
    }.collectAsStateWithLifecycle()
    val fullyWatchedSeriesKeys by WatchedRepository.fullyWatchedSeriesKeys.collectAsStateWithLifecycle()
    val initialScrollPosition = remember(
        target,
        homeCatalogSettingsUiState.hideUnreleasedContent,
    ) {
        CatalogRepository.scrollPosition(
            target = target,
        )
    }
    val gridState = rememberLazyGridState(
        initialFirstVisibleItemIndex = initialScrollPosition.firstVisibleItemIndex,
        initialFirstVisibleItemScrollOffset = initialScrollPosition.firstVisibleItemScrollOffset,
    )
    var observedOfflineState by remember { mutableStateOf(false) }
    var rememberedLayout by browseOption("home.catalog.layout.v4", "3")
    val layout = rememberedLayout.takeIf { it in listOf("List", "2", "3", "4") } ?: "3"
    var type by rememberSaveable(target.toString()) { mutableStateOf("All titles") }
    var genre by rememberSaveable(target.toString()) { mutableStateOf("All genres") }
    var shuffleSeed by rememberSaveable(target.toString()) { mutableIntStateOf(0) }
    var menu by remember { mutableStateOf(false) }
    val genres = remember(uiState.items) { listOf("All genres") + uiState.items.flatMap { it.genres }.distinct().sorted() }
    val filterActive = type != "All titles" || genre != "All genres" || shuffleSeed != 0
    val visibleItems = remember(uiState.items, type, genre, shuffleSeed) {
        val filtered = uiState.items.filter { item ->
            (type == "All titles" || when (type) {
                "Movies" -> item.type.equals("movie", true)
                "Series" -> item.type.equals("series", true)
                "Anime" -> item.type.equals("anime", true) || item.genres.any { it.equals("anime", true) }
                else -> true
            }) && (genre == "All genres" || genre in item.genres)
        }
        if (shuffleSeed != 0) filtered.shuffled(kotlin.random.Random(shuffleSeed)) else filtered
    }


    LaunchedEffect(target, homeCatalogSettingsUiState.hideUnreleasedContent) {
        CatalogRepository.load(
            target = target,
        )
    }

    LaunchedEffect(gridState, target, homeCatalogSettingsUiState.hideUnreleasedContent) {
        snapshotFlow { gridState.firstVisibleItemIndex to gridState.firstVisibleItemScrollOffset }
            .distinctUntilChanged()
            .collect { (index, offset) ->
                CatalogRepository.saveScrollPosition(
                    target = target,
                    firstVisibleItemIndex = index,
                    firstVisibleItemScrollOffset = offset,
                )
            }
    }

    LaunchedEffect(gridState, uiState.canLoadMore, uiState.isLoading, filterActive) {
        if (filterActive) return@LaunchedEffect
        snapshotFlow { gridState.layoutInfo }
            .map { layoutInfo ->
                val lastVisible = layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
                lastVisible >= layoutInfo.totalItemsCount - 6
            }
            .distinctUntilChanged()
            .filter { it && uiState.canLoadMore && !uiState.isLoading }
            .collect {
                CatalogRepository.loadMore()
            }
    }

    LaunchedEffect(networkStatusUiState.condition, target) {
        when (networkStatusUiState.condition) {
            NetworkCondition.NoInternet,
            NetworkCondition.ServersUnreachable,
            -> {
                observedOfflineState = true
            }

            NetworkCondition.Online -> {
                if (!observedOfflineState) return@LaunchedEffect
                observedOfflineState = false
                CatalogRepository.load(
                    target = target,
                    force = true,
                )
            }

            NetworkCondition.Unknown,
            NetworkCondition.Checking,
            -> Unit
        }
    }

    Column(
        modifier = modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
    ) {
        val columns = layout.toIntOrNull()?.coerceIn(2, 4) ?: 1
        Row(
            Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FolderIcon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(Res.string.action_back), onBack)
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = 22.sp, fontWeight = FontWeight.Bold,
                    maxLines = titleLineLimit(), overflow = TextOverflow.Ellipsis)
            }
            Box {
                FolderIcon(Icons.Rounded.MoreVert, "Display options") { menu = true }
                DropdownMenu(menu, { menu = false }) {
                    listOf("List", "2", "3", "4").forEach { option ->
                        DropdownMenuItem(
                            text = { Text((if (option == "List") "List" else "$option columns") + if (layout == option) " ✓" else "") },
                            onClick = { rememberedLayout = option; menu = false },
                        )
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            BrowseFilterPill(type, listOf("All titles", "Movies", "Series", "Anime"), Modifier.weight(1f)) { type = it }
            BrowseFilterPill(genre, genres, Modifier.weight(1f), if (genre == "All genres") "Genre" else genre) { genre = it }
            FolderIcon(Icons.Rounded.Shuffle, "Shuffle titles") { shuffleSeed = if (shuffleSeed == Int.MAX_VALUE) 1 else shuffleSeed + 1 }
        }
        Text("${visibleItems.size} titles", Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        LazyVerticalGrid(
            columns = GridCells.Fixed(columns),
            state = gridState,
            modifier = Modifier.weight(1f).fillMaxWidth(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = nuvioSafeBottomPadding(28.dp)),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            if (uiState.items.isEmpty() && uiState.isLoading) {
                items(if (layout == "List") 3 else columns * 3) {
                    if (layout == "List") CatalogLoadingFooter()
                    else SkeletonPoster(Modifier.fillMaxWidth(), cornerRadius = 8.dp, showLabels = true)
                }
            } else if (uiState.items.isEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    CatalogEmptyState(uiState.errorMessage, networkStatusUiState.condition) {
                        NetworkStatusRepository.requestRefresh(force = true)
                        CatalogRepository.load(target = target, force = true)
                    }
                }
            } else {
                if (visibleItems.isEmpty()) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Column(Modifier.fillMaxWidth().padding(vertical = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("No matching titles")
                            TextButton(onClick = { type = "All titles"; genre = "All genres"; shuffleSeed = 0 }) { Text("Clear filters") }
                        }
                    }
                }
                items(
                    items = visibleItems.withDuplicateSafeLazyKeys { it.stableKey() },
                    key = { it.lazyKey },
                    contentType = { layout },
                ) { keyedItem ->
                    val item = keyedItem.value
                    CatalogPosterTile(
                        item = item,
                        cornerRadiusDp = posterCardStyle.cornerRadiusDp,
                        hideLabels = posterCardStyle.hideLabelsEnabled,
                        isWatched = WatchingState.isPosterWatched(
                            watchedKeys = watchedUiState.watchedKeys, item = item,
                            fullyWatchedSeriesKeys = fullyWatchedSeriesKeys,
                        ),
                        list = layout == "List",
                        onClick = onPosterClick?.let { { it(item) } },
                        onLongClick = onPosterLongClick?.let { { it(item) } },
                    )
                }
                if (uiState.isLoading || uiState.canLoadMore) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        if (uiState.isLoading) CatalogLoadingFooter()
                        else TextButton(onClick = { CatalogRepository.loadMore() }) { Text("Load more titles") }
                    }
                }
            }
        }
    }
}

@Composable
internal fun CatalogPosterTile(
    item: MetaPreview,
    cornerRadiusDp: Int = 8,
    hideLabels: Boolean = false,
    isWatched: Boolean,
    list: Boolean = false,
    onClick: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
) {
    val image: @Composable (Modifier) -> Unit = { modifier ->
        Box(
            modifier.aspectRatio(if (list) 2f / 3f else item.posterShape.catalogAspectRatio())
                .clip(RoundedCornerShape(cornerRadiusDp.dp))
                .background(MaterialTheme.colorScheme.surface)
                .posterCardClickable(onClick = onClick, onLongClick = onLongClick,
                    zoomImageUrl = item.poster, zoomCornerRadius = cornerRadiusDp.dp),
        ) {
            val platformContext = coil3.compose.LocalPlatformContext.current
            val imageModel = remember(item.poster, item.rawPosterUrl, platformContext) {
                if (item.poster != null && !item.rawPosterUrl.isNullOrBlank() && item.rawPosterUrl != item.poster) {
                    coil3.request.ImageRequest.Builder(platformContext)
                        .data(item.poster)
                        .memoryCacheKeyExtras(mapOf(com.nuvio.app.core.poster.CustomPosterFallbackInterceptor.FALLBACK_URL_KEY to item.rawPosterUrl!!))
                        .build()
                } else item.poster ?: item.rawPosterUrl
            }
            AsyncImage(imageModel, item.name, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            NuvioPosterWatchedOverlay(isWatched = isWatched)
        }
    }
    val copy: @Composable () -> Unit = {
        if (!hideLabels || list) {
            Text(item.name, fontSize = if (list) 16.sp else 12.sp, fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onBackground, maxLines = titleLineLimit(), overflow = TextOverflow.Ellipsis)
            val kind = when (item.type.lowercase()) { "movie" -> "Movie"; "series" -> "Series"; "anime" -> "Anime"; else -> item.type }
            val details = listOfNotNull(item.releaseInfo?.let { formatReleaseDateForDisplay(it) }, kind.takeIf { it.isNotBlank() })
            if (details.isNotEmpty()) Text(details.joinToString(" · "), fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (list && !item.description.isNullOrBlank()) Text(item.description, Modifier.padding(top = 4.dp),
                fontSize = 13.sp, lineHeight = 18.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
    }
    if (list) {
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.Top) {
            image(Modifier.width(76.dp))
            Column(Modifier.weight(1f).combinedClickable(onClick = { onClick?.invoke() }, onLongClick = onLongClick),
                verticalArrangement = Arrangement.spacedBy(4.dp)) { copy() }
        }
    } else {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            image(Modifier.fillMaxWidth())
            copy()
        }
    }
}

@Composable
private fun CatalogEmptyState(
    errorMessage: String?,
    networkCondition: NetworkCondition,
    onRetry: (() -> Unit)? = null,
) {
    if (
        !errorMessage.isNullOrBlank() &&
        (networkCondition == NetworkCondition.NoInternet || networkCondition == NetworkCondition.ServersUnreachable)
    ) {
        NuvioNetworkOfflineCard(
            condition = networkCondition,
            onRetry = onRetry,
        )
        return
    }

    val loadFailed = !errorMessage.isNullOrBlank()
    HomeEmptyStateCard(
        title = stringResource(
            if (loadFailed) Res.string.catalog_load_failed_title else Res.string.catalog_empty_title,
        ),
        message = errorMessage ?: stringResource(Res.string.catalog_empty_message),
        actionLabel = if (loadFailed) stringResource(Res.string.action_retry) else null,
        onActionClick = if (loadFailed) onRetry else null,
    )
}

@Composable
private fun CatalogLoadingFooter() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        NuvioLoadingIndicator(
            modifier = Modifier.size(22.dp),
        )
    }
}

private fun PosterShape.catalogAspectRatio(): Float =
    when (this) {
        PosterShape.Poster -> 0.68f
        PosterShape.Square -> 1f
        PosterShape.Landscape -> 1.78f
    }
