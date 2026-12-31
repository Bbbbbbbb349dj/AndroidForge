@file:OptIn(androidx.media3.common.util.UnstableApi::class)
package com.nuvio.app.features.player

import android.app.ActivityManager
import android.content.Context
import android.os.PowerManager
import android.os.SystemClock
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.exoplayer.ExoPlayer
import com.nuvio.app.core.diagnostics.Observability

/** One owner for the source, including direct-output recovery. Only Effect fields cross onto GL. */
internal class VisualController(context:Context) {
    private val power=context.getSystemService(Context.POWER_SERVICE) as? PowerManager
    private val manager=context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
    private val gpu=(manager?.deviceConfigurationInfo?.reqGlEsVersion ?: 0)>=0x20000
    private val small=manager?.isLowRamDevice==true
    private val guard=VisualGuard()
    private val metrics=context.resources.displayMetrics
    private val long=maxOf(metrics.widthPixels,metrics.heightPixels)
    private val short=minOf(metrics.widthPixels,metrics.heightPixels)
    val effect=VisualEffect(long,short)
    var lockedTrack:TrackSelectionOverride?=null
    var failed=false
    var resizePending=false
    private var lastFrames=0
    private var lastDrops=0
    private var lastTime=0L
    private var lastEvent=0L
    private var lastState=""
    private var lastSwitch=0L
    private var lastRequested=Picture()
    private var highCost=false
    private var blockedTrack=false

