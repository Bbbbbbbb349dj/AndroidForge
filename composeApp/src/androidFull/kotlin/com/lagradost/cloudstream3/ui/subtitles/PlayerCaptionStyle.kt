package com.lagradost.cloudstream3.ui.subtitles

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.text.Layout
import android.text.Spannable
import android.text.SpannableString
import android.text.style.StyleSpan
import android.util.TypedValue
import androidx.annotation.FontRes
import androidx.annotation.OptIn
import androidx.annotation.Px
import androidx.core.content.res.ResourcesCompat
import androidx.media3.common.text.Cue
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.SubtitleView
import com.fasterxml.jackson.annotation.JsonProperty
import com.lagradost.cloudstream3.ui.player.CustomDecoder.Companion.setSubtitleAlignment
import com.lagradost.cloudstream3.ui.player.OutlineSpan
import com.lagradost.cloudstream3.ui.player.RoundedBackgroundColorSpan
import com.nuvio.app.features.player.cloudstream.toPx
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.io.File

@Serializable
data class SaveCaptionStyle(
    @JsonProperty("foregroundColor") @SerialName("foregroundColor") var foregroundColor: Int,
    @JsonProperty("backgroundColor") @SerialName("backgroundColor") var backgroundColor: Int,
    @JsonProperty("windowColor") @SerialName("windowColor") var windowColor: Int,
    @OptIn(UnstableApi::class)
    @JsonProperty("edgeType") @SerialName("edgeType") var edgeType: @CaptionStyleCompat.EdgeType Int,
    @JsonProperty("edgeColor") @SerialName("edgeColor") var edgeColor: Int,
    @FontRes @JsonProperty("typeface") @SerialName("typeface") var typeface: Int?,
    @JsonProperty("typefaceFilePath") @SerialName("typefaceFilePath") var typefaceFilePath: String?,
    @JsonProperty("elevation") @SerialName("elevation") var elevation: Int, // in dp
    @JsonProperty("fixedTextSize") @SerialName("fixedTextSize") var fixedTextSize: Float?, // in sp
    @Px @JsonProperty("edgeSize") @SerialName("edgeSize") var edgeSize: Float? = null,
    @JsonProperty("removeCaptions") @SerialName("removeCaptions") var removeCaptions: Boolean = false,
    @JsonProperty("removeBloat") @SerialName("removeBloat") var removeBloat: Boolean = true,
    /** Apply caps lock to the text */
    @JsonProperty("upperCase") @SerialName("upperCase") var upperCase: Boolean = false,
    /** Apply bold to the text */
    @JsonProperty("bold") @SerialName("bold") var bold: Boolean = false,
    /** Apply italic to the text */
    @JsonProperty("italic") @SerialName("italic") var italic: Boolean = false,
    /** in px, background radius, aka how round the background (backgroundColor) on each row is */
    @JsonProperty("backgroundRadius") @SerialName("backgroundRadius") var backgroundRadius: Float? = null,
    /** The SSA_ALIGNMENT */
    @JsonProperty("alignment") @SerialName("alignment") var alignment: Int? = null,
)


