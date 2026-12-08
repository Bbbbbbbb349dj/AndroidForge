package com.nuvio.app.features.player

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.compose_player_more_actions
import org.jetbrains.compose.resources.stringResource

internal val LocalPlayerOverflowDismiss = staticCompositionLocalOf<() -> Unit> { {} }

/** Fixed, centered primary controls. Only the menu scrolls, never the bottom row. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PlayerBottomActionRow(
    primary: List<PlayerControlAction>,
    overflow: List<PlayerControlAction>,
    onInteraction: () -> Unit = {},
    extraActions: @Composable () -> Unit = {},
    alignment: PlayerControlBarAlignment = PlayerControlBarAlignment.CENTER,
) {
    var menuOpen by remember { mutableStateOf(false) }
    var customize by remember { mutableStateOf(false) }
    BottomControlRowSurface {
    BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        // Preserve saved order without scrolling, wrapping or shrinking touch targets.
        val rowCapacity = playerRowCapacity(maxWidth.value)
        // Respect persisted placement/order, including Download; excess buttons remain reachable.
        val rowActions = primary.take(rowCapacity)
        val menuActions = primary.drop(rowCapacity) + overflow
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = when (alignment) {
                PlayerControlBarAlignment.LEFT -> Arrangement.Start
                PlayerControlBarAlignment.CENTER -> Arrangement.Center
                PlayerControlBarAlignment.RIGHT -> Arrangement.End
            },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            rowActions.forEach { action ->
                TextButton(
                    onClick = { onInteraction(); action.onClick() },
                    modifier = Modifier.width(64.dp).heightIn(min = 48.dp).semantics { contentDescription = action.description },
                    contentPadding = PaddingValues(horizontal = 2.dp, vertical = 4.dp),
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        val tint = action.tint ?: playerControlForeground
                        if (action.painter != null) Icon(action.painter, null, Modifier.size(20.dp), tint)
                        else action.icon?.let { Icon(it, null, Modifier.size(20.dp), tint) }
                        Text(action.label ?: action.description, color = tint, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            Box {
                IconButton(onClick = { menuOpen = true; onInteraction() }) {
                    Icon(Icons.Rounded.MoreVert, stringResource(Res.string.compose_player_more_actions), tint = playerControlForeground)
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    menuActions.forEach { action ->
                        DropdownMenuItem(
                            text = { Text(action.description, maxLines = 2) },
                            onClick = { menuOpen = false; onInteraction(); action.onClick() },
                            leadingIcon = {
                                if (action.painter != null) Icon(action.painter, null, Modifier.size(22.dp))
                                else action.icon?.let { Icon(it, null, Modifier.size(22.dp)) }
                            },
                        )
                    }
                    DropdownMenuItem(text = { Text("Customize buttons & order") }, onClick = { menuOpen = false; customize = true })
                    // Fork features (Night/Discover) remain reachable without widening the row.
                    CompositionLocalProvider(
                        LocalPlayerControlGlassEnabled provides false,
                        LocalPlayerOverflowDismiss provides { menuOpen = false },
                    ) {
                        Row(Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) { extraActions() }
                    }
                }
            }
        }
    }
    }
    if (customize) {
        PlayerSettingsRepository.ensureLoaded()
        val settings by PlayerSettingsRepository.uiState.collectAsState()
        com.nuvio.app.features.settings.PlayerToolbarSettingsDialog(
            settings.toolbarLayout, PlayerSettingsRepository::setToolbarLayout, { customize = false },
        )
    }
    // A speed popup must survive closing its overflow menu.
    (primary + overflow).forEach { it.popup?.invoke() }
}
