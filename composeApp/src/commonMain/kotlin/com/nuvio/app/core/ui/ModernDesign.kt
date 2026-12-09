package com.nuvio.app.core.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.features.settings.InterfaceStyle

/** Modern composition never replaces the navigation/back stack or playback session. */
val LocalInterfaceStyle = staticCompositionLocalOf { InterfaceStyle.Modern }
// Shared modern/cinematic components; Classic retains the existing feature layouts.
val isModernInterface: Boolean @Composable get() = LocalInterfaceStyle.current != InterfaceStyle.Original

object ModernDesign {
    val pageInset @Composable get() = LocalInterfaceStyle.current.layout().pageInset.dp
    val cardRadius @Composable get() = LocalInterfaceStyle.current.layout().cardRadius.dp
    val panelRadius = 28.dp
    val controlRadius = 14.dp
    val minTouch = 48.dp
    const val motionMillis = 180
    fun colors(base: ColorScheme): ColorScheme {
        val light = base.background.luminance() > .5f
        val background = if (light) Color(0xFFF6F4EF) else if (base.background == Color.Black) Color.Black else Color(0xFF0D1119)
        val surface = if (light) Color(0xFFFFFEFB) else Color(0xFF171E29)
        val elevated = if (light) Color(0xFFEDEAE3) else Color(0xFF222C3B)
        return base.copy(background = background, surface = surface, surfaceVariant = elevated,
            surfaceContainerLowest = background, surfaceContainerLow = surface,
            surfaceContainer = surface, surfaceContainerHigh = elevated, surfaceContainerHighest = elevated,
            onBackground = if (light) Color(0xFF172234) else Color(0xFFF1F4FA),
            onSurface = if (light) Color(0xFF172234) else Color(0xFFF1F4FA),
            onSurfaceVariant = if (light) Color(0xFF566174) else Color(0xFFA8B4C7),
            outline = if (light) Color(0xFFBCC3CD) else Color(0xFF455268),
            outlineVariant = if (light) Color(0xFFDADDE2) else Color(0xFF303D50))
    }
    fun tokens(original: NuvioThemeTokens, scheme: ColorScheme): NuvioThemeTokens = original.copy(
        colors = original.colors.copy(background = scheme.background, surface = scheme.surface,
            surfaceCard = scheme.surfaceContainer, surfaceElevated = scheme.surfaceContainerHigh,
            surfaceSheet = scheme.surface, surfaceDialog = scheme.surface, surfacePopover = scheme.surface,
            nativeChrome = scheme.surface, textPrimary = scheme.onSurface, textSecondary = scheme.onSurfaceVariant,
            textMuted = scheme.onSurfaceVariant, textDisabled = scheme.onSurfaceVariant.copy(alpha = .45f),
            borderSubtle = scheme.outlineVariant.copy(alpha = .65f), borderDefault = scheme.outlineVariant,
            borderStrong = scheme.outline),
        spacing = original.spacing.copy(screenHorizontal = 20.dp, sectionGap = 28.dp,
            listGap = 16.dp, cardPadding = 20.dp, controlGap = 12.dp),
        shapes = original.shapes.copy(card = RoundedCornerShape(12.dp),
            compactCard = RoundedCornerShape(controlRadius), sheet = RoundedCornerShape(panelRadius),
            dialog = RoundedCornerShape(panelRadius), button = RoundedCornerShape(controlRadius)),
    )
    fun typography(base: Typography) = base.copy(
        headlineLarge = base.headlineLarge.copy(fontSize = 30.sp, lineHeight = 36.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.7).sp),
        titleLarge = base.titleLarge.copy(fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold),
        bodyLarge = base.bodyLarge.copy(fontSize = 16.sp, lineHeight = 23.sp),
        labelLarge = base.labelLarge.copy(fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold),
    )
}

