
package com.nikonlink.app.camera.gallery.studio.finish

import android.graphics.Bitmap
import com.nikonlink.app.camera.gallery.export.CubeLut
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES30 as G
import android.opengl.GLES31 as C
import java.io.Closeable
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Existing source-range writer calls this with one upright band at a time. No frame-sized coefficients. */
internal object AesBandGpu {
    private const val GLES3=0x40
    private const val STORAGE=0x90D2
    private const val MAX_CELLS=1_500_000
    private const val PHOTO_SLOT_PIXELS=196608
    // Fixed per-ticket private scratch: no aliasing between the original upload,
    // selected indices and output; neither source dimensions nor image size grow it.
    private class NativeGuardTicket12(params:AesCoefficients,channel79:Boolean,bulkEnabled91:Boolean, reuse106:Boolean){
        val ticket106=if(reuse106)try{ByteBuffer.allocateDirect(272*1024)}catch(_:OutOfMemoryError){null}else null
        var ready106=false
        val capacity=8192
        val parameters=params.curves+params.affine+params.grid
        val indices=ByteBuffer.allocateDirect(capacity*4).order(ByteOrder.nativeOrder())
        val output=ByteBuffer.allocateDirect(capacity*4).order(ByteOrder.nativeOrder())
        val index=indices.asIntBuffer()
        val values=output.asIntBuffer()
        val proposal=if(channel79)ByteBuffer.allocateDirect(capacity*4).order(ByteOrder.nativeOrder()) else null
        val codes=proposal?.asIntBuffer()
        val bulk91=if(bulkEnabled91)AesBulk91(capacity) else null
    }
    private const val Shader="""
#version 310 es
precision highp float;
precision highp int;
precision highp sampler3D;
layout(local_size_x=8, local_size_y=8) in;
layout(std430, binding=0) readonly buffer PixelsIn { uint inputPixels[]; };
layout(std430, binding=1) writeonly buffer PixelsOut { uint outputPixels[]; };
layout(std430, binding=2) readonly buffer Params { float coeff[]; };
uniform ivec2 uBand;
uniform ivec2 uOrigin;
uniform ivec2 uFull;
uniform ivec4 uDims;
uniform vec2 uStrength;
uniform int uVolumeMode;
uniform float uQuantGuardInCodes;
uniform sampler3D uVolume0,uVolume1,uVolume2;
float lookupCurve(int ch,float s) {
    float coord=clamp(s,0.0,1.0)*float(uDims.x-1);
    int i=min(int(coord),uDims.x-2);
    return mix(coeff[ch*uDims.x+i],coeff[ch*uDims.x+i+1],coord-float(i));
}
float node(int c,ivec3 g) {
    return coeff[3*uDims.x+12+((c*uDims.y+g.z)*uDims.z+g.y)*uDims.w+g.x];
}
float sliceRaw(int c,vec3 rawCoord) {
    ivec3 mx=ivec3(uDims.w-1,uDims.z-1,uDims.y-1);
    vec3 q=clamp(rawCoord,vec3(0.0),vec3(mx));
    ivec3 a=ivec3(q), b=min(a+ivec3(1),mx);
    vec3 f=q-vec3(a);
    float l=mix(mix(node(c,a),node(c,ivec3(b.x,a.y,a.z)),f.x),
                mix(node(c,ivec3(a.x,b.y,a.z)),node(c,ivec3(b.x,b.y,a.z)),f.x),f.y);
    float h=mix(mix(node(c,ivec3(a.x,a.y,b.z)),node(c,ivec3(b.x,a.y,b.z)),f.x),
                mix(node(c,ivec3(a.x,b.y,b.z)),node(c,b),f.x),f.y);
    return mix(l,h,f.z);
}
// The same FP32 volume, with full precision interpolation rather than device-specific
// fixed-point sampler weights. Bounded point lookup uses absolute image coordinates.
vec4 lerp4(vec4 a,vec4 b,float w){return a+(b-a)*w;}
vec4 volumeFp32(sampler3D t,vec3 rawCoord){
    ivec3 hi=ivec3(uDims.w-1,uDims.z-1,uDims.y-1);
    vec3 q=clamp(rawCoord,vec3(0.),vec3(hi));
    ivec3 a=ivec3(q),b=min(a+ivec3(1),hi);
    vec3 f=q-vec3(a);
    vec4 low=lerp4(lerp4(texelFetch(t,a,0),texelFetch(t,ivec3(b.x,a.y,a.z),0),f.x),
        lerp4(texelFetch(t,ivec3(a.x,b.y,a.z),0),texelFetch(t,ivec3(b.x,b.y,a.z),0),f.x),f.y);
    vec4 high=lerp4(lerp4(texelFetch(t,ivec3(a.x,a.y,b.z),0),texelFetch(t,ivec3(b.x,a.y,b.z),0),f.x),
        lerp4(texelFetch(t,ivec3(a.x,b.y,b.z),0),texelFetch(t,b,0),f.x),f.y);
    return lerp4(low,high,f.z);
}
vec3 applyRow(vec4 a, int c, vec3 src, vec3 strength) {
    vec4 d=tanh(a);
    vec3 co=d.rgb*strength.y;
    co[c]=exp2(strength.x*d[c]);
    float v=dot(co,src)+strength.z*d.w;
    return vec3(v);
}
void main() {
    ivec2 p=ivec2(gl_GlobalInvocationID.xy);
    if(any(greaterThanEqual(p,uBand)))return;
    int i=p.y*uBand.x+p.x;
    uint word=inputPixels[i];
    vec3 src=vec3(float((word>>16u)&255u),float((word>>8u)&255u),float(word&255u))/255.0;
    if(uStrength.x==0.0){outputPixels[i]=word;return;}
    vec3 c=vec3(lookupCurve(0,src.r),lookupCurve(1,src.g),lookupCurve(2,src.b));
    vec3 global;
    for(int ch=0;ch<3;ch++){
        int j=3*uDims.x+4*ch;
        global[ch]=applyRow(vec4(coeff[j],coeff[j+1],coeff[j+2],coeff[j+3]),ch,c,vec3(2.0,.25,.10)).x;
    }
    vec3 raw=global;
    if(uStrength.y>0.0){
        vec2 uv=(vec2(p+uOrigin)+vec2(.5))/vec2(uFull);
        float y=dot(src,vec3(.2126,.7152,.0722));
        vec3 q=vec3(uv,clamp(y,0.0,1.0))*vec3(uDims.w,uDims.z,uDims.y)-vec3(.5);
        vec3 corrected;
        vec3 uvw=vec3(uv,clamp(y,0.0,1.0));
        for(int ch=0;ch<3;ch++){
            int j=4*ch;
            vec4 raw;
            if(uVolumeMode==2){
                if(ch==0)raw=volumeFp32(uVolume0,q);
                else if(ch==1)raw=volumeFp32(uVolume1,q);
                else raw=volumeFp32(uVolume2,q);
            }else if(uVolumeMode!=0){
                if(ch==0)raw=texture(uVolume0,uvw);
                else if(ch==1)raw=texture(uVolume1,uvw);
                else raw=texture(uVolume2,uvw);
            }else raw=vec4(sliceRaw(j,q),sliceRaw(j+1,q),sliceRaw(j+2,q),sliceRaw(j+3,q));
            corrected[ch]=applyRow(raw,ch,global,vec3(1.5,.20,.12)).x;
        }
        raw=global+uStrength.y*(corrected-global);
    }
    vec3 unbounded=src+uStrength.x*(raw-src);
    bool invalid=any(isnan(unbounded))||any(isinf(unbounded));
    vec3 scaled=clamp(unbounded,0.0,1.0)*255.0;
    // A zero word is an explicit CPU marker whenever this exact-guard experiment is enabled.
    if(uQuantGuardInCodes>0.0&&((word>>24u)!=255u||invalid||any(isnan(scaled))||any(isinf(scaled))||
        any(lessThanEqual(abs(fract(scaled)-vec3(.5)),vec3(uQuantGuardInCodes))))){
        outputPixels[i]=0u;return;
    }
    uvec3 outPx=uvec3(roundEven(scaled));
    outputPixels[i]=(word&0xff000000u)|(outPx.r<<16u)|(outPx.g<<8u)|outPx.b;
}
"""
    private const val PhotoCubeShaderCode="""
// Both Aes and Cube operate on the original intermediate quantized sRGB code.
layout(std430,binding=3) readonly buffer PhotoCube { float photo[]; };
uniform int photoSize;
vec3 cubeEntry(ivec3 k) {
    int i=3*((k.z*photoSize+k.y)*photoSize+k.x);
    return vec3(photo[i],photo[i+1],photo[i+2]);
}
uint cubeResult(uvec3 code) {
    vec3 p=(vec3(code)/255.0)*float(photoSize-1);
    ivec3 i=clamp(ivec3(p),ivec3(0),ivec3(photoSize-1));
    ivec3 j=min(i+ivec3(1),ivec3(photoSize-1));
    vec3 f=p-vec3(i), r=vec3(1.)-f;
    vec3 sum=cubeEntry(i)*((r.x*r.y)*r.z);
    sum+=cubeEntry(ivec3(j.x,i.y,i.z))*((f.x*r.y)*r.z);
    sum+=cubeEntry(ivec3(i.x,j.y,i.z))*((r.x*f.y)*r.z);
    sum+=cubeEntry(ivec3(j.x,j.y,i.z))*((f.x*f.y)*r.z);
    sum+=cubeEntry(ivec3(i.x,i.y,j.z))*((r.x*r.y)*f.z);
    sum+=cubeEntry(ivec3(j.x,i.y,j.z))*((f.x*r.y)*f.z);
    sum+=cubeEntry(ivec3(i.x,j.y,j.z))*((r.x*f.y)*f.z);
    sum+=cubeEntry(j)*((f.x*f.y)*f.z);
    vec3 v=clamp(sum,vec3(0.),vec3(1.))*255.;
    // 0x01 carries an exact opaque Aes code; CPU resolves only the uncertain Cube.
    // 0x00 is the existing guard denoting exact CPU Aes then CPU Cube.
    if(any(isnan(sum))||any(isinf(sum))||any(isnan(v))||any(isinf(v))||
        any(lessThanEqual(abs(fract(v)-vec3(.5)),vec3(.008))))
        return 0x01000000u|(code.r<<16u)|(code.g<<8u)|code.b;
    uvec3 t=uvec3(v+vec3(.5));
    return 0xff000000u|(t.r<<16u)|(t.g<<8u)|t.b;
}
"""
    private const val Risk79="""
    if(uQuantGuardInCodes>0.0) {
        if((word>>24u)!=255u||invalid||any(isnan(scaled))||any(isinf(scaled))){
            outputPixels[i]=0u;return;
        }
        vec3 gap76=abs(fract(scaled)-vec3(.5));
        if(any(lessThanEqual(gap76,vec3(uQuantGuardInCodes)))) {
            // Never shrink the existing guard. Use twice the radius for companion channels
            // of an already-selected pixel, and still evaluate the entire photo LUT on CPU.
            bvec3 fix76=lessThanEqual(gap76,vec3(2.0*uQuantGuardInCodes));
            uint mask76=(fix76.r?4u:0u)|(fix76.g?2u:0u)|(fix76.b?1u:0u);
            uvec3 proposal76=uvec3(roundEven(scaled));
            outputPixels[i]=((8u|mask76)<<24u)|(proposal76.r<<16u)|(proposal76.g<<8u)|proposal76.b;
            return;
        }
    }
"""
    private fun guardedCore246(channel79:Boolean):String =
        if(!channel79)Shader else {
            val start=Shader.indexOf("    if(uQuantGuardInCodes>0.0&&")
            val end=Shader.indexOf("    uvec3 outPx=",start)
            check(start>=0 && end>start)
            Shader.replaceRange(start,end,Risk79)
        }
    private fun shaderWithPhotoCube(guardBitset:Boolean,channel79:Boolean):String {
        check(!channel79 || !guardBitset)
        val core=guardedCore246(channel79)
        val staged=core
            .replace("void main() {",PhotoCubeShaderCode + "\nvoid main() {")
            .replace("outputPixels[i]=(word&0xff000000u)|(outPx.r<<16u)|(outPx.g<<8u)|outPx.b;",
                "outputPixels[i]=cubeResult(outPx);")
        if(!guardBitset)return staged
        // One uint per 32 published words appended to the same output SSBO. No
        // additional binding or extra map. Bit 31 is a regular unsigned index.
        return staged.replace("writeonly buffer PixelsOut","buffer PixelsOut")
            .replace("void main() {","void noteGuard(int i) { atomicOr(outputPixels[uBand.x*uBand.y+(i>>5)],1u<<uint(i&31)); }\nvoid main() {")
            .replace("outputPixels[i]=0u;return;","outputPixels[i]=0u;noteGuard(i);return;")
            .replace("outputPixels[i]=cubeResult(outPx);","uint wordOut=cubeResult(outPx);outputPixels[i]=wordOut;if((wordOut>>24u)==1u)noteGuard(i);")
    }
    // Separate program so enabling the trial cannot change the original Aes arithmetic,
    // quantization or choice of guard pixels. Only the 0x01 marker is eligible.
    private const val ExactPhoto14 = """
#version 320 es
precision highp float;
precision highp int;
layout(local_size_x=8,local_size_y=8) in;
layout(std430,binding=1) buffer Output14 { uint pixels[]; };
layout(std430,binding=3) readonly buffer Table14 { float lut[]; };
uniform ivec2 extent;
uniform int side;
uniform int verifyOffset;
vec3 entry14(ivec3 c) {
    int p=((c.z*side+c.y)*side+c.x)*3;
    return vec3(lut[p],lut[p+1],lut[p+2]);
}
void main(){
    ivec2 at=ivec2(gl_GlobalInvocationID.xy);
    if(any(greaterThanEqual(at,extent)))return;
    int pos=at.y*extent.x+at.x;
    uint word=pixels[pos];
    if((word>>24u)!=1u)return;
    int base=side*side*side*3;
    precise vec3 p=vec3(lut[base+int((word>>16u)&255u)],
                        lut[base+int((word>>8u)&255u)],lut[base+int(word&255u)]);
    ivec3 i=clamp(ivec3(p),ivec3(0),ivec3(side-1));
    ivec3 j=min(i+ivec3(1),ivec3(side-1));
    precise vec3 f=p-vec3(i);
    precise vec3 r=vec3(1.)-f;
    precise vec3 sum=entry14(i)*((r.x*r.y)*r.z);
    sum=sum+entry14(ivec3(j.x,i.y,i.z))*((f.x*r.y)*r.z);
    sum=sum+entry14(ivec3(i.x,j.y,i.z))*((r.x*f.y)*r.z);
    sum=sum+entry14(ivec3(j.x,j.y,i.z))*((f.x*f.y)*r.z);
    sum=sum+entry14(ivec3(i.x,i.y,j.z))*((r.x*r.y)*f.z);
    sum=sum+entry14(ivec3(j.x,i.y,j.z))*((f.x*r.y)*f.z);
    sum=sum+entry14(ivec3(i.x,j.y,j.z))*((r.x*f.y)*f.z);
    sum=sum+entry14(j)*((f.x*f.y)*f.z);
    if(any(isnan(sum))||any(isinf(sum)))return;
    precise vec3 scaled=clamp(sum,vec3(0.),vec3(1.))*255.;
    precise vec3 rounded=scaled+vec3(.5);
    uvec3 t=uvec3(rounded);
    if(verifyOffset!=0)pixels[verifyOffset+pos]=word;
    pixels[pos]=0x02000000u|(t.r<<16u)|(t.g<<8u)|t.b;
}
"""
    private val GuideAuditShader="""
#version 310 es
precision highp float;
precision highp int;
layout(local_size_x=8,local_size_y=8)in;
layout(std430,binding=0)readonly buffer Pixels{uint src[];};
layout(std430,binding=1)writeonly buffer Codes{uint dst[];};
layout(std430,binding=2)readonly buffer Field{vec2 field[];};
#ifdef INDEX17
layout(std430,binding=3)readonly buffer Table{float values[1024];vec4 bins[4096];};
#else
layout(std430,binding=3)readonly buffer Table{float values[];};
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
 dst[i]=0xff000000u|(uint(c.r)<<16u)|(uint(c.g)<<8u)|uint(c.b);
}

"""

