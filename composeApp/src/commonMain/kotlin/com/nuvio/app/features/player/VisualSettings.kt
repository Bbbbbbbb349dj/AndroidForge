package com.nuvio.app.features.player

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

internal val LocalVisualSession = staticCompositionLocalOf<VisualSession?> { null }

internal class VisualSession(titleId:String,val anime:Boolean) {
    private val key="picture.title."+titleId
    private var global=Picture.read(PlayerSettingsStorage.readPicture("picture.global"))
    private val saved=PlayerSettingsStorage.readPicture(key)
    var perTitle by mutableStateOf(saved!=null)
        private set
    var requested by mutableStateOf(saved?.let(Picture::read) ?: global)
        private set
    var custom by mutableStateOf(PlayerSettingsStorage.readPicture("picture.custom")?.let(Picture::read))
        private set
    var compare by mutableStateOf(false)
    var status by mutableStateOf("Reference · native output")
    var telemetry by mutableStateOf("Waiting for video format")
    fun change(value:Picture, persist:Boolean=true) {
        requested=value
        if(!persist) return
        if(!perTitle) global=value
        PlayerSettingsStorage.writePicture(if(perTitle) key else "picture.global",value.encode())
    }
    fun scope(enabled:Boolean) {
        perTitle=enabled
        if(enabled) change(requested) else {
            PlayerSettingsStorage.writePicture(key,null)
            requested=global
        }
    }
    fun saveCustom() {
        val data=requested.copy(mode=PictureMode.Custom)
        custom=data
        PlayerSettingsStorage.writePicture("picture.custom",data.encode())
        change(data)
    }
}

@Composable private fun PictureSlider(label:String,value:Int,signed:Boolean=false,session:VisualSession,edit:(Picture,Int)->Picture) {
    Text("$label   $value",style=MaterialTheme.typography.labelMedium)
    Slider(value.toFloat(),{ session.change(edit(session.requested,it.roundToInt()).copy(mode=PictureMode.Custom),false) },
        valueRange=if(signed) -50f..50f else 0f..100f,onValueChangeFinished={session.change(session.requested)})
}

@Composable internal fun PictureControls(session:VisualSession) {
    val config=session.requested
    DisposableEffect(session) { onDispose { session.compare=false } }
    Text("Nuvio Visual Engine",style=MaterialTheme.typography.titleMedium)
    if(LocalPlayerSubtitleEngine.current!="ExoPlayer") {
        Text("Native video output. These GPU controls require Media3. No frame capture or software filter is used.")
        return
    }
    Text(session.status,style=MaterialTheme.typography.bodySmall)
    Text("First activation and returning to direct output may briefly reprepare playback.",style=MaterialTheme.typography.bodySmall)
    FilterChip(session.perTitle,{session.scope(!session.perTitle)},{Text(if(session.perTitle) "This title only · clear override" else "Global · customize this title")})
    Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(5.dp)) {
        PictureMode.entries.forEach { mode ->
            FilterChip(config.mode==mode,{ session.compare=false
                session.change(if(mode==PictureMode.Custom) session.custom ?: config.preset(mode) else config.preset(mode))
            },{Text(if(mode==PictureMode.LowQuality) "Low Quality" else mode.name)})
        }
    }
    if(config.mode!=PictureMode.Reference) {
        Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(5.dp)) {
            VisualLevel.entries.forEach { level ->
                FilterChip(config.level==level,{session.change(config.copy(level=level))},{Text(level.name)})
            }
        }
        FilterChip(config.adaptive,{session.change(config.copy(adaptive=!config.adaptive))},{Text("Adaptive protection")})
        FilterChip(session.compare,{session.compare=!session.compare},{Text(if(session.compare) "Restore filters" else "Compare · bypass filters")})
        TextButton({session.compare=false;session.change(Picture())}) { Text("Reset to original picture") }
    }
    if(config.mode==PictureMode.Automatic) {
        Text("Uses video format, display size, compression estimate and playback health. Select Custom for manual controls.")
        return
    }
    if(config.mode==PictureMode.Reference) {
        Text("Direct output. Select Custom to adjust the picture. Legacy anime options below run independently.")
        return
    }
    Button({session.saveCustom()}) {Text("Save custom preset")}
    PictureSlider("Sharpness",config.sharp,session=session){p,v->p.copy(sharp=v)}
    PictureSlider("Brightness",config.brightness,true,session){p,v->p.copy(brightness=v)}
    PictureSlider("Contrast",config.contrast,true,session){p,v->p.copy(contrast=v)}
    PictureSlider("Saturation",config.saturation,true,session){p,v->p.copy(saturation=v)}
    PictureSlider("Gamma",config.gamma,true,session){p,v->p.copy(gamma=v)}
    PictureSlider("Warmth",config.warmth,true,session){p,v->p.copy(warmth=v)}
    PictureSlider("Shadows",config.shadows,true,session){p,v->p.copy(shadows=v)}
    PictureSlider("Highlights",config.highlights,true,session){p,v->p.copy(highlights=v)}
    if(config.level!=VisualLevel.Efficient) {
        FilterChip(config.upscale,{session.change(config.copy(mode=PictureMode.Custom,upscale=!config.upscale))},{Text("Directional upscale · eligible SDR")})
        PictureSlider("Local contrast",config.local,session=session){p,v->p.copy(local=v)}
        PictureSlider("Edge definition",config.edge,session=session){p,v->p.copy(edge=v)}
        PictureSlider("Debanding",config.bands,session=session){p,v->p.copy(bands=v)}
        PictureSlider("Deblocking",config.blocks,session=session){p,v->p.copy(blocks=v)}
        PictureSlider("Spatial denoising",config.noise,session=session){p,v->p.copy(noise=v)}
    }
}
