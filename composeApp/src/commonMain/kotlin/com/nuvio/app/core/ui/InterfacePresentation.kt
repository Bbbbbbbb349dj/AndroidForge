package com.nuvio.app.core.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Typography
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuvio.app.features.settings.InterfaceStyle

val isCinematicInterface: Boolean @androidx.compose.runtime.Composable get() = LocalInterfaceStyle.current == InterfaceStyle.Cinematic

/** Shared geometry, not duplicated feature screens or navigation graphs. */
data class InterfaceLayout(
    val pageInset: Int, val cardRadius: Int, val sectionGap: Int,
    val cardPadding: Int, val posterWidth: Int, val titleSize: Int,
    val compactNavigation: Boolean,
)
fun InterfaceStyle.layout() = when (this) {
    InterfaceStyle.Modern -> InterfaceLayout(20, 12, 24, 16, 124, 28, false)
    InterfaceStyle.Cinematic -> InterfaceLayout(24, 6, 36, 20, 164, 36, true)
    InterfaceStyle.Original -> InterfaceLayout(16, 16, 20, 16, 112, 26, false)
}
internal fun interfaceTokens(base: NuvioThemeTokens, scheme: ColorScheme, style: InterfaceStyle): NuvioThemeTokens {
    val layout = style.layout()
    val colors = if (style == InterfaceStyle.Original) base.colors else ModernDesign.tokens(base, scheme).colors
    return base.copy(colors = colors, spacing = base.spacing.copy(
        screenHorizontal = layout.pageInset.dp, sectionGap = layout.sectionGap.dp,
        cardPadding = layout.cardPadding.dp, listGap = if (style == InterfaceStyle.Cinematic) 20.dp else 12.dp,
    ), shapes = base.shapes.copy(card = RoundedCornerShape(layout.cardRadius.dp),
        compactCard = RoundedCornerShape((layout.cardRadius / 2).dp),
        poster = RoundedCornerShape(layout.cardRadius.dp), button = RoundedCornerShape(if (style == InterfaceStyle.Cinematic) 6.dp else 12.dp)))
}
internal fun interfaceTypography(base: Typography, style: InterfaceStyle): Typography = base.copy(
    headlineLarge = base.headlineLarge.copy(fontSize = style.layout().titleSize.sp,
        lineHeight = (style.layout().titleSize + 6).sp,
        fontWeight = if (style == InterfaceStyle.Cinematic) FontWeight.Bold else FontWeight.SemiBold),
    titleLarge = base.titleLarge.copy(fontSize = if (style == InterfaceStyle.Cinematic) 26.sp else 22.sp, lineHeight = 30.sp),
    bodyLarge = base.bodyLarge.copy(lineHeight = 23.sp),
    bodyMedium = base.bodyMedium.copy(lineHeight = 21.sp),
)