    /** Ownership stays with this ticket; the bounded worker/session does not outlive close(). */
    internal class TicketSession(private val params:AesCoefficients,private val route:AesColorRoute,
                                 private val persistent:Boolean,private val postCube:CubeLut?=null):Closeable {
        private var session:Session?=null // accessed on exactly the selected owning thread
        internal var exitedOnRealCadence=false; private set
        private fun <T> onOwner(trace:ExportPerf.Trace?,checkpoint:()->Unit,drop:(T)->Unit={},
                                run:(()->Unit)->T):T {
            if(!persistent)return run(checkpoint)
            return TicketGpuOwner11.call(checkpoint,drop=drop){alive->
                if(trace==null)run(alive)else ExportPerf.record(trace){run(alive)}
            }
        }
        fun render(src:Bitmap,style:AesLook,x:Int,y:Int,w:Int,h:Int,checkpoint:()->Unit,inject:Boolean):Bitmap? {
            val trace=ExportPerf.current()
            return onOwner(trace,checkpoint,{bmp:Bitmap?->bmp?.recycle()}){alive->
                val s=session?:Session(params,route,persistent,postCube).also{session=it}
                if(persistent)trace?.count("aes11OwnerBandJobs",1)
                s.render(src,style,x,y,w,h,alive,inject).also{exitedOnRealCadence=s.exitedOnRealCadence}
            }
        }
        fun renderPacked18(src:Raw12PrefixBand18,style:AesLook,x:Int,y:Int,w:Int,h:Int,checkpoint:()->Unit,inject:Boolean):Bitmap? {
            check(route.ready&&route.quantMilliCode>0&&postCube!=null)
            val trace=ExportPerf.current()
            return onOwner(trace,checkpoint,{b:Bitmap?->b?.recycle()}){alive->
                val s=session?:Session(params,route,persistent,postCube).also{session=it}
                if(persistent)trace?.count("aes11OwnerBandJobs",1)
                s.renderPacked18(src,style,x,y,w,h,alive,inject).also{exitedOnRealCadence=s.exitedOnRealCadence}
            }
        }
        fun auditGuide(src:Bitmap,top:Int,guide:BasicTone.Guide,adjust:BasicAdjust,trace:ExportPerf.Trace,checkpoint:()->Unit) =
            onOwner(trace,checkpoint){alive->session?.auditGuide(src.width,src.height,src,null,top,guide,adjust,trace,alive)}
        fun auditGuidePacked(src:IntArray,width:Int,height:Int,top:Int,guide:BasicTone.Guide,
                            adjust:BasicAdjust,trace:ExportPerf.Trace,checkpoint:()->Unit) =
            // Synchronous ticket owner handoff. The caller owns the read-only, CRC-verified source until return.
            onOwner(trace,checkpoint){alive->session?.auditGuide(width,height,null,src,top,guide,adjust,trace,alive)}
        override fun close(){
            if(!persistent){session?.close();session=null;return}
            TicketGpuOwner11.call({},interruptible=false){_ ->
                try{session?.close()}finally{session=null}
            }
        }
    }

    // Independent guide-only GLES session. Reuse the RAW shader and guard, never
    // create an Aes graph or a second ticket. The outer render owns the lease.
    internal class WindowGuide15(private val route:AesColorRoute):Closeable {
        private var owner:Session?=null
        private var disabled=false
        fun evaluate(lease:ExportPressure.RenderLease,capacity:Long,p:IntArray,w:Int,h:Int,top:Int,
            field:BasicTone.Guide,a:BasicAdjust,trace:ExportPerf.Trace,checkpoint:()->Unit):IntArray? {
            if(disabled || !lease.stillFits())return null
            val s=owner?:Session(null,route,false,null).also{session->
                owner=session
                try{session.attachGuide15(lease,capacity)}catch(ex:RuntimeException){
                    if(ex is java.util.concurrent.CancellationException)throw ex
                    disabled=true;close();trace.count("jpegGuide15Unavailable",1);return null
                }
            }
            return s.auditGuide(w,h,null,p,top,field,a,trace,checkpoint)
        }
        override fun close(){owner?.close();owner=null}
    }

