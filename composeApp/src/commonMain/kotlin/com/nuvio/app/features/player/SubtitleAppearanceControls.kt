package com.nuvio.app.features.player

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.SliderDefaults
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.nuvio.app.core.ui.nuvio
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt

@Composable
internal fun SubtitleAppearanceControls(
    style: SubtitleStyleState,
    spacing: Dp,
    supportsAssStyleCustomization: Boolean = false,
    onStyleChanged: (SubtitleStyleState) -> Unit,
) {
    var showFonts by remember { mutableStateOf(false) }
    val vlc = LocalPlayerSubtitleEngine.current.equals("VLC", ignoreCase = true)
    val layoutSupported = LocalPlayerSubtitleVerticalPositionSupported.current
    Column(verticalArrangement = Arrangement.spacedBy(spacing.coerceAtMost(12.dp))) {
        if (vlc) Text("VLC · Tap Apply to playback to reload the current video with the new style. ASS and image subtitles may keep authored styles.",
            color = MaterialTheme.nuvio.colors.textMuted, style = MaterialTheme.typography.bodySmall)
        else Text("Styles apply to text subtitles. Authored ASS and image subtitles may retain their original appearance.",
            color = MaterialTheme.nuvio.colors.textMuted, style = MaterialTheme.typography.bodySmall)
        if (layoutSupported || vlc) {
        AppearanceGroupLabel("Text")
        if (supportsAssStyleCustomization && !vlc) {
            SubtitleToggleControl(
                stringResource(Res.string.subtitle_customize_ass),
                style.appearance.customizeAss,
            ) { enabled ->
                onStyleChanged(style.copy(appearance = style.appearance.copy(customizeAss = enabled)))
            }
        }
        if (vlc) {
            Box {
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable { showFonts = true },
                    verticalAlignment = Alignment.CenterVertically) {
                    Text("Font family", modifier = Modifier.weight(1f), color = MaterialTheme.nuvio.colors.textPrimary,
                        style = MaterialTheme.typography.bodyMedium)
                    Text(subtitleFontLabel(style.appearance.fontId.takeIf { it in setOf("default", "sans", "serif", "mono") } ?: "default"),
                        color = MaterialTheme.nuvio.colors.textMuted, style = MaterialTheme.typography.bodyMedium)
                    Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = MaterialTheme.nuvio.colors.textMuted)
                }
                DropdownMenu(expanded = showFonts, onDismissRequest = { showFonts = false }) {
                    listOf("default", "sans", "serif", "mono").forEach { font ->
                        DropdownMenuItem(text = { Text(subtitleFontLabel(font)) }, onClick = {
                            showFonts = false
                            onStyleChanged(style.copy(appearance = style.appearance.copy(fontId = font)))
                        })
                    }
                }
            }
        } else {
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable { showFonts = true },
                verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(Res.string.subtitle_font), modifier = Modifier.weight(1f),
                    color = MaterialTheme.nuvio.colors.textPrimary, style = MaterialTheme.typography.bodyMedium)
                Text(subtitleFontLabel(style.appearance.fontId), color = MaterialTheme.nuvio.colors.textMuted,
                    style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = MaterialTheme.nuvio.colors.textMuted)
            }
        }
        SubtitleValueControl(
            stringResource(Res.string.compose_player_font_size), style.fontSizeSp, subtitleFontSizeRangeSp, 1,
            display = stringResource(Res.string.compose_player_font_size_value, style.fontSizeSp),
        ) { onStyleChanged(style.copy(fontSizeSp = it)) }
        SubtitleToggleControl(stringResource(Res.string.compose_player_bold), style.bold) {
            onStyleChanged(style.copy(bold = it))
        }
        SubtitleColorControl(stringResource(Res.string.compose_player_color), style.textColor) {
            onStyleChanged(style.copy(textColor = it.copy(alpha = style.textColor.alpha)))
        }
        val textOpacity = (style.textColor.alpha * 100).roundToInt()
        SubtitleValueControl(stringResource(Res.string.compose_player_text_opacity), textOpacity, 0..100, 5, "$textOpacity%") {
            onStyleChanged(style.copy(textColor = style.textColor.copy(alpha = it / 100f)))
        }
        AppearanceGroupLabel("Background", divider = true)
        SubtitleColorControl(stringResource(Res.string.settings_playback_subtitle_background_color), style.backgroundColor) {
            onStyleChanged(style.copy(backgroundColor = it.copy(alpha = style.backgroundColor.alpha)))
        }
        val backgroundOpacity = (style.backgroundColor.alpha * 100).roundToInt()
        SubtitleValueControl(stringResource(Res.string.subtitle_background_opacity), backgroundOpacity, 0..100, 5, "$backgroundOpacity%") {
            onStyleChanged(style.copy(backgroundColor = style.backgroundColor.copy(alpha = it / 100f)))
        }
        if (!vlc) SubtitleValueControl(
            stringResource(Res.string.subtitle_background_roundness), style.appearance.backgroundRadius, 0..24, 2,
            enabled = backgroundOpacity > 0,
        ) { onStyleChanged(style.copy(appearance = style.appearance.copy(backgroundRadius = it))) }
        if (backgroundOpacity > 0 && !vlc) {
            SubtitleToggleControl(stringResource(Res.string.subtitle_background_per_line), style.appearance.backgroundPerLine) {
                onStyleChanged(style.copy(appearance = style.appearance.copy(backgroundPerLine = it)))
            }
        }
        AppearanceGroupLabel("Outline and shadow", divider = true)
        SubtitleToggleControl(stringResource(Res.string.compose_player_outline), style.outlineEnabled) {
            onStyleChanged(style.copy(outlineEnabled = it))
        }
        if (style.outlineEnabled) {
            SubtitleColorControl(stringResource(Res.string.compose_player_outline_color), style.outlineColor) {
                onStyleChanged(style.copy(outlineColor = it))
            }
            SubtitleValueControl(
                stringResource(Res.string.subtitle_outline_width), style.outlineWidth, subtitleOutlineWidthRange, 1,
            ) { onStyleChanged(style.copy(outlineWidth = it)) }
            if (!vlc) SubtitleValueControl(
                stringResource(Res.string.subtitle_outline_blur),
                style.appearance.outlineBlur,
                SUBTITLE_OUTLINE_BLUR_MIN..SUBTITLE_OUTLINE_BLUR_MAX,
                1,
            ) { onStyleChanged(style.copy(appearance = style.appearance.copy(outlineBlur = it))) }
        }
        SubtitleToggleControl(stringResource(Res.string.subtitle_shadow), style.appearance.shadowEnabled) {
            onStyleChanged(style.copy(appearance = style.appearance.copy(shadowEnabled = it)))
        }
        if (style.appearance.shadowEnabled) {
            SubtitleValueControl(
                stringResource(Res.string.subtitle_shadow_opacity), style.appearance.shadowOpacity, 0..100, 5,
                display = "${style.appearance.shadowOpacity}%",
            ) { onStyleChanged(style.copy(appearance = style.appearance.copy(shadowOpacity = it))) }
            if (!vlc) SubtitleValueControl(stringResource(Res.string.subtitle_shadow_size), style.appearance.shadowSize, 1..8, 1) {
                onStyleChanged(style.copy(appearance = style.appearance.copy(shadowSize = it)))
            }
        }
        }
        AppearanceGroupLabel("Position", divider = true)
        SubtitleValueControl("Bottom margin (dp)", style.subtitleBottomMarginDp, 0..96, 2) {
            onStyleChanged(style.copy(appearance = style.appearance.copy(bottomMarginDp = it)))
        }
        if (LocalPlayerSubtitleVerticalPositionSupported.current) SubtitleValueControl("Horizontal margin (dp)", style.appearance.horizontalMarginDp, 0..96, 2) {
            onStyleChanged(style.copy(appearance = style.appearance.copy(horizontalMarginDp = it)))
        }
        if (LocalPlayerSubtitleVerticalPositionSupported.current && LocalPlayerSubtitleTextLayoutSupported.current) {
            SubtitleValueControl("Line spacing (dp, supported text renderers)", style.appearance.lineSpacingDp, 0..24, 1) {
                onStyleChanged(style.copy(appearance = style.appearance.copy(lineSpacingDp = it)))
            }
            var alignmentMenu by remember { mutableStateOf(false) }
            val choices = listOf(-1 to "Authored", 0 to "Left", 1 to "Centre", 2 to "Right")
            Box {
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable { alignmentMenu = true },
                    verticalAlignment = Alignment.CenterVertically) {
                    Text("Text alignment", Modifier.weight(1f), color = MaterialTheme.nuvio.colors.textPrimary)
                    Text(choices.firstOrNull { it.first == style.appearance.textAlignment }?.second ?: "Authored",
                        color = MaterialTheme.nuvio.colors.textMuted)
                    Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = MaterialTheme.nuvio.colors.textMuted)
                }
                DropdownMenu(expanded = alignmentMenu, onDismissRequest = { alignmentMenu = false }) {
                    choices.forEach { (value, label) ->
                        DropdownMenuItem(text = { Text(label) }, onClick = {
                            alignmentMenu = false
                            onStyleChanged(style.copy(appearance = style.appearance.copy(textAlignment = value)))
                        }, trailingIcon = { if (value == style.appearance.textAlignment) Icon(Icons.Rounded.Check, "Selected") })
                    }
                }
            }
        }
        if (LocalPlayerSubtitleVerticalPositionSupported.current) {
            SubtitleToggleControl("Override vertical position", style.appearance.verticalPosition >= 0) {
            onStyleChanged(style.copy(appearance = style.appearance.copy(verticalPosition = if (it) 100 else -1)))
        }
        if (style.appearance.verticalPosition >= 0) {
            SubtitleValueControl("Vertical position · 0 top / 100 bottom", style.appearance.verticalPosition, 0..100, 5) {
                onStyleChanged(style.copy(appearance = style.appearance.copy(verticalPosition = it)))
            }
        }
        }

    }
    if (showFonts && !vlc) {
        SubtitleFontPicker(
            selectedId = style.appearance.fontId,
            onSelect = { onStyleChanged(style.copy(appearance = style.appearance.copy(fontId = it))) },
            onDismiss = { showFonts = false },
        )
    }
}

