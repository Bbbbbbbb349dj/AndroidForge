package com.nuvio.app.features.downloads

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.nuvio.app.core.poster.CustomPosterScreen
import com.nuvio.app.core.poster.CustomPosterUrlRepository
import com.nuvio.app.core.poster.CustomPosterUrlResolver
import com.nuvio.app.core.ui.NuvioPosterCard
import com.nuvio.app.core.ui.NuvioProgressBar
import com.nuvio.app.core.ui.NuvioTokens
import com.nuvio.app.core.ui.nuvio
import com.nuvio.app.core.ui.rememberPosterCardStyleUiState

@Composable
internal fun DownloadPoster(
    item: DownloadItem,
    modifier: Modifier = Modifier,
) {
    val pattern = rememberLibraryPosterPattern()
    val originalPoster = remember(item.poster, item.background, item.episodeThumbnail) { item.posterArtwork() }
    val customPoster = remember(item.parentMetaId, item.parentMetaType, pattern) {
        item.customPosterUrl(pattern)
    }
    val metadataRevision by OfflineMetadataRepository.revision.collectAsStateWithLifecycle()
    val correctionRevision by MediaCorrections.revision.collectAsStateWithLifecycle()
    val correctionKey = item.correctionKey()
    val url = remember(item.parentMetaId, item.parentMetaType, item.title, item.poster, originalPoster,
        customPoster, metadataRevision, correctionRevision, correctionKey) {
        val record = OfflineMetadataRepository[item.parentMetaId]
        val mismatch = record != null && (record.showId != item.parentMetaId ||
            !record.type.equals(item.parentMetaType, true) ||
            normalizedLocalTitle(record.title) != normalizedLocalTitle(item.title))
        when {
            MediaCorrections.get(correctionKey) != null -> item.poster
            mismatch -> null
            else -> originalPoster ?: customPoster
        }
    }
    CompactMediaPoster(url, item.title, modifier)
}

@Composable
internal fun CompactMediaPoster(url: String?, title: String, modifier: Modifier = Modifier) {
    val tokens=MaterialTheme.nuvio
    Box(modifier.width(54.dp).aspectRatio(2f/3f).clip(RoundedCornerShape(8.dp)).background(tokens.colors.surfaceCard),contentAlignment=Alignment.Center) {
        if (url.isNullOrBlank()) {
            Icon(Icons.Rounded.Movie, null, modifier=Modifier.size(24.dp), tint=tokens.colors.textMuted)
        } else {
            AsyncImage(model=url,contentDescription=title,modifier=Modifier.matchParentSize(),contentScale=ContentScale.Crop,
                error = androidx.compose.ui.graphics.vector.rememberVectorPainter(Icons.Rounded.Movie))
        }
    }
}

@Composable
internal fun DownloadThumbnail(
    imageUrl: String?,
    modifier: Modifier = Modifier,
    watchProgress: Float = 0f,
) {
    val tokens = MaterialTheme.nuvio
    val cornerRadius = rememberPosterCardStyleUiState().cornerRadiusDp.dp
    Box(
        modifier = modifier
            .width(NuvioTokens.Space.s96)
            .aspectRatio(16f / 9f)
            .clip(RoundedCornerShape(cornerRadius))
            .background(tokens.colors.surfaceCard),
        contentAlignment = Alignment.Center,
    ) {
        run {
            Icon(
                imageVector = Icons.Rounded.Movie,
                contentDescription = null,
                tint = tokens.colors.textMuted,
                modifier = Modifier.size(NuvioTokens.Icon.md),
            )
        }
        if (!imageUrl.isNullOrBlank()) {
            AsyncImage(
                model = imageUrl,
                contentDescription = null,
                modifier = Modifier.matchParentSize(),
                contentScale = ContentScale.Crop,
            )
        }
        if (watchProgress > 0f) {
            NuvioProgressBar(
                progress = watchProgress,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(NuvioTokens.Space.s4),
                height = NuvioTokens.Space.s3,
            )
        }
    }
}

@Composable
private fun rememberLibraryPosterPattern(): String {
    CustomPosterUrlRepository.ensureLoaded()
    val pattern by CustomPosterUrlRepository.pattern.collectAsStateWithLifecycle()
    val screens by CustomPosterUrlRepository.enabledScreens.collectAsStateWithLifecycle()
    return if (CustomPosterScreen.LIBRARY in screens) pattern else ""
}

private fun DownloadItem.customPosterUrl(pattern: String): String? {
    if (pattern.isBlank()) return null
    return CustomPosterUrlResolver.resolve(
        pattern = pattern,
        ids = CustomPosterUrlResolver.extractIds(parentMetaId),
        type = if (parentMetaType.equals("movie", ignoreCase = true)) "movie" else "series",
    )
}
