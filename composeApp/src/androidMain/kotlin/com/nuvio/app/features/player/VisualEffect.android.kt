@file:OptIn(androidx.media3.common.util.UnstableApi::class)
package com.nuvio.app.features.player

import android.content.Context
import android.opengl.GLES20
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram
import com.nuvio.app.core.diagnostics.Observability
import kotlin.math.roundToInt

/** Media3 owns the input/output texture pool, EGL context, frame timestamps and output transfer. */
internal class VisualEffect(private val screenLong:Int,private val screenShort:Int): GlEffect {
    @Volatile var picture=Picture()
    @Volatile var output=""
    @Volatile var failed=false
    @Volatile var compare=false
    @Volatile var active=false
    override fun isNoOp(inputWidth:Int,inputHeight:Int)=false
    override fun toGlShaderProgram(context:Context,useHdr:Boolean):GlShaderProgram {
        return try {
            Program(useHdr)
        } catch (e:Exception) {
            failed=true
            Observability.event("visual","shader-init-failure","WARN",code=e.javaClass.simpleName)
            throw VideoFrameProcessingException(e)
        }
    }

    private inner class Program(private val hdr:Boolean):BaseGlShaderProgram(hdr,2) {
        private val gl=GlProgram(VERTEX,FRAGMENT)
        private var previous:Picture?=null
        private var original=false
        private var scaled=false
        init {
            gl.setBufferAttribute("position",GlUtil.getNormalizedCoordinateBounds(),4)
            Observability.event("visual","program-created")
        }
        override fun configure(inputWidth:Int,inputHeight:Int):Size {
            val w=inputWidth
            val h=inputHeight
            val maxW=if(w>=h) screenLong else screenShort
            val maxH=if(w>=h) screenShort else screenLong
            val limit=if(picture.level==VisualLevel.Maximum) 1920 else 1280
            val factor=if(!hdr && picture.upscale) minOf(2f,maxW.toFloat()/w,maxH.toFloat()/h,
                limit.toFloat()/maxOf(w,h)).coerceAtLeast(1f) else 1f
            val width=(w*factor).roundToInt()
            val height=(h*factor).roundToInt()
            scaled=factor>1.001f
            gl.setFloatsUniform("texel",floatArrayOf(1f/w,1f/h))
            previous=null
            output=""+width+"×"+height+if(scaled) " directional + native" else " native scaling"
            Observability.event("visual","configured",metrics=mapOf("width" to width.toLong(),"height" to height.toLong()))
            return Size(width,height)
        }
        override fun drawFrame(inputTexId:Int,presentationTimeUs:Long) {
            val next=picture
            val bypass=compare || hdr || next.mode==PictureMode.Reference
            try {
                gl.use()
                if (next !== previous || original!=bypass) {
                    gl.setFloatUniform("bypass",if(bypass) 1f else 0f)
                    gl.setFloatUniform("enlarge",if(scaled && next.upscale) 1f else 0f)
                    gl.setFloatsUniform("details",floatArrayOf(next.sharp*.006f,next.edge*.003f,next.local*.002f,next.bands*.01f))
                    gl.setFloatsUniform("clean",floatArrayOf(next.blocks*.006f,next.noise*.005f))
                    gl.setFloatsUniform("grade",floatArrayOf(next.brightness*.006f,next.contrast*.008f,next.saturation*.009f,next.gamma*.007f))
                    gl.setFloatsUniform("tone",floatArrayOf(next.warmth*.003f,next.shadows*.006f,next.highlights*.006f))
                    previous=next
                    original=bypass
                    active=!bypass
                }
                gl.setSamplerTexIdUniform("frame",inputTexId,0)
                gl.bindAttributesAndUniforms()
                GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP,0,4)
                GlUtil.checkGlError()
            } catch(e:Exception) {
                failed=true
                throw VideoFrameProcessingException(e,presentationTimeUs)
            }
        }
        override fun release() {
            try { gl.delete() } finally {
                active=false
                output=""
                super.release()
                Observability.event("visual","program-released")
            }
        }
    }
}

