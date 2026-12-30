#pragma once
// Preview only. One texel per supported coefficient, one dispatch per ordered face effect.
#include "nlink_live_detail.hpp"
namespace nlink_portrait109 {
using namespace nlink_color;
inline constexpr char shader109[]=R"P(#version 310 es
layout(local_size_x=64) in;
precision highp float; precision highp int;
layout(std430,binding=0) readonly buffer Source { uint original[]; };
layout(std430,binding=1) buffer Destination { uint corrected[]; };
uniform highp usampler2D records;
uniform int offset109,count109,following109;
uniform float gain109;
// Do not add 0.5 in FP32 or round a 0–255 sum first. Round the signed amount
// separately with ties toward positive infinity (Math.round on integer base).
ivec3 shift109(vec3 amount){
    vec3 m=abs(amount);
    ivec3 v=ivec3(floor(m));
    vec3 f=fract(m);
    ivec3 neg=ivec3(lessThan(amount,vec3(0.)));
    return (1-neg)*(v+ivec3(greaterThanEqual(f,vec3(.5))))-neg*(v+ivec3(greaterThan(f,vec3(.5))));
}
void main(){
    int i=int(gl_GlobalInvocationID.x);
    if(i>=count109)return;
    int at=offset109+i;
    uvec4 sample109=texelFetch(records,ivec2(at&1023,at>>10),0);
    uint k=sample109.x;
    uint px=following109!=0 ? corrected[k] : original[k];
    ivec3 c=ivec3(px&255u,(px>>8)&255u,(px>>16)&255u);
    c=clamp(c+shift109(uintBitsToFloat(sample109.yzw)*gain109),ivec3(0),ivec3(255));
    corrected[k]=0xff000000u | uint(c.r) | (uint(c.g)<<8) | (uint(c.b)<<16);
}
)P";
inline constexpr char shader122[]=R"P(#version 310 es
layout(local_size_x=64) in;
precision highp float; precision highp int;
layout(std430,binding=0) readonly buffer Source { uint original[]; };
layout(std430,binding=1) buffer Destination { uint corrected[]; };
uniform highp usampler2D records;
uniform int offset109,count109;
uniform float gain109;
// Do not add 0.5 in FP32 or round a 0–255 sum first. Round the signed amount
// separately with ties toward positive infinity (Math.round on integer base).
ivec3 shift109(vec3 amount){
    vec3 m=abs(amount);
    ivec3 v=ivec3(floor(m));
    vec3 f=fract(m);
    ivec3 neg=ivec3(lessThan(amount,vec3(0.)));
    return (1-neg)*(v+ivec3(greaterThanEqual(f,vec3(.5))))-neg*(v+ivec3(greaterThan(f,vec3(.5))));
}
void main(){
    int i=int(gl_GlobalInvocationID.x);
    if(i>=count109)return;
    int at=offset109+i;
    uvec4 sample109=texelFetch(records,ivec2(at&1023,at>>10),0);
    uint k=sample109.x&0x3fffffffu;
    uint px=(sample109.x&0x40000000u)!=0u ? corrected[k] : original[k];
    ivec3 c=ivec3(px&255u,(px>>8)&255u,(px>>16)&255u);
    c=clamp(c+shift109(uintBitsToFloat(sample109.yzw)*gain109),ivec3(0),ivec3(255));
    corrected[k]=0xff000000u | uint(c.r) | (uint(c.g)<<8) | (uint(c.b)<<16);
}
)P";
// Validated, strictly increasing support in each layer, 0 <= pixel index < 2^21.
// Mark only later visits to a pixel. This private packet never crosses the JNI boundary.
// At most 256 KiB transient scratch, released before GPU allocation; no per-frame work.
inline void mark122(jint* packet,int n,unsigned char* seen) {
    for(int i=0;i<n;i++) {
        const int at=4*i, k=packet[at];
        const unsigned char bit=static_cast<unsigned char>(1u<<(k&7));
        if(seen[k>>3]&bit)packet[at]|=0x40000000;
        seen[k>>3]|=bit;
    }
}
struct Field {
    // Frozen per session. The default path compiles the unchanged Z109 shader.
    bool first122=false, copied122=false;
    jlong frames122=0;
    GLuint texture=0,program=0,buffer=0;
    int count[4]{},layers=0;
    float gains[4]{};
    bool init=false;
    ~Field(){
        if(buffer)glDeleteBuffers(1,&buffer);
        if(texture)glDeleteTextures(1,&texture);
        if(program)glDeleteProgram(program);
    }
    void upload(JNIEnv* env,int w,int h,jintArray words,jintArray lengths){
        check(words&&lengths&&w>0&&h>0&&int64_t(w)*h<=2097152,"portrait dimensions");
        layers=env->GetArrayLength(lengths);
        check(layers>=1 && layers<=4,"portrait layers");
        env->GetIntArrayRegion(lengths,0,layers,count);
        check(!env->ExceptionCheck(),"portrait lengths");
        int n=0;
        for(int k=0;k<layers;k++){
            check(count[k]>=0 && count[k]<=524288-n,"portrait field cap");
            n+=count[k];
        }
        check(n>0&&env->GetArrayLength(words)==n*4,"portrait texel count");
        const int rows=(n+1023)/1024;
        std::vector<jint> packet(size_t(rows)*1024*4);
        env->GetIntArrayRegion(words,0,n*4,packet.data());
        check(!env->ExceptionCheck(),"portrait data");
        int at=0;
        for(int k=0;k<layers;k++){
            int last=-1;
            for(int i=0;i<count[k];++i,at+=4){
                check(packet[at]>last && packet[at]<w*h,"portrait index order");
                last=packet[at];
                for(int ch=1;ch<=3;ch++)
                    check((uint32_t(packet[at+ch])&0x7fffffffu)<=0x44000000u,"portrait coefficient"); // finite abs <= 512
            }
        }
        if(first122 && layers>1){
            std::vector<unsigned char> seen((w*h+7)/8);
            mark122(packet.data(),n,seen.data());
        }
        program=nlink_live_detail::make(first122?shader122:shader109);
        glGenBuffers(1,&buffer);
        glBindBuffer(GL_SHADER_STORAGE_BUFFER,buffer);
        glBufferData(GL_SHADER_STORAGE_BUFFER,GLsizeiptr(w)*h*4,nullptr,GL_DYNAMIC_COPY);
        glGenTextures(1,&texture);
        glActiveTexture(GL_TEXTURE0);
        glBindTexture(GL_TEXTURE_2D,texture);
        glBindBuffer(GL_PIXEL_UNPACK_BUFFER,0);
        glTexStorage2D(GL_TEXTURE_2D,1,GL_RGBA32UI,1024,rows);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MIN_FILTER,GL_NEAREST);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MAG_FILTER,GL_NEAREST);
        glTexSubImage2D(GL_TEXTURE_2D,0,0,0,1024,rows,GL_RGBA_INTEGER,GL_UNSIGNED_INT,packet.data());
        gl_check("portrait upload");
        __android_log_print(ANDROID_LOG_INFO,"NLinkPortrait109","upload texels=%d layers=%d bytes=%d",n,layers,rows*16384);
    }
    void adjust(JNIEnv* env,jfloatArray a){
        check(a&&env->GetArrayLength(a)==layers,"portrait strength count");
        env->GetFloatArrayRegion(a,0,layers,gains);
        check(!env->ExceptionCheck(),"portrait gains");
        for(int i=0;i<layers;i++)check(gains[i]>=0.f&&gains[i]<=1.f,"portrait strength");
    }
    GLuint apply(GLuint source,int w,int h,bool changed){
        using namespace nlink_live_detail;
        // Never skip a zero-gain pass: its first write resets the preceding frame.
        copied122=!init || changed || (!first122 && layers>1);
        init=false; // A failed dispatch must be fully reseeded even if a caller retries.
        if(copied122){
            dependency();
            glBindBuffer(GL_COPY_READ_BUFFER,source);
            glBindBuffer(GL_COPY_WRITE_BUFFER,buffer);
            glCopyBufferSubData(GL_COPY_READ_BUFFER,GL_COPY_WRITE_BUFFER,0,0,GLsizeiptr(w)*h*4);
            glBindBuffer(GL_COPY_READ_BUFFER,0);
            glBindBuffer(GL_COPY_WRITE_BUFFER,0);
        }
        glUseProgram(program);
        glActiveTexture(GL_TEXTURE0);
        glBindTexture(GL_TEXTURE_2D,texture);
        b1(program,"records",0);
        bind(0,source);bind(1,buffer);
        int off=0;
        for(int k=0;k<layers;k++){
            if(count[k]==0)continue;
            b1(program,"offset109",off);
            b1(program,"count109",count[k]);
            if(!first122)b1(program,"following109",k!=0);
            f1(program,"gain109",gains[k]);
            glDispatchCompute((count[k]+63)/64,1,1);
            dependency();
            off+=count[k];
        }
        glBindTexture(GL_TEXTURE_2D,0);
        gl_check("portrait draw");
        init=true;
        ++frames122;
        return buffer;
    }
};
}