    private class Session(private val aesParams:AesCoefficients?,private val route:AesColorRoute,
                          private val persistent:Boolean,private val postCube:CubeLut?):Closeable {
        private val params get()=requireNotNull(aesParams)
        fun attachGuide15(lease:ExportPressure.RenderLease,capacity:Long){
            check(aesParams==null && capacity in 1L..6000000L)
            claim=lease
            claimedBandPixels=capacity
            setup()
        }
        private val owner=Thread.currentThread()
        private val display=EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        private var ctx=EGL14.EGL_NO_CONTEXT
        private var surface=EGL14.EGL_NO_SURFACE
        private var program=0
        private var paramBuffer=0
        private var photoCubeBuffer=0
        private var exactRequested14=false
        private var exactProgram14=0
        private var verify14=false
        private var verifyWords14:IntArray?=null
        private var photoMemo:PhotoCubeMemo?=null
        private var batch19:PhotoBatch19?=null
        // Diagnostic modes 1 compare, 2 commit, 3 simulate post-scan rejection.
        private var mode121=0L
        private var useRaw12GuardBitset=false
        private var guardWords12:IntArray?=null
        private var guardZero12:ByteBuffer?=null
        private val photoCubeBytes=(postCube?.size?:0).let{12L*it*it*it}
        private val cachedUniforms=HashMap<String,Int>()
        private fun uniform(name:String) =
            if(persistent)cachedUniforms.getOrPut(name){G.glGetUniformLocation(program,name)}
            else G.glGetUniformLocation(program,name)
        private val repair246=route.guard147?.takeIf {
            it.mode246!=0 && !persistent && postCube==null && route.quantMilliCode>0 && !it.strict229
        }
        private val volumes=IntArray(3)
        private var useVolumes=false
        private var failed=false
        private var checking=false
        private var guideProgram=0
        private var guideField=0
        private var guideTable=0
        private var indexed17=false
        private var nonnegative17=false
        private var guideAuditFailed=false
        private var guideFence24:GuideFence24?=null
        private var recoveryTrace24:ExportPerf.Trace?=null
        private var awaitingAudit24=false
        // Session/owner-only PAIR65 diagnostics. No job state, asset reads or GL queries.
        private var fences65=0
        private var polls65=0
        private var timeouts65=0
        private var slowFirst65=0
        private var firstTimeouts65=0
        private var pollNs65=0L
        private var firstNs65=0L
        private var maxFirstNs65=0L
        private var direct65=0
        private var errors65=0

        private fun pollGuide24(handle:Long):GuideFence24.Wait {
            val state=G.glClientWaitSync(handle,0,0L)
            if(G.glGetError()!=G.GL_NO_ERROR)return GuideFence24.Wait.ERROR
            return when(state){
                G.GL_ALREADY_SIGNALED,G.GL_CONDITION_SATISFIED -> GuideFence24.Wait.SIGNAL
                G.GL_TIMEOUT_EXPIRED -> GuideFence24.Wait.PENDING
                else -> GuideFence24.Wait.ERROR
            }
        }
        private var uploadedGuide:BasicTone.Guide?=null
        private var uploadedBasic:BasicAdjust?=null
        private var rawAuditInput:ByteBuffer?=null
        private val rawGuideBuffers12=IntArray(2)
        private var rawGuideCapacity12=0
        private val rawGuideUniforms12=HashMap<String,Int>()

        // Called by the context owner after the previous fence/map was retired. The budget
        // for two full-band SSBOs is the same as the former per-chunk temporary pair.
        private fun guideBuffers12(bytes:Int,trace:ExportPerf.Trace):IntArray {
            require(bytes>0&&bytes.toLong()<=4*claimedBandPixels)
            if(rawGuideBuffers12[0]==0){
                G.glGenBuffers(2,rawGuideBuffers12,0)
                check(rawGuideBuffers12.all{it!=0})
                trace.count("raw12GuideOwnedBufferPairs",1)
            }
            if(bytes>rawGuideCapacity12){
                G.glBindBuffer(STORAGE,rawGuideBuffers12[0])
                G.glBufferData(STORAGE,bytes,null,G.GL_STREAM_DRAW)
                G.glBindBuffer(STORAGE,rawGuideBuffers12[1])
                G.glBufferData(STORAGE,bytes,null,G.GL_STREAM_READ)
                check(G.glGetError()==G.GL_NO_ERROR)
                rawGuideCapacity12=bytes
                trace.count("raw12GuidePairedBufferGrowth",1)
                trace.maximum("raw12GuidePairBytes",bytes*2L)
            }else trace.count("raw12GuideBufferReuse",1)
            return rawGuideBuffers12
        }
        // A bin holds at most one transition. Save the exact old code at its
        // start plus the previous, next and following FP32 edges, never a fit.
        private fun indexedTable17(t:FloatArray):FloatArray? {
            if(t.size!=1023)return null
            for(i in 768..1022){
                val e=t[i]
                if(!(e>0f&&e<1f)||i>768&&e-t[i-1]<1f/4096f)return null
            }
            val out=t.copyOf(1024+4*4096)
            var lo=0
            for(bin in 0 until 4096){
                while(lo<255&&t[768+lo]<=bin/4096f)lo++
                val k=1024+4*bin
                out[k]=lo.toFloat()
                out[k+1]=if(lo>0)t[767+lo] else -1f
                out[k+2]=if(lo<255)t[768+lo] else 2f
                out[k+3]=if(lo<254)t[769+lo] else 2f
            }
            return out
        }
        private fun rawAuditSetup(guide:BasicTone.Guide,adjust:BasicAdjust,trace:ExportPerf.Trace) {
            val table=if(uploadedBasic!=adjust)BasicTone.gpuAuditTables(adjust)else null
            // The three sRGB tables are nonnegative. The guide only scales them
            // by exp2(stops) and clamped luma / max(epsilon,luma), so neither
            // GPU nor FP64 reference can cross the negative gamut boundary.
            // Keep the upper-gamut test and *all* code edge guards unchanged.
            val positive=adjust.sample.run { red in 0f..16f && green in 0f..16f && blue in 0f..16f }
            if(guideProgram==0)nonnegative17=positive&&trace.value("nonnegative17")==1L
            check(!nonnegative17 || positive)
            val first17=guideProgram==0&&route.raw12Product&&trace.value("rawGuideIndex17")==1L
            val expanded=if((indexed17||first17)&&table!=null)indexedTable17(table)else null
            if(guideProgram==0){
                indexed17=expanded!=null
                if(first17&&!indexed17)trace.count("rawIndex17Rejected",1)
                val s=C.glCreateShader(C.GL_COMPUTE_SHADER)
                try{
                    check(s!=0)
                    val source=GuideAuditShader.trimStart().let{
                        if(nonnegative17)it.replace("vec3(-.000001+guard)","vec3(0.)") else it
                    }
                    val src43=if(route.jpegStream15 && trace.value("gamut43")==1L) {
                        source.replaceFirst("#version 310 es","#version 310 es\n#define G43_GAMUT 1")
                    } else source
                    C.glShaderSource(s,if(indexed17)src43.replaceFirst("#version 310 es",
                        "#version 310 es\n#define INDEX17 1")else src43)
                    C.glCompileShader(s)
                    val a=IntArray(1)
                    C.glGetShaderiv(s,C.GL_COMPILE_STATUS,a,0);check(a[0]==G.GL_TRUE){C.glGetShaderInfoLog(s)}
                    guideProgram=C.glCreateProgram();C.glAttachShader(guideProgram,s);C.glLinkProgram(guideProgram)
                    C.glGetProgramiv(guideProgram,C.GL_LINK_STATUS,a,0);check(a[0]==G.GL_TRUE){C.glGetProgramInfoLog(guideProgram)}
                    val f=IntArray(2);G.glGenBuffers(2,f,0);guideField=f[0];guideTable=f[1]
                }finally{C.glDeleteShader(s)}
            }
            if(uploadedGuide!==guide){
                val n=guide.a.size
                val p=ByteBuffer.allocateDirect(n*8).order(ByteOrder.nativeOrder()).asFloatBuffer()
                for(k in 0 until n)p.put(guide.a[k].toFloat()).put(guide.b[k].toFloat())
                p.rewind()
                G.glBindBuffer(STORAGE,guideField);G.glBufferData(STORAGE,n*8,p,G.GL_STATIC_DRAW)
                uploadedGuide=guide
                trace.count("rawGuideGpuAuditFieldUploadBytes",(n*8).toLong())
            }
            if(table!=null){
                val t=if(indexed17)checkNotNull(expanded)else table
                if(indexed17)trace.count("rawIndex17Tables",1)
                val p=ByteBuffer.allocateDirect(t.size*4).order(ByteOrder.nativeOrder()).asFloatBuffer()
                p.put(t).rewind()
                G.glBindBuffer(STORAGE,guideTable);G.glBufferData(STORAGE,t.size*4,p,G.GL_STATIC_DRAW)
                uploadedBasic=adjust
            }
            check(G.glGetError()==G.GL_NO_ERROR)
        }
        internal fun auditGuide(w:Int,sourceRows:Int,src:Bitmap?,packed:IntArray?,top:Int,guide:BasicTone.Guide,a:BasicAdjust,trace:ExportPerf.Trace,
                                checkpoint:()->Unit):IntArray? {
            if(a.contrast!=0f||a.saturation!=0f||a.vibrance!=0f){
                trace.count("rawGuideGpuAuditExcludedColorMath",1);return null
            }
            fun decision():ExportPressure.ReadyDecision =
                if(route.ready)ExportPressure.readyAesDecision()
                else ExportPressure.ReadyDecision(ExportPressure.queuedMonitorPressure(),"OriginalPassive",0)
            fun permitted(observed:ExportPressure.ReadyDecision) =
                observed.pressure==QueuedMonitorPressure.PASSIVE||
                    (route.ready&&observed.pressure==QueuedMonitorPressure.READY)
            val n=w.toLong()*sourceRows
            require((src==null)!=(packed==null)&&n in 1..Int.MAX_VALUE.toLong())
            require(packed==null||packed.size>=n.toInt())
            if(guideAuditFailed||failed||(aesParams!=null&&(program==0||!qualified))||n>claimedBandPixels||claim?.stillFits()!=true){
                trace.count("rawGuideGpuAuditNoEligibleOwner",1);return null
            }
            val initial=decision()
            if(!permitted(initial)){
                trace.count("rawGuideGpuDeferred"+initial.reason,1);return null
            }
            require(w==guide.sourceWidth&&top>=0&&top.toLong()+sourceRows<=guide.sourceHeight)
            val probe65=com.nikonlink.app.BuildConfig.DEBUG && com.nikonlink.app.BuildConfig.NLINK_HTP14 &&
                packed!=null && route.jpegStream15 && trace.value("pair50Prepare")==1L

            try {
                checkpoint()
                val recovery=guideFence24 ?: if(route.jpegStream15&&aesParams==null&&packed!=null&&
                    com.nikonlink.app.BuildConfig.DEBUG&&com.nikonlink.app.BuildConfig.NLINK_HTP14&&
                    trace.value("guideRecover24")==1L){
                    recoveryTrace24=trace
                    GuideFence24(trace.value("guideTimeout24")==1L).also{guideFence24=it}
                }else null
                // Non-null zero codes are the original CPU repair sentinels. This also
                // preserves the one-slot JPEG scheduler across a transient timeout.
                fun cpuOnly24(codes:IntArray):IntArray {
                    codes.fill(0)
                    trace.count("jpegWindow15Scalar",n)
                    trace.count("guide24ScalarBands",1)
                    return codes
                }
                if(recovery!=null&&recovery.pinned){
                    // No parameter upload, storage growth, map or dispatch before this.
                    val status=around{
                        recovery.beforeUpload(System.nanoTime(),::pollGuide24){
                            G.glDeleteSync(it)
                            check(G.glGetError()==G.GL_NO_ERROR)
                        }
                    }
                    when(status){
                        GuideFence24.Result.SCALAR -> {
                            trace.count("guide24Busy",1)
                            return cpuOnly24(IntArray(n.toInt()))
                        }
                        GuideFence24.Result.STOP -> {
                            guideAuditFailed=true
                            trace.count("guide24Stopped",1)
                            return null
                        }
                        GuideFence24.Result.READY -> {
                            trace.count("guide24Retired",1)
                            awaitingAudit24=true
                            checkpoint()
                        }
                    }
                }
                around{ExportPerf.measure(trace,"rawGuideGpuAuditParams"){rawAuditSetup(guide,a,trace)}}
                val out=IntArray(n.toInt())
                if(src!=null)ExportPerf.measure(trace,"raw12BasicGpuBitmapInputCopy"){src.getPixels(out,0,w,0,0,w,sourceRows)}
                else trace.count("raw12BasicGpuPackedInputPixels",n)
                var row=0
                fun stopPartial(reason:String):IntArray? {
                    if(!trace.raw12KeepGuideProgress||row==0){
                        trace.count("rawGuideGpuDiscardedPartialPixels",w.toLong()*row)
                        return null
                    }
                    // In the Bitmap lane out also contains the source of future rows. Mark those
                    // rows as CPU explicitly; never commit source pixels or failed GPU output.
                    java.util.Arrays.fill(out,row*w,out.size,0)
                    trace.count("raw12GuidePreservedRows",row.toLong())
                    trace.count("raw12GuideDeferredTailRows",(sourceRows-row).toLong())
                    trace.count("raw12GuidePartialBand"+reason,1)
                    return out
                }
                while(row<sourceRows){
                    checkpoint()
                    val at=decision()
                    if(!permitted(at)||claim?.stillFits()!=true){
                        trace.count("rawGuideGpuDeferred"+at.reason,1)
                        return stopPartial("UponAdmission")
                    }
                    val bounded=at.pressure==QueuedMonitorPressure.READY
                    if(bounded&&lastReadyDone!=0L&&System.nanoTime()-lastReadyDone<readyBudget.paceNs(at.backlog,readySignals)){
                        Thread.sleep(1);continue
                    }
                    val height=if(bounded)minOf(sourceRows-row,readyBudget.rows(w,at.backlog,readySignals))else sourceRows-row
                    val cells=w*height
                    val bytes=cells*4
                    val started=System.nanoTime()
                    val okay=around {
                        val buf=rawAuditInput?.takeIf{it.capacity()>=bytes} ?: ByteBuffer.allocateDirect(bytes)
                            .order(ByteOrder.nativeOrder()).also{rawAuditInput=it}
                        buf.clear();buf.limit(bytes)
                        val input=buf.asIntBuffer()
                        if(packed!=null||trace.raw12BandsPacked!=0)ExportPerf.measure(trace,"raw12BasicGpuOwnedUploadPack"){
                            input.put(packed?:out,row*w,cells).rewind()
                        }else input.put(out,row*w,cells).rewind()
                        val reuse=aesParams==null||route.raw12Product||trace.raw12ReuseGuideBuffers
                        val names=if(reuse)guideBuffers12(bytes,trace) else IntArray(2).also{G.glGenBuffers(2,it,0)}
                        try{
                            G.glBindBuffer(STORAGE,names[0])
                            if(reuse)G.glBufferSubData(STORAGE,0,bytes,input)
                            else G.glBufferData(STORAGE,bytes,input,G.GL_STREAM_DRAW)
                            if(!reuse){
                                G.glBindBuffer(STORAGE,names[1]);G.glBufferData(STORAGE,bytes,null,G.GL_STREAM_READ)
                            }
                            G.glBindBufferBase(STORAGE,0,names[0]);G.glBindBufferBase(STORAGE,1,names[1])
                            G.glBindBufferBase(STORAGE,2,guideField);G.glBindBufferBase(STORAGE,3,guideTable)
                            G.glUseProgram(guideProgram)
                            fun location(k:String):Int=if(reuse)
                                rawGuideUniforms12.getOrPut(k){G.glGetUniformLocation(guideProgram,k)}
                                else G.glGetUniformLocation(guideProgram,k)
                            fun pair(k:String,x:Int,y:Int)=G.glUniform2i(location(k),x,y)
                            pair("bandSize",w,height);pair("origin",0,top+row)
                            pair("fullSize",guide.sourceWidth,guide.sourceHeight);pair("grid",guide.w,guide.h)
                            G.glUniform4f(location("strengths"),a.shadows.coerceIn(-100f,100f)/65f,
                                a.highlights.coerceIn(-100f,100f)/65f,a.blacks.coerceIn(-100f,100f)/85f,
                                a.whites.coerceIn(-100f,100f)/85f)
                            G.glUniform1f(location("exposureStops"),a.exposure.coerceIn(-5f,5f))
                            G.glUniform1f(location("guard"),trace.aesRawGuardLinearLsb.coerceIn(1,16)/65536f)
                            checkpoint()
                            val fresh=decision()
                            if(!permitted(fresh)||fresh.pressure==QueuedMonitorPressure.READY&&!bounded)return@around false
                            val fence=ExportPerf.measure(trace,"rawGuideGpuAuditSubmit"){
                                C.glDispatchCompute((w+7)/8,(height+7)/8,1)
                                C.glMemoryBarrier(C.GL_SHADER_STORAGE_BARRIER_BIT or C.GL_BUFFER_UPDATE_BARRIER_BIT)
                                G.glFenceSync(G.GL_SYNC_GPU_COMMANDS_COMPLETE,0)
                            }
                            check(fence!=0L)
                            var retained=false
                            try{
                                ExportPerf.measure(trace,"rawGuideGpuAuditFence"){
                                    val deadline=System.nanoTime()+if(bounded)readyFenceLimitNs else 500_000_000L
                                    val simulate=bounded&&recovery?.injectOnce==true
                                    val observe=probe65 && bounded && !simulate
                                    var first65=true
                                    if(observe)fences65++

                                    while(true){
                                        checkpoint()
                                        // Debug fault injection retains a real submitted fence.
                                        // It never fakes completion or sleeps for the deadline.
                                        val tick65=if(observe)System.nanoTime() else 0L
                                        val state=if(simulate){
                                            G.glFlush()
                                            trace.count("guide24Injected",1)
                                            G.GL_TIMEOUT_EXPIRED
                                        }else G.glClientWaitSync(fence,G.GL_SYNC_FLUSH_COMMANDS_BIT,1_000_000L)
                                        if(observe){
                                            val elapsed=System.nanoTime()-tick65
                                            polls65++
                                            pollNs65+=elapsed
                                            if(first65){
                                                first65=false
                                                firstNs65+=elapsed
                                                maxFirstNs65=maxOf(maxFirstNs65,elapsed)
                                                if(elapsed>=1_000_000L)slowFirst65++
                                                if(state==G.GL_TIMEOUT_EXPIRED)firstTimeouts65++
                                            }
                                            when(state){
                                                G.GL_TIMEOUT_EXPIRED -> timeouts65++
                                                G.GL_ALREADY_SIGNALED -> direct65++
                                                G.GL_CONDITION_SATISFIED -> Unit
                                                else -> errors65++
                                            }
                                        }
                                        if(state==G.GL_ALREADY_SIGNALED||state==G.GL_CONDITION_SATISFIED)break
                                        if(state!=G.GL_TIMEOUT_EXPIRED){
                                            trace.count("rawGuideGpuAuditWaitFailed",1)
                                            error("BasicTone GL wait failed: $state")
                                        }
                                        if(simulate||System.nanoTime()>deadline){
                                            check(G.glGetError()==G.GL_NO_ERROR)
                                            if(!simulate)trace.count("rawGuideGpuAuditFenceTimeout",1)
                                            if(bounded&&reuse&&recovery!=null&&recovery.defer(fence,System.nanoTime())){
                                                retained=true
                                                lastReadyDone=System.nanoTime()
                                                readyBudget.late()
                                                trace.count("guide24Quarantine",1)
                                            }else{
                                                guideAuditFailed=true
                                                trace.count("guide24Stopped",1)
                                            }
                                            return@around false
                                        }
                                    }
                                }
                                G.glBindBuffer(STORAGE,names[1])
                                ExportPerf.measure(trace,"rawGuideGpuAuditMap"){
                                    val ptr=G.glMapBufferRange(STORAGE,0,bytes,G.GL_MAP_READ_BIT) as? ByteBuffer
                                    checkNotNull(ptr).order(ByteOrder.nativeOrder()).asIntBuffer().get(out,row*w,cells)
                                    check(G.glUnmapBuffer(STORAGE))
                                }
                                check(G.glGetError()==G.GL_NO_ERROR)
                            }finally{if(!retained)G.glDeleteSync(fence)}
                            true
                        }finally{if(!reuse)G.glDeleteBuffers(2,names,0)}
                    }
                    if(!okay){
                        if(guideAuditFailed)return null
                        if(recovery?.pinned==true)return cpuOnly24(out)
                        trace.count("rawGuideGpuDeferredBeforeDispatch",1)
                        return stopPartial("BeforeDispatch")
                    }
                    val occupied=System.nanoTime()-started
                    if(bounded){
                        lastReadyDone=System.nanoTime();readyBudget.complete(occupied)
                        trace.count("rawGuideGpuReadyChunks",1);trace.count("rawGuideGpuReadyAttemptPixels",cells.toLong())
                        trace.maximum("rawGuideGpuReadyChunkMaxOccupiedNs",occupied)
                    }
                    row+=height
                }
                if(awaitingAudit24){
                    trace.count("guide24Resumed",1)
                    awaitingAudit24=false
                }
                trace.count("rawGuideGpuAuditBands",1)
                if(indexed17)trace.count("rawIndex17Pixels",n)
                if(nonnegative17)trace.count("nonnegative17Pixels",n)
                if(route.jpegStream15 && trace.value("gamut43")==1L)trace.count("gamut43AuditPixels",n)
                trace.count("rawGuideGpuAuditPixels",n)
                return out
            }catch(e:RuntimeException){
                if(e is java.util.concurrent.CancellationException)throw e
                guideAuditFailed=true
                trace.count("rawGuideGpuAuditDriverFailure",1)
                android.util.Log.w("NLinkAes","RAW scalar experiment unavailable",e)
                return null
            }
        }
        private var qualified=false
        private var claim:ExportPressure.RenderLease?=null
        private var lastReadyDone=0L
        private var readyCompleted=0
        private var lateInjected=false
        private var injectedUntil=0L
        private var readyScratch:java.nio.IntBuffer?=null
        private var readySourceBytes12:ByteBuffer?=null
        private var tailStorage99:ByteBuffer?=null
        private var nativeTicket12:NativeGuardTicket12?=null
        private var split15:SparseBatch15?=null
        private var readyBuffers=IntArray(2)
        private var readyBufferBytes=0
        // Distinct slots hold original upload words through readback and CPU boundary repair.
        private class Slot11 {
            val ids=IntArray(2)
            var capacity=0
            var source:ByteBuffer?=null
            var upload:java.nio.IntBuffer?=null
            var fence=0L
            var y=0
            var rows=0
        }
        private val asynchronous=Array(2){Slot11()}
        private var dualReserved=false
        private fun releaseSlot(s:Slot11) {
            if(s.fence!=0L){G.glDeleteSync(s.fence);s.fence=0L}
            if(s.ids.any{it!=0})G.glDeleteBuffers(2,s.ids,0)
            s.ids.fill(0);s.capacity=0;s.upload=null;s.source=null
        }

        /** Pilot only: two outstanding bounded GL chunks when no preview stream is live.
         * Do not run this route against READY cadence until separately qualified. */
        private fun passivePipelined(data:IntArray,width:Int,height:Int,x:Int,y:Int,fullW:Int,fullH:Int,
                    style:AesLook,qMilli:Int,repair:AesRender.QuantizedBoundaryRepair?,
                    trace:ExportPerf.Trace,checkpoint:()->Unit,photoDrain:((Slot11)->Long)?):Long? = around {
            check((postCube!=null)==(photoDrain!=null))
            val block=minOf(height,(if(photoDrain!=null)PHOTO_SLOT_PIXELS else 65536)/width)
            if(block<1||height<=block)return@around null
            val queue=ArrayDeque<Slot11>()
            var end=0
            var repairs=0L
            val peak=width*block*4
            fun passive():Boolean=(if(route.ready)ExportPressure.readyAesDecision().pressure else
                ExportPressure.queuedMonitorPressure())==QueuedMonitorPressure.PASSIVE&&claim?.stillFits()==true
            fun drain(s:Slot11):Boolean {
                val take=s.rows*width;val off=s.y*width
                ExportPerf.measure(trace,"aes11DualFence"){
                    val expiry=System.nanoTime()+500_000_000L
                    while(true){
                        checkpoint()
                        val state=G.glClientWaitSync(s.fence,0,1_000_000L)
                        if(state==G.GL_ALREADY_SIGNALED||state==G.GL_CONDITION_SATISFIED)break
                        if(state!=G.GL_TIMEOUT_EXPIRED||System.nanoTime()>=expiry) {
                            trace.count("aes11DualTimeout",1)
                            error("bounded pilot fence did not complete")
                        }
                    }
                }
                G.glDeleteSync(s.fence);s.fence=0L
                if(!passive())return false
                G.glBindBuffer(STORAGE,s.ids[1])
                ExportPerf.measure(trace,"aes11DualRead"){
                    val view=G.glMapBufferRange(STORAGE,0,take*4,G.GL_MAP_READ_BIT) as? ByteBuffer
                    checkNotNull(view)
                    try{view.order(ByteOrder.nativeOrder()).asIntBuffer().get(data,off,take)}
                    finally{check(G.glUnmapBuffer(STORAGE))}
                }
                check(G.glGetError()==G.GL_NO_ERROR)
                if(photoDrain!=null){
                    repairs+=ExportPerf.wallAndOwnerCpu(trace,"aesQuantGuardCpu"){photoDrain(s)}
                }else if(repair!=null){
                    val old=requireNotNull(s.upload)
                    ExportPerf.wallAndOwnerCpu(trace,"aesQuantGuardCpu"){
                        for(i in 0 until take){
                            if(i%width==0)checkpoint()
                            if(data[off+i]==0){
                                data[off+i]=repair.pixelAt(old[i],i%width,y+s.y+i/width)
                                repairs++
                            }
                        }
                    }
                }
                trace.count("aes11DualCompletedChunks",1)
                return true
            }
            try{
                while(end<height){
                    checkpoint()
                    if(!passive())return@around null
                    val slot=asynchronous.first{it.fence==0L}
                    if(slot.capacity<peak){
                        if(slot.ids[0]==0)G.glGenBuffers(2,slot.ids,0)
                        G.glBindBuffer(STORAGE,slot.ids[0]);G.glBufferData(STORAGE,peak,null,G.GL_STREAM_DRAW)
                        G.glBindBuffer(STORAGE,slot.ids[1]);G.glBufferData(STORAGE,peak,null,G.GL_STREAM_READ)
                        val original=ByteBuffer.allocateDirect(peak).order(ByteOrder.nativeOrder())
                        slot.source=original
                        slot.upload=original.asIntBuffer()
                        slot.capacity=peak
                    }
                    slot.y=end;slot.rows=minOf(block,height-end)
                    val n=width*slot.rows
                    val upload=requireNotNull(slot.upload)
                    upload.clear();upload.put(data,end*width,n);upload.rewind()
                    G.glBindBuffer(STORAGE,slot.ids[0])
                    ExportPerf.measure(trace,"aesGpuUpload"){G.glBufferSubData(STORAGE,0,n*4,upload)}
                    G.glBindBufferBase(STORAGE,0,slot.ids[0]);G.glBindBufferBase(STORAGE,1,slot.ids[1])
                    G.glBindBufferBase(STORAGE,2,paramBuffer);G.glUseProgram(program)
                    if(postCube!=null){
                        G.glBindBufferBase(STORAGE,3,photoCubeBuffer)
                        G.glUniform1i(uniform("photoSize"),postCube.size)
                    }
                    G.glUniform2i(uniform("uBand"),width,slot.rows);G.glUniform2i(uniform("uOrigin"),x,y+end)
                    G.glUniform2i(uniform("uFull"),fullW,fullH)
                    G.glUniform4i(uniform("uDims"),params.knots,params.depth,params.height,params.width)
                    G.glUniform2f(uniform("uStrength"),style.strength,style.localStrength)
                    G.glUniform1i(uniform("uVolumeMode"),if(!useVolumes)0 else if(qMilli>0)2 else 1)
                    G.glUniform1f(uniform("uQuantGuardInCodes"),qMilli/1000f)
                    for(k in 0..2){
                        G.glActiveTexture(G.GL_TEXTURE0+k);G.glBindTexture(G.GL_TEXTURE_3D,volumes[k])
                        G.glUniform1i(uniform("uVolume"+k),k)
                    }
                    G.glActiveTexture(G.GL_TEXTURE0)
                    if(!passive())return@around null
                    slot.fence=ExportPerf.measure(trace,"aesGpuSubmit"){
                        C.glDispatchCompute((width+7)/8,(slot.rows+7)/8,1)
                        C.glMemoryBarrier(C.GL_SHADER_STORAGE_BARRIER_BIT or C.GL_BUFFER_UPDATE_BARRIER_BIT)
                        G.glFenceSync(G.GL_SYNC_GPU_COMMANDS_COMPLETE,0)
                    }
                    check(slot.fence!=0L)
                    G.glFlush()
                    end+=slot.rows
                    queue.addLast(slot)
                    trace.count("aes11DualSubmittedChunks",1);trace.maximum("aes11DualInFlight",queue.size.toLong())
                    if(queue.size==2&&!drain(queue.removeFirst()))return@around null
                }
                while(queue.isNotEmpty())if(!drain(queue.removeFirst()))return@around null
                trace.count("aes11DualCompletedBands",1)
                repairs
            } finally {
                // With outstanding work the band is not committed. Delete fenced slots and their
                // ownership on the GL thread; a later pass cannot overwrite their buffered words.
                if(asynchronous.any{it.fence!=0L})asynchronous.forEach(::releaseSlot)
            }
        }
        private data class RepairKey(val left:Int,val fullW:Int,val fullH:Int,val count:Int,val style:AesLook)
        private var repairKey:RepairKey?=null
        private var repairMemo:AesRender.QuantizedBoundaryRepair?=null
        private fun exactRepair(x:Int,w:Int,h:Int,width:Int,style:AesLook,trace:ExportPerf.Trace?):AesRender.QuantizedBoundaryRepair {
            val key=RepairKey(x,w,h,width,style)
            val memo=repairMemo
            if(memo!=null&&repairKey==key){trace?.count("aesQuantReuseColumns",1);return memo}
            return AesRender.QuantizedBoundaryRepair(params,style,x,w,h,width).also {
                repairMemo=it;repairKey=key
                trace?.count("aesQuantPrepareColumns",1)
            }
        }
        private var pressureAtTile:QueuedMonitorPressure=QueuedMonitorPressure.PASSIVE
        private val readyBudget=ReadyWorkBudget(com.nikonlink.app.camera.liveview.video.SystemCoop.mode,
            (route.raw12Product||route.jpegStream15)&&ExportPerf.current()?.value("raw14Budget")==1L,
            route.raw12Product&&ExportPerf.current()?.value("wide15")==1L,
            (route.raw12Product||route.jpegStream15)&&ExportPerf.current()?.value("paced15")==1L)
        private var readySignals=ReadyWorkBudget.Constraint()
        private var readyBacklog=0L
        private val waitLimitNs=1_050_000_000L
        private var recentCadenceWithdrawal=false
        internal val exitedOnRealCadence get()=recentCadenceWithdrawal
        private val readyFenceLimitNs=45_000_000L

        private fun beforeTile(trace:ExportPerf.Trace?,checkpoint:()->Unit):Boolean {
            if(route.ready&&trace!=null&&readyCompleted>0&&
                !lateInjected&&trace.aesReadyLateAfter in 1..readyCompleted){
                lateInjected=true;injectedUntil=System.nanoTime()+180_000_000L
                trace.count("aesReadyLateInjected",1)
            }
            val start=System.nanoTime()
            var noticedLate=false
            while(true){
                checkpoint()
                val now=System.nanoTime()
                val notice=if(persistent)ExportPressure.cadenceStamp()else 0L
                val observed=if(route.ready)ExportPressure.readyAesDecision()else null
                var pressure=observed?.pressure?:ExportPressure.queuedMonitorPressure()
                trace?.maximum("aesReadyCodecBacklog",observed?.backlog?:0L)
                if(now<injectedUntil&&pressure!=QueuedMonitorPressure.TEMP_OR_MEMORY_DENIED)pressure=QueuedMonitorPressure.LATE
                if(trace!=null&&readyCompleted>0&&trace.aesReadyTestLowMemoryAfter in 1..readyCompleted){
                    trace.count("aesReadyInjectedLowMemory",1)
                    pressure=QueuedMonitorPressure.TEMP_OR_MEMORY_DENIED
                }
                repair246?.pressure248(pressure)
                when(pressure){
                    QueuedMonitorPressure.TEMP_OR_MEMORY_DENIED ->{
                        trace?.count("aesGpuPressureTEMP_OR_MEMORY_DENIED",1)
                        trace?.count("aesReadyBlocked"+(observed?.reason?:"HardGate"),1)
                        if(claim!=null)close()
                        return false
                    }
                    QueuedMonitorPressure.LATE->{
                        if(!route.ready){trace?.count("aesGpuPressureLATE",1);if(claim!=null)close();return false}
                        if(route.guard147!=null)return false // retire this band and keep the completed prefix
                        if(!noticedLate){
                            noticedLate=true;readyBudget.late();trace?.count("aesReadyLatePause",1)
                            val reason=if(now<injectedUntil)"Injected" else observed?.reason?:"Unknown"
                            trace?.count("aesReadyBlocked"+reason,1)
                            com.nikonlink.app.camera.liveview.video.Review04Avc.event("aes-ready-pause "+reason)
                        }
                        if(now-start>=waitLimitNs){
                            recentCadenceWithdrawal=now>=injectedUntil&&!lateInjected&&observed?.reason=="LateCadence"
                            trace?.count("aesReadyLateLimit",1)
                            return false
                        }
                        if(persistent){
                            trace?.count("aes11CadenceWaits",1)
                            val left=waitLimitNs-(System.nanoTime()-start)
                            if(left>0L)ExportPressure.awaitCadence(notice,minOf(left,22_000_000L))
                        }else Thread.sleep(12)
                    }
                    QueuedMonitorPressure.READY,QueuedMonitorPressure.PASSIVE->{
                        if(pressure==QueuedMonitorPressure.READY&&!route.ready){
                            trace?.count("aesGpuPressureREADY",1);if(claim!=null)close();return false
                        }
                        // No credits accumulate: resume at the applicable limited rate after a stall.
                        readySignals=ReadyWorkBudget.system(readyBudget.mode,
                            com.nikonlink.app.camera.liveview.video.SystemCoop.reading,android.os.SystemClock.elapsedRealtime())
                        readyBacklog=observed?.backlog?:0L
                        if(pressure==QueuedMonitorPressure.READY&&lastReadyDone!=0L&&
                            now-lastReadyDone<readyBudget.paceNs(readyBacklog,readySignals)){
                            if(persistent){
                                val left=readyBudget.paceNs(readyBacklog,readySignals)-(System.nanoTime()-lastReadyDone)
                                if(left>0L){
                                    trace?.count("aes11PaceWaits",1)
                                    ExportPressure.awaitCadence(notice,left)
                                }
                            }else Thread.sleep(1)
                            continue
                        }
                        if(noticedLate){
                            trace?.count("aesReadyResumed",1);trace?.time("aesReadyLateWait",now-start)
                            com.nikonlink.app.camera.liveview.video.Review04Avc.event("aes-ready-resume "+(now-start)/1_000_000L)
                        }
                        pressureAtTile=pressure
                        return true
                    }
                }
            }
        }
        private var claimedBandPixels=0L
        private var budget:ExportPressure.RenderBudget?=null
        private val coefficients=aesParams?.let{(it.curves.size+it.affine.size+it.grid.size)*4}?:0
        private fun <T> around(action:()->T):T{
            check(Thread.currentThread()===owner)
            if(persistent){
                if(EGL14.eglGetCurrentContext()!=ctx){
                    check(EGL14.eglMakeCurrent(display,surface,surface,ctx))
                    ExportPerf.current()?.count("aes11EglBinds",1)
                }
                return action()
            }
            val previous=EGL14.eglGetCurrentDisplay()
            val context=EGL14.eglGetCurrentContext()
            val draw=EGL14.eglGetCurrentSurface(EGL14.EGL_DRAW)
            val read=EGL14.eglGetCurrentSurface(EGL14.EGL_READ)
            check(EGL14.eglMakeCurrent(display,surface,surface,ctx))
            try{return action()}finally {
                if(previous==EGL14.EGL_NO_DISPLAY)EGL14.eglMakeCurrent(display,EGL14.EGL_NO_SURFACE,EGL14.EGL_NO_SURFACE,EGL14.EGL_NO_CONTEXT)
                else EGL14.eglMakeCurrent(previous,draw,read,context)
            }
        }
        private fun linkExact14():Int {
            val version=IntArray(2)
            G.glGetIntegerv(G.GL_MAJOR_VERSION,version,0)
            G.glGetIntegerv(G.GL_MINOR_VERSION,version,1)
            if(version[0]*10+version[1]<32)return 0
            val s=C.glCreateShader(C.GL_COMPUTE_SHADER)
            if(s==0)return 0
            try{
                C.glShaderSource(s,ExactPhoto14.trimStart())
                C.glCompileShader(s)
                C.glGetShaderiv(s,C.GL_COMPILE_STATUS,version,0)
                if(version[0]!=G.GL_TRUE){
                    android.util.Log.w("NLinkExactLut",C.glGetShaderInfoLog(s))
                    return 0
                }
                val p=C.glCreateProgram()
                if(p==0)return 0
                C.glAttachShader(p,s);C.glLinkProgram(p)
                C.glGetProgramiv(p,C.GL_LINK_STATUS,version,0)
                if(version[0]==G.GL_TRUE)return p
                android.util.Log.w("NLinkExactLut",C.glGetProgramInfoLog(p))
                C.glDeleteProgram(p)
                return 0
            }finally{C.glDeleteShader(s)}
        }
        private fun setup(){
            check(display!=EGL14.EGL_NO_DISPLAY&&EGL14.eglInitialize(display,IntArray(1),0,IntArray(1),0))
            val configs=arrayOfNulls<EGLConfig>(1);val count=IntArray(1)
            val opts=intArrayOf(EGL14.EGL_SURFACE_TYPE,EGL14.EGL_PBUFFER_BIT,EGL14.EGL_RENDERABLE_TYPE,GLES3,
                EGL14.EGL_RED_SIZE,8,EGL14.EGL_GREEN_SIZE,8,EGL14.EGL_BLUE_SIZE,8,EGL14.EGL_NONE)
            check(EGL14.eglChooseConfig(display,opts,0,configs,0,1,count,0)&&count[0]>0)
            val conf=requireNotNull(configs[0])
            ctx=EGL14.eglCreateContext(display,conf,EGL14.EGL_NO_CONTEXT,intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION,3,EGL14.EGL_NONE),0)
            check(ctx!=EGL14.EGL_NO_CONTEXT)
            surface=EGL14.eglCreatePbufferSurface(display,conf,intArrayOf(EGL14.EGL_WIDTH,1,EGL14.EGL_HEIGHT,1,EGL14.EGL_NONE),0)
            check(surface!=EGL14.EGL_NO_SURFACE)
            if(aesParams==null)return
            around {
                val shader=C.glCreateShader(C.GL_COMPUTE_SHADER)
                try {
                    check(shader!=0)
                    C.glShaderSource(shader,(if(postCube!=null)shaderWithPhotoCube(useRaw12GuardBitset,nativeTicket12?.proposal!=null) else guardedCore246(repair246!=null)).trimStart());C.glCompileShader(shader)
                    val state=IntArray(1);C.glGetShaderiv(shader,C.GL_COMPILE_STATUS,state,0)
                    check(state[0]==G.GL_TRUE){C.glGetShaderInfoLog(shader)}
                    program=C.glCreateProgram();C.glAttachShader(program,shader);C.glLinkProgram(program)
                    C.glGetProgramiv(program,C.GL_LINK_STATUS,state,0);check(state[0]==G.GL_TRUE){C.glGetProgramInfoLog(program)}
                }finally{C.glDeleteShader(shader)}
                val buffer=IntArray(1);G.glGenBuffers(1,buffer,0);paramBuffer=buffer[0]
                val bytes=ByteBuffer.allocateDirect(coefficients).order(ByteOrder.nativeOrder()).asFloatBuffer()
                bytes.put(params.curves).put(params.affine).put(params.grid).rewind()
                G.glBindBuffer(STORAGE,paramBuffer)
                G.glBufferData(STORAGE,coefficients,bytes,G.GL_STATIC_DRAW)
                if(postCube!=null){
                    check(route.quantMilliCode>0)
                    G.glGenBuffers(1,buffer,0);photoCubeBuffer=buffer[0]
                    val values=postCube.gpuEntries()
                    check(photoCubeBuffer!=0&&values.size*4L==photoCubeBytes)
                    if(exactRequested14){
                        exactProgram14=linkExact14()
                        if(exactProgram14==0)verify14=false
                        ExportPerf.current()?.count(if(exactProgram14!=0)"exactGpuLut14Active" else "exactGpuLut14Unavailable",1)
                    }
                    val byteSize=photoCubeBytes.toInt()+if(exactProgram14!=0)1024 else 0
                    val data=ByteBuffer.allocateDirect(byteSize).order(ByteOrder.nativeOrder()).asFloatBuffer()
                    data.put(values)
                    if(exactProgram14!=0){
                        val nf=(postCube.size-1).toFloat()/postCube.domainMax
                        for(code in 0..255)data.put(code/255f*nf)
                    }
                    data.rewind();G.glBindBuffer(STORAGE,photoCubeBuffer)
                    G.glBufferData(STORAGE,byteSize,data,G.GL_STATIC_DRAW)
                    ExportPerf.current()?.count("raw12PhotographyCubeUploadBytes",photoCubeBytes)
                }
                check(G.glGetError()==G.GL_NO_ERROR)
                val ext=IntArray(1);G.glGetIntegerv(G.GL_NUM_EXTENSIONS,ext,0)
                if((0 until ext[0]).any{G.glGetStringi(G.GL_EXTENSIONS,it)=="GL_OES_texture_float_linear"}){
                    G.glGenTextures(3,volumes,0)
                    val voxels=params.width*params.height*params.depth
                    val plane=ByteBuffer.allocateDirect(voxels*4*4).order(ByteOrder.nativeOrder()).asFloatBuffer()
                    for(k in 0..2){
                        plane.clear()
                        for(i in 0 until voxels)for(c in 0..3)plane.put(params.grid[(4*k+c)*voxels+i])
                        plane.rewind()
                        G.glBindTexture(G.GL_TEXTURE_3D,volumes[k])
                        G.glTexImage3D(G.GL_TEXTURE_3D,0,G.GL_RGBA32F,params.width,params.height,params.depth,0,G.GL_RGBA,G.GL_FLOAT,plane)
                        for(p in intArrayOf(G.GL_TEXTURE_MIN_FILTER,G.GL_TEXTURE_MAG_FILTER))
                            G.glTexParameteri(G.GL_TEXTURE_3D,p,G.GL_LINEAR)
                        for(p in intArrayOf(G.GL_TEXTURE_WRAP_S,G.GL_TEXTURE_WRAP_T,G.GL_TEXTURE_WRAP_R))
                            G.glTexParameteri(G.GL_TEXTURE_3D,p,G.GL_CLAMP_TO_EDGE)
                    }
                    useVolumes=volumes.all{it!=0}&&G.glGetError()==G.GL_NO_ERROR
                    if(!useVolumes)repeat(8){G.glGetError()}
                }
            }
        }
        internal fun render(src:Bitmap,style:AesLook,x:Int,y:Int,w:Int,h:Int,checkpoint:()->Unit,inject:Boolean=false):Bitmap? =
            renderInput18(src,null,style,x,y,w,h,checkpoint,inject)
        internal fun renderPacked18(src:Raw12PrefixBand18,style:AesLook,x:Int,y:Int,w:Int,h:Int,
                                    checkpoint:()->Unit,inject:Boolean):Bitmap? =
            renderInput18(null,src,style,x,y,w,h,checkpoint,inject)
        private fun renderInput18(src:Bitmap?,packed18:Raw12PrefixBand18?,style:AesLook,x:Int,y:Int,w:Int,h:Int,
                                  checkpoint:()->Unit,inject:Boolean):Bitmap?{
            require((src==null)!=(packed18==null))
            val width=src?.width?:requireNotNull(packed18).width
            val sourceRows=src?.height?:requireNotNull(packed18).rows
            val n=width.toLong()*sourceRows
            require(x>=0&&y>=0&&x.toLong()+width<=w&&y.toLong()+sourceRows<=h)
            if(packed18!=null)check(route.ready&&route.quantMilliCode>0&&postCube!=null)
            val trace=ExportPerf.current()
            if(failed||!style.active)return null
            recentCadenceWithdrawal=false
            if(n !in 1..MAX_CELLS.toLong()){trace?.count("aesGpuBandGeometryDenied",1);return null}
            if(!beforeTile(trace,checkpoint))return null
            try {
                checkpoint()
                if(program==0){
                    // One existing exclusive admission for parameters, the largest in-flight band
                    // and its small recursive pixel qualification. No nested lease: reserveGraph
                    // correctly rejects a second owner even if that second request came from us.
                    val pk=n.coerceAtLeast(35)
                    val index17=route.raw12Product&&trace?.value("rawGuideIndex17")==1L
                    val auditExtra=if(route.raw12Product||route.bitmapExport||trace?.aesRawGuideAudit==true)
                        4L*1024*1024+8L*pk+(if(index17)160L*1024 else 0L) else 0L
                    val nativeWanted12=trace?.raw12NativeSparseGuard==true||
                        (route.raw12Product||route.bitmapExport||route.jpegStream15)&&com.nikonlink.app.BuildConfig.NLINK_RAW12_NATIVE_DEFAULT
                    val useNative12=postCube!=null&&route.quantMilliCode>0&&nativeWanted12&&Raw12ExactNative.available
                    exactRequested14=useNative12&&trace?.value("exactGpuLut14")==1L&&
                        trace.value("raw12PhotoDual")==0L&&postCube.raw12FusionEligible()
                    verify14=exactRequested14&&trace?.value("exactGpuLut14Verify")==1L
                    val exactExtra14=if(exactRequested14)1024L+(if(verify14)4L*pk else 0L) else 0L
                    if(trace?.raw12NativeSparseGuard==true&&!useNative12)trace.count("raw12NativeSparseUnavailable",1)
                    useRaw12GuardBitset=postCube!=null&&!useNative12&&trace?.raw12GuardBitset==true
                    val audit79=trace?.audit79
                    val channel79=audit79!=null && useNative12 &&
                        AesGuard79.enabled(audit79.mode, exactRequested14 || useRaw12GuardBitset ||
                            trace.value("splitGuard15")!=0L || trace.value("raw12PhotoDual")!=0L ||
                            trace.value("rawPhoto19")!=0L || route.quantMilliCode!=12){Raw12ExactNative.version79()}
                    var bulkEnabled91=false
                    // The optional per-ticket cache may not displace the baseline GPU lease or its exact LUT memo.
                    var reuse106=useNative12 && trace?.value("reuse106")==1L && params.width==16 &&
                        params.height==16 && params.depth==8 && !channel79 && audit79==null &&
                        style.localStrength>0f && trace.value("neon86")==1L && trace.value("math94")==1L &&
                        trace.value("splitGuard15")==0L && trace.value("rawPhoto19")==0L &&
                        trace.value("bulk91")==0L && trace.value("raw12PhotoDual")==0L
                    val optional106=if(reuse106)272L*1024 else 0L
                    var nativeBytes=optional106+(if(!useNative12)0L else if(trace?.value("splitGuard15")==1L)2L shl 20 else 512L*1024)+
                        (if(audit79!=null)96L*1024 else 0L)
                    val bitsetBytes=if(useRaw12GuardBitset)4L*((pk+31L)/32L) else 0L
                    val optional=postCube==null&&persistent&&trace?.aes11DualSlot==true&&pressureAtTile==QueuedMonitorPressure.PASSIVE
                    val dualCap=if(optional)pk.coerceAtMost(131072) else 0L
                    var ask=ExportPressure.RenderBudget((if(route.quantMilliCode>0)24L else 20L)*pk+
                        4L*1024*1024+coefficients*3L+auditExtra+photoCubeBytes*2L+bitsetBytes*2L+nativeBytes+exactExtra14,
                        8L*pk+4L*1024*1024+coefficients*3L+1048576+photoCubeBytes+bitsetBytes+exactExtra14+(if(auditExtra>0)3L*1024*1024 else 0L)+
                            (if(index17)80L*1024 else 0L))
                    if(dualCap>0){
                        val dual=ask.copy(working=ask.working+4L*dualCap,gpu=ask.gpu+8L*dualCap)
                        claim=ExportPressure.reserveGraph(dual,trace,"Aes11DualLease",route)
                        dualReserved=claim!=null
                    }
                    // Preserve the original lease identity for sibling admission. Retry without
                    // the optional cache if its extra working set would deny the GPU path.
                    if(useNative12&&trace!=null&&trace.value("raw12PhotoMemoDisabled")==0L&&
                        (route.raw12Product||route.bitmapExport||route.jpegStream15||trace.value("raw12PhotoMemoEnabled")>0L)){
                        val larger=ask.copy(working=ask.working+PhotoCubeMemo.RESERVED_BYTES)
                        // Two bounded, independent input + output pairs. Keep the ordinary
                        // capacity for qualification, small tails and READY withdrawal.
                        if(trace.value("raw12PhotoDual")>0L&&persistent&&route.ready&&
                            pressureAtTile==QueuedMonitorPressure.PASSIVE&&pk>PHOTO_SLOT_PIXELS){
                            val dual=larger.copy(working=larger.working+8L*PHOTO_SLOT_PIXELS,
                                gpu=larger.gpu+16L*PHOTO_SLOT_PIXELS)
                            claim=ExportPressure.reserveGraph(dual,trace,"AesBandLease",route)
                            dualReserved=claim!=null
                            trace.count(if(dualReserved)"raw12PhotoDualReserved" else "raw12PhotoDualDenied",1)
                            if(dualReserved)ask=dual
                        }
                        val requested121=if(reuse106)trace.value("photo121") else 0L
                        if(claim==null&&route.raw12Product&&(trace.value("rawPhoto19")==1L||requested121 in 1L..3L)&&
                            trace.value("splitGuard15")==0L&&trace.value("raw12PhotoDual")==0L&&
                            !exactRequested14&&pk<=6000000L&&postCube.raw12FusionEligible()&&
                            PhotoBatch19.available){
                            val trial=larger.copy(working=larger.working+4L*pk+2L*photoCubeBytes+(640L shl 10))
                            claim=ExportPressure.reserveGraph(trial,trace,"AesBandLease",route)
                            if(claim!=null){
                                ask=trial
                                batch19=try{PhotoBatch19(postCube,pk.toInt())}catch(_:OutOfMemoryError){null}
                                if(batch19!=null){
                                    mode121=requested121
                                    trace.count(if(mode121==0L)"photo19Admitted" else "photo121Admitted",1)
                                }else{
                                    trace.count("photo19AllocationDenied",1)
                                    claim?.close()
                                    claim=null
                                    ask=larger.copy(working=larger.working-PhotoCubeMemo.RESERVED_BYTES)
                                }
                            }
                        }
                        // One opt-in change to the existing SIMD ticket. Never displace the memo,
                        // dual slots or native path to fit a staging array.
                        if(claim==null && !channel79 && !exactRequested14 && trace.value("bulk91")==1L &&
                            trace.value("neon86")==1L && trace.value("raw12PhotoDual")==0L &&
                            trace.value("splitGuard15")==0L && trace.value("rawPhoto19")==0L){
                            val staged=larger.copy(working=larger.working+AesBulk91.RESERVED_BYTES)
                            claim=ExportPressure.reserveGraph(staged,trace,"AesBandLease",route)
                            bulkEnabled91=claim!=null
                            if(bulkEnabled91)ask=staged else trace.count("bulk91Denied",1)
                        }
                        // One bounded CPU snapshot. No second in-flight dispatch, GL buffer or worker.
                        if(claim==null&&route.raw12Product&&route.ready&&trace.aesGpuPass=="Guide"&&
                            trace.value("rawFence99")==1L&&trace.value("raw14Budget")==1L&&
                            trace.value("raw12ProductDefaultAdmitted")>0L&&trace.audit79==null&&
                            !exactRequested14&&packed18==null&&trace.value("raw12PhotoDual")==0L&&
                            trace.value("rawPhoto19")==0L&&trace.value("splitGuard15")==0L&&
                            trace.value("math94")==0L&&trace.value("neon86")==0L){
                            val withTail=larger.copy(working=larger.working+RawFence99.RESERVE_BYTES)
                            claim=ExportPressure.reserveGraph(withTail,trace,"AesBandLease",route)
                            if(claim!=null){
                                ask=withTail
                                tailStorage99=try{
                                    ByteBuffer.allocateDirect(RawFence99.STORAGE_BYTES).order(ByteOrder.nativeOrder())
                                }catch(_:OutOfMemoryError){null}
                            }
                            trace.count(if(tailStorage99!=null)"f99Reserved" else "f99Denied",1)
                        }
                        if(claim==null)claim=ExportPressure.reserveGraph(larger,trace,"AesBandLease",route)
                        if(claim==null&&reuse106){
                            reuse106=false
                            nativeBytes-=optional106
                            trace.count("reuse106BudgetDenied",1)
                            ask=ask.copy(working=ask.working-optional106)
                            claim=ExportPressure.reserveGraph(larger.copy(working=larger.working-optional106),trace,"AesBandLease",route)
                        }
                        if(claim!=null){
                            if(!dualReserved&&batch19==null&&!bulkEnabled91&&tailStorage99==null)ask=if(optional106!=0L&&!reuse106)larger.copy(working=larger.working-optional106) else larger
                            photoMemo=PhotoCubeMemo(postCube)
                            trace.maximum("raw12PhotoMemoBytes",PhotoCubeMemo.RESERVED_BYTES)
                        }else trace.count("raw12PhotoMemoDenied",1)
                    }
                    if(claim==null)claim=ExportPressure.reserveGraph(ask,trace,"AesBandLease",route)
                    if(claim==null&&reuse106){
                        reuse106=false
                        nativeBytes-=optional106
                        trace?.count("reuse106BudgetDenied",1)
                        ask=ask.copy(working=ask.working-optional106)
                        claim=ExportPressure.reserveGraph(ask,trace,"AesBandLease",route)
                    }
                    if(claim==null)return null
                    claimedBandPixels=pk
                    nativeTicket12=if(useNative12)NativeGuardTicket12(params,channel79,bulkEnabled91,reuse106).also{
                        if(mode121!=0L && it.ticket106==null){
                            batch19=null
                            mode121=0L
                            trace?.count("photo121NoScratch",1)
                        }
                        trace?.maximum("raw12NativeScratchBudgetBytes",nativeBytes+(if(bulkEnabled91)AesBulk91.RESERVED_BYTES else 0L))
                    }else null
                    budget=ask
                    ExportPerf.measure(trace,"aesGpuInit"){setup()}
                }
                if(n>claimedBandPixels){trace?.count("aesGpuBandExceededLease",1);return null}
                if(claim?.stillFits()!=true){
                    trace?.count("aesGpuLeaseRevoked",1)
                    close();return null
                }
                if(inject){
                    trace?.count("aesInjectedGpuFailure",1)
                    throw IllegalStateException("Band renderer lab fault after own GLES initialization")
                }
                if(!qualified&&!checking) {
                    checking=true
                    try{
                        val sample=IntArray(35){i->
                            val r=(i*47+11)%256;val g=(i*97+55)%256;val b=(i*37+1)%256
                            0xff000000.toInt() or (r shl 16) or (g shl 8) or b
                        }
                        val srcProbe=Bitmap.createBitmap(sample,7,5,Bitmap.Config.ARGB_8888)
                        var gpuProbe:Bitmap?=null
                        try{
                            val trial=style.copy(strength=.57f,localStrength=.83f)
                            fun verify():Int? {
                                gpuProbe?.recycle()
                                val probe=render(srcProbe,trial,2,3,19,13,checkpoint)
                                gpuProbe=probe
                                if(probe==null)return null
                                val got=IntArray(35)
                                probe.getPixels(got,0,7,0,0,7,5)
                                var largest=0
                                for(j in 0..4){
                                    val row=sample.copyOfRange(j*7,(j+1)*7)
                                    AesRender.row(row,params,trial,2,j+3,19,13)
                                    if(postCube!=null)for(i in row.indices)row[i]=postCube.packedExact(row[i])
                                    for(i in 0..6)for(sh in 0..24 step 8)
                                        largest=maxOf(largest,kotlin.math.abs((row[i] ushr sh and 255)-(got[j*7+i] ushr sh and 255)))
                                }
                                return largest
                            }
                            var largest=verify()?:return null
                            val allowed=if(route.guard147!=null)0 else 1
                            if(useVolumes&&largest>allowed){
                                trace?.maximum("aesGpuTextureQualificationMax",largest.toLong())
                                useVolumes=false
                                largest=verify()?:return null
                            }
                            trace?.maximum("aesGpuSelfCheckMax",largest.toLong())
                            route.guard147?.probe(largest)
                            check(largest<=allowed){"Device FP32 GLES parity exceeded $allowed RGB code(s): $largest"}
                            qualified=true
                        }finally{gpuProbe?.recycle();srcProbe.recycle()}
                    }finally{checking=false}
                }
                val data=IntArray(n.toInt())
                // Output/guard codes are still read into the owned heap array. When the
                // immutable direct band is supplied there is no input Bitmap or heap upload copy.
                if(src!=null)src.getPixels(data,0,width,0,0,width,sourceRows)
                val qMilli=route.quantMilliCode
                val repair=if(qMilli>0)exactRepair(x,w,h,width,style,trace)else null
                val memo=if(checking)null else photoMemo
                val hitsBefore=memo?.hits?:0L
                val missesBefore=memo?.misses?:0L
                var repaired=0L
                var fusedGpu=0L
                var fusedOnlyCpu=0L
                var row=0
                // Serial and dual submissions share the exact native + Kotlin repair
                // order. Each outstanding slot retains its own unmodified upload.
                fun repairPhoto(source:ByteBuffer,original:java.nio.IntBuffer,firstRow:Int,height:Int):Long {
                    val scratch=requireNotNull(nativeTicket12)
                    val audit=if(checking)null else trace?.audit79
                    val coded=scratch.codes
                    val trial79=if(coded==null)null else requireNotNull(trace?.audit79)
                    val active=trial79?.mode==AesGuard79.ACTIVE && !checking
                    val cube=requireNotNull(postCube)
                    val fallback=requireNotNull(repair)
                    val split=if(!checking&&trace?.value("splitGuard15")==1L&&
                        scratch.parameters.size<=65536&&ExportPressure.publicationSlots(2)>=2)
                        split15?:SparseBatch15().also{split15=it} else null
                    // Isolated AB: ordinary repair only, skip all other active guard trials.
                    val vector86=if(!checking && coded==null && split==null && (batch19==null||mode121!=0L) &&
                        trace?.value("neon86")==1L)trace else null
                    val bulk91=if(vector86!=null)scratch.bulk91 else null
                    // Test the local matrix math independently of vector dispatch and bulk transport.
                    val math94=if(!checking && coded==null && split==null && (batch19==null||mode121!=0L) &&
                        style.localStrength>0f && trace?.value("math94")==1L)trace else null
                    val count=width*height
                    val offset=width*firstRow
                    fun run106(size:Int):Boolean {
                        val ticket=scratch.ticket106?:return false
                        if(math94==null||vector86==null)return false
                        val dual124=math94.value("vector124")==1L
                        val result=try{
                            if(dual124)Raw12ExactNative.repair124(ticket,if(scratch.ready106)null else scratch.parameters,
                                params.knots,source,scratch.indices,scratch.output,size,x,y+firstRow,width,height,w,h,
                                style.strength,style.localStrength)
                            else Raw12ExactNative.repair106(ticket,if(scratch.ready106)null else scratch.parameters,
                                params.knots,source,scratch.indices,scratch.output,size,x,y+firstRow,width,height,w,h,
                                style.strength,style.localStrength)
                        }catch(_:UnsatisfiedLinkError){-1}
                        if(result!=65536+size){
                            scratch.ready106=false
                            math94.count("reuse106Declined",1)
                            return false
                        }
                        if(dual124)math94.count("vector124Pixels",size.toLong())
                        math94.count(if(scratch.ready106)"reuse106Hit" else "reuse106Init",1)
                        scratch.ready106=true
                        math94.count("math94Pixels",size.toLong())
                        math94.count("math94Vector",size.toLong())
                        math94.count("neon86Batches",1)
                        math94.count("neon86Pixels",size.toLong())
                        return true
                    }
                    // Trial operates on a private copy. On any refusal, the
                    // authoritative words, source and ordinary Kotlin memo survive.
                    var compare19:PhotoBatch19?=null
                    val trial=if(checking)null else batch19
                    if(trial!=null&&trace!=null){
                        val staged=mode121!=0L
                        val verify=if(staged)mode121==1L else trace.value("rawPhoto19Verify")==1L
                        val ok=try {
                            ExportPerf.measure(trace,"photo19Trial"){
                                trial.run(data,offset,count,scratch.indices,scratch.output,staged,checkpoint){size->
                                    ExportPerf.wallAndOwnerCpu(trace,"raw12NativeExactSparse"){
                                        if(staged){if(run106(size))size else -1}
                                        else Raw12ExactNative.repair(scratch.parameters,params.knots,params.width,params.height,params.depth,
                                            source,scratch.indices,scratch.output,size,x,y+firstRow,width,height,w,h,
                                            style.strength,style.localStrength)
                                    }==size
                                }
                            }
                        }catch(_:UnsatisfiedLinkError){false}
                        if(!ok || mode121==3L){
                            // No writes to data in the staged path. The unmodified GPU
                            // output is still bound to this owner's slot until next submit.
                            // Fail closed on GL loss; never publish half-scattered pixels.
                            if(staged && !verify){
                                checkpoint()
                                around {
                                    G.glBindBuffer(STORAGE,readyBuffers[1])
                                    val view=G.glMapBufferRange(STORAGE,0,count*4,G.GL_MAP_READ_BIT) as? ByteBuffer
                                    checkNotNull(view)
                                    try{view.order(ByteOrder.nativeOrder()).asIntBuffer().get(data,offset,count)}
                                    finally{check(G.glUnmapBuffer(STORAGE))}
                                    check(G.glGetError()==G.GL_NO_ERROR)
                                }
                                trace.count("photo121Recovered",count.toLong())
                            }
                            trace.count("photo19Fallback",1)
                            batch19=null
                            mode121=0L
                        }else{
                            trace.count("photo19Aes",trial.aes.toLong())
                            trace.count("photo19Only",trial.only.toLong())
                            trace.count("photo19Hits",trial.hits.toLong())
                            if(verify)compare19=trial
                            else{
                                trial.commit(data,offset,count)
                                fusedOnlyCpu+=trial.only.toLong()
                                fusedGpu+=(count-trial.only-trial.aes).toLong()
                                trace.count("raw12NativeSparseAesPixels",trial.aes.toLong())
                                trace.count("raw12PhotoMemoHits",trial.hits.toLong())
                                trace.count("raw12PhotoMemoMisses",(trial.only+trial.aes-trial.hits).toLong())
                                trace.count("photo19Committed",count.toLong())
                                return trial.aes.toLong()
                            }
                        }
                    }
                    var used=0L
                    var pending=0
                    var nativeGood=0L
                    var nativeFallback=0L
                    var cubeOnly=0L
                    var refined14=0L
                    var mismatch14=0L
                    fun dispatch(){
                        if(pending==0)return
                        checkpoint()
                        bulk91?.upload(scratch.index,pending)
                        val got=if(coded==null || checking) -1 else ExportPerf.wallAndOwnerCpu(trace,"aes79Sparse"){
                            try{
                                Raw12ExactNative.repair79(scratch.parameters,params.knots,params.width,params.height,params.depth,
                                    source,scratch.indices,requireNotNull(scratch.proposal),pending,x,y+firstRow,width,height,w,h,
                                    style.strength,style.localStrength)
                            }catch(_:UnsatisfiedLinkError){-1}
                        }
                        val take=active && got==pending
                        val rc=if(take)got else ExportPerf.wallAndOwnerCpu(trace,"raw12NativeExactSparse"){
                            fun part(indices:ByteBuffer,output:ByteBuffer,size:Int)=
                                Raw12ExactNative.repair(scratch.parameters,params.knots,params.width,params.height,params.depth,
                                    source,indices,output,size,x,y+firstRow,width,height,w,h,style.strength,style.localStrength)
                            if(math94!=null){
                                if(run106(pending))return@wallAndOwnerCpu pending
                                val result94=try{
                                    if(vector86==null)Raw12ExactNative.repair94Scalar(
                                        scratch.parameters,params.knots,params.width,params.height,params.depth,
                                        source,scratch.indices,scratch.output,pending,x,y+firstRow,width,height,w,h,
                                        style.strength,style.localStrength)
                                    else Raw12ExactNative.repair94(
                                        scratch.parameters,params.knots,params.width,params.height,params.depth,
                                        source,scratch.indices,scratch.output,pending,x,y+firstRow,width,height,w,h,
                                        style.strength,style.localStrength)
                                }catch(_:UnsatisfiedLinkError){-1}
                                val packed94=vector86!=null && result94==65536+pending
                                if(result94==pending || packed94){
                                    math94.count("math94Pixels",pending.toLong())
                                    if(packed94){
                                        math94.count("math94Vector",pending.toLong())
                                        math94.count("neon86Batches",1)
                                        math94.count("neon86Pixels",pending.toLong())
                                    }else vector86?.count("neon86Scalar",pending.toLong())
                                    return@wallAndOwnerCpu pending
                                }
                                // Refusal or absent symbol: recompute all pending words via the original branch.
                                math94.count("math94Declined",pending.toLong())
                            }
                            if(split!=null&&pending>=4096){
                                trace?.count("splitGuard15Batches",1)
                                split.repair(scratch.indices,scratch.output,pending,::part)
                            }else if(vector86!=null){
                                val rc86=try {
                                    Raw12ExactNative.repair86(scratch.parameters,params.knots,params.width,params.height,params.depth,
                                        source,scratch.indices,scratch.output,pending,x,y+firstRow,width,height,w,h,
                                        style.strength,style.localStrength)
                                }catch(_:UnsatisfiedLinkError){-1}
                                when(rc86){
                                    65536+pending->{
                                        vector86.count("neon86Batches",1)
                                        vector86.count("neon86Pixels",pending.toLong())
                                        pending
                                    }
                                    pending->{
                                        vector86.count("neon86Scalar",pending.toLong())
                                        pending
                                    }
                                    else->{
                                        vector86.count("neon86Declined",pending.toLong())
                                        part(scratch.indices,scratch.output,pending)
                                    }
                                }
                            }else part(scratch.indices,scratch.output,pending)
                        }
                        if(audit!=null){
                            val checked=if(!take && got==pending && rc==pending)pending else 0
                            var different=0
                            for(i in 0 until checked)if(scratch.values[i]!=coded!![i])different++
                            if(coded!=null)audit.admitted(pending)
                            // Proposal words were replaced in place by JNI. Read original markers from the GPU array.
                            if(!active && coded!=null)for(i in 0 until pending)coded.put(i,data[offset+scratch.index[i]])
                            audit.observeBatch(scratch.index,pending,x,y+firstRow,width,coded,checked,different,
                                rc!=pending || (coded!=null && got!=pending))
                            checkpoint()
                        }
                        val values=if(take)requireNotNull(coded) else scratch.values
                        if(bulk91!=null){
                            bulk91.scatter(values,pending,rc,
                                { ix->fallback.pixelAt(original[ix],ix%width,y+firstRow+ix/width) }
                            ){ ix,computed->
                                data[offset+ix]=if(memo!=null)memo.packedExact(computed) else cube.packedExact(computed)
                            }
                        }else for(k in 0 until pending){
                            val ix=scratch.index[k]
                            val computed=if(rc==pending)values[k] else
                                fallback.pixelAt(original[ix],ix%width,y+firstRow+ix/width)
                            data[offset+ix]=if(memo!=null)memo.packedExact(computed) else cube.packedExact(computed)
                        }
                        if(rc==pending)nativeGood+=pending.toLong() else nativeFallback+=pending.toLong()
                        used+=pending.toLong()
                        pending=0
                    }
                    for(n in 0 until count){
                        if(n%8192==0)checkpoint()
                        val word=data[offset+n]
                        when {
                            word==0 || (coded!=null && AesGuard79.isCandidate(word))->{
                                coded?.put(pending,word)
                                if(bulk91!=null)bulk91.positions[pending]=n else scratch.index.put(pending,n)
                                pending++
                                if(pending==scratch.capacity)dispatch()
                            }
                            word ushr 24==1->{
                                val opaque=word or 0xff000000.toInt()
                                data[offset+n]=if(memo!=null)memo.packedExact(opaque) else cube.packedExact(opaque)
                                cubeOnly++
                            }
                            word ushr 24==2&&exactProgram14!=0->{
                                val gpu=word or 0xff000000.toInt()
                                if(verify14){
                                    val prior=requireNotNull(verifyWords14)[n]
                                    check(prior ushr 24==1)
                                    val cpu=cube.packedExact(prior or 0xff000000.toInt())
                                    if(cpu!=gpu)mismatch14++
                                    data[offset+n]=cpu
                                }else data[offset+n]=gpu
                                refined14++
                            }
                            else->check(word ushr 24==255)
                        }
                    }
                    dispatch()
                    audit?.observeBand(data,offset,count)
                    fusedOnlyCpu+=cubeOnly
                    compare19?.let { trial19->
                        trace?.count("photo19Checked",count.toLong())
                        val differences=trial19.differences(data,offset,count)
                        trace?.count("photo19Different",differences)
                        if(differences!=0L){batch19=null;mode121=0L}
                    }
                    fusedGpu+=count-used-cubeOnly
                    if(!checking){
                        if(bulk91!=null){
                            trace?.count("bulk91Pixels",nativeGood)
                            trace?.count("bulk91Fallback",nativeFallback)
                        }
                        trace?.count("raw12NativeSparseAesPixels",nativeGood)
                        trace?.count("raw12NativeSparseFallbackPixels",nativeFallback)
                        if(exactProgram14!=0){
                            trace?.count("exactGpuLut14Pixels",refined14)
                            if(verify14){
                                trace?.count("exactGpuLut14Verified",refined14)
                                trace?.count("exactGpuLut14Mismatch",mismatch14)
                            }
                        }
                    }
                    return used
                }
                val dualLimit=if(postCube==null)65536 else PHOTO_SLOT_PIXELS
                if(repair246==null&&packed18==null&&dualReserved&&!checking&&trace!=null&&pressureAtTile==QueuedMonitorPressure.PASSIVE&&
                    width in 1..dualLimit&&sourceRows>dualLimit/width){
                    val drain:((Slot11)->Long)?=if(postCube==null)null else { slot ->
                        repairPhoto(requireNotNull(slot.source),requireNotNull(slot.upload),slot.y,slot.rows)
                    }
                    val done=passivePipelined(data,width,sourceRows,x,y,w,h,style,qMilli,repair,trace,checkpoint,drain)
                    if(done==null){
                        trace.count("aes11DualWithdrawnBand",1)
                        // Whole-band original is intact; CPU route uses the same coefficients.
                        return null
                    }
                    repaired=done;row=sourceRows
                }
                val tail99=if(!checking&&trace?.aesGpuPass=="Guide"&&packed18==null&&
                    repair!=null&&postCube!=null&&nativeTicket12!=null&&width in 1..65536)
                    tailStorage99?.let{RawFence99(width,sourceRows,it)} else null
                fun drain99(overlap:Boolean){
                    val start=System.nanoTime()
                    checkpoint()
                    val done=ExportPerf.wallAndOwnerCpu(trace,"aesQuantGuardCpu"){
                        requireNotNull(tail99).drain(row,::repairPhoto)
                    }
                    repaired+=done
                    val elapsed=System.nanoTime()-start
                    trace?.count(if(overlap)"f99Pairs" else "f99Serial",1)
                    trace?.count("f99DeferredRepairs",done)
                    trace?.count("f99DrainNs",elapsed)
                    trace?.maximum("f99MaxDrainNs",elapsed)
                    trace?.count("aesReadyGpuPixels",requireNotNull(tail99).lastPixels-done)
                }
                var mixedTilePressure=false
                while(row<sourceRows){
                    val admissionStart=if(trace!=null && route.ready)System.nanoTime()else 0L
                    if(!beforeTile(trace,checkpoint))return null
                    if(admissionStart!=0L)trace?.time("aesAdmission86",System.nanoTime()-admissionStart)
                    if(claim?.stillFits()!=true){trace?.count("aesGpuLeaseRevoked",1);close();return null}
                    val bounded=pressureAtTile==QueuedMonitorPressure.READY
                    if(bounded&&width>readyBudget.targetPixels(readyBacklog,readySignals))
                        trace?.count("aesReadySoftTargetBelowRowFloor",1)
                    val height=if(bounded)minOf(sourceRows-row,readyBudget.rows(width,readyBacklog,readySignals))else sourceRows-row
                    val offset=row*width
                    val count=width*height
                    val wire18=packed18?.chunk(offset,count)
                    val healthy99=tail99!=null&&bounded&&readyBacklog<2L&&!readySignals.limitCpu&&!readySignals.limitGpu&&
                        readyBudget.paceNs(readyBacklog,readySignals)==0L
                    if(tail99?.pending==true&&!healthy99)drain99(false)
                    if(bounded&&!checking&&trace!=null&&readyCompleted>0&&trace.aesReadyFaultAfter in 1..readyCompleted){
                        trace.count("aesReadyInjectedMidTicketFailure",1)
                        throw IllegalStateException("Aes READY lab mid-ticket fault")
                    }
                    val started=System.nanoTime()
                    val ran=around {
                        val len=count*4
                        val wordCount=if(useRaw12GuardBitset)(count+31)/32 else 0
                        val maskBytes=if(verify14)len else wordCount*4
                        if(readyBufferBytes<len){
                            if(readyBuffers[0]==0)G.glGenBuffers(2,readyBuffers,0)
                            val direct=ByteBuffer.allocateDirect(len).order(ByteOrder.nativeOrder())
                            readySourceBytes12=direct
                            readyScratch=direct.asIntBuffer()
                            G.glBindBuffer(STORAGE,readyBuffers[0]);G.glBufferData(STORAGE,len,null,G.GL_STREAM_DRAW)
                            G.glBindBuffer(STORAGE,readyBuffers[1]);G.glBufferData(STORAGE,len+maskBytes,null,G.GL_STREAM_READ)
                            if(verify14)verifyWords14=IntArray(count)
                            if(useRaw12GuardBitset){
                                guardWords12=IntArray(wordCount)
                                guardZero12=ByteBuffer.allocateDirect(maskBytes).order(ByteOrder.nativeOrder())
                            }
                            readyBufferBytes=len
                        }
                        val direct:java.nio.Buffer=if(wire18!=null)wire18 else requireNotNull(readyScratch).also{
                            it.clear();it.put(data,offset,count);it.rewind()
                        }
                        G.glBindBuffer(STORAGE,readyBuffers[0])
                        ExportPerf.measure(trace,"aesGpuUpload"){G.glBufferSubData(STORAGE,0,len,direct)}
                        if(useRaw12GuardBitset){
                            val zeros=requireNotNull(guardZero12)
                            zeros.clear();zeros.limit(maskBytes)
                            G.glBindBuffer(STORAGE,readyBuffers[1])
                            G.glBufferSubData(STORAGE,len,maskBytes,zeros)
                        }
                        G.glBindBufferBase(STORAGE,0,readyBuffers[0]);G.glBindBufferBase(STORAGE,1,readyBuffers[1]);G.glBindBufferBase(STORAGE,2,paramBuffer)
                        G.glUseProgram(program)
                        if(postCube!=null){
                            G.glBindBufferBase(STORAGE,3,photoCubeBuffer)
                            G.glUniform1i(uniform("photoSize"),postCube.size)
                        }
                        fun pair(k:String,a:Int,b:Int)=G.glUniform2i(uniform(k),a,b)
                        pair("uBand",width,height);pair("uOrigin",x,y+row);pair("uFull",w,h)
                        G.glUniform4i(uniform("uDims"),params.knots,params.depth,params.height,params.width)
                        G.glUniform2f(uniform("uStrength"),style.strength,style.localStrength)
                        G.glUniform1i(uniform("uVolumeMode"),if(!useVolumes)0 else if(qMilli>0)2 else 1)
                        G.glUniform1f(uniform("uQuantGuardInCodes"),qMilli/1000f)
                        for(k in 0..2){
                            G.glActiveTexture(G.GL_TEXTURE0+k)
                            G.glBindTexture(G.GL_TEXTURE_3D,volumes[k]);G.glUniform1i(uniform("uVolume"+k),k)
                        }
                        G.glActiveTexture(G.GL_TEXTURE0)
                        checkpoint()
                        if(route.ready) {
                            val next=ExportPressure.readyAesDecision()
                            if(next.pressure==QueuedMonitorPressure.LATE||next.pressure==QueuedMonitorPressure.TEMP_OR_MEMORY_DENIED||
                                next.pressure==QueuedMonitorPressure.READY&&!bounded){
                                trace?.count("aesReadyPreDispatchAvoided"+next.reason,1)
                                return@around false
                            }
                        }
                        val f=ExportPerf.measure(trace,"aesGpuSubmit"){
                            C.glDispatchCompute((width+7)/8,(height+7)/8,1)
                            if(exactProgram14!=0){
                                C.glMemoryBarrier(C.GL_SHADER_STORAGE_BARRIER_BIT)
                                G.glUseProgram(exactProgram14)
                                G.glUniform2i(G.glGetUniformLocation(exactProgram14,"extent"),width,height)
                                G.glUniform1i(G.glGetUniformLocation(exactProgram14,"side"),requireNotNull(postCube).size)
                                G.glUniform1i(G.glGetUniformLocation(exactProgram14,"verifyOffset"),if(verify14)count else 0)
                                C.glDispatchCompute((width+7)/8,(height+7)/8,1)
                            }
                            C.glMemoryBarrier(C.GL_SHADER_STORAGE_BARRIER_BIT or C.GL_BUFFER_UPDATE_BARRIER_BIT)
                            G.glFenceSync(G.GL_SYNC_GPU_COMMANDS_COMPLETE,0)
                        }
                        check(f!=0L)
                        try{
                            // Start the deadline before flushing. Finish only the previous, read-back
                            // tile's tail. A denied/failed new submit never commits the partial band.
                            val end=System.nanoTime()+(if(bounded)readyFenceLimitNs else 500_000_000L)
                            if(tail99?.pending==true){
                                G.glFlush()
                                drain99(true)
                            }
                            val poll99=if(tail99!=null)System.nanoTime()else 0L
                            ExportPerf.measure(trace,"aesGpuFence"){
                                while(true){
                                    checkpoint()
                                    val state=G.glClientWaitSync(f,G.GL_SYNC_FLUSH_COMMANDS_BIT,1_000_000L)
                                    if(state==G.GL_ALREADY_SIGNALED||state==G.GL_CONDITION_SATISFIED)break
                                    if(state!=G.GL_TIMEOUT_EXPIRED||System.nanoTime()>end){
                                        if(tail99!=null)trace?.count("f99Timeout",1)
                                        trace?.count("aesGpuFenceTimedOut",1)
                                        error(" bounded Aes GLES fence not ready")
                                    }
                                }
                            }
                            if(tail99!=null)trace?.count("f99WaitNs",System.nanoTime()-poll99)
                            G.glBindBuffer(STORAGE,readyBuffers[1])
                            ExportPerf.measure(trace,"aesGpuRead"){
                                val view=G.glMapBufferRange(STORAGE,0,len+maskBytes,G.GL_MAP_READ_BIT) as? ByteBuffer
                                val read=checkNotNull(view).order(ByteOrder.nativeOrder()).asIntBuffer()
                                try {
                                    val stage=if(!checking && mode121!=0L)batch19 else null
                                    if(stage!=null){
                                        check(repair!=null && nativeTicket12!=null && postCube!=null &&
                                            !useRaw12GuardBitset && exactProgram14==0 && tail99==null)
                                        stage.stage121(read,count)
                                        trace?.count("photo121Staged",count.toLong())
                                    }
                                    if(stage==null||mode121==1L)read.get(data,offset,count)
                                    if(verify14)read.get(requireNotNull(verifyWords14),0,count)
                                    if(useRaw12GuardBitset)read.get(requireNotNull(guardWords12),0,wordCount)
                                }finally{check(G.glUnmapBuffer(STORAGE))}
                            }
                            check(G.glGetError()==G.GL_NO_ERROR)
                        }finally{G.glDeleteSync(f)}
                        true
                    }
                    if(!ran)continue
                    val occupied=System.nanoTime()-started
                    checkpoint()
                    val defer99=if(healthy99)RawFence99.tail(width,height,sourceRows-row-height,true)else 0
                    val fixOwner246=if(checking)null else route.guard147
                    val fixStart246=if(fixOwner246!=null)System.nanoTime()else 0L
                    val corrected=if(repair!=null)ExportPerf.wallAndOwnerCpu(trace,"aesQuantGuardCpu"){
                        // The scratch upload is untouched by readback of the separate output SSBO.
                        // At this point it still owns exactly this chunk's original packed words.
                        val original=wire18?.asIntBuffer()?:requireNotNull(readyScratch)
                        var used=0L
                        if(repair246!=null){
                            check(postCube==null && !useRaw12GuardBitset && wire18==null)
                            used=repair246.repair246(repair,original,data,offset,height,width,y+row,checking,checkpoint)
                        }else if(useRaw12GuardBitset){
                            val lut=requireNotNull(postCube)
                            val map=requireNotNull(guardWords12)
                            val words=(count+31)/32
                            var cubeOnly=0L
                            var marked=0L
                            for(k in 0 until words){
                                if(k%256==0)checkpoint()
                                var pending=map[k]
                                while(pending!=0){
                                    val bit=Integer.numberOfTrailingZeros(pending)
                                    pending = pending and (pending-1)
                                    val n=k*32+bit
                                    check(n<count)
                                    val index=offset+n
                                    val word=data[index]
                                    if(word==0){
                                        val j=n/width;val col=n-j*width
                                        data[index]=lut.packedExact(repair.pixelAt(original[n],col,y+row+j));used++
                                    }else {
                                        check(word ushr 24==1)
                                        data[index]=lut.packedExact(word or 0xff000000.toInt());cubeOnly++
                                    }
                                    marked++
                                }
                            }
                            fusedOnlyCpu+=cubeOnly
                            fusedGpu+=count-marked
                            if(!checking){
                                trace?.count("raw12GuardMaskBytes",(words*4L))
                                trace?.count("raw12GuardMaskSetBits",marked)
                            }
                        }else if(nativeTicket12!=null&&postCube!=null){
                            if(defer99>0){
                                val copyTime=System.nanoTime()
                                requireNotNull(tail99).keep(original,row,height,defer99)
                                trace?.count("f99Kept",1)
                                trace?.count("f99Pixels",defer99.toLong()*width)
                                trace?.count("f99CopyNs",System.nanoTime()-copyTime)
                            }
                            if(height>defer99)
                                used=repairPhoto(wire18?:requireNotNull(readySourceBytes12),original,row,height-defer99)
                        }else for(i in 0 until height){
                            if(i%8==0)checkpoint()
                            val baseAt=offset+i*width
                            if(postCube==null){
                                for(col in 0 until width)if(data[baseAt+col]==0){
                                    data[baseAt+col]=repair.pixelAt(original[i*width+col],col,y+row+i);used++
                                }
                            }else {
                                for(col in 0 until width){
                                    val at=baseAt+col;val packed=data[at]
                                    when {
                                        packed==0->{
                                            data[at]=postCube.packedExact(repair.pixelAt(original[i*width+col],col,y+row+i))
                                            used++
                                        }
                                        packed ushr 24==1->{
                                            data[at]=postCube.packedExact(packed or 0xff000000.toInt())
                                            fusedOnlyCpu++
                                        }
                                        else->{check(packed ushr 24==255);fusedGpu++}
                                    }
                                }
                            }
                        }
                        used
                    }else 0L
                    if(fixOwner246!=null)fixOwner246.fixNs246+=System.nanoTime()-fixStart246
                    repaired+=corrected
                    if(wire18!=null&&!checking){
                        trace?.count("raw18DirectUploadChunks",1)
                        trace?.count("raw18DirectUploadExactInputBytes",count*4L)
                    }
                    if(bounded){
                        if(!checking && readyBudget.completeAes(occupied,readyBacklog,readySignals))
                            trace?.count("aesSmallRecovery85",1)
                        lastReadyDone=System.nanoTime()
                        if(!checking){
                            readyCompleted++
                            route.guard147?.readyChunk(occupied)
                            mixedTilePressure=true
                            trace?.count("aesReadyGpuChunks",1)
                            if(height==1)trace?.count("aesSingleRow86",1)
                            if(occupied>9_000_000L)trace?.count("aesOver9ms86",1)
                            if(readyBacklog>=2)trace?.count("aesBacklog86",1)
                            if(tail99!=null){
                                trace?.count("f99OccupiedNs",occupied)
                                if(occupied>9_000_000L)trace?.count("f99Over9ms",1)
                            }
                            trace?.count("aesReadyGpuPixels",count.toLong()-defer99.toLong()*width-corrected)
                            if(readyCompleted==1)android.util.Log.i("NLinkAesReady","first completed monitored chunk pixels="+count+
                                " occupiedUs="+occupied/1_000+" fenced=true")
                            trace?.maximum("aesReadyPeakChunkPixels",count.toLong())
                            trace?.count("aesReadyBudget"+readyBudget.mode.name,1)
                            if(readySignals.limitGpu)trace?.count("aesReadySystemReduced",1)
                            trace?.maximum("aesReadyMaxOccupiedNs",occupied)
                            trace?.time("aesReadyOccupied",occupied)
                        }
                    }
                    row+=height
                }
                check(tail99?.pending!=true)
                if(mixedTilePressure&&!checking)trace?.count("aesReadyGpuSourceBands",1)
                val dst=if(!checking && src!=null && !persistent && postCube==null &&
                    route.guard147?.forward195?.take(src,data)==true)src
                    else Bitmap.createBitmap(data,width,sourceRows,Bitmap.Config.ARGB_8888)
                if(!checking){
                    route.guard147?.completed(repaired)
                    trace?.count("aesGpuPixels",n-repaired)
                    if(packed18!=null)trace?.count("raw18DirectCompletedBandPixels",n)
                    if(postCube!=null){
                        check(fusedGpu+fusedOnlyCpu+repaired==n)
                        trace?.count("raw12PhotographyGpuPixels",fusedGpu)
                        trace?.count("raw12PhotographyOnlyCpuGuardPixels",fusedOnlyCpu)
                        trace?.count("raw12PhotographyAndAesCpuGuardPixels",repaired)
                        if(memo!=null){
                            trace?.count("raw12PhotoMemoHits",memo.hits-hitsBefore)
                            trace?.count("raw12PhotoMemoMisses",memo.misses-missesBefore)
                        }
                    }
                    trace?.count("aesQuantGuardCpuPixels",repaired)
                    trace?.count("aes"+(trace?.aesGpuPass?:"Standalone")+"GpuPixels",n-repaired)
                    trace?.count("aes"+(trace?.aesGpuPass?:"Standalone")+"QuantCpuPixels",repaired)
                    trace?.count("aesGpuBands",1)
                    trace?.count(if(!useVolumes)"aesGpuSsboBands" else if(qMilli>0)"aesGpuManuallyInterpolatedVolumeBands" else "aesGpuTextureBands",1)
                    trace?.maximum("aesGpuSourceWidth",w.toLong())
                    trace?.maximum("aesGpuPeakBandPixels",n)
                }
                return dst
            }catch(cancelled:kotlinx.coroutines.CancellationException){throw cancelled}
            catch(cancelled:InterruptedException){throw cancelled}
            catch(e:RuntimeException){
                failed=true
                trace?.count("aesGpuFailures",1)
                android.util.Log.w("NLinkAes","GLES band declined; same coefficients retained for CPU",e)
                close()
                return null
            }
        }
        override fun close(){
            check(Thread.currentThread()===owner)
            try {
                if(ctx!=EGL14.EGL_NO_CONTEXT&&surface!=EGL14.EGL_NO_SURFACE){
                    runCatching{around{
                        guideFence24?.close{G.glDeleteSync(it)}
                        if(paramBuffer!=0)G.glDeleteBuffers(1,intArrayOf(paramBuffer),0)
                        if(photoCubeBuffer!=0)G.glDeleteBuffers(1,intArrayOf(photoCubeBuffer),0)
                        if(readyBuffers.any{it!=0})G.glDeleteBuffers(2,readyBuffers,0)
                        asynchronous.forEach(::releaseSlot)
                        G.glDeleteTextures(3,volumes,0)
                        if(guideField!=0||guideTable!=0)G.glDeleteBuffers(2,intArrayOf(guideField,guideTable),0)
                        if(rawGuideBuffers12.any{it!=0})G.glDeleteBuffers(2,rawGuideBuffers12,0)
                        if(guideProgram!=0)G.glDeleteProgram(guideProgram)
                        if(exactProgram14!=0)G.glDeleteProgram(exactProgram14)
                        if(program!=0)G.glDeleteProgram(program)
                    }}
                }
            } finally {
                if(persistent&&ctx!=EGL14.EGL_NO_CONTEXT&&EGL14.eglGetCurrentContext()==ctx)
                    EGL14.eglMakeCurrent(display,EGL14.EGL_NO_SURFACE,EGL14.EGL_NO_SURFACE,EGL14.EGL_NO_CONTEXT)
                if(surface!=EGL14.EGL_NO_SURFACE)EGL14.eglDestroySurface(display,surface)
                if(ctx!=EGL14.EGL_NO_CONTEXT)EGL14.eglDestroyContext(display,ctx)
                cachedUniforms.clear()
                // Other project renderers can hold the default display. Never globally terminate it.
                surface=EGL14.EGL_NO_SURFACE;ctx=EGL14.EGL_NO_CONTEXT;program=0;paramBuffer=0;photoCubeBuffer=0
                guardZero12=null;guardWords12=null;useRaw12GuardBitset=false
                exactProgram14=0;exactRequested14=false;verify14=false;verifyWords14=null
                volumes.fill(0);useVolumes=false
                guideProgram=0;guideField=0;guideTable=0;uploadedGuide=null;uploadedBasic=null;rawAuditInput=null
                rawGuideBuffers12.fill(0);rawGuideCapacity12=0;rawGuideUniforms12.clear()
                readyBuffers.fill(0);readyScratch=null;readySourceBytes12=null;nativeTicket12=null;readyBufferBytes=0;tailStorage99=null
                split15?.close();split15=null
                if(aesParams!=null)claim?.close()
                recoveryTrace24?.let { trace ->
                    val keys=listOf("guideRecover24","guideTimeout24","guide24Injected","guide24Quarantine",
                        "guide24Busy","guide24ScalarBands","guide24Retired","guide24Resumed","guide24Stopped",
                        "rawGuideGpuAuditFenceTimeout","rawGuideGpuAuditWaitFailed","rawGuideGpuAuditDriverFailure",
                        "rawGuideGpuAuditBands","rawGuideGpuAuditPixels","jpegWindow15Scalar")
                    android.util.Log.i("NLinkRaw12Default","GUIDE24 "+keys.joinToString(" "){"$it="+trace.value(it)})
                }
                recoveryTrace24=null
                if(fences65>0){
                    android.util.Log.i("NLinkRaw12Default",
                        "BASIC65 fences=$fences65 polls=$polls65 expired=$timeouts65 errors=$errors65 direct=$direct65"+
                        " firstOver1ms=$slowFirst65 firstExpired=$firstTimeouts65 maxFirstNs=$maxFirstNs65"+
                        " firstNs=$firstNs65 totalNs=$pollNs65")
                    fences65=0;polls65=0;timeouts65=0;errors65=0;direct65=0
                    slowFirst65=0;firstTimeouts65=0;firstNs65=0;pollNs65=0;maxFirstNs65=0
                }

                claim=null;budget=null;claimedBandPixels=0L;qualified=false;dualReserved=false
                val memo=photoMemo
                photoMemo=null;batch19=null;mode121=0L
                if(memo!=null)android.util.Log.i("NLinkPhotoMemo","hits=${memo.hits} misses=${memo.misses} reservedBytes=${PhotoCubeMemo.RESERVED_BYTES}")
            }
        }
    }
}