/** Rendering portion of CloudStream's subtitle preferences; settings UI is hosted by Nuvio. */
@OptIn(UnstableApi::class)
class SubtitlesFragment {
    companion object {
        private val captionRegex = Regex("""(-\s?|)[\[({][\S\s]*?[])}]\s*""")

        fun setSubtitleViewStyle(
            view: SubtitleView?,
            data: SaveCaptionStyle,
            applyElevation: Boolean
        ) {
            if (view == null) return
            val ctx = view.context ?: return
            val style = ctx.fromSaveToStyle(data)
            view.setStyle(style)

            if (applyElevation) {
                view.setPadding(
                    view.paddingLeft, data.elevation.toPx, view.paddingRight, view.paddingBottom
                )
            }

            // we default to 25sp, this is needed as RoundedBackgroundColorSpan breaks on override sizes
            val size = data.fixedTextSize ?: 25.0f
            view.setFixedTextSize(TypedValue.COMPLEX_UNIT_SP, size)
            view.setBottomPaddingFraction(0.0f)
            /*if (size != null) {
                view.setFixedTextSize(TypedValue.COMPLEX_UNIT_SP, size)
            } else {
                view.setUserDefaultTextSize()
            }*/
        }

        fun Cue.Builder.applyStyle(style: SaveCaptionStyle): Cue.Builder {
            val edgeSize = style.edgeSize

            /*
            This is old code for only applying on non null

            val fixedFontSize = style.fixedTextSize
            val absoluteFontSize =
                fixedFontSize?.let { getPixels(TypedValue.COMPLEX_UNIT_SP, it).toFloat() }

            // 1. apply override size
            if (absoluteFontSize != null) {
                setTextSize(absoluteFontSize, Cue.TEXT_SIZE_TYPE_ABSOLUTE)
            }*/

            // 1. remove any subtitle size set by the subtitle file (like ass)
            // instead we use the inherit size of the subtitle view
            setTextSize(Cue.DIMEN_UNSET, Cue.TYPE_UNSET)

            // 2. apply edge
            text?.let { text ->
                val customSpan = SpannableString.valueOf(text)
                if (edgeSize != null) {
                    customSpan.setSpan(
                        OutlineSpan(edgeSize), 0, customSpan.length,
                        Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
                    )
                }
                setText(customSpan)
            }

            // 3. apply bold + italic
            text?.let { text ->
                val customSpan = SpannableString.valueOf(text)

                val typeface = when (style.bold to style.italic) {
                    (true to true) -> Typeface.BOLD_ITALIC
                    (true to false) -> Typeface.BOLD
                    (false to true) -> Typeface.ITALIC
                    (false to false) -> Typeface.NORMAL
                    else -> {
                        Typeface.NORMAL
                    }
                }
                if (typeface != Typeface.NORMAL) {
                    val styleSpan = StyleSpan(typeface)
                    customSpan.setSpan(
                        styleSpan, 0, customSpan.length,
                        Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
                    )
                }
                setText(customSpan)
            }

            // 4. apply radius
            text?.let { text ->
                val customSpan = SpannableString.valueOf(text)
                val radius = style.backgroundRadius

                if (radius != null && style.backgroundColor != Color.TRANSPARENT) {
                    val styleSpan = RoundedBackgroundColorSpan(
                        style.backgroundColor,
                        this.textAlignment ?: Layout.Alignment.ALIGN_CENTER,
                        2.0F + radius * 0.5f,
                        radius
                    )
                    customSpan.setSpan(
                        styleSpan, 0, customSpan.length,
                        Spannable.SPAN_EXCLUSIVE_EXCLUSIVE
                    )
                }
                setText(customSpan)
            }

            // 5. remove captions
            text?.let { text ->
                if (style.removeCaptions) {
                    setText(text.replace(captionRegex, ""))
                }
            }

            // 6. set alignment
            return this.setSubtitleAlignment(style.alignment)
        }

        private fun Context.fromSaveToStyle(data: SaveCaptionStyle): CaptionStyleCompat {
            return CaptionStyleCompat(
                data.foregroundColor,
                // we actually override with a custom span when backgroundRadius != null
                if (data.backgroundRadius == null) data.backgroundColor else Color.TRANSPARENT,
                data.windowColor,
                data.edgeType,
                data.edgeColor,
                data.typefaceFilePath?.let {
                    try {
                        // RuntimeException: Font asset not found
                        Typeface.createFromFile(File(it))
                    } catch (e: Exception) {
                        null
                    }
                } ?: data.typeface?.let {
                    ResourcesCompat.getFont(
                        this,
                        it
                    )
                }
                ?: Typeface.SANS_SERIF
            )
        }


        private var current = SaveCaptionStyle(Color.WHITE, Color.TRANSPARENT, Color.TRANSPARENT,
            CaptionStyleCompat.EDGE_TYPE_OUTLINE, Color.BLACK, null, null, 20, null)
        fun getCurrentSavedStyle(): SaveCaptionStyle = current
        fun setCurrentStyle(style: SaveCaptionStyle) { current = style }
    }
}
