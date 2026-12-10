package com.nuvio.app.features.player

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontWeight
import kotlin.test.Test
import kotlin.test.assertEquals

class SubtitleLayoutRegressionTest {
    private val top = StyledSubtitleBlock(AnnotatedString("Top"), SubtitleVerticalPosition.TOP)
    private val bottom = StyledSubtitleBlock(AnnotatedString("Bottom"))

    @Test fun authoredAnchorsStaySeparateWithoutAnOverride() {
        val cues = StyledSubtitleCues(listOf(top, bottom)).withLayoutOverrides(SubtitleAppearance())
        assertEquals(listOf(top, bottom), cues.blocks)
    }

    @Test fun verticalOverrideMeasuresFormerlySeparateBlocksTogether() {
        val cues = StyledSubtitleCues(listOf(top, bottom)).withLayoutOverrides(SubtitleAppearance(verticalPosition = 85))
        assertEquals(1, cues.blocks.size)
        assertEquals("Top\nBottom", cues.blocks.single().text.text)
        // Bottom anchoring now subtracts the combined block, not each overlapping block.
        assertEquals(780f, subtitleBlockTop(20f, 900f, 120f, 1f))
    }

    @Test fun horizontalOverrideMergesCollidingAnchorsButKeepsVerticalGroups() {
        val left = bottom.copy(text = AnnotatedString("Left"), horizontal = SubtitleHorizontalPosition.START)
        val right = bottom.copy(text = AnnotatedString("Right"), horizontal = SubtitleHorizontalPosition.END)
        val cues = StyledSubtitleCues(listOf(top, left, right))
            .withLayoutOverrides(SubtitleAppearance(textAlignment = 1))
        assertEquals(2, cues.blocks.size)
        assertEquals("Left\nRight", cues.blocks.last().text.text)
        assertEquals(SubtitleVerticalPosition.TOP, cues.blocks.first().vertical)
    }

    @Test fun mergingPreservesSpansAndNewlineOffsets() {
        val bold = bottom.copy(text = AnnotatedString("Bold", listOf(
            AnnotatedString.Range(SpanStyle(fontWeight = FontWeight.Bold), 0, 4),
        )))
        val block = StyledSubtitleCues(listOf(top, bold))
            .withLayoutOverrides(SubtitleAppearance(verticalPosition = 100)).blocks.single()
        assertEquals("Top\nBold", block.text.text)
        assertEquals(4, block.text.spanStyles.single().start)
        assertEquals(8, block.text.spanStyles.single().end)
        assertEquals(FontWeight.Bold, block.text.spanStyles.single().item.fontWeight)
    }

    @Test fun multilineGrowsUpAndOversizeDoesNotEscapeSafeTop() {
        assertEquals(850f, subtitleBlockTop(20f, 900f, 50f, 1f))
        assertEquals(750f, subtitleBlockTop(20f, 900f, 150f, 1f))
        assertEquals(20f, subtitleBlockTop(20f, 900f, 1200f, 1f))
    }
}
