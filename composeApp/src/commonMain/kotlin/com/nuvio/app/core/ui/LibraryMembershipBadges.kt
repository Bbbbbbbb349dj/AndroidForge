package com.nuvio.app.core.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CollectionsBookmark
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.List
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuvio.app.features.library.LibraryBadgeIcon
import com.nuvio.app.features.library.LibraryContentIdentity
import com.nuvio.app.features.library.LibraryDisplaySettingsRepository
import com.nuvio.app.features.library.LibraryMembershipBadge
import com.nuvio.app.features.library.LibraryRepository
import com.nuvio.app.features.library.libraryBadgeLayout
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.library_badges_close
import nuvio.composeapp.generated.resources.library_badges_memberships
import nuvio.composeapp.generated.resources.library_badges_more
import org.jetbrains.compose.resources.stringResource

/** A cheap lookup in the ONE shared Library projection. No disk/network queries per poster. */
@Composable
internal fun rememberLibraryMemberships(identity: LibraryContentIdentity?, respectAppearance: Boolean = true): List<LibraryMembershipBadge> {
    val memberships = remember(identity, respectAppearance) {
        combine(LibraryRepository.posterMemberships, LibraryDisplaySettingsRepository.uiState) { index, settings ->
            if (!respectAppearance || settings.showLibraryBadges) index.badgesFor(identity) else emptyList()
        }.distinctUntilChanged()
    }
    val badges by memberships.collectAsStateWithLifecycle(initialValue = emptyList())
    return badges
}

/** Top-left is reserved for membership; right-hand and bottom poster indicators stay free. */
@Composable
fun BoxScope.LibraryMembershipBadges(
    identity: LibraryContentIdentity?,
    modifier: Modifier = Modifier,
) {
    val badges = rememberLibraryMemberships(identity)
    LibraryMembershipBadgeStack(badges, modifier)
}

@Composable
internal fun BoxScope.LibraryMembershipBadgeStack(badges: List<LibraryMembershipBadge>, modifier: Modifier = Modifier) {
    if (badges.isEmpty()) return
    val layout = remember(badges) { libraryBadgeLayout(badges) }
    var expanded by remember { mutableStateOf(false) }
    Column(
        modifier.align(Alignment.TopStart).padding(5.dp).fillMaxWidth(0.76f).widthIn(max = 180.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
        horizontalAlignment = Alignment.Start,
    ) {
        layout.visible.forEach { badge -> MembershipChip(badge) }
        if (layout.overflow.isNotEmpty()) {
            val more = stringResource(Res.string.library_badges_more, layout.overflow.size)
            Surface(
                onClick = { expanded = true },
                shape = RoundedCornerShape(6.dp),
                color = MaterialTheme.colorScheme.surface,
                contentColor = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.semantics { contentDescription = more },
            ) {
                Text("+${layout.overflow.size}", Modifier.padding(horizontal = 7.dp, vertical = 4.dp),
                    style = MaterialTheme.typography.labelSmall)
            }
        }
    }
    if (expanded) {
        AlertDialog(
            onDismissRequest = { expanded = false },
            title = { Text(stringResource(Res.string.library_badges_memberships)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    // Show full untruncated names, including visible badges, for accessibility.
                    badges.forEach { badge -> MembershipChip(badge, expanded = true) }
                }
            },
            confirmButton = {
                TextButton(onClick = { expanded = false }) { Text(stringResource(Res.string.library_badges_close)) }
            },
        )
    }
}

@Composable
internal fun MembershipChip(badge: LibraryMembershipBadge, expanded: Boolean = false) {
    val colors = listOf(0xFF263B45, 0xFF35304C, 0xFF244137, 0xFF493328, 0xFF413244)
    val background = Color(colors[(badge.key.hashCode().toUInt() % colors.size.toUInt()).toInt()])
    Surface(shape = RoundedCornerShape(5.dp), color = background, contentColor = Color.White) {
        Row(Modifier.padding(horizontal = 5.dp, vertical = 3.dp),
            horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(when (badge.icon) {
                LibraryBadgeIcon.Bookmark -> Icons.Rounded.Bookmark
                LibraryBadgeIcon.Check -> Icons.Rounded.Check
                LibraryBadgeIcon.Heart -> Icons.Rounded.Favorite
                LibraryBadgeIcon.List -> Icons.Rounded.List
                LibraryBadgeIcon.Folder -> Icons.Rounded.Folder
                LibraryBadgeIcon.Collection -> Icons.Rounded.CollectionsBookmark
            }, contentDescription = null, modifier = Modifier.size(11.dp))
            Text(badge.title, fontSize = 10.sp, lineHeight = 12.sp,
                maxLines = if (expanded) Int.MAX_VALUE else 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
