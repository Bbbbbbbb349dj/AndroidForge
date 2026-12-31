package com.nuvio.app.features.player

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Brightness6
import androidx.compose.material.icons.rounded.FastForward
import androidx.compose.material.icons.rounded.FastRewind
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.nuvio.app.core.ui.nuvioTypeScale
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.compose_player_episode_code_full
import nuvio.composeapp.generated.resources.compose_player_go_back
import nuvio.composeapp.generated.resources.compose_player_playback_error
import kotlinx.coroutines.flow.first
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.math.max
import com.nuvio.app.core.ui.glass.ambientLiquidGlass
import com.nuvio.app.core.i18n.localizedEpisodeTitle

internal enum class GestureFeedbackIcon {
    Speed,
    Brightness,
    Volume,
    VolumeMuted,
    SeekForward,
    SeekBackward,
}

internal data class GestureFeedbackState(
    val message: String? = null,
    val messageRes: StringResource? = null,
    val messageArgs: List<Any> = emptyList(),
    val icon: GestureFeedbackIcon = GestureFeedbackIcon.Speed,
    val isDanger: Boolean = false,
    val secondaryMessage: String? = null,
    val secondaryMessageRes: StringResource? = null,
    val secondaryMessageArgs: List<Any> = emptyList(),
    val secondaryMessageColor: Color? = null,
    val level: Float? = null,
)


@Composable
internal fun GestureFeedbackPill(
    feedback: GestureFeedbackState,
    modifier: Modifier = Modifier,
) {
    // Legacy pill had no boosted-volume colour: volume above 100% showed
    // white like normal volume, while the default side bar showed red.
    // Match the default bar: boosted volume is red in both players.
    val isBoostedVolume = (feedback.icon == GestureFeedbackIcon.Volume) &&
        (feedback.level ?: 0f) > 1.001f
    val backgroundColor = if (feedback.isDanger) {
        Color(0xFF5D1F1F).copy(alpha = 0.88f)
    } else {
        Color.Black.copy(alpha = 0.75f)
    }
    val iconBackgroundColor = if (feedback.isDanger) {
        Color(0xFFFF8A80).copy(alpha = 0.22f)
    } else if (isBoostedVolume) {
        Color(0xFFFF5252).copy(alpha = 0.22f)
    } else {
        Color.White.copy(alpha = 0.15f)
    }
    val icon = when (feedback.icon) {
        GestureFeedbackIcon.Speed -> Icons.Rounded.Speed
        GestureFeedbackIcon.Brightness -> Icons.Rounded.Brightness6
        GestureFeedbackIcon.Volume -> Icons.AutoMirrored.Rounded.VolumeUp
        GestureFeedbackIcon.VolumeMuted -> Icons.AutoMirrored.Rounded.VolumeOff
        GestureFeedbackIcon.SeekForward -> Icons.Rounded.FastForward
        GestureFeedbackIcon.SeekBackward -> Icons.Rounded.FastRewind
    }
    val iconTint = if (feedback.isDanger) Color(0xFFFFC1C1) else if (isBoostedVolume) Color(0xFFFF5252) else Color.White
    val messageText = feedback.messageRes?.let { resource ->
        stringResource(resource, *feedback.messageArgs.toTypedArray())
    } ?: feedback.message.orEmpty()
    val secondaryMessageText = feedback.secondaryMessageRes?.let { resource ->
        stringResource(resource, *feedback.secondaryMessageArgs.toTypedArray())
    } ?: feedback.secondaryMessage

    Row(
        modifier = modifier
            .clip(RoundedCornerShape(24.dp))
            .ambientLiquidGlass(
                shape = RoundedCornerShape(24.dp),
                tint = backgroundColor.copy(alpha = backgroundColor.alpha * 0.7f),
                fallback = backgroundColor,
                blurRadius = 16.dp,
                refractionHeight = 10.dp,
                refractionAmount = 14.dp,
            )
            .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(28.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(iconBackgroundColor),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(16.dp),
            )
        }
        Text(
            text = messageText,
            style = MaterialTheme.nuvioTypeScale.bodyLg.copy(fontWeight = if (isBoostedVolume) FontWeight.Bold else FontWeight.SemiBold),
            color = if (isBoostedVolume) Color(0xFFFF5252) else Color.White,
        )
        secondaryMessageText?.let { secondaryMessage ->
            Text(
                text = secondaryMessage,
                style = MaterialTheme.nuvioTypeScale.bodyMd.copy(fontWeight = FontWeight.SemiBold),
                color = feedback.secondaryMessageColor ?: Color.White.copy(alpha = 0.92f),
            )
        }
    }
}

