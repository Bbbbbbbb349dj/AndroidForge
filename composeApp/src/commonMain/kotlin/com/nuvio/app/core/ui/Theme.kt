package com.nuvio.app.core.ui

import com.nuvio.app.features.settings.ThemeSettingsStorage
import com.nuvio.app.isIos

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RippleConfiguration
import androidx.compose.material3.Typography
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.jetbrains_sans_bold
import nuvio.composeapp.generated.resources.jetbrains_sans_regular
import nuvio.composeapp.generated.resources.jetbrains_sans_semibold
import org.jetbrains.compose.resources.Font

val LocalAppTheme = staticCompositionLocalOf { AppTheme.WHITE }
val LocalThemePalette = staticCompositionLocalOf { ThemeColors.White }

val MaterialTheme.themePalette: ThemeColorPalette
    @Composable
    @ReadOnlyComposable
    get() = LocalThemePalette.current

val MaterialTheme.appTheme: AppTheme
    @Composable
    @ReadOnlyComposable
    get() = LocalAppTheme.current

private fun contentColorFor(background: Color): Color =
    if (background.luminance() > 0.5f) Color(0xFF111111) else Color(0xFFF5F7F8)

internal fun buildColorScheme(palette: ThemeColorPalette, amoled: Boolean = false) =
    if (palette.isLight) {
        lightColorScheme(
            primary = palette.secondary,
            onPrimary = palette.onSecondary,
            primaryContainer = palette.focusBackground,
            onPrimaryContainer = palette.textPrimary,
            secondary = palette.secondaryVariant,
            onSecondary = palette.onSecondaryVariant,
            background = palette.background,
            onBackground = palette.textPrimary,
            surface = palette.backgroundElevated,
            onSurface = palette.textPrimary,
            surfaceVariant = palette.backgroundCard,
            onSurfaceVariant = palette.textSecondary,
            outline = palette.borderDefault,
            outlineVariant = palette.borderDefault.copy(alpha = 0.6f),
            error = palette.errorColor,
            onError = palette.onErrorColor,
        )
    } else {
        darkColorScheme(
            primary = palette.secondary,
            onPrimary = palette.onSecondary,
            primaryContainer = palette.focusBackground,
            onPrimaryContainer = contentColorFor(palette.focusBackground),
            secondary = palette.secondaryVariant,
            onSecondary = palette.onSecondaryVariant,
            background = if (amoled) Color.Black else palette.background,
            onBackground = palette.textPrimary,
            surface = palette.backgroundElevated,
            onSurface = palette.textPrimary,
            surfaceVariant = palette.backgroundCard,
            onSurfaceVariant = palette.textMuted,
            outline = palette.borderDefault,
            outlineVariant = palette.borderDefault.copy(alpha = 0.6f),
            error = palette.errorColor,
            onError = palette.onErrorColor,
        )
    }


// Keep theme hues on surfaces and decorative accents, not on readable Android text.
// White labels need dark surfaces, including formerly light custom palettes.
internal fun neutralAndroidTextColor(requested: Color): Color =
    if (isIos) requested else Color.White.copy(alpha = if (requested == Color.Unspecified) 1f else requested.alpha)

private fun Color.darkForWhiteText(): Color {
    var result = this
    while (result.luminance() > 0.16f) {
        result = Color(result.red * 0.8f, result.green * 0.8f, result.blue * 0.8f, result.alpha)
    }
    return result
}

internal fun ThemeColorPalette.androidV4Palette(theme: AppTheme): ThemeColorPalette {
    val classic = theme == AppTheme.WHITE
    return copy(
        isLight = false,
        background = if (classic) Color(0xFF202126) else background.darkForWhiteText(),
        backgroundElevated = if (classic) Color(0xFF292B31) else backgroundElevated.darkForWhiteText(),
        backgroundCard = if (classic) Color(0xFF33353D) else backgroundCard.darkForWhiteText(),
        focusBackground = focusBackground.darkForWhiteText(),
        borderDefault = if (classic) Color(0xFF44464E) else borderDefault,
        borderStrong = if (classic) Color(0xFF44464E) else borderStrong,
        textPrimary = Color.White,
        textSecondary = Color.White,
        textMuted = Color.White,
    )
}

