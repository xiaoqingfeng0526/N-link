
#pragma once
#include "nlink_live_detail.hpp"
#include <cmath>
#include <cstring>
#include <vector>
#include <array>

namespace nlink_aes_live {
inline constexpr int K=33, D=8, H=16, W=16, volume=D*H*W, prefix=3*K+12, count=prefix+12*volume;
inline constexpr const char* source=R"aes(#version 310 es
precision highp float;
precision highp int;
precision highp sampler3D;
layout(local_size_x=8,local_size_y=8)in;
layout(std430,binding=0)readonly buffer InData{uint src[];};
layout(std430,binding=1)writeonly buffer OutData{uint dst[];};
layout(std430,binding=2)readonly buffer Params{float coeff[];};
uniform ivec2 shape,origin,fullShape;
uniform vec2 strength;
uniform int hw;
uniform sampler3D volume0,volume1,volume2;
float cur(int n,float v){
    float t=clamp(v,0.,1.)*32.;
    int lo=min(int(t),31);
    return mix(coeff[n*33+lo],coeff[n*33+lo+1],t-float(lo));
}
vec4 tap(int row,ivec3 p){
    int i=111+row*8192+(p.z*16+p.y)*16+p.x;
    return vec4(coeff[i],coeff[i+2048],coeff[i+4096],coeff[i+6144]);
}
vec4 slice(int ch,vec3 uv){
    if(hw!=0){
        if(ch==0)return texture(volume0,uv);
        if(ch==1)return texture(volume1,uv);
        return texture(volume2,uv);
    }
    vec3 q=clamp(uv*vec3(16.,16.,8.)-vec3(.5),vec3(0.),vec3(15.,15.,7.));
    ivec3 a=ivec3(q),b=min(a+ivec3(1),ivec3(15,15,7));
    vec3 t=q-vec3(a);
    int row=4*ch;
    vec4 lo=mix(mix(tap(row,a),tap(row,ivec3(b.x,a.y,a.z)),t.x),
                mix(tap(row,ivec3(a.x,b.y,a.z)),tap(row,ivec3(b.x,b.y,a.z)),t.x),t.y);
    vec4 hi=mix(mix(tap(row,ivec3(a.x,a.y,b.z)),tap(row,ivec3(b.x,a.y,b.z)),t.x),
                mix(tap(row,ivec3(a.x,b.y,b.z)),tap(row,b),t.x),t.y);
    return mix(lo,hi,t.z);
}
float transform(vec4 c,int channel,vec3 v,vec3 p){
    vec4 t=tanh(c);
    vec3 m=t.rgb*p.y;
    m[channel]=exp2(t[channel]*p.x);
    return dot(m,v)+p.z*t.a;
}
void main(){
    ivec2 loc=ivec2(gl_GlobalInvocationID.xy);
    if(any(greaterThanEqual(loc,shape)))return;
    int i=loc.y*shape.x+loc.x;
    uint v=src[i];
    if(strength.x==0.){dst[i]=v;return;}
    vec3 s=vec3(uvec3(v&255u,(v>>8u)&255u,(v>>16u)&255u))/255.;
    vec3 c=vec3(cur(0,s.r),cur(1,s.g),cur(2,s.b));
    vec3 g;
    for(int j=0;j<3;++j){
        int k=99+4*j;
        g[j]=transform(vec4(coeff[k],coeff[k+1],coeff[k+2],coeff[k+3]),j,c,vec3(2.,.25,.10));
    }
    vec3 full=g;
    if(strength.y>0.){
        vec2 p=(vec2(loc+origin)+vec2(.5))/vec2(fullShape);
        vec3 uv=vec3(p,clamp(dot(s,vec3(.2126,.7152,.0722)),0.,1.));
        for(int j=0;j<3;++j)full[j]=transform(slice(j,uv),j,g,vec3(1.5,.20,.12));
    }
    vec3 w=s+strength.x*(g+strength.y*(full-g)-s);
    uvec3 o=uvec3(roundEven(clamp(w,0.,1.)*255.));
    dst[i]=(v&0xff000000u)|o.r|(o.g<<8u)|(o.b<<16u);
}
)aes";
inline bool floatLinear(){
    GLint n=0;glGetIntegerv(GL_NUM_EXTENSIONS,&n);
    for(int i=0;i<n;++i){
        auto name=reinterpret_cast<const char*>(glGetStringi(GL_EXTENSIONS,i));
        if(name&&std::strcmp(name,"GL_OES_texture_float_linear")==0)return true;
    }
    return false;
}
inline void b2(GLuint pr,const char* u,int w,int h){glUniform2i(glGetUniformLocation(pr,u),w,h);}
inline uint32_t rgba(uint32_t argb){
    return (argb&0xff00ff00u)|((argb&0xffu)<<16u)|((argb>>16u)&0xffu);
}
struct Stage {
    enum { MANUAL=1, HARDWARE=2 };
    int mode=0;
    int w=0,h=0;
    GLuint program=0,constants=0,pixels=0;
    std::array<GLuint,3> textures{};
    float total=0.f,local=0.f;
    bool dirty=true;
    explicit Stage(int width,int height):w(width),h(height){
        using namespace nlink_color;
        check(w>0&&h>0&&int64_t(w)*h<=1500000,"AES live bound");
        program=nlink_live_detail::make(source);
        glGenBuffers(1,&constants);glGenBuffers(1,&pixels);
        glBindBuffer(GL_SHADER_STORAGE_BUFFER,pixels);
        glBufferData(GL_SHADER_STORAGE_BUFFER,GLsizeiptr(w)*h*4,nullptr,GL_DYNAMIC_DRAW);
        gl_check("AES live resources");
    }
    Stage(const Stage&)=delete;
    ~Stage(){
        glDeleteTextures(textures.size(),textures.data());
        if(constants)glDeleteBuffers(1,&constants);
        if(pixels)glDeleteBuffers(1,&pixels);
        if(program)glDeleteProgram(program);
    }
    void dispatch(GLuint src,GLuint dst,int ww,int hh,int xx,int yy,int fw,int fh,float t,float l,int path){
        glUseProgram(program);
        b2(program,"shape",ww,hh);b2(program,"origin",xx,yy);b2(program,"fullShape",fw,fh);
        glUniform2f(glGetUniformLocation(program,"strength"),t,l);
        glUniform1i(glGetUniformLocation(program,"hw"),path==HARDWARE?1:0);
        for(int g=0;g<3;g++){
            glActiveTexture(GL_TEXTURE0+g);glBindTexture(GL_TEXTURE_3D,textures[g]);
            const char* name=g==0?"volume0":g==1?"volume1":"volume2";
            glUniform1i(glGetUniformLocation(program,name),g);
        }
        glActiveTexture(GL_TEXTURE0);
        nlink_live_detail::bind(0,src);nlink_live_detail::bind(1,dst);nlink_live_detail::bind(2,constants);
        glDispatchCompute((ww+7)/8,(hh+7)/8,1);nlink_live_detail::dependency();
        nlink_color::gl_check("AES live dispatch");
    }
    bool parity(const std::array<jint,35>& expected,int path){
        GLuint scratch[2]{};glGenBuffers(2,scratch);
        std::array<uint32_t,35> input{};
        for(int i=0;i<35;i++)input[i]=0xff000000u|((i*47+11)%256)|(((i*97+55)%256)<<8u)|(((i*37+1)%256)<<16u);
        bool correct=false;
        try {
            glBindBuffer(GL_SHADER_STORAGE_BUFFER,scratch[0]);glBufferData(GL_SHADER_STORAGE_BUFFER,140,input.data(),GL_STATIC_DRAW);
            glBindBuffer(GL_SHADER_STORAGE_BUFFER,scratch[1]);glBufferData(GL_SHADER_STORAGE_BUFFER,140,nullptr,GL_DYNAMIC_DRAW);
            dispatch(scratch[0],scratch[1],7,5,2,3,19,13,.57f,.83f,path);
            glBindBuffer(GL_SHADER_STORAGE_BUFFER,scratch[1]);
            const auto got=static_cast<const uint32_t*>(glMapBufferRange(GL_SHADER_STORAGE_BUFFER,0,140,GL_MAP_READ_BIT));
            nlink_color::check(got,"AES live self-check map");
            correct=true;
            for(int i=0;i<35;i++){
                uint32_t norm=rgba(uint32_t(expected[i]));
                for(int sh=0;sh<32;sh+=8){
                    if(std::abs(int((norm>>sh)&255u)-int((got[i]>>sh)&255u))>1)correct=false;
                }
            }
            nlink_color::check(glUnmapBuffer(GL_SHADER_STORAGE_BUFFER),"AES live self-check unmap");
        }catch(...){glDeleteBuffers(2,scratch);throw;}
        glDeleteBuffers(2,scratch);
        return correct;
    }
    void setModel(JNIEnv* env,jfloatArray params,jintArray probe){
        using namespace nlink_color;
        check(params&&probe&&env->GetArrayLength(params)==count&&env->GetArrayLength(probe)==35,"AES live packet shape");
        std::vector<float> values(count);
        std::array<jint,35> reference{};
        env->GetFloatArrayRegion(params,0,count,values.data());
        env->GetIntArrayRegion(probe,0,35,reference.data());
        check(!env->ExceptionCheck(),"AES live packet read");
        for(float v:values)check(std::isfinite(v),"AES live finite params");
        glBindBuffer(GL_SHADER_STORAGE_BUFFER,constants);
        glBufferData(GL_SHADER_STORAGE_BUFFER,count*4,values.data(),GL_STATIC_DRAW);
        mode=MANUAL;
        if(floatLinear()){
            try{
                if(!textures[0])glGenTextures(3,textures.data());
                std::vector<float> interleave(4*volume);
                for(int g=0;g<3;g++){
                    for(int k=0;k<volume;k++)for(int c=0;c<4;c++)interleave[4*k+c]=values[prefix+(g*4+c)*volume+k];
                    glBindTexture(GL_TEXTURE_3D,textures[g]);
                    glTexImage3D(GL_TEXTURE_3D,0,GL_RGBA32F,W,H,D,0,GL_RGBA,GL_FLOAT,interleave.data());
                    glTexParameteri(GL_TEXTURE_3D,GL_TEXTURE_MIN_FILTER,GL_LINEAR);
                    glTexParameteri(GL_TEXTURE_3D,GL_TEXTURE_MAG_FILTER,GL_LINEAR);
                    for(GLenum tag:{GL_TEXTURE_WRAP_S,GL_TEXTURE_WRAP_T,GL_TEXTURE_WRAP_R})glTexParameteri(GL_TEXTURE_3D,tag,GL_CLAMP_TO_EDGE);
                }
                gl_check("AES live hardware volume upload");
                if(parity(reference,HARDWARE))mode=HARDWARE;
            }catch(...){ for(int n=0;n<8&&glGetError()!=GL_NO_ERROR;n++){} }
        }
        if(mode==MANUAL)check(parity(reference,MANUAL),"AES live shader differs from one-code CPU reference");
        dirty=true;
    }
    void adjust(float t,float l){
        nlink_color::check(std::isfinite(t)&&std::isfinite(l)&&t>=0&&t<=1&&l>=0&&l<=1,"AES live strength");
        if(t!=total||l!=local){total=t;local=l;dirty=true;}
    }
    GLuint apply(GLuint image,bool changed){
        if(total==0.f)return image;
        nlink_color::check(mode!=0,"AES live input unavailable");
        if(changed||dirty)dispatch(image,pixels,w,h,0,0,w,h,total,local,mode);
        return pixels;
    }
};
}

