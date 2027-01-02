package com.nikonlink.app.camera.gallery.studio.finish

import android.opengl.EGL14 as E
import android.opengl.EGLConfig
import android.opengl.GLES30 as G
import android.opengl.GLES31 as C
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Single-threaded compute with one opaque ARGB word per input/output. No UI context adoption. */
internal class RawCompute194:RawGpu194.Driver {
    private val display=E.eglGetDisplay(E.EGL_DEFAULT_DISPLAY)
    private var ctx=E.EGL_NO_CONTEXT
    private var surface=E.EGL_NO_SURFACE
    private val names=IntArray(4)
    private val ss=0x90D2
    private var w=0
    private var program=0
    private var bandSize=0;private var origin=0
    private var upload:ByteBuffer?=null
    private fun errorFree(){
        val err=G.glGetError()
        if(err==0x0507)throw RawGpu194.Lost195() // GL_CONTEXT_LOST
        check(err==G.GL_NO_ERROR)
    }
    private fun current(block:()->Unit){
        val old=E.eglGetCurrentContext()
        val previous=E.eglGetCurrentDisplay()
        val draw=E.eglGetCurrentSurface(E.EGL_DRAW)
        val read=E.eglGetCurrentSurface(E.EGL_READ)
        if(!E.eglMakeCurrent(display,surface,surface,ctx)){
            if(E.eglGetError()==0x300e)throw RawGpu194.Lost195() // EGL_CONTEXT_LOST
            error("RAW194 EGL bind")
        }
        RawGpu194.current195({
            block()
            errorFree()
        }){
            if(previous==E.EGL_NO_DISPLAY)E.eglMakeCurrent(display,E.EGL_NO_SURFACE,E.EGL_NO_SURFACE,E.EGL_NO_CONTEXT)
            else E.eglMakeCurrent(previous,draw,read,old)
        }
    }
    private fun value(which:Int):Int {
        val v=IntArray(1)
        G.glGetIntegerv(which,v,0)
        return v[0]
    }
    private fun loc(name:String)=G.glGetUniformLocation(program,name).also{check(it>=0)}
    private fun bytes(n:Int)=ByteBuffer.allocateDirect(n).order(ByteOrder.nativeOrder())
    override fun open(plan:RawGpu194.Plan,guide:BasicTone.Guide,adjust:BasicAdjust,recipe:LumenColor.GpuRecipe){
        require(plan.cells in 1..2_000_000 && guide.w in 1..512 && guide.h in 1..512)
        require(guide.a.size==guide.w*guide.h && guide.b.size==guide.a.size && recipe.flags==1)
        w=guide.sourceWidth
        openProgram(plan.cells,maxOf(guide.a.size*8,(1024+1915)*4),Shader) {
            G.glUniform2i(loc("fullSize"),w,guide.sourceHeight);G.glUniform2i(loc("grid"),guide.w,guide.h)
            G.glUniform4f(loc("strengths"),adjust.shadows.coerceIn(-100f,100f)/65f,
                adjust.highlights.coerceIn(-100f,100f)/65f,adjust.blacks.coerceIn(-100f,100f)/85f,adjust.whites.coerceIn(-100f,100f)/85f)
            G.glUniform1f(loc("guard"),1f/65536f);G.glUniform1f(loc("hslGuard"),.012f)
            G.glUniform1f(loc("exposureStops"),adjust.exposure.coerceIn(-5f,5f))
            origin=loc("origin");bandSize=loc("bandSize")
            val field=bytes(guide.a.size*8)
            val pairs=field.asFloatBuffer()
            for(i in guide.a.indices)pairs.put(guide.a[i].toFloat()).put(guide.b[i].toFloat())
            val table=bytes((1024+1915)*4)
            val post=table.asFloatBuffer()
            val basic=BasicTone.gpuAuditTables(adjust)
            check(basic.size==1023 && recipe.curve.size==768 && recipe.mixer.size==1083 && recipe.grade.size==14)
            post.put(basic);post.put(1024,recipe.flags.toFloat())
            post.position(1024+20);post.put(recipe.grade)
            post.position(1024+64);post.put(recipe.curve);post.put(recipe.mixer)
            field to table
        }
    }