private val JetBrainsSans: FontFamily
    @Composable
    get() = if (!isIos) FontFamily.Default else FontFamily(
        Font(Res.font.jetbrains_sans_bold, FontWeight.Bold, FontStyle.Normal),
        Font(Res.font.jetbrains_sans_semibold, FontWeight.SemiBold, FontStyle.Normal),
        Font(Res.font.jetbrains_sans_regular, FontWeight.Normal, FontStyle.Normal),
    )

private val NuvioTypography: Typography
    @Composable
    get() = Typography(
        displayLarge = TextStyle(
            fontFamily = JetBrainsSans,
            fontSize = NuvioTokens.Type.pageDisplay,
            lineHeight = NuvioTokens.LineHeight.pageDisplay,
            fontWeight = FontWeight.Bold,
            letterSpacing = NuvioTokens.LetterSpacing.pageDisplay,
        ),
        headlineLarge = TextStyle(
            fontFamily = JetBrainsSans,
            fontSize = NuvioTokens.Type.headline,
            lineHeight = NuvioTokens.LineHeight.headline,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = NuvioTokens.LetterSpacing.headline,
        ),
        titleLarge = TextStyle(
            fontFamily = JetBrainsSans,
            fontSize = NuvioTokens.Type.titleSm,
            lineHeight = NuvioTokens.LineHeight.materialTitleLarge,
            fontWeight = FontWeight.SemiBold,
        ),
        titleMedium = TextStyle(
            fontFamily = JetBrainsSans,
            fontSize = NuvioTokens.Type.bodyLg,
            lineHeight = NuvioTokens.LineHeight.bodyMd,
            fontWeight = FontWeight.SemiBold,
        ),
        bodyLarge = TextStyle(
            fontFamily = JetBrainsSans,
            fontSize = NuvioTokens.Type.bodyApp,
            lineHeight = NuvioTokens.LineHeight.bodyApp,
            fontWeight = FontWeight.Normal,
        ),
        bodyMedium = TextStyle(
            fontFamily = JetBrainsSans,
            fontSize = NuvioTokens.Type.bodyMd,
            lineHeight = NuvioTokens.LineHeight.bodyMd,
            fontWeight = FontWeight.Normal,
        ),
        labelLarge = TextStyle(
            fontFamily = JetBrainsSans,
            fontSize = NuvioTokens.Type.bodyMd,
            lineHeight = NuvioTokens.LineHeight.bodySm,
            fontWeight = FontWeight.SemiBold,
        ),
        labelMedium = TextStyle(
            fontFamily = JetBrainsSans,
            fontSize = NuvioTokens.Type.labelSm,
            lineHeight = NuvioTokens.LineHeight.labelXs,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = NuvioTokens.LetterSpacing.label,
        ),
    )

private val NuvioTypeTokens: NuvioTypeScale
    @Composable
    get() = NuvioTypeScale(
        labelXs = TextStyle(
            fontFamily = JetBrainsSans,
            fontSize = NuvioTokens.Type.labelXs,
            lineHeight = NuvioTokens.LineHeight.labelXs,
            fontWeight = FontWeight.SemiBold,
        ),
        labelSm = TextStyle(
            fontFamily = JetBrainsSans,
            fontSize = NuvioTokens.Type.labelSm,
            lineHeight = NuvioTokens.LineHeight.labelSm,
            fontWeight = FontWeight.SemiBold,
        ),
        bodySm = TextStyle(
            fontFamily = JetBrainsSans,
            fontSize = NuvioTokens.Type.bodySm,
            lineHeight = NuvioTokens.LineHeight.bodySm,
            fontWeight = FontWeight.Normal,
        ),
        bodyMd = TextStyle(
            fontFamily = JetBrainsSans,
            fontSize = NuvioTokens.Type.bodyMd,
            lineHeight = NuvioTokens.LineHeight.bodyMd,
            fontWeight = FontWeight.Normal,
        ),
        bodyLg = TextStyle(
            fontFamily = JetBrainsSans,
            fontSize = NuvioTokens.Type.bodyLg,
            lineHeight = NuvioTokens.LineHeight.bodyLg,
            fontWeight = FontWeight.Normal,
        ),
        titleSm = TextStyle(
            fontFamily = JetBrainsSans,
            fontSize = NuvioTokens.Type.titleSm,
            lineHeight = NuvioTokens.LineHeight.titleSm,
            fontWeight = FontWeight.SemiBold,
        ),
        titleMd = TextStyle(
            fontFamily = JetBrainsSans,
            fontSize = NuvioTokens.Type.titleMd,
            lineHeight = NuvioTokens.LineHeight.titleMd,
            fontWeight = FontWeight.SemiBold,
        ),
        titleLg = TextStyle(
            fontFamily = JetBrainsSans,
            fontSize = NuvioTokens.Type.titleLg,
            lineHeight = NuvioTokens.LineHeight.titleLg,
            fontWeight = FontWeight.SemiBold,
        ),
        displaySm = TextStyle(
            fontFamily = JetBrainsSans,
            fontSize = NuvioTokens.Type.displaySm,
            lineHeight = NuvioTokens.LineHeight.displaySm,
            fontWeight = FontWeight.Bold,
        ),
        displayMd = TextStyle(
            fontFamily = JetBrainsSans,
            fontSize = NuvioTokens.Type.displayMd,
            lineHeight = NuvioTokens.LineHeight.displayMd,
            fontWeight = FontWeight.Bold,
        ),
    )

