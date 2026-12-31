package com.nuvio.app.features.player

fun main() {
    val base=Picture()
    val auto=base.preset(PictureMode.Automatic)
    val input=VisualInput(854,480,2400,1080,250_000,24f,false,false)
    for (mode in PictureMode.entries) {
        val v=base.preset(mode)
        check(v==Picture.read(v.encode()))
        check(v.resolve(input,3)==base)
    }
    check(Picture.read("malformed")==base)
    check(base.resolve(input,0)==base)
    check(auto.resolve(input,0).blocks>0)
    check(auto.resolve(input.copy(efficientCodec=true,bitrate=20_000_000),0).noise==0)
    check(auto.resolve(input.copy(width=1280,height=720,anime=true),0).edge>0)
    check(auto.resolve(input.copy(width=1920,height=1080),0)==base)
    for(height in listOf(1440,2160)) check(base.preset(PictureMode.Vivid).resolve(input.copy(width=height*16/9,height=height),0)==base)
    check(base.preset(PictureMode.Anime).copy(level=VisualLevel.Efficient).resolve(input,0).noise==0)
    check(!base.preset(PictureMode.LowQuality).resolve(input.copy(fps=60f),0).upscale)
    val guard=VisualGuard()
    fun sample(now:Long,drop:Int=0,thermal:Int=0,low:Boolean=false)=guard.observe(now,48,drop,thermal,low,false,true)
    check(sample(10000,8)==0)
    check(sample(12000,8)==1)
    check(sample(14000,8)==1)
    check(sample(16000,thermal=3)==3)
    check(sample(18000)==3)
    check(sample(62000)==3)
    check(sample(64000)==2)
    check(sample(66000,low=true)==3)
    println("Visual policy checks passed")
}
