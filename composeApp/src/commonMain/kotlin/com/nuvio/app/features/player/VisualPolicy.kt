package com.nuvio.app.features.player

internal enum class PictureMode { Reference, Automatic, Cinema, Vivid, Anime, LowQuality, Night, Custom }
internal enum class VisualLevel { Efficient, Balanced, Maximum }

// Percentages are UI units. Shader conversion is deliberately separate.
internal data class Picture(
    val mode: PictureMode = PictureMode.Reference,
    val level: VisualLevel = VisualLevel.Balanced,
    val sharp: Int = 0, val contrast: Int = 0, val saturation: Int = 0,
    val brightness: Int = 0, val gamma: Int = 0, val warmth: Int = 0,
    val shadows: Int = 0, val highlights: Int = 0, val local: Int = 0,
    val edge: Int = 0, val bands: Int = 0, val blocks: Int = 0, val noise: Int = 0,
    val upscale: Boolean = false, val adaptive: Boolean = true
) {
    fun preset(next: PictureMode): Picture {
        val clean = Picture(next,level,adaptive=adaptive)
        return when (next) {
            PictureMode.Cinema -> clean.copy(sharp=5,contrast=5,saturation=-5,bands=12)
            PictureMode.Vivid -> clean.copy(sharp=12,contrast=10,saturation=20,bands=12,edge=10,local=6)
            PictureMode.Anime -> clean.copy(sharp=18,contrast=4,saturation=8,bands=35,edge=24,noise=8,blocks=12,upscale=true)
            PictureMode.LowQuality -> clean.copy(sharp=12,edge=20,blocks=38,noise=24,bands=22,upscale=true)
            PictureMode.Night -> clean.copy(brightness=-12,gamma=6,warmth=10,shadows=8,contrast=-4)
            PictureMode.Custom -> copy(mode=next)
            else -> clean
        }
    }
    fun encode() = listOf(mode.name,level.name,sharp,contrast,saturation,brightness,gamma,warmth,
        shadows,highlights,local,edge,bands,blocks,noise,upscale,adaptive).joinToString("|")

    companion object {
        fun read(raw: String?): Picture = runCatching {
            val v = requireNotNull(raw).split('|')
            require(v.size==17)
            fun signed(i:Int) = v[i].toInt().coerceIn(-50,50)
            fun strength(i:Int) = v[i].toInt().coerceIn(0,100)
            val mode = PictureMode.valueOf(v[0])
            val picture = Picture(mode, VisualLevel.valueOf(v[1]),strength(2),signed(3),signed(4),signed(5),
                signed(6),signed(7),signed(8),signed(9),strength(10),strength(11),strength(12),strength(13),
                strength(14),v[15].toBooleanStrict(),v[16].toBooleanStrict())
            if (mode==PictureMode.Custom) picture else picture.preset(mode)
        }.getOrDefault(Picture())
    }
}

internal data class VisualInput(val width:Int, val height:Int, val screenLong:Int, val screenShort:Int,
    val bitrate:Int, val fps:Float, val efficientCodec:Boolean, val anime:Boolean)

internal fun Picture.resolve(input:VisualInput, penalty:Int): Picture {
    if (mode == PictureMode.Reference || penalty >= 3) return Picture()
    val pixels = input.width.toLong()*input.height
    if (input.width<=0 || input.height<=0 || pixels>1920L*1080 || input.fps>60.1f) return Picture()
    val canEnlarge = maxOf(input.width,input.height)<input.screenLong && minOf(input.width,input.height)<input.screenShort
    val target = if (mode!=PictureMode.Automatic) this else {
        val compressed = input.bitrate>0 && input.fps>0 &&
            input.bitrate / (pixels.toDouble()*input.fps) < (if(input.efficientCodec) .043 else .065)
        when {
            !canEnlarge -> return Picture()
            minOf(input.width,input.height)<=480 && compressed -> preset(PictureMode.LowQuality)
            input.anime && input.fps<=32f -> preset(PictureMode.Anime).copy(saturation=0,contrast=0)
            minOf(input.width,input.height)<=720 -> copy(sharp=8,bands=14,blocks=if(compressed) 16 else 0,upscale=true)
            compressed -> copy(sharp=4,bands=8)
            else -> return Picture()
        }
    }
    val effective=VisualLevel.entries[(level.ordinal-penalty).coerceAtLeast(0)]
    val reduced = when(effective) {
        VisualLevel.Efficient -> target.copy(noise=0,blocks=0,bands=0,local=0,edge=0,upscale=false,sharp=minOf(target.sharp,10))
        VisualLevel.Balanced -> target.copy(noise=minOf(target.noise,12),blocks=minOf(target.blocks,24),bands=minOf(target.bands,35))
        VisualLevel.Maximum -> target
    }
    val scale=reduced.upscale && canEnlarge && input.fps in 1f..32f
    if(!scale && reduced.copy(level=VisualLevel.Balanced,mode=PictureMode.Reference,upscale=false,adaptive=true)==Picture()) return Picture()
    return reduced.copy(level=effective,upscale=scale)
}

/** Called at the existing 2s playback sampling interval. No wall-clock dependencies in policy tests. */
internal class VisualGuard {
    private var bad=0
    private var healthySince=0L
    private var lastChange=0L
    var penalty=0
        private set
    fun observe(now:Long, rendered:Int, dropped:Int, thermal:Int, lowMemory:Boolean, saver:Boolean, adaptive:Boolean):Int {
        val urgent=thermal>=3 || lowMemory
        val degraded=adaptive && (thermal>=2 || saver || dropped>=3 && dropped.toLong()*25>rendered)
        when {
            urgent -> { penalty=3; healthySince=0; lastChange=now }
            degraded -> {
                healthySince=0
                if (++bad>=2 && now-lastChange>=6000) {
                    penalty=minOf(3,penalty+1)
                    lastChange=now
                    bad=0
                }
            }
            rendered>0 -> {
                bad=0
                if (healthySince==0L) healthySince=now
                if (penalty>0 && now-healthySince>=45000) { penalty--; healthySince=now; lastChange=now }
            }
        }
        return penalty
    }
}
