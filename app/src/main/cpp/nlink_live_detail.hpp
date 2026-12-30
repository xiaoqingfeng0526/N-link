#pragma once
// Full preview-resolution Gaussian fields, same kernels, ordering and borders as
// nlink_spatial.cpp. Gaussian results are reused when a slider changes only its gain.
#include "nlink_export_color.hpp"
namespace nlink_live_detail {
using namespace nlink_color;
inline constexpr char BLUR[]=R"G(
layout(local_size_x=64) in;
precision highp float; precision highp int;
#ifdef RGB
#define T vec3
layout(std430,binding=0) readonly buffer Input { float src[]; };
layout(std430,binding=1) writeonly buffer Output { float dst[]; };
#else
#define T float
layout(std430,binding=0) readonly buffer Input { uint src[]; };
layout(std430,binding=1) writeonly buffer Output { T dst[]; };
#endif
layout(std430,binding=2) readonly buffer Kernel { float weights[]; };
uniform ivec2 shape;
uniform int axis,radius,offset,firstPacked;
shared T segment[832];
int mirror(int i,int n){
 if(i>=0&&i<n)return i;
 if(n<=1)return 0;
 int m=2*(n-1);int j=abs(i)%m;return min(j,m-j);
}
T loadSignal(int i) {
#ifdef RGB
 int x=3*i;return vec3(src[x],src[x+1],src[x+2]);
#else
 if(firstPacked==0)return uintBitsToFloat(src[i]);
 uint v=src[i];
 return dot(vec3(v&255u,(v>>8)&255u,(v>>16)&255u)/255.0,vec3(.299,.587,.114));
#endif
}
void main(){
 int local=int(gl_LocalInvocationID.x),start=int(gl_WorkGroupID.x)*64,other=int(gl_WorkGroupID.y);
 int length=axis==0?shape.x:shape.y,pitch=axis==0?1:shape.x,base=axis==0?other*shape.x:other;
 for(int k=local;k<64+2*radius;k+=64)segment[k]=loadSignal(base+mirror(start+k-radius,length)*pitch);
 barrier();
 if(start+local>=length)return;
 int k=local+radius;
 T value=segment[k]*weights[offset];
 for(int i=1;i<=radius;++i)value+=(segment[k-i]+segment[k+i])*weights[offset+i];
 int outIndex=base+(start+local)*pitch;
#ifdef RGB
 int x=3*outIndex;dst[x]=value.r;dst[x+1]=value.g;dst[x+2]=value.b;
#else
 dst[outIndex]=value;
#endif
})G";
inline constexpr char APPLY[]=R"G(#version 310 es
layout(local_size_x=128) in;
precision highp float; precision highp int;
layout(std430,binding=0) readonly buffer Image { uint image[]; };
layout(std430,binding=1) buffer Main { float detail[]; };
layout(std430,binding=2) readonly buffer First { uint a[]; };
layout(std430,binding=3) buffer Second { uint b[]; };
uniform int pixels,mode;
uniform float gain;
vec3 rgb(uint p){return vec3(p&255u,(p>>8)&255u,(p>>16)&255u)/255.0;}
vec3 loadDetail(int i){int at=3*i;return vec3(detail[at],detail[at+1],detail[at+2]);}
void storeDetail(int i,vec3 v){int at=3*i;detail[at]=v.r;detail[at+1]=v.g;detail[at+2]=v.b;}
void main(){
 int i=int(gl_GlobalInvocationID.x);if(i>=pixels)return;
 if(mode==0){
    storeDetail(i,rgb(image[i])); // genuine 8-bit input from the previous color stage
 }else if(mode==1){
    vec3 c=rgb(image[i]);float l=dot(c,vec3(.299,.587,.114));
    storeDetail(i,clamp(c+gain*(l-uintBitsToFloat(a[i])),0.0,1.0));
 }else if(mode==2){
    b[i]=floatBitsToUint(dot(loadDetail(i),vec3(.299,.587,.114)));
 }else if(mode==3){
    float d=clamp(uintBitsToFloat(a[i])-uintBitsToFloat(b[i]),-.08,.08);
    storeDetail(i,clamp(loadDetail(i)+d*gain,0.0,1.0));
 }else {
    vec3 c=loadDetail(i);
    if(mode==5){
        int r=i*3;vec3 v=vec3(uintBitsToFloat(a[r]),uintBitsToFloat(a[r+1]),uintBitsToFloat(a[r+2]));
        vec3 d=c-v;c+=d*min(vec3(1),abs(d)/.008)*gain;
    }
    uvec3 f=uvec3(floor(clamp(c,0.0,1.0)*255.0+.5));
    b[i]=(image[i]&0xff000000u)|f.x|(f.y<<8)|(f.z<<16);
 }
})G";
inline GLuint make(const std::string& source){
    auto sh=glCreateShader(GL_COMPUTE_SHADER);const char* code=source.c_str();glShaderSource(sh,1,&code,nullptr);glCompileShader(sh);
    GLint valid=0;glGetShaderiv(sh,GL_COMPILE_STATUS,&valid);
    if(!valid){Color::recordShader(sh,true);glDeleteShader(sh);throw std::runtime_error("preview neighborhood compile");}
    auto p=glCreateProgram();glAttachShader(p,sh);glLinkProgram(p);glDeleteShader(sh);glGetProgramiv(p,GL_LINK_STATUS,&valid);
    if(!valid){Color::recordShader(p,false);glDeleteProgram(p);throw std::runtime_error("preview neighborhood link");}
    return p;
}
inline void bind(GLuint slot,GLuint u){glBindBufferBase(GL_SHADER_STORAGE_BUFFER,slot,u);}
inline void b1(GLuint p,const char* n,int v){glUniform1i(glGetUniformLocation(p,n),v);}
inline void b2(GLuint p,const char* n,int x,int y){glUniform2i(glGetUniformLocation(p,n),x,y);}
inline void f1(GLuint p,const char* n,float v){glUniform1f(glGetUniformLocation(p,n),v);}
inline void dependency(){glMemoryBarrier(GL_SHADER_STORAGE_BARRIER_BIT|GL_BUFFER_UPDATE_BARRIER_BIT|GL_PIXEL_BUFFER_BARRIER_BIT);}
struct Detail {
    Engine& gl;
    int w,h;
    GLuint pScalar=0,pVec=0,pApply=0;
    std::array<GLuint,11> bufs{};
    std::array<size_t,11> sizes{};
    std::array<int,4> radii{};
    bool ready=false,clarityBlur=false,textureBlur=false,unsharp=false;
    float prevC=1e6f,prevT=1e6f,prevS=1e6f;
    float sigma=0;
    GLuint prev=0;
    Detail(Engine& e,int x,int y,float scale):gl(e),w(x),h(y),sigma(std::max(.45f,scale)){}
    ~Detail(){
        glDeleteBuffers(bufs.size(),bufs.data());
        if(pScalar)glDeleteProgram(pScalar);if(pVec)glDeleteProgram(pVec);if(pApply)glDeleteProgram(pApply);
    }
    void alloc(int slot,size_t size){
        if(sizes[slot]>=size)return;
        size_t bytes=size;
        for(int i=0;i<int(bufs.size());++i)if(i!=slot)bytes+=sizes[i];
        check(size<=size_t(gl.limit)&&bytes<=112u*1024*1024,"preview neighborhood storage");
        glBindBuffer(GL_SHADER_STORAGE_BUFFER,bufs[slot]);glBufferData(GL_SHADER_STORAGE_BUFFER,size,nullptr,GL_DYNAMIC_DRAW);
        gl_check("preview neighborhood allocate");sizes[slot]=size;
    }
    void init(){
        if(ready)return;
        pScalar=make(std::string("#version 310 es\n")+BLUR);
        pVec=make(std::string("#version 310 es\n#define RGB 1\n")+BLUR);
        pApply=make(APPLY);
        glGenBuffers(bufs.size(),bufs.data());
        constexpr int column=385;
        std::array<float,4*column> data{};
        double shortest=std::min(w,h),t=std::max(.65,shortest/800.);
        double sigmas[]{std::max(1.,shortest/90.),t,t*3.5,double(sigma)};
        for(int k=0;k<4;++k){
            int n=cvRound(8*sigmas[k]+1)|1;
            int radius=n/2;check(radius<column,"preview neighborhood radius");
            auto v=cv::getGaussianKernel(n,sigmas[k],CV_32F);
            radii[k]=radius;for(int i=0;i<=radius;++i)data[k*column+i]=v.at<float>(radius+i);
        }
        alloc(10,sizeof(data));glBufferSubData(GL_SHADER_STORAGE_BUFFER,0,sizeof(data),data.data());
        gl_check("preview neighborhood config");ready=true;
    }
    void blur(GLuint p,GLuint source,GLuint dest,int axis,int k,bool packed){
        glUseProgram(p);b2(p,"shape",w,h);b1(p,"axis",axis);b1(p,"radius",radii[k]);b1(p,"offset",k*385);
        b1(p,"firstPacked",packed?1:0);
        bind(0,source);bind(1,dest);bind(2,bufs[10]);
        glDispatchCompute(((axis==0?w:h)+63)/64,axis==0?h:w,1);dependency();
    }
    void apply(GLuint src,int mode,GLuint a,GLuint b,float amp){
        auto p=pApply;glUseProgram(p);b1(p,"mode",mode);b1(p,"pixels",w*h);f1(p,"gain",amp);
        bind(0,src);bind(1,bufs[0]);bind(2,a);bind(3,b);glDispatchCompute((w*h+127)/128,1,1);dependency();
    }
    GLuint render(GLuint src,bool dirty,float c,float t,float s){
        if(dirty||src!=prev){clarityBlur=false;textureBlur=false;unsharp=false;prevC=prevT=prevS=1e6f;prev=src;}
        if(c==0&&t==0&&s==0){prevC=prevT=prevS=1e6f;textureBlur=unsharp=false;return src;}
        init();
        if(prevC==c&&prevT==t&&prevS==s)return bufs[9];
        size_t bytes=size_t(w)*h*4;
        // The fourth lane was a constant never sampled by any stage. Keep RGB in FP32.
        alloc(0,3*bytes);alloc(9,bytes);
        if(c!=0&&!clarityBlur){
            alloc(1,bytes);alloc(2,bytes);
            blur(pScalar,src,bufs[1],0,0,true);blur(pScalar,bufs[1],bufs[2],1,0,false);
            clarityBlur=true;
        }
        if((c!=prevC||t!=prevT)||prevS==1e6f){
            if(c!=prevC)textureBlur=false;
            apply(src,c==0?0:1,c!=0?bufs[2]:bufs[9],bufs[9],c/65.f);
            if(t!=0){
                alloc(1,bytes);alloc(3,bytes);alloc(4,bytes);alloc(5,bytes);
                if(!textureBlur){
                    apply(src,2,bufs[9],bufs[3],0);
                    blur(pScalar,bufs[3],bufs[1],0,1,false);blur(pScalar,bufs[1],bufs[4],1,1,false);
                    blur(pScalar,bufs[3],bufs[1],0,2,false);blur(pScalar,bufs[1],bufs[5],1,2,false);
                    textureBlur=true;
                }
                apply(src,3,bufs[4],bufs[5],t/65.f);
            }
            unsharp=false;
        }
        if(s>0&&!unsharp){
            alloc(6,3*bytes);alloc(7,3*bytes);
            blur(pVec,bufs[0],bufs[6],0,3,false);blur(pVec,bufs[6],bufs[7],1,3,false);
            unsharp=true;
        }
        apply(src,s>0?5:4,s>0?bufs[7]:src,bufs[9],s/40.f);
        gl_check("preview spatial result");prevC=c;prevT=t;prevS=s;return bufs[9];
    }
};
inline std::string rawSource(){
    std::string s=COLOR_SHADER;s.resize(s.find("float angle("));
    const std::string in="uint src[]";s.replace(s.find(in),in.size(),"float src[]");
    s+=R"G(
void main(){
 ivec2 q=ivec2(gl_GlobalInvocationID.xy);if(any(greaterThanEqual(q,shape)))return;
 int i=q.y*shape.x+q.x,k=i*3;
 vec3 c=vec3(src[k],src[k+1],src[k+2])*vec3(p[0],p[1],p[2]);
 if(p[4]>0.0){
    float l=dot(c,y709),pos=clamp(l,0.0,4.0)*16384.0;
    int j=min(int(pos),65535);float v=mix(p[5+j],p[6+j],pos-float(j));
    c=gamut(c*(v/max(l,1.e-7)));
    if(p[3]!=1.0){vec3 v=labIn(c);v.yz*=p[3];c=gamut(labOut(v));}
    dst[i]=rgbaCode(enc(s01(c)),0xff000000u);
 }else {
    ivec3 n=ivec3(floor(s01(c)*65536.0+0.5));
    dst[i]=0xff000000u | uint(p[n.r+5]) | (uint(p[n.g+5])<<8) | (uint(p[n.b+5])<<16);
 }
})G";return s;
}
}