    fun tracks(tracks:androidx.media3.common.Tracks) {
        blockedTrack=tracks.groups.any { g -> g.type==C.TRACK_TYPE_VIDEO &&
            (0 until g.length).any { i -> g.isTrackSupported(i) && sensitive(g.getTrackFormat(i)) } }
    }
    private fun sensitive(f:Format):Boolean {
        val color=f.colorInfo
        return f.drmInitData!=null || f.sampleMimeType==MimeTypes.VIDEO_DOLBY_VISION ||
            f.codecs?.startsWith("dv",true)==true || color?.colorSpace==C.COLOR_SPACE_BT2020 ||
            (color?.lumaBitdepth ?: 0)>8 || (color?.chromaBitdepth ?: 0)>8 ||
            color?.colorTransfer==C.COLOR_TRANSFER_ST2084 || color?.colorTransfer==C.COLOR_TRANSFER_HLG
    }
    fun sample(player:ExoPlayer, session:VisualSession, configured:Boolean, reason:String?,
               viewportW:Int,viewportH:Int, tick:Boolean):Boolean {
        val f=player.videoFormat ?: return configured
        val requested=session.requested
        val now=SystemClock.elapsedRealtime()
        val counts=player.videoDecoderCounters
        val frames=counts?.renderedOutputBufferCount ?: 0
        val dropped=counts?.droppedBufferCount ?: 0
        val rendered=(frames-lastFrames).coerceAtLeast(0)
        val lost=(dropped-lastDrops).coerceAtLeast(0)
        if(tick) PlaybackTransferStats.refreshMemoryState()
        val thermal=PlaybackTransferStats.thermalStatus
        val saver=power?.isPowerSaveMode==true
        val low=PlaybackTransferStats.memoryLow
        val color=f.colorInfo
        val sensitiveTrack=blockedTrack || sensitive(f)
        val sdr=color?.colorTransfer==C.COLOR_TRANSFER_SDR || color?.colorTransfer==C.COLOR_TRANSFER_SRGB
        val profile=f.codecs?.substringAfter('.', "")?.take(2)?.lowercase()
        val known8=color?.lumaBitdepth==8 || (f.sampleMimeType==MimeTypes.VIDEO_H264 &&
            profile in listOf("42","4d","58","64"))
        val manual=player.trackSelectionParameters.overrides.values.firstOrNull { it.mediaTrackGroup.type==C.TRACK_TYPE_VIDEO }
        if(manual!=null) lockedTrack=manual
        val blocked=when {
            reason!=null -> reason
            requested.mode==PictureMode.Reference -> "Reference"
            failed || effect.failed -> "Effect unavailable"
            !gpu || small -> "Device budget"
            sensitiveTrack -> "HDR, deep colour or protected track"
            !sdr || !known8 -> "Unconfirmed SDR or bit depth"
            thermal>=3 || low -> "Thermal or memory protection"
            else -> null
        }
        val budget=if(tick && requested.mode!=PictureMode.Reference && player.isPlaying) guard.observe(now,rendered,lost,thermal,low,saver,requested.adaptive) else guard.penalty
        val input=VisualInput(f.width,f.height,long,short,f.bitrate,f.frameRate,
            f.sampleMimeType==MimeTypes.VIDEO_H265 || f.sampleMimeType==MimeTypes.VIDEO_AV1,session.anime)
        var choice=if(blocked==null) requested.resolve(input,budget) else Picture()
        // Do not oscillate the output chain as ABR moves between renditions.
        val userChange=requested!=lastRequested
        if(!configured && !userChange && lastSwitch>0 && now-lastSwitch<45000) choice=Picture()
        if(effect.picture!=choice) effect.picture=choice
        effect.compare=session.compare
        val need=choice.mode!=PictureMode.Reference
        val scale=need && choice.upscale && maxOf(input.width,input.height)<(if(choice.level==VisualLevel.Maximum)1920 else 1280)
        val reconfigure=(need!=configured || (scale!=highCost && need && userChange)) && player.playbackState==androidx.media3.common.Player.STATE_READY
        if(reconfigure) { resizePending=need && configured && highCost!=scale; lastSwitch=now; highCost=scale }
        lastRequested=requested
        val effective=when {
            !need -> "Native · "+(blocked ?: if(budget>=3) "Performance protection" else "Format, display or cooldown")
            session.compare -> "Comparison · filter bypass"
            !configured || !effect.active -> "Preparing GPU"
            else -> choice.mode.name+" / "+choice.level.name+" · "+effect.output+
                (if (budget>0) " · reduced" else "")+" · "+choice.filters()
        }
        session.status=effective
        if(tick) {
            val rate=if(player.isPlaying && lastTime!=0L && frames>=lastFrames && now>lastTime)
                (rendered*1000L/(now-lastTime)).toString() else "unavailable"
            val range=when(color?.colorRange) {
                C.COLOR_RANGE_FULL -> "full"
                C.COLOR_RANGE_LIMITED -> "limited"
                else -> "unknown range"
            }
            val offset=counts?.takeIf { it.videoFrameProcessingOffsetCount>0 }?.let {
                (it.totalVideoFrameProcessingOffsetUs/it.videoFrameProcessingOffsetCount).toString()+" µs"
            } ?: "unavailable"
            val size=player.videoSize
            session.telemetry="Track "+f.width+"×"+f.height+" · reported video "+size.width+"×"+size.height+
                " · surface "+viewportW+"×"+viewportH+" · "+range+" · "+
                (color?.lumaBitdepth?.takeIf { it>0 }?.let { "$it bit" } ?: "depth unavailable")+
                " · decoder output $rate fps · dropped "+(counts?.droppedBufferCount?.toString() ?: "unavailable")+
                " · mean timing offset $offset · thermal $thermal · saver $saver · tone mapping and GPU latency unavailable"
            if(lastState!=effective || now-lastEvent>=30000) {
                Observability.event("visual","media3-output",metrics=mapOf("width" to f.width.toLong(),"height" to f.height.toLong(),
                    "range" to (color?.colorRange ?: -1).toLong(),"transfer" to (color?.colorTransfer ?: -1).toLong(),
                    "depth" to (color?.lumaBitdepth ?: -1).toLong(),"thermal" to thermal.toLong(),
                    "pressure" to if(low) 1L else 0L,"dropped" to lost.toLong(),"penalty" to budget.toLong(),
                    "requested" to requested.mode.ordinal.toLong(),"level" to requested.level.ordinal.toLong()),code=effective.take(96))
                lastState=effective;lastEvent=now
            }
            lastFrames=frames;lastDrops=dropped;lastTime=now
        }
        return if(reconfigure) need else configured
    }
}

private fun Picture.filters()=listOfNotNull("detail".takeIf { sharp+edge>0 },"deband".takeIf { bands>0 },
    "deblock".takeIf { blocks>0 },"denoise".takeIf { noise>0 },"local".takeIf { local>0 },
    "colour".takeIf { brightness!=0 || contrast!=0 || saturation!=0 || gamma!=0 || warmth!=0 || highlights!=0 || shadows!=0 }
).joinToString()