    /** LUTFormer reuses only the isolated context, transfer buffers and fence handling.
     * The predictor and the spatial tone shader have independent input contracts. */
    fun openFormer(cells:Int,entries:FloatArray,strength:Float) {
        require(cells in 1..2_000_000 && entries.size==17*17*17*3 && strength>0f && strength<=1f)
        openProgram(cells,entries.size*4,FormerGpu279.SHADER) {
            bandSize=loc("bandSize")
            G.glUniform1f(loc("strength"),strength)
            // Use identical FP32 lattice positions on every GPU, including 0 and 255.
            val coords=bytes(256*4)
            val grid=coords.asFloatBuffer()
            for(code in 0..255)grid.put(code/255f*16f)
            val rgb=bytes(entries.size*4)
            rgb.asFloatBuffer().put(entries)
            coords to rgb
        }
    }

    private fun openProgram(cells:Int,tableBytes:Int,source:String,tables:()->Pair<ByteBuffer,ByteBuffer>) {
        check(display!=E.EGL_NO_DISPLAY && E.eglInitialize(display,IntArray(1),0,IntArray(1),0))
        val configs=arrayOfNulls<EGLConfig>(1);val size=IntArray(1)
        val attrs=intArrayOf(E.EGL_SURFACE_TYPE,E.EGL_PBUFFER_BIT,E.EGL_RENDERABLE_TYPE,0x40,E.EGL_NONE)
        check(E.eglChooseConfig(display,attrs,0,configs,0,1,size,0)&&size[0]>0)
        val conf=requireNotNull(configs[0])
        ctx=E.eglCreateContext(display,conf,E.EGL_NO_CONTEXT,intArrayOf(E.EGL_CONTEXT_CLIENT_VERSION,3,E.EGL_NONE),0)
        check(ctx!=E.EGL_NO_CONTEXT)
        surface=E.eglCreatePbufferSurface(display,conf,intArrayOf(E.EGL_WIDTH,1,E.EGL_HEIGHT,1,E.EGL_NONE),0)
        check(surface!=E.EGL_NO_SURFACE)
        current {
            check(value(G.GL_MAJOR_VERSION)*10+value(G.GL_MINOR_VERSION)>=31)
            check(value(C.GL_MAX_COMPUTE_SHADER_STORAGE_BLOCKS)>=4)
            val max=value(C.GL_MAX_SHADER_STORAGE_BLOCK_SIZE)
            check(max>=maxOf(cells*4,tableBytes))
            val shader=C.glCreateShader(C.GL_COMPUTE_SHADER)
            try{
                check(shader!=0);C.glShaderSource(shader,source);C.glCompileShader(shader)
                val ok=IntArray(1)
                C.glGetShaderiv(shader,C.GL_COMPILE_STATUS,ok,0)
                check(ok[0]==C.GL_TRUE){C.glGetShaderInfoLog(shader)}
                program=C.glCreateProgram();check(program!=0)
                C.glAttachShader(program,shader);C.glLinkProgram(program)
                C.glGetProgramiv(program,C.GL_LINK_STATUS,ok,0);check(ok[0]==C.GL_TRUE){C.glGetProgramInfoLog(program)}
            }finally{C.glDeleteShader(shader)}
            G.glUseProgram(program)
            val (field,table)=tables()
            G.glGenBuffers(4,names,0)
            fun attach(i:Int,b:ByteBuffer?){
                check(names[i]!=0)
                G.glBindBuffer(ss,names[i])
                G.glBufferData(ss,b?.capacity()?:cells*4,b,G.GL_DYNAMIC_DRAW)
                G.glBindBufferBase(ss,i,names[i])
            }
            attach(0,null);attach(1,null);attach(2,field);attach(3,table)
            upload=bytes(cells*4)
        }
    }
    override fun compute(input:IntArray,top:Int,n:Int,marks:IntArray,stats:RawGpu194.Stats,check:()->Unit){
        dispatch(input,0,input.size,marks,0,stats,check) {
            G.glUniform2i(origin,0,top);G.glUniform2i(bandSize,w,n)
            C.glDispatchCompute((w+7)/8,(n+7)/8,1)
        }
    }
    fun former(input:IntArray,out:IntArray,start:Int,count:Int,stats:RawGpu194.Stats,check:()->Unit) {
        dispatch(input,start,count,out,start,stats,check) {
            G.glUniform1i(bandSize,count)
            C.glDispatchCompute((count+127)/128,1,1)
        }
    }
    private fun dispatch(input:IntArray,offset:Int,count:Int,marks:IntArray,dst:Int,stats:RawGpu194.Stats,
                         check:()->Unit,issue:()->Unit){
        val length=count*4
        current{
            check()
            val t0=System.nanoTime()
            val packed=requireNotNull(upload)
            packed.asIntBuffer().put(input,offset,count)
            G.glBindBuffer(ss,names[0]);G.glBufferSubData(ss,0,length,packed)
            val t1=System.nanoTime()
            stats.upload+=t1-t0
            issue()
            C.glMemoryBarrier(C.GL_SHADER_STORAGE_BARRIER_BIT or C.GL_BUFFER_UPDATE_BARRIER_BIT)
            val fence=G.glFenceSync(G.GL_SYNC_GPU_COMMANDS_COMPLETE,0)
            if(fence==0L){errorFree();error("fence create")}
            val t2=System.nanoTime();stats.issue+=t2-t1
            try{
                while(true){
                    check()
                    when(G.glClientWaitSync(fence,G.GL_SYNC_FLUSH_COMMANDS_BIT,1_000_000L)){
                        G.GL_CONDITION_SATISFIED,G.GL_ALREADY_SIGNALED->break
                        G.GL_TIMEOUT_EXPIRED->kotlin.check(System.nanoTime()-t2<500_000_000L)
                        else->{errorFree();error("fence")}
                    }
                }
            }finally{G.glDeleteSync(fence)}
            val t3=System.nanoTime();stats.wait+=t3-t2
            check()
            G.glBindBuffer(ss,names[1])
            val buf=G.glMapBufferRange(ss,0,length,G.GL_MAP_READ_BIT) as? ByteBuffer
                ?:run{errorFree();error("map")}
            try{buf.order(ByteOrder.nativeOrder()).asIntBuffer().get(marks,dst,count)}
            finally{if(!G.glUnmapBuffer(ss)){errorFree();error("unmap")}}
            stats.read+=System.nanoTime()-t3
        }
    }
    override fun close(){
        upload=null
        // No GL objects shared. Release the context instead of touching any other renderer's display lifetime.
        val owned=ctx;val bound=surface
        surface=E.EGL_NO_SURFACE;ctx=E.EGL_NO_CONTEXT
        var ok=true
        try{
            if(owned!=E.EGL_NO_CONTEXT&&E.eglGetCurrentContext()==owned)
                ok=E.eglMakeCurrent(display,E.EGL_NO_SURFACE,E.EGL_NO_SURFACE,E.EGL_NO_CONTEXT)
        }finally{
            try{if(bound!=E.EGL_NO_SURFACE && !E.eglDestroySurface(display,bound))ok=false}
            finally{if(owned!=E.EGL_NO_CONTEXT && !E.eglDestroyContext(display,owned))ok=false}
        }
        if(!ok)throw RawGpu194.Lost195()
    }
    private companion object {
        const val Shader="""#version 310 es
precision highp float;
precision highp int;
layout(local_size_x=8,local_size_y=8)in;
layout(std430,binding=0)readonly buffer Pixels{uint src[];};
layout(std430,binding=1)writeonly buffer Codes{uint dst[];};
layout(std430,binding=2)readonly buffer Field{vec2 field[];};
#ifdef INDEX17
layout(std430,binding=3)readonly buffer Table{float values[1024];vec4 bins[4096];};
#else
layout(std430,binding=3)readonly buffer Table{float values[1024];float post[];};
#endif
uniform ivec2 bandSize,origin,fullSize,grid;
uniform vec4 strengths;
uniform float exposureStops,guard;
const uint CPU=0u;
vec2 coef(ivec2 at) {
 vec2 uv=clamp((vec2(at)+vec2(.5))/vec2(fullSize)*vec2(grid)-vec2(.5),vec2(0.),vec2(grid-1));
 ivec2 a=ivec2(uv),b=min(a+ivec2(1),grid-1);
 vec2 t=uv-vec2(a);
 vec2 p=field[a.y*grid.x+a.x],q=field[b.y*grid.x+a.x];
 vec2 l=p+(field[a.y*grid.x+b.x]-p)*t.x,h=q+(field[b.y*grid.x+b.x]-q)*t.x;
 return l+(h-l)*t.y;
}
float edge(int i){return values[768+i];}
int code(float v){
#ifdef INDEX17
 vec4 b=bins[clamp(int(v*4096.),0,4095)];
 bool upper=v>=b.z;
 int lo=int(b.x)+(upper?1:0);
 float left=upper?b.z:b.y,right=upper?b.w:b.z;
 if(lo>0&&abs(v-left)<=guard)return -1;
 if(lo<255&&abs(right-v)<=guard)return -1;
#else
 int lo=0,hi=255;
 for(int i=0;i<8;i++){
  int m=(lo+hi)/2;
  if(m<255&&v>=edge(m))lo=m+1;else hi=m;
 }
 if(lo>0&&abs(v-edge(lo-1))<=guard)return -1;
 if(lo<255&&abs(edge(lo)-v)<=guard)return -1;
#endif
 return lo;
}
#ifdef G43_GAMUT
// On uncertain input, return zero. The *unchanged* FP64 guard owns every zero.
// Restrict this experiment by numeric conditions only; no image identity tests.
float excess43(vec3 x){
 return max(max(max(x.r,x.g),x.b)-1.,-min(min(x.r,x.g),x.b));
}
vec3 rgb43(float L,vec2 ab){
 vec3 v=L+vec3(.3963377774*ab.x+.2158037573*ab.y,
               -.1055613458*ab.x-.0638541728*ab.y,
               -.0894841775*ab.x-1.2914855480*ab.y);
 v=v*v*v;
 return vec3(4.0767416621*v.x-3.3077115913*v.y+.2309699292*v.z,
            -1.2684380046*v.x+2.6097574011*v.y-.3413193965*v.z,
            -.0041960863*v.x-.7034186147*v.y+1.7076147010*v.z);
}
int checkedCode43(float v){
 if(isnan(v)||isinf(v))return -1;
 int c=code(v);
 if(c<0)return -1;
 if(c>0&&abs(v-edge(c-1))<=.00006103515625)return -1;
 if(c<255&&abs(v-edge(c))<=.00006103515625)return -1;
 return c;
}
uint escaped43(vec3 x){
 float hiErr=excess43(x);
 if(hiErr<.000032||hiErr>.75||any(lessThan(x,vec3(0.))))return CPU;
 vec3 lms=vec3(.4122214708*x.r+.5363325363*x.g+.0514459929*x.b,
               .2119034982*x.r+.6806995451*x.g+.1073969566*x.b,
               .0883024619*x.r+.2817188376*x.g+.6299787005*x.b);
 lms=pow(lms,vec3(1./3.));
 float L=.2104542553*lms.x+.7936177850*lms.y-.0040720468*lms.z;
 vec2 ab=vec2(1.9779984951*lms.x-2.4285922050*lms.y+.4505937099*lms.z,
              .0259040371*lms.x+.7827717662*lms.y-.8086757660*lms.z);
 float d=L-.5,a=.5+abs(d)+.4*length(ab),disc=a*a-2.*abs(d);
 if(abs(d)<.001||disc<.001)return CPU;
 float gray=.5*(1.+sign(d)*(a-sqrt(disc)));
 float lo=0.,hi=1.,loErr=excess43(rgb43(gray,vec2(0.)));
 for(int j=0;j<10;j++){
  float t=.5*(lo+hi);
  float e=excess43(rgb43(gray+(L-gray)*t,ab*t));
  if(abs(e-.000001)<.000016)return CPU;
  if(e<=.000001){lo=t;loErr=e;}else{hi=t;hiErr=e;}
 }
 float spread=hiErr-loErr;
 if(!(spread>.0001))return CPU;
 float t=lo+(hi-lo)*clamp(-loErr/spread,0.,1.);
 vec3 y=rgb43(gray+(L-gray)*t,ab*t);
 ivec3 c=ivec3(checkedCode43(y.r),checkedCode43(y.g),checkedCode43(y.b));
 if(any(lessThan(c,ivec3(0))))return CPU;
 return 0xff000000u|(uint(c.r)<<16u)|(uint(c.g)<<8u)|uint(c.b);
}
#endif
uniform float hslGuard;
const vec3 y709=vec3(.2126,.7152,.0722);
const vec3 y601=vec3(.299,.587,.114);
const float PI=3.141592653589793;
float un(float t) {return clamp(t,0.0,1.0);}
vec3 s01(vec3 c){return clamp(c,0.0,1.0);}
uint q(float x){return uint(floor(un(x)*255.0+0.5));}
vec3 q8(vec3 c){return vec3(q(c.r),q(c.g),q(c.b))/255.0;}
vec3 rgba(uint c){return vec3(c&255u,(c>>8)&255u,(c>>16)&255u)/255.0;}
uvec3 bytesRGB(uint c){return uvec3(c&255u,(c>>8)&255u,(c>>16)&255u);}
uint rgbaCode(vec3 v,uint a){return a|(q(v.b)<<16)|(q(v.g)<<8)|q(v.r);}
uint argbCode(vec3 v,uint a){return a|(q(v.r)<<16)|(q(v.g)<<8)|q(v.b);}
float smooth01(float t){t=un(t);return t*t*(3.0-2.0*t);}
float lin1(float x){return x<=.04045?x/12.92:pow((x+.055)/1.055,2.4);}
float enc1(float x){return x<=.0031308?x*12.92:1.055*pow(x,1.0/2.4)-.055;}
vec3 lin(vec3 c){return vec3(lin1(c.r),lin1(c.g),lin1(c.b));}
vec3 enc(vec3 c){return vec3(enc1(c.r),enc1(c.g),enc1(c.b));}
vec3 encSigned(vec3 c){return sign(c)*enc(abs(c));}
vec3 linSigned(vec3 c){return sign(c)*lin(abs(c));}
vec3 labIn(vec3 c){
    vec3 z=vec3(dot(c,vec3(.4122214708,.5363325363,.0514459929)),
        dot(c,vec3(.2119034982,.6806995451,.1073969566)),
        dot(c,vec3(.0883024619,.2817188376,.6299787005)));
    z=sign(z)*pow(abs(z),vec3(1.0/3.0));
    return vec3(dot(z,vec3(.2104542553,.7936177850,-.0040720468)),
        dot(z,vec3(1.9779984951,-2.4285922050,.4505937099)),
        dot(z,vec3(.0259040371,.7827717662,-.8086757660)));
}
vec3 labOut(vec3 c){
    vec3 z=vec3(c.x+.3963377774*c.y+.2158037573*c.z,
        c.x-.1055613458*c.y-.0638541728*c.z,c.x-.0894841775*c.y-1.2914855480*c.z);
    z=z*z*z;
    return vec3(dot(z,vec3(4.0767416621,-3.3077115913,.2309699292)),
        dot(z,vec3(-1.2684380046,2.6097574011,-.3413193965)),
        dot(z,vec3(-.0041960863,-.7034186147,1.7076147010)));
}
float excess(vec3 c){return max(max(c.r,max(c.g,c.b))-1.0,-min(c.r,min(c.g,c.b)));}
vec3 atGamut(vec3 lab,float gray,float t){return labOut(vec3(gray+(lab.x-gray)*t,lab.yz*t));}
vec3 gamut(vec3 c){
    float outErr=excess(c);
    if(outErr<=1.e-6)return c;
    vec3 v=labIn(c);
    float d=v.x-.5;
    float x=.5+abs(d)+.4*length(v.yz);
    float gray=.5*(1.0+sign(d)*(x-sqrt(max(0.0,x*x-2.0*abs(d)))));
    float low=0.0,high=1.0;
    float lowErr=excess(atGamut(v,gray,low)),highErr=outErr;
    for(int i=0;i<10;++i){
        float m=(low+high)*.5;
        float e=excess(atGamut(v,gray,m));
        if(e<=1.e-6){low=m;lowErr=e;}else{high=m;highErr=e;}
    }
    return atGamut(v,gray,low+(high-low)*un(-lowErr/max(highErr-lowErr,1.e-12)));
}
float angle(vec2 x) {return dot(x,x)<1.e-24?0.0:mod(atan(x.y,x.x)*180.0/PI+360.0,360.0);}
float lookup(int of,float x,int n) {
    float k=clamp(x,0.0,float(n-1)); int i=min(int(k),n-2);return post[of+i]+(post[of+i+1]-post[of+i])*(k-float(i));
}
vec3 config3(int a){return vec3(post[a],post[a+1],post[a+2]);}
vec3 develop(uvec3 c){
    vec3 x=vec3(post[64+int(c.r)],post[320+int(c.g)],post[576+int(c.b)]);
    int mode=int(post[0]);
    if(mode==0)return q8(x);
    vec3 l=labIn(lin(x));
    if((mode&1)!=0){
        float chroma=length(l.yz),h=angle(l.yz);
        l.x*=exp2(lookup(1554,h,361)*min(chroma/.04,1.0));
        float radians=(h+lookup(832,h,361))*PI/180.0;
        l.yz=chroma*max(0.0,1.0+lookup(1193,h,361))*vec2(cos(radians),sin(radians));
    }
    if((mode&2)!=0)l.yz=vec2(0);
    if((mode&8)!=0){
        float mi=post[20],w=post[21],s=1.0-smooth01((l.x-mi+w)/(1.25*w)),
            h=smooth01((l.x-mi+w*.25)/(1.25*w));
        l+=s*config3(22)+max(0.0,1.0-s-h)*config3(25)+h*config3(28)+config3(31);
    }else if((mode&4)!=0){
        float a=un(l.x+post[20]),y=1.0-a,k=.2+.8*sin(PI*un(l.x));
        l+=k*(y*y*config3(22)+2.0*a*y*config3(25)+a*a*config3(28));
    }
    vec3 linOut=labOut(l);
    if(any(isnan(linOut))||any(isinf(linOut))||excess(linOut)>-0.00002)return vec3(-1.);
    return enc(s01(linOut));
}

void main(){
 ivec2 at=ivec2(gl_GlobalInvocationID.xy);
 if(any(greaterThanEqual(at,bandSize)))return;
 int i=at.y*bandSize.x+at.x;
 uint p=src[i];
 if((p>>24u)!=255u){dst[i]=CPU;return;}
 vec3 rgb=vec3(values[(p>>16u)&255u],values[256u+((p>>8u)&255u)],values[512u+(p&255u)]);
 float y=rgb.r*.2126+rgb.g*.7152+rgb.b*.0722;
 vec2 g=coef(at+origin);
 float l=exp2(g.x*log2(max(y,1./65536.))+g.y+exposureStops*(1.-g.x));
 float q=pow(clamp(l,0.,1.),.45),v=1.-q;
 float stops=v*v*strengths.x+q*q*q*strengths.y;
 if(strengths.z!=0.||strengths.w!=0.){
   q=pow(clamp(y,0.,1.),.45);v=1.-q;
   float b=v*v*v,w=q*q*q; stops+=b*b*strengths.z+w*w*strengths.w;
 }
 if(stops!=0.){float k=exp2(stops);rgb*=k;y*=k;}
 rgb*=clamp(y,0.,1.)/max(1.e-7,y);
#ifdef G43_GAMUT
 if(!any(isnan(rgb))&&!any(isinf(rgb))&&any(greaterThan(rgb,vec3(1.000001+guard)))){
   dst[i]=escaped43(rgb);return;
 }
#endif
 if(any(isnan(rgb))||any(isinf(rgb))||any(greaterThan(rgb,vec3(1.000001-guard)))||
     any(lessThan(rgb,vec3(-.000001+guard)))){dst[i]=CPU;return;}
 ivec3 c=ivec3(code(rgb.r),code(rgb.g),code(rgb.b));
 if(any(lessThan(c,ivec3(0)))){dst[i]=CPU;return;}
 vec3 last=develop(uvec3(c));
 vec3 dist=abs(fract(last*255.)-.5);
 if(any(isnan(last))||any(isinf(last))||any(lessThan(last,vec3(0.)))||any(lessThanEqual(dist,vec3(hslGuard)))){
  dst[i]=0x01000000u|(uint(c.r)<<16u)|(uint(c.g)<<8u)|uint(c.b);return;
 }
 dst[i]=argbCode(last,0xff000000u);
}

"""
    }
}