@Composable
internal fun ModernPanel(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val tokens = MaterialTheme.nuvio
    Surface(modifier.fillMaxWidth(), shape = RoundedCornerShape(ModernDesign.cardRadius),
        color = tokens.colors.surface, border = BorderStroke(1.dp, tokens.colors.borderSubtle)) {
        Column(Modifier.padding(ModernDesign.pageInset), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
    }
}

@Composable
internal fun ModernScreenHeader(title: String, modifier: Modifier = Modifier,
    includeStatusBarPadding: Boolean = true, topPadding: androidx.compose.ui.unit.Dp? = null,
    onBack: (() -> Unit)? = null, actions: @Composable RowScope.() -> Unit) {
    val tokens = MaterialTheme.nuvio
    val screenMetrics = LocalNuvioScreenMetrics.current
    if (screenMetrics != null && includeStatusBarPadding && topPadding == null) {
        DisposableEffect(screenMetrics) {
            screenMetrics.hasPinnedHeader = true
            onDispose { screenMetrics.hasPinnedHeader = false }
        }
    }
    val inset = topPadding ?: if (includeStatusBarPadding) WindowInsets.statusBars.asPaddingValues().calculateTopPadding() else 0.dp
    if (isCinematicInterface) {
        Column(modifier.fillMaxWidth().background(tokens.colors.background).padding(top = inset, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                if (onBack != null) NuvioBackButton(onClick = onBack) else Spacer(Modifier.width(1.dp))
                Row(verticalAlignment = Alignment.CenterVertically, content = actions)
            }
            Text(title, style = MaterialTheme.typography.headlineLarge, color = tokens.colors.textPrimary,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    } else {
        Row(modifier.fillMaxWidth().background(tokens.colors.background).padding(top = inset, bottom = 12.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (onBack != null) NuvioBackButton(onClick = onBack)
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge,
                color = tokens.colors.textPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Row(verticalAlignment = Alignment.CenterVertically, content = actions)
        }
    }
}

@Composable
internal fun ModernNavigation(items: List<FloatingNavigationItem>, modifier: Modifier, contentPadding: PaddingValues) {
    val tokens = MaterialTheme.nuvio
    Box(modifier.fillMaxWidth().padding(contentPadding).padding(horizontal = 16.dp), contentAlignment = Alignment.BottomCenter) {
        val cinematic = LocalInterfaceStyle.current == InterfaceStyle.Cinematic
        Surface(Modifier.widthIn(max = 600.dp).fillMaxWidth(), shape = RoundedCornerShape(if (cinematic) 6.dp else 14.dp),
            color = tokens.colors.surface, border = BorderStroke(1.dp, tokens.colors.borderSubtle), shadowElevation = 4.dp) {
            Row(Modifier.padding(6.dp), verticalAlignment = Alignment.CenterVertically) {
                items.forEach { item ->
                    Column(Modifier.weight(1f).clip(RoundedCornerShape(18.dp))
                        .background(if (item.selected) tokens.colors.accent.copy(alpha = .13f) else androidx.compose.ui.graphics.Color.Transparent)
                        .semantics { contentDescription = item.label }
                        .selectable(item.selected, role = Role.Tab, onClick = item.onClick)
                        .heightIn(min = 56.dp).padding(vertical = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        val tint = if (item.selected) tokens.colors.accent else tokens.colors.textMuted
                        when {
                            item.content != null -> item.content.invoke(item.onClick, tint)
                            item.icon != null -> Icon(item.icon, contentDescription = null, tint = tint, modifier = Modifier.size(22.dp))
                            item.drawable != null -> Icon(org.jetbrains.compose.resources.painterResource(item.drawable), null, tint = tint, modifier = Modifier.size(22.dp))
                        }
                        if (!cinematic || item.selected) Text(item.label, color = tint, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

@Composable
internal fun ModernEmptyState(title: String, message: String?, modifier: Modifier = Modifier,
    actionLabel: String? = null, onAction: (() -> Unit)? = null) {
    ModernPanel(modifier.padding(vertical = 12.dp)) {
        Text(title, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.nuvio.colors.textPrimary)
        if (!message.isNullOrBlank()) Text(message, style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.nuvio.colors.textMuted)
        if (actionLabel != null && onAction != null) NuvioPrimaryButton(actionLabel, onClick = onAction)
    }
}

@Composable
internal fun ModernDiscoveryHeader(onSearch: (() -> Unit)?) {
    Column(Modifier.fillMaxWidth().statusBarsPadding().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Discover", style = MaterialTheme.typography.labelSmall, letterSpacing = 2.sp,
                color = MaterialTheme.nuvio.colors.accent)
            if (onSearch != null) OutlinedButton(onClick = onSearch, contentPadding = PaddingValues(horizontal = 16.dp)) { Text("Search") }
        }
        Text(if (LocalInterfaceStyle.current == InterfaceStyle.Cinematic) "Featured" else "Browse", style = MaterialTheme.typography.headlineLarge,
            color = MaterialTheme.nuvio.colors.textPrimary)
    }
}

/** Slot-based media row keeps progress, transfer actions and artwork owned by their feature. */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
internal fun ModernMediaRow(title: String, subtitle: String?, onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null, modifier: Modifier = Modifier,
    artwork: @Composable () -> Unit = {}, footer: @Composable ColumnScope.() -> Unit = {},
    trailing: @Composable () -> Unit = {}) {
    val tokens = MaterialTheme.nuvio
    val radius = ModernDesign.cardRadius
    Surface(modifier.fillMaxWidth().clip(RoundedCornerShape(radius))
        .combinedClickable(onClick = onClick, onLongClick = onLongClick),
        shape = RoundedCornerShape(radius), color = tokens.colors.surface,
        border = BorderStroke(1.dp, tokens.colors.borderSubtle)) {
        Column(Modifier.padding(if (isCinematicInterface) 20.dp else 14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                artwork()
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 2,
                        overflow = TextOverflow.Ellipsis, color = tokens.colors.textPrimary)
                    if (!subtitle.isNullOrBlank()) Text(subtitle, style = MaterialTheme.typography.bodySmall,
                        maxLines = 2, overflow = TextOverflow.Ellipsis, color = tokens.colors.textMuted)
                }
                trailing()
            }
            footer()
        }
    }
}