data class TitleIntro(val cinematic:Boolean=false, val logo:Boolean=false, val long:Boolean=false) {
    fun encode() = listOf(cinematic,logo,long).joinToString(",")
    companion object {
        fun decode(raw:String?):TitleIntro {
            val bits = raw.orEmpty().split(",")
            return TitleIntro(bits.getOrNull(0)=="true",bits.getOrNull(1)=="true",bits.getOrNull(2)=="true")
        }
    }
}

@Composable
internal fun PlayerTitleIntroduction(identity:String, settings:TitleIntro, enabled:Boolean,
    playing:Boolean, unobstructed:Boolean, title:String, logo:String?, season:Int?, episode:Int?,
    episodeTitle:String?, year:String?, safe:Dp) {
    var consumed by androidx.compose.runtime.saveable.rememberSaveable(identity) { mutableStateOf(false) }
    var showing by remember(identity) { mutableStateOf(false) }
    val available by androidx.compose.runtime.rememberUpdatedState(playing && unobstructed)
    val duration by androidx.compose.runtime.rememberUpdatedState(if(settings.long) 6400L else 3800L)
    androidx.compose.runtime.LaunchedEffect(identity,enabled) {
        if (consumed || !enabled) { consumed=true; return@LaunchedEffect }
        val ready = kotlinx.coroutines.withTimeoutOrNull(15000L) {
            androidx.compose.runtime.snapshotFlow { available }.first { it }
        }
        consumed=true
        if(ready==null) return@LaunchedEffect
        showing=true
        com.nuvio.app.core.diagnostics.Observability.event("player","title-intro-start")
        try {
            kotlinx.coroutines.withTimeoutOrNull(duration) {
                androidx.compose.runtime.snapshotFlow { available }.first { !it }
            }
        } finally {
            showing=false
            com.nuvio.app.core.diagnostics.Observability.event("player","title-intro-end")
        }
    }
    androidx.compose.animation.AnimatedVisibility(visible=showing && enabled && unobstructed,
        enter=androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(400)),
        exit=androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(600))) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val compact=maxHeight < 400.dp
            val art=logo?.takeIf { settings.logo && it.isNotBlank() }
            var loaded by remember(art) { mutableStateOf(false) }
            val sub = if (season!=null && episode!=null) {
                val code = if(settings.cinematic) "S$season · E$episode" else "S$season E$episode"
                listOfNotNull(code,episodeTitle?.takeIf { it.isNotBlank() }).joinToString(if(settings.cinematic) " — " else " · ")
            } else Regex("(19|20)[0-9]{2}").find(year.orEmpty())?.value.orEmpty()
            Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Brush.linearGradient(
                colors=listOf(Color.Black.copy(alpha=.64f),Color.Transparent),
                start=androidx.compose.ui.geometry.Offset.Zero,
                end=androidx.compose.ui.geometry.Offset(constraints.maxWidth*.32f,constraints.maxHeight*.54f))))
            Column(Modifier.padding(start=safe+22.dp,top=if(compact) 28.dp else 56.dp)
                .fillMaxWidth(.65f),verticalArrangement=Arrangement.spacedBy(4.dp)) {
                if(settings.cinematic) Text("NOW PLAYING",color=Color.White.copy(alpha=.8f),fontSize=10.sp,letterSpacing=2.sp)
                Box {
                    if(!loaded) Text(title,color=Color.White,fontWeight=FontWeight.SemiBold,fontSize=if(compact) 20.sp else 24.sp,
                        lineHeight=28.sp,maxLines=2,overflow=TextOverflow.Ellipsis)
                    if(art!=null) AsyncImage(art,title,Modifier.widthIn(max=196.dp).height(if(compact) 40.dp else 54.dp),
                        alignment=Alignment.CenterStart,contentScale=ContentScale.Fit,onSuccess={loaded=true},onError={loaded=false})
                }
                if(sub.isNotEmpty()) Text(sub,color=Color.White.copy(alpha=.84f),fontSize=14.sp,maxLines=2,overflow=TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
internal fun ErrorModal(
    message: String,
    onDismiss: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.9f)),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(
                text = stringResource(Res.string.compose_player_playback_error),
                style = MaterialTheme.nuvioTypeScale.displaySm.copy(fontWeight = FontWeight.Bold),
                color = Color.White,
                textAlign = TextAlign.Center,
            )
            Text(
                text = message,
                style = MaterialTheme.nuvioTypeScale.bodyLg.copy(lineHeight = 24.sp),
                color = Color.White.copy(alpha = 0.72f),
                textAlign = TextAlign.Center,
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
            )
            Surface(
                modifier = Modifier
                    .padding(top = 4.dp)
                    .widthIn(min = 180.dp, max = 260.dp)
                    .clickable(onClick = onDismiss),
                color = MaterialTheme.colorScheme.primary,
                shape = RoundedCornerShape(12.dp),
            ) {
                Text(
                    text = stringResource(Res.string.compose_player_go_back),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 12.dp),
                    style = MaterialTheme.nuvioTypeScale.bodyLg.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onPrimary,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}