@Composable
private fun SubtitleValueControl(
    title: String,
    value: Int,
    range: IntRange,
    step: Int,
    display: String = value.toString(),
    enabled: Boolean = true,
    onValueChanged: (Int) -> Unit,
) {
    val tokens = MaterialTheme.nuvio
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(0.dp)) {
        var draft by remember(value, range) { mutableStateOf(value.toFloat().coerceIn(range.first.toFloat(), range.last.toFloat())) }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(title, modifier = Modifier.weight(1f), color = MaterialTheme.nuvio.colors.textPrimary,
                style = MaterialTheme.typography.bodyMedium)
            Text(if (draft.roundToInt() == value) display else if (display.endsWith("%")) "${draft.roundToInt()}%" else draft.roundToInt().toString(),
                color = tokens.colors.textMuted, style = MaterialTheme.typography.labelLarge)
        }
        Slider(value = draft, onValueChange = { draft = it }, enabled = enabled,
            valueRange = range.first.toFloat()..range.last.toFloat(),
            onValueChangeFinished = {
                val snapped = (range.first + ((draft - range.first) / step).roundToInt() * step).coerceIn(range)
                draft = snapped.toFloat()
                onValueChanged(snapped)
            },
            colors = SliderDefaults.colors(thumbColor = tokens.colors.accent,
                activeTrackColor = tokens.colors.accent, inactiveTrackColor = tokens.colors.borderDefault))
    }
}