private const val VERTEX = """
attribute vec4 position;
varying highp vec2 uv;
void main() {
    gl_Position=position;
    uv=position.xy*0.5+0.5;
}
"""

// Work on the RGB texture provided by Media3. Do not reapply YUV range or transfer conversions.
private const val FRAGMENT = """
precision highp float;
varying highp vec2 uv;
uniform sampler2D frame;
uniform vec2 texel, clean;
uniform vec4 grade, details;
uniform vec3 tone;
uniform float bypass, enlarge;
float lum(vec3 c) { return dot(c,vec3(0.2126,0.7152,0.0722)); }
float noiseAt(vec2 p) { return fract(52.982*fract(dot(p,vec2(0.06711056,0.00583715))))-0.5; }
void main() {
    vec4 src=texture2D(frame,uv);
    if(bypass>0.5) { gl_FragColor=src; return; }
    vec3 c=src.rgb;
    float y=lum(c);
    float dither=0.0;
    if(details.x+details.y+details.z+details.w+clean.x+clean.y+enlarge>0.0) {
        vec2 dx=vec2(texel.x,0.0), dy=vec2(0.0,texel.y);
        float l=lum(texture2D(frame,uv-dx).rgb), r=lum(texture2D(frame,uv+dx).rgb);
        float t=lum(texture2D(frame,uv-dy).rgb), b=lum(texture2D(frame,uv+dy).rgb);
        float lo=min(y,min(min(l,r),min(t,b))), hi=max(y,max(max(l,r),max(t,b)));
        float span=hi-lo;
        float avg=(l+r+t+b)*0.25;
        float edge=smoothstep(0.012,0.12,span);
        float delta=0.0;
        if(enlarge>0.5) {
            float gx=abs(l-r), gy=abs(t-b);
            float along=mix((l+r)*0.5,(t+b)*0.5,smoothstep(-0.03,0.03,gx-gy));
            delta+=clamp(along-y,-0.025,0.025)*edge*0.35;
        }
        if(clean.x+clean.y+details.w>0.0) {
            float flatMask=1.0-smoothstep(0.015,0.075,span);
            vec2 grid=mod(floor(uv/texel),8.0);
            float boundary=max(step(6.5,max(grid.x,grid.y)),1.0-step(0.5,min(grid.x,grid.y)));
            delta+=(avg-y)*flatMask*min(0.75,clean.y+clean.x*boundary);
            if(details.w>0.0) {
                float farAvg=0.25*(lum(texture2D(frame,uv+dx*2.0).rgb)+lum(texture2D(frame,uv-dx*2.0).rgb)
                    +lum(texture2D(frame,uv+dy*2.0).rgb)+lum(texture2D(frame,uv-dy*2.0).rgb));
                float mask=flatMask*(1.0-smoothstep(0.006,0.024,abs(farAvg-y)));
                delta+=mask*(farAvg-y)*details.w*0.5;
                dither=noiseAt(gl_FragCoord.xy)*details.w*mask/255.0;
            }
        }
        float detail=(y-avg)*(details.x+edge*details.y+details.z*4.0*y*(1.0-y));
        delta+=clamp(detail,-0.035,0.035)*smoothstep(0.004,0.026,span)*(1.0-smoothstep(0.45,0.95,span));
        c+=vec3(clamp(y+delta,lo,hi)-y);
    }
    c=clamp(c,0.0,1.0);
    if(grade.w!=0.0) c=pow(c,vec3(1.0/(1.0+grade.w)));
    y=lum(c);
    float roll=4.0*y*(1.0-y);
    c+=roll*(grade.x+(y-0.5)*grade.y+tone.y*(1.0-y)+tone.z*y);
    c+=vec3(tone.x,0.0,-tone.x)*roll;
    c+=(c-vec3(lum(c)))*grade.z;
    gl_FragColor=vec4(clamp(c+vec3(dither),0.0,1.0),src.a);
}
"""
