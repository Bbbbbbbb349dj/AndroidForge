package com.nuvio.app.features.player

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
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
import androidx.compose.runtime.collectAsState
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

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
internal fun SubtitleAppearanceControls(
    style: SubtitleStyleState,
    spacing: Dp,
    supportsAssStyleCustomization: Boolean = false,
    compactSections: Boolean = false,
    selectedSection: String? = null,
    onStyleChanged: (SubtitleStyleState) -> Unit,
) {
    var showFonts by remember { mutableStateOf(false) }
    val nativeVlc = LocalPlayerSubtitleEngine.current.equals("VLC", ignoreCase = true)
    val liveVlc = LocalLiveExternalSubtitleStyling.current
    val vlc = nativeVlc && !liveVlc
    val layoutSupported = LocalPlayerSubtitleVerticalPositionSupported.current
    var localSection by remember { mutableStateOf("Font") }
    val section = selectedSection ?: localSection
    val textSupported = layoutSupported || vlc
    val advancedText = layoutSupported && LocalPlayerSubtitleTextLayoutSupported.current && !vlc
    val sections = if (textSupported) listOf("Font", "Edge", "Background", "Layout", "Language") else listOf("Layout", "Language")
    fun visible(name: String) = !compactSections || section == name || (!textSupported && name == "Layout")
    Column(verticalArrangement = Arrangement.spacedBy(if (compactSections) 4.dp else spacing.coerceAtMost(12.dp))) {
        if (visible("Font") && textSupported) {
            androidx.compose.material3.TextButton(onClick = {
                val base = style.resetAppearance()
                onStyleChanged(base.copy(appearance = base.appearance.copy(fontId="sans", textAlignment=1,
                    textRenderer=if (nativeVlc) "Auto" else "Enhanced")))
            }) { Text("Cinematic preset") }
            if (advancedText && !nativeVlc && LocalPlayerSubtitleEngine.current.lowercase() !in listOf("mpv","libmpv")) {
                SubtitleAppearanceChoice("Text renderer",style.appearance.textRenderer,listOf("Auto","Enhanced","Native","Original")) { mode ->
                    onStyleChanged(style.copy(appearance=style.appearance.copy(textRenderer=mode,
                        customizeAss=if(mode=="Original") false else style.appearance.customizeAss)))
                }
            }
        }
        if (compactSections && selectedSection == null) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            sections.forEach { name ->
                Text(name, modifier = Modifier.clip(RoundedCornerShape(6.dp)).clickable { localSection = name }
                    .padding(horizontal = 4.dp, vertical = 10.dp),
                    color = com.nuvio.app.core.ui.neutralAndroidTextColor(if (section == name || sections.size == 1) MaterialTheme.nuvio.colors.accent else MaterialTheme.nuvio.colors.textMuted),
                    style = MaterialTheme.typography.labelSmall)
            }
        }
        if (!compactSections && vlc) Text("VLC · Tap Apply to playback to reload the current video with the new style. ASS and image subtitles may keep authored styles.",
            color = MaterialTheme.nuvio.colors.textMuted, style = MaterialTheme.typography.bodySmall)
        else if (!compactSections) Text("Styles apply to text subtitles. Authored ASS and image subtitles may retain their original appearance.",
            color = MaterialTheme.nuvio.colors.textMuted, style = MaterialTheme.typography.bodySmall)
        if (layoutSupported || vlc) {
        if (visible("Font")) {
        if (!compactSections) AppearanceGroupLabel("Text")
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
                    style = MaterialTheme.typography.bodyMedium, maxLines = Int.MAX_VALUE, overflow = TextOverflow.Clip)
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
            onStyleChanged(style.copy(textColor = it))
        }
        if (advancedText) {
            SubtitleToggleControl("Italic", style.appearance.italic) {
                onStyleChanged(style.copy(appearance = style.appearance.copy(italic = it)))
            }
            SubtitleToggleControl("Uppercase", style.appearance.uppercase) {
                onStyleChanged(style.copy(appearance = style.appearance.copy(uppercase = it)))
            }
        }
        val textOpacity = (style.textColor.alpha * 100).roundToInt()
        SubtitleValueControl(stringResource(Res.string.compose_player_text_opacity), textOpacity, 0..100, 5, "$textOpacity%") {
            onStyleChanged(style.copy(textColor = style.textColor.copy(alpha = it / 100f)))
        }
        }
        if (visible("Background")) {
        if (!compactSections) AppearanceGroupLabel("Background", divider = true)
        SubtitleColorControl(stringResource(Res.string.settings_playback_subtitle_background_color), style.backgroundColor) {
            onStyleChanged(style.copy(backgroundColor = it))
        }
        if (advancedText) SubtitleColorControl("Window color", subtitleColorFromStorage(style.appearance.windowColorHex) ?: Color.Transparent) {
            onStyleChanged(style.copy(appearance = style.appearance.copy(windowColorHex = it.toStorageHexString())))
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
        }
        if (visible("Edge")) {
        if (!compactSections) AppearanceGroupLabel("Outline and shadow", divider = true)
        val edgeModes = if (advancedText) listOf("None", "Outline", "Shadow", "Raised", "Depressed", "Outline + shadow")
            else listOf("None", "Outline", "Shadow", "Outline + shadow")
        val selectedEdge = when {
            advancedText && style.appearance.relief == "raised" -> "Raised"
            advancedText && style.appearance.relief == "depressed" -> "Depressed"
            style.outlineEnabled && style.appearance.shadowEnabled -> "Outline + shadow"
            style.outlineEnabled -> "Outline"
            style.appearance.shadowEnabled -> "Shadow"
            else -> "None"
        }
        SubtitleAppearanceChoice("Edge type", selectedEdge, edgeModes) { edge ->
            onStyleChanged(style.copy(outlineEnabled = edge == "Outline" || edge == "Outline + shadow",
                appearance = style.appearance.copy(shadowEnabled = edge == "Shadow" || edge == "Outline + shadow",
                    relief = if (edge == "Raised" || edge == "Depressed") edge.lowercase() else "none")))
        }
        if (advancedText && style.appearance.relief != "none") SubtitleColorControl("Edge color", style.outlineColor) {
            onStyleChanged(style.copy(outlineColor = it))
        }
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
            if (advancedText && style.usesStyledOverlay) {
                SubtitleColorControl("Shadow color",subtitleColorFromStorage(style.appearance.shadowColorHex) ?: Color.Black) {
                    onStyleChanged(style.copy(appearance=style.appearance.copy(shadowColorHex=it.toStorageHexString())))
                }
                SubtitleValueControl("Shadow offset",style.appearance.shadowOffsetDp,0..6,1) {
                    onStyleChanged(style.copy(appearance=style.appearance.copy(shadowOffsetDp=it)))
                }
            }
            if (!vlc) SubtitleValueControl(stringResource(Res.string.subtitle_shadow_size), style.appearance.shadowSize, 1..8, 1) {
                onStyleChanged(style.copy(appearance = style.appearance.copy(shadowSize = it)))
            }
        }
        }
        }
        if (visible("Layout")) {
        if (!compactSections) AppearanceGroupLabel("Position", divider = true)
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
            if (LocalPlayerSubtitleTextLayoutSupported.current) {
                var positionMenu by remember { mutableStateOf(false) }
                val currentV = style.appearance.verticalPosition
                val currentH = style.appearance.textAlignment
                val positionLabel = if (currentV == -1 || currentH == -1) "Authored / custom"
                    else listOf("Top", "Middle", "Bottom")[if (currentV < 25) 0 else if (currentV < 75) 1 else 2] +
                        " " + listOf("left", "centre", "right")[currentH.coerceIn(0, 2)]
                Box {
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable { positionMenu = true },
                        verticalAlignment = Alignment.CenterVertically) {
                        Text("Subtitle position", Modifier.weight(1f), color = MaterialTheme.nuvio.colors.textPrimary)
                        Text(positionLabel, color = MaterialTheme.nuvio.colors.textMuted)
                        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null)
                    }
                    DropdownMenu(expanded = positionMenu, onDismissRequest = { positionMenu = false }) {
                        DropdownMenuItem(text = { Text("Auto / authored") }, onClick = {
                            positionMenu = false
                            onStyleChanged(style.copy(appearance = style.appearance.copy(verticalPosition = -1, textAlignment = -1)))
                        })
                        listOf(0 to "Top", 50 to "Middle", 100 to "Bottom").forEach { (v, label) ->
                            listOf(0 to "left", 1 to "centre", 2 to "right").forEach { (h, side) ->
                                DropdownMenuItem(text = { Text("$label $side") }, onClick = {
                                    positionMenu = false
                                    onStyleChanged(style.copy(appearance = style.appearance.copy(verticalPosition = v, textAlignment = h)))
                                }, trailingIcon = { if (currentV == v && currentH == h) Icon(Icons.Rounded.Check, "Selected") })
                            }
                        }
                    }
                }
            }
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
        if (visible("Language")) {
            if (!compactSections) AppearanceGroupLabel("Language and cleanup", divider = true)
            val prefs by PlayerSettingsRepository.uiState.collectAsState()
            val languages = linkedMapOf("none" to "None", "en" to "English", "hi" to "Hindi", "gu" to "Gujarati",
                "ja" to "Japanese", "es" to "Spanish", "fr" to "French", "de" to "German", "ko" to "Korean", "zh" to "Chinese", "ar" to "Arabic")
            val preferred = prefs.preferredSubtitleLanguage
            SubtitleAppearanceChoice("Auto-select language", languages[preferred] ?: preferred, languages.values.toList()) { label ->
                languages.entries.firstOrNull { it.value == label }?.let { PlayerSettingsRepository.setPreferredSubtitleLanguage(it.key) }
            }
            val downloadLanguages = linkedMapOf("best" to "One per language", "all" to "All available") + languages.filterKeys { it != "none" }
            SubtitleAppearanceChoice("Download language", downloadLanguages[style.appearance.downloadLanguage] ?: style.appearance.downloadLanguage, downloadLanguages.values.toList()) { label ->
                downloadLanguages.entries.firstOrNull { it.value == label }?.let { choice ->
                    onStyleChanged(style.copy(appearance = style.appearance.copy(downloadLanguage = choice.key)))
                }
            }
            SubtitleToggleControl("Filter by preferred language", style.showOnlyPreferredLanguages) { onStyleChanged(style.copy(showOnlyPreferredLanguages = it)) }
            if (!vlc) SubtitleToggleControl("Remove closed captions", style.stripSdh) { onStyleChanged(style.copy(stripSdh = it)) }
            if (advancedText) SubtitleToggleControl("Remove subtitle ads", style.appearance.removeSubtitleAds) {
                onStyleChanged(style.copy(appearance = style.appearance.copy(removeSubtitleAds = it)))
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

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun SubtitleColorControl(title: String, color: Color, onColorSelected: (Color) -> Unit) {
    var open by remember { mutableStateOf(false) }
    var draft by remember(color, open) { mutableStateOf(color) }
    Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).clickable { open = true },
        verticalAlignment = Alignment.CenterVertically) {
        Text(title, Modifier.weight(1f), color = MaterialTheme.nuvio.colors.textPrimary, style = MaterialTheme.typography.bodyMedium)
        Box(Modifier.size(28.dp).clip(CircleShape).background(color)
            .border(1.dp, MaterialTheme.nuvio.colors.textMuted, CircleShape))
    }
    if (open) AlertDialog(
        onDismissRequest = { open = false },
        title = { Text(title) },
        text = {
            Column(Modifier.heightIn(max = 300.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(Modifier.fillMaxWidth().heightIn(min = 26.dp).clip(RoundedCornerShape(6.dp)).background(draft))
                Text("Colors", style = MaterialTheme.typography.labelMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    (SubtitleColorSwatches.toList() + listOf(Color.White, Color.Black, Color.Red, Color.Yellow, Color.Green, Color.Cyan, Color.Blue, Color.Magenta)).distinct().forEach { swatch ->
                        val selected = swatch.copy(alpha = 1f) == draft.copy(alpha = 1f)
                        Box(Modifier.size(34.dp).clip(CircleShape).background(swatch)
                            .border(if (selected) 3.dp else 1.dp, MaterialTheme.nuvio.colors.textMuted, CircleShape)
                            .semantics { contentDescription = "$title ${swatch.toStorageHexString()}" }
                            .selectable(selected, role = Role.RadioButton, onClick = { draft = swatch.copy(alpha = draft.alpha) }))
                    }
                }
                Text("Luminance", style = MaterialTheme.typography.labelMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(0f, .2f, .4f, .6f, .8f, 1f).forEach { v ->
                        val swatch = Color(v, v, v, draft.alpha)
                        Box(Modifier.size(30.dp).clip(CircleShape).background(swatch)
                            .border(1.dp, MaterialTheme.nuvio.colors.textMuted, CircleShape)
                            .clickable { draft = swatch })
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Opacity", Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
                    Text("${(draft.alpha * 100).roundToInt()}%")
                }
                Slider(value = draft.alpha, onValueChange = { draft = draft.copy(alpha = it) })
                Text("Custom RGB", style = MaterialTheme.typography.labelMedium)
                listOf("Red" to draft.red, "Green" to draft.green, "Blue" to draft.blue).forEachIndexed { i, (label, v) ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(label, Modifier.widthIn(min = 44.dp), style = MaterialTheme.typography.labelSmall)
                        Slider(value = v, modifier = Modifier.weight(1f), onValueChange = { next ->
                            draft = when (i) {
                                0 -> draft.copy(red = next)
                                1 -> draft.copy(green = next)
                                else -> draft.copy(blue = next)
                            }
                        })
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onColorSelected(draft); open = false }) { Text("OK") } },
        dismissButton = { TextButton(onClick = { open = false }) { Text("Cancel") } },
    )
}

@Composable
private fun AppearanceGroupLabel(title: String, divider: Boolean = false) {
    if (divider) HorizontalDivider(color = MaterialTheme.nuvio.colors.borderSubtle)
    Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.nuvio.colors.textPrimary,
        modifier = Modifier.padding(top = 8.dp, bottom = 2.dp))
}

@Composable
private fun SubtitleAppearanceChoice(title: String, value: String, choices: List<String>, onSelect: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable { expanded = true },
            verticalAlignment = Alignment.CenterVertically) {
            Text(title, Modifier.weight(1f), color = MaterialTheme.nuvio.colors.textPrimary)
            Text(value, color = MaterialTheme.nuvio.colors.textMuted, maxLines = 1)
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null)
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            choices.forEach { item ->
                DropdownMenuItem(text = { Text(item) }, onClick = { expanded = false; onSelect(item) },
                    trailingIcon = { if (value == item) Icon(Icons.Rounded.Check, "Selected") })
            }
        }
    }
}