@Composable
private fun SubtitleToggleControl(title: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    val tokens = MaterialTheme.nuvio
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
        .toggleable(value = checked, role = Role.Switch, onValueChange = onCheckedChange),
        verticalAlignment = Alignment.CenterVertically) {
        Text(title, modifier = Modifier.weight(1f).padding(end = 12.dp),
            color = MaterialTheme.nuvio.colors.textPrimary, style = MaterialTheme.typography.bodyMedium)
        Switch(checked = checked, onCheckedChange = null,
            colors = SwitchDefaults.colors(checkedTrackColor = tokens.colors.accent,
                checkedThumbColor = tokens.colors.onAccent))
    }
}

@Composable
private fun SubtitleColorControl(title: String, color: Color, onColorSelected: (Color) -> Unit) {
    SubtitleStyleSection(title) {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            SubtitleColorSwatches.forEach { swatch ->
                val selected = swatch.copy(alpha = 1f) == color.copy(alpha = 1f)
                Box(
                    Modifier.size(48.dp)
                        .semantics { contentDescription = "$title ${swatch.toStorageHexString()}" }
                        .selectable(selected, role = Role.RadioButton, onClick = { onColorSelected(swatch) }),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(Modifier.size(30.dp).clip(CircleShape).background(swatch)
                        .border(if (selected) 3.dp else 1.dp, MaterialTheme.nuvio.colors.textPrimary.copy(alpha = if (selected) 1f else .35f), CircleShape))
                }
            }
        }
    }
}

@Composable
private fun AppearanceGroupLabel(title: String, divider: Boolean = false) {
    if (divider) HorizontalDivider(color = MaterialTheme.nuvio.colors.borderSubtle)
    Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.nuvio.colors.textPrimary,
        modifier = Modifier.padding(top = 8.dp, bottom = 2.dp))
}
