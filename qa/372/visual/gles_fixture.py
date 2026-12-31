"""Headless EGL smoke fixture. No application frame capture or device claims."""
import ctypes as c
import os
from pathlib import Path
import re
os.environ.setdefault("EGL_PLATFORM","surfaceless")
os.environ.setdefault("LIBGL_ALWAYS_SOFTWARE","1")
P,I,F,S=c.c_void_p,c.c_int,c.c_float,c.c_char_p
egl=c.CDLL("libEGL.so.1")
egl.eglGetProcAddress.restype=P
def fn(name,result,*args):
    return c.CFUNCTYPE(result,*args)(egl.eglGetProcAddress(name.encode()))
def ints(*args): return (I*len(args))(*args)
d=fn("eglGetDisplay",P,P)(None)
assert fn("eglInitialize",I,P,P,P)(d,None,None)
cfg=P()
n=I()
attrs=ints(0x3033,1,0x3040,4,0x3024,8,0x3023,8,0x3022,8,0x3021,8,0x3038)
assert fn("eglChooseConfig",I,P,P,P,I,P)(d,attrs,c.byref(cfg),1,c.byref(n)) and n.value
ctx=fn("eglCreateContext",P,P,P,P,P)(d,cfg,None,ints(0x3098,2,0x3038))
w,h=854,480
surf=fn("eglCreatePbufferSurface",P,P,P,P)(d,cfg,ints(0x3057,w,0x3056,h,0x3038))
assert fn("eglMakeCurrent",I,P,P,P,P)(d,surf,surf,ctx)
print(fn("glGetString",S,I)(0x1f01))
code=next(Path('composeApp/src/androidMain').rglob('VisualEffect.android.kt')).read_text()
program=fn('glCreateProgram',I)()
for key,kind in [('VERTEX',35633),('FRAGMENT',35632)]:
    src=S(re.search('val '+key+' = """(.*?)"""',code,re.S)[1].encode())
    shader=fn('glCreateShader',I,I)(kind)
    fn('glShaderSource',None,I,I,P,P)(shader,1,c.byref(src),None)
    fn('glCompileShader',None,I)(shader)
    log=c.create_string_buffer(4096)
    fn('glGetShaderInfoLog',None,I,I,P,P)(shader,len(log),None,log)
    ok=I()
    fn('glGetShaderiv',None,I,I,P)(shader,35713,c.byref(ok))
    assert ok.value,log.value
    fn('glAttachShader',None,I,I)(program,shader)
fn('glLinkProgram',None,I)(program)
fn('glGetProgramiv',None,I,I,P)(program,35714,c.byref(ok))
assert ok.value
fn('glUseProgram',None,I)(program)
pos=fn('glGetAttribLocation',I,I,S)(program,b'position')
quad=(F*8)(-1,-1,1,-1,-1,1,1,1)
fn('glEnableVertexAttribArray',None,I)(pos)
fn('glVertexAttribPointer',None,I,I,I,I,I,P)(pos,2,5126,0,0,quad)
tex=I()
fn('glGenTextures',None,I,P)(1,c.byref(tex))
fn('glBindTexture',None,I,I)(3553,tex)
for k,v in [(10241,9729),(10240,9729),(10242,33071),(10243,33071)]:
    fn('glTexParameteri',None,I,I,I)(3553,k,v)
data=bytearray()
for y in range(h):
    for x in range(w):
        g=x*255//(w-1)
        if y<h//3: rgb=(g,g,g)
        elif y<h*2//3: rgb=tuple(255*((x*8//w>>i)&1) for i in range(3))
        else:
            s=(40+190*((x//4+y//4)%2)) if x<w//2 else 90+6*((x//8+y//8)%2)
            rgb=(s,s,s)
        data.extend((*rgb,255))
fn('glTexImage2D',None,I,I,I,I,I,I,I,I,P)(3553,0,6408,w,h,0,6408,5121,bytes(data))
def uniform(name,*values):
    loc=fn('glGetUniformLocation',I,I,S)(program,name.encode())
    assert loc>=0,name
    fn('glUniform%df'%len(values),None,I,*([F]*len(values)))(loc,*values)
uniform("texel",1/w,1/h)
uniform("enlarge",0)
uniform("details",0.108,0.072,0,0.35)
uniform("grade",0,0.032,0.072,0)
uniform("tone",0,0,0)
uniform("clean",0.072,0.04)
def render(bypass):
    uniform('bypass',bypass)
    fn('glDrawArrays',None,I,I,I)(5,0,4)
    output=c.create_string_buffer(len(data))
    fn('glReadPixels',None,I,I,I,I,I,I,P)(0,0,w,h,6408,5121,output)
    assert not fn('glGetError',I)()
    return output.raw
before=render(1)
after=render(0)
assert before==data and render(1)==before
assert before!=after and after[3::4]==before[3::4]
assert after[:4]==before[:4] and after[w*4-4:w*4]==before[w*4-4:w*4]
print("854x480 ramp, bars, texture and blocks: bypass exact, non-neutral output, alpha and endpoints retained")
if os.getenv('VISUAL_OUT'):
    from PIL import Image
    for name,raw in [('reference',before),('anime',after)]:
        Image.frombytes('RGBA',(w,h),raw).save(Path(os.environ['VISUAL_OUT'])/(name+'.png'))