private val NuvioRippleConfiguration = RippleConfiguration(
    color = Color.Black,
)

@Composable
fun NuvioTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    appTheme: AppTheme = AppTheme.WHITE,
    customFirst: Color = ThemeAccentColor.PINK.color,
    customSecond: Color = ThemeAccentColor.CYAN.color,
    amoled: Boolean = false,
    customThemeColors: CustomThemeColors = CustomThemeColors.Default,
    catppuccinAccent: CatppuccinAccent = CatppuccinPalettes.activeAccent,
    content: @Composable () -> Unit,
) {
    ThemeSettingsStorage.removeRetiredPresentationPreference()
    val effectiveAppTheme = appTheme
    val palette = remember(effectiveAppTheme, customFirst, customSecond, catppuccinAccent) {
        ThemeColors.getColorPalette(
            theme = effectiveAppTheme,
            customFirst = customFirst,
            customSecond = customSecond,
            catppuccinAccent = catppuccinAccent,
        ).let { if (isIos) it else it.androidV4Palette(effectiveAppTheme) }
    }
    val animatedVisuals = rememberAnimatedThemeVisuals(effectiveAppTheme, customFirst, customSecond)
    val originalColorScheme = buildColorScheme(palette, amoled = amoled)
    // Material TextButton/OutlinedButton and links default to primary. Make those
    // neutral too; the independent palette still supplies the selected theme accents.
    val colorScheme = if (isIos) originalColorScheme else originalColorScheme.copy(
        primary = Color.White, secondary = Color.White, tertiary = Color.White,
        onPrimary = Color(0xFF202126), onSecondary = Color(0xFF202126), onTertiary = Color(0xFF202126),
        onPrimaryContainer = Color.White, onSecondaryContainer = Color.White, onTertiaryContainer = Color.White,
        primaryContainer = palette.focusBackground,
        secondaryContainer = palette.backgroundCard, tertiaryContainer = palette.backgroundCard,
        onBackground = Color.White, onSurface = Color.White, onSurfaceVariant = Color.White,
        surfaceContainerLowest = palette.background,
        surfaceContainerLow = palette.backgroundElevated,
        surfaceContainer = palette.backgroundElevated,
        surfaceContainerHigh = palette.backgroundCard,
        surfaceContainerHighest = palette.backgroundCard,
        inverseSurface = palette.backgroundCard, inverseOnSurface = Color.White,
    )
    val originalTokens = defaultNuvioThemeTokens(palette, amoled = amoled, colorScheme = originalColorScheme)
    val tokens = originalTokens
    val rippleConfig = remember(palette.isLight, palette.textPrimary) {
        RippleConfiguration(color = if (palette.isLight) palette.textPrimary else Color.Black)
    }

    SideEffect {
        AppSystemUiController.setLightSystemBars(palette.isLight)
    }

    val density = LocalDensity.current
    CompositionLocalProvider(
        LocalDensity provides Density(
            density = density.density,
            fontScale = density.fontScale,
        ),
        androidx.compose.material3.LocalContentColor provides colorScheme.onSurface,
        LocalNuvioThemeTokens provides tokens,
        LocalNuvioTypeScale provides NuvioTypeTokens,
        LocalRippleConfiguration provides rippleConfig,
        LocalAppTheme provides effectiveAppTheme,
        LocalThemePalette provides palette,
        LocalAnimatedThemeVisuals provides animatedVisuals,
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = NuvioTypography,
            shapes = androidx.compose.material3.Shapes(),
        ) {
            SharedCardStylesProvider {
                SkeletonAnimationProvider(content = content)
            }
        }
    }
}
