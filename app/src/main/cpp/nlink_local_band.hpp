// Ordered bounded local development. GLES 3.1, no intermediate JNI/CPU reads.
#pragma once
#include "nlink_export_color.hpp"
#include <algorithm>
#include <string>
#include <cstring>

namespace nlink_local {
using namespace nlink_gauss;
struct Rect {int l,t,r,b; int width()const{return r-l;} int height()const{return b-t;}};
inline GLuint program(const std::string& source){
    GLuint sh=glCreateShader(GL_COMPUTE_SHADER);
    const char* str=source.c_str();glShaderSource(sh,1,&str,nullptr);glCompileShader(sh);
    GLint ok=0;glGetShaderiv(sh,GL_COMPILE_STATUS,&ok);
    auto log=[](GLuint v,bool shader){
        char msg[1600]{};if(shader)glGetShaderInfoLog(v,sizeof(msg),nullptr,msg);else glGetProgramInfoLog(v,sizeof(msg),nullptr,msg);
        __android_log_print(ANDROID_LOG_WARN,"NLinkLocalGpu","%s",msg);
    };
    if(!ok){log(sh,true);glDeleteShader(sh);throw std::runtime_error("local compute compile");}
    GLuint p=glCreateProgram();glAttachShader(p,sh);glLinkProgram(p);glDeleteShader(sh);
    glGetProgramiv(p,GL_LINK_STATUS,&ok);
    if(!ok){log(p,false);glDeleteProgram(p);throw std::runtime_error("local compute link");}
    return p;
}
inline std::string colorSource(){
    std::string s=nlink_color::COLOR_SHADER;
    s.resize(s.find("vec3 optics("));
    s.replace(s.find("readonly buffer InputData"),sizeof("readonly buffer InputData")-1,"buffer InputData");
    s.replace(s.find("writeonly buffer OutputData"),sizeof("writeonly buffer OutputData")-1,"buffer OutputData");
    auto i=s.find("vec3 maskColor(");auto j=s.find("    if(p[k+22]",i);
    s.replace(i,sizeof("vec3 maskColor(")-1,"vec3 localTone(");
    s.insert(j,"    return enc(x);\n}\nvec3 localSat(vec3 c,int k){\n    vec3 x;\n");
    const std::string from="vec3 lab=labIn(lin(enc(x)));",to="vec3 lab=labIn(lin(c));";
    s.replace(s.find(from,j),from.size(),to);
    s.replace(s.find("    }\n    return enc(x);\n}",j),sizeof("    }\n    return enc(x);\n}")-1,"        return enc(x);\n    }\n    return c;\n}");
    s+=R"GLSL(
uniform ivec4 area,work;
float coverageAt(ivec2 point,int i){
    int kind=int(p[0]);
    if(kind==0)return uintBitsToFloat(ref[i]);
    vec2 uv=vec2(point+ivec2(0,baseY))/max(vec2(p[8],p[9])-1.0,1.0);
    vec2 a=vec2(p[1],p[2]),b=vec2(p[3],p[4]),d=b-a;
    float t;
    if(kind==1)t=smooth01(dot(uv-a,d)/max(dot(d,d),1.e-6));
    else {
        vec2 e=(uv-(a+b)*.5)/max(abs(d)*.5,.001);
        t=un((1.0-length(e))/max(p[5]*.01,.01));
    }
    return (p[7]!=0.0?1.0-t:t)*p[6]*.01;
}
vec3 rgb(uint x){return vec3((x>>16)&255u,(x>>8)&255u,x&255u)/255.0;}
void main(){
    ivec2 p=ivec2(gl_GlobalInvocationID.xy)+area.xy;
    if(any(greaterThanEqual(p,area.zw)))return;
    int i=p.y*shape.x+p.x;
    int j=(p.y-work.y)*(work.z-work.x)+p.x-work.x;
    uint packedColor=src[i],a=packedColor&0xff000000u;
    vec3 c=rgb(packedColor);
    if(post==1){dst[j]=argbCode(localTone(c,0),a);return;}
    float coverage=coverageAt(p,i);if(coverage==0.0)return;
    vec3 tone=post==2?rgb(dst[j]):localTone(c,0);
    src[i]=argbCode(c+coverage*(localSat(tone,0)-c),a);
})GLSL";
    return s;
}

inline constexpr char SPATIAL[]=R"GLSL(#version 310 es
layout(local_size_x=16,local_size_y=8) in;
precision highp float;
precision highp int;
layout(std430,binding=0) buffer Packed { uint color[]; };
layout(std430,binding=1) buffer Values { vec4 value[]; };
layout(std430,binding=2) buffer Blur { vec4 blur[]; };
layout(std430,binding=3) readonly buffer Weights { float weight[]; };
uniform ivec2 dim;
uniform int mode,radN,radW,radS,hasTexture;
uniform vec2 amount;
const vec3 luma=vec3(.299,.587,.114);
int mirror(int i,int n){
    if(i>=0&&i<n)return i;
    if(n<=1)return 0;
    int period=2*(n-1);
    // GLSL ES leaves signed remainder with a negative operand undefined.
    int k=abs(i)%period;
    return min(k,period-k);
}
vec3 rgb(uint v){return vec3((v>>16)&255u,(v>>8)&255u,v&255u)/255.0;}
float luminance(int i){return dot(rgb(color[i]),luma);}
uint quantize(float f){return uint(floor(clamp(f,0.0,1.0)*255.0+.5));}
uint pack8(vec3 c,uint old){return (old&0xff000000u)|(quantize(c.r)<<16)|(quantize(c.g)<<8)|quantize(c.b);}
vec3 sharpInput(int i){return hasTexture!=0?value[i].rgb:rgb(color[i]);}
void main(){
    ivec2 p=ivec2(gl_GlobalInvocationID.xy);
    if(any(greaterThanEqual(p,dim)))return;
    int i=p.y*dim.x+p.x;
    if(mode==1){
        vec2 accum=luminance(i)*vec2(weight[0],weight[128]);
        for(int a=1;a<=radW;++a){
            float z=luminance(p.y*dim.x+mirror(p.x-a,dim.x))+luminance(p.y*dim.x+mirror(p.x+a,dim.x));
            accum+=z*vec2(a<=radN?weight[a]:0.0,weight[128+a]);
        }
        blur[i]=vec4(accum,0.0,0.0);
    }else if(mode==2){
        vec2 accum=blur[i].xy*vec2(weight[0],weight[128]);
        for(int a=1;a<=radW;++a){
            vec2 z=blur[mirror(p.y-a,dim.y)*dim.x+p.x].xy+blur[mirror(p.y+a,dim.y)*dim.x+p.x].xy;
            accum+=z*vec2(a<=radN?weight[a]:0.0,weight[128+a]);
        }
        value[i]=vec4(clamp(rgb(color[i])+clamp(accum.x-accum.y,-.08,.08)*amount.x,0.0,1.0),0.0);
    }else if(mode==3){
        vec3 z=sharpInput(i)*weight[256];
        for(int a=1;a<=radS;++a)
            z+=(sharpInput(p.y*dim.x+mirror(p.x-a,dim.x))+sharpInput(p.y*dim.x+mirror(p.x+a,dim.x)))*weight[256+a];
        blur[i]=vec4(z,0.0);
    }else if(mode==4){
        vec3 z=blur[i].rgb*weight[256];
        for(int a=1;a<=radS;++a)
            z+=(blur[mirror(p.y-a,dim.y)*dim.x+p.x].rgb+blur[mirror(p.y+a,dim.y)*dim.x+p.x].rgb)*weight[256+a];
        vec3 c=sharpInput(i),d=c-z;
        color[i]=pack8(c+d*min(vec3(1.0),abs(d)/.008)*amount.y,color[i]);
    }else color[i]=pack8(value[i].rgb,color[i]);
})GLSL";

struct Session {
    Engine engine;
    GLuint tone=0,spatial=0;
    std::array<GLuint,6> buf{};
    std::array<GLsizeiptr,6> capacity{};
    std::vector<GLuint> params;
    std::vector<float> config;
    int w,h,rn,rw,rs,rows=0;
    bool inject;
    std::array<jlong,12> stat{}; // init, in, mask-ROI+upload, tone submit, texture submit, sharpen submit, blend submit, fence, out, stages, texture px, sharpen px
    std::vector<float> alpha;
    std::vector<jint> javaPixels;
    Session(int width,int height,bool fail):w(width),h(height),inject(fail){}
    ~Session(){
        if(eglGetCurrentContext()==engine.c&&engine.c!=EGL_NO_CONTEXT){
            glDeleteBuffers(buf.size(),buf.data());
            if(!params.empty())glDeleteBuffers(params.size(),params.data());
            if(tone)glDeleteProgram(tone);if(spatial)glDeleteProgram(spatial);
        }
    }
    void bind(int at,int slot){glBindBufferBase(GL_SHADER_STORAGE_BUFFER,at,buf[slot]);}
    void ensure(int i,GLsizeiptr size){
        check(size>0&&size<=engine.limit,"local GLES storage limit");
        glBindBuffer(GL_SHADER_STORAGE_BUFFER,buf[i]);
        if(capacity[i]<size){glBufferData(GL_SHADER_STORAGE_BUFFER,size,nullptr,GL_DYNAMIC_COPY);gl_check("local storage");capacity[i]=size;}
    }
    void init(const std::vector<float>& stages){
        const auto start=Ns::now();engine.init();
        tone=program(colorSource());spatial=program(SPATIAL);
        glGenBuffers(buf.size(),buf.data());
        config=stages;
        params.resize(stages.size()/24);
        glGenBuffers(params.size(),params.data());
        for(size_t i=0;i<params.size();++i){
            glBindBuffer(GL_SHADER_STORAGE_BUFFER,params[i]);glBufferData(GL_SHADER_STORAGE_BUFFER,24*sizeof(float),stages.data()+i*24,GL_STATIC_DRAW);
        }
        std::array<float,384> kernels{};
        auto kernel=[&](double sigma,int at){
            const int k=cvRound(8*sigma+1)|1, radius=k/2;
            check(radius<128,"local finite kernel radius");
            auto weights=cv::getGaussianKernel(k,sigma,CV_32F);
            for(int i=0;i<=radius;++i)kernels[at+i]=weights.at<float>(radius+i);
            return radius;
        };
        double sigma=std::max(.65,std::min(w,h)/800.0);
        rn=kernel(sigma,0);rw=kernel(sigma*3.5,128);rs=kernel(1.,256);
        ensure(5,sizeof(kernels));glBufferSubData(GL_SHADER_STORAGE_BUFFER,0,sizeof(kernels),kernels.data());
        gl_check("local init");stat[0]+=span(start);
    }
    void begin(JNIEnv* env,jintArray in){
        const auto start=Ns::now();const auto size=env->GetArrayLength(in);
        check(size>0&&size%w==0,"local input shape");rows=size/w;
        javaPixels.resize(size);env->GetIntArrayRegion(in,0,size,javaPixels.data());
        if(env->ExceptionCheck())throw std::runtime_error("local input copy");
        ensure(0,GLsizeiptr(size)*4);glBufferSubData(GL_SHADER_STORAGE_BUFFER,0,GLsizeiptr(size)*4,javaPixels.data());
        gl_check("local input");stat[1]+=span(start);
    }
    void pass(int stage,int mode,Rect area,Rect work,int top){
        glUseProgram(tone);bind(0,0);bind(1,1);glBindBufferBase(GL_SHADER_STORAGE_BUFFER,2,params[stage]);bind(3,2);
        glUniform2i(glGetUniformLocation(tone,"shape"),w,rows);
        glUniform1i(glGetUniformLocation(tone,"post"),mode);
        glUniform1i(glGetUniformLocation(tone,"baseY"),top);
        glUniform4i(glGetUniformLocation(tone,"area"),area.l,area.t,area.r,area.b);
        glUniform4i(glGetUniformLocation(tone,"work"),work.l,work.t,work.r,work.b);
        glDispatchCompute((area.width()+15)/16,(area.height()+7)/8,1);
        glMemoryBarrier(GL_SHADER_STORAGE_BARRIER_BIT|GL_BUFFER_UPDATE_BARRIER_BIT);
        gl_check("local color pass");
    }
    void stencil(int mode,Rect work,float texture,float sharp){
        glUseProgram(spatial);bind(0,1);bind(1,3);bind(2,4);bind(3,5);
        glUniform2i(glGetUniformLocation(spatial,"dim"),work.width(),work.height());
        glUniform1i(glGetUniformLocation(spatial,"mode"),mode);
        glUniform1i(glGetUniformLocation(spatial,"radN"),rn);glUniform1i(glGetUniformLocation(spatial,"radW"),rw);
        glUniform1i(glGetUniformLocation(spatial,"radS"),rs);glUniform1i(glGetUniformLocation(spatial,"hasTexture"),texture!=0);
        glUniform2f(glGetUniformLocation(spatial,"amount"),texture/65.f,sharp/40.f);
        glDispatchCompute((work.width()+15)/16,(work.height()+7)/8,1);
        glMemoryBarrier(GL_SHADER_STORAGE_BARRIER_BIT|GL_BUFFER_UPDATE_BARRIER_BIT);
        gl_check("local spatial pass");
    }
    void stage(JNIEnv* env,int id,jfloatArray a,int absoluteTop,int begin,int end,int validTop,int validBottom,int halo,float tex,float sharp){
        check(id>=0&&size_t(id)<params.size()&&begin>=validTop&&end<=validBottom&&begin<end,"local stage domain");
        auto start=Ns::now();
        Rect area{0,begin,w,end};
        if(a){
        check(env->GetArrayLength(a)==w*rows,"local alpha shape");
        alpha.resize(w*rows);
        env->GetFloatArrayRegion(a,0,w*rows,alpha.data());
        if(env->ExceptionCheck())throw std::runtime_error("local alpha copy");
        area=Rect{w,end,0,begin};
        for(int y=begin;y<end;++y){
            const auto row=alpha.data()+size_t(y)*w;
            int l=0;while(l<w&&row[l]==0.f)++l;
            if(l==w)continue;
            int r=w;while(r>l&&row[r-1]==0.f)--r;
            area.l=std::min(area.l,l);area.r=std::max(area.r,r);area.t=std::min(area.t,y);area.b=y+1;
        }
        if(area.width()<=0){stat[2]+=span(start);return;}
        ensure(2,GLsizeiptr(w)*rows*4);
        glBufferSubData(GL_SHADER_STORAGE_BUFFER,0,GLsizeiptr(w)*rows*4,alpha.data());
        }else {
            const auto* p=config.data()+id*24;
            check(int(p[0])==1||int(p[0])==2,"local analytic alpha");
            ensure(2,4);
            if(p[6]==0.f){stat[2]+=span(start);return;}
            // Conservative bound; exact coverage remains shader-computed. Includes
            // minimum ellipse radius when coincident handles form a tiny circle.
            if(int(p[0])==2&&p[7]==0.f){
                const auto cx=(p[1]+p[3])*.5f,cy=(p[2]+p[4])*.5f;
                const auto rx=std::max(std::abs(p[3]-p[1])*.5f,.001f),ry=std::max(std::abs(p[4]-p[2])*.5f,.001f);
                area.l=std::max(0,int(std::floor((cx-rx)*(w-1)))-2);area.r=std::min(w,int(std::ceil((cx+rx)*(w-1)))+3);
                area.t=std::max(begin,int(std::floor((cy-ry)*(h-1)))-absoluteTop-2);
                area.b=std::min(end,int(std::ceil((cy+ry)*(h-1)))-absoluteTop+3);
                if(area.width()<=0||area.height()<=0){stat[2]+=span(start);return;}
            }
        }
        stat[2]+=span(start);
        if(!halo){
            ensure(1,4);
            start=Ns::now();pass(id,0,area,area,absoluteTop);stat[6]+=span(start);stat[9]++;
            return;
        }
        Rect work{std::max(0,area.l-halo),std::max(validTop,area.t-halo),
                  std::min(w,area.r+halo),std::min(validBottom,area.b+halo)};
        const GLsizeiptr px=GLsizeiptr(work.width())*work.height();
        ensure(1,px*4);ensure(3,px*16);ensure(4,px*16);
        start=Ns::now();pass(id,1,work,work,absoluteTop);stat[3]+=span(start);
        if(tex!=0){start=Ns::now();stencil(1,work,tex,sharp);stencil(2,work,tex,sharp);stat[4]+=span(start);stat[10]+=px;}
        if(sharp>0){start=Ns::now();stencil(3,work,tex,sharp);stencil(4,work,tex,sharp);stat[5]+=span(start);stat[11]+=px;}
        else {start=Ns::now();stencil(5,work,tex,sharp);stat[4]+=span(start);}
        start=Ns::now();pass(id,2,area,work,absoluteTop);stat[6]+=span(start);stat[9]++;
    }
    void end(JNIEnv* env,int offset,int n,jintArray output){
        check(offset>=0&&n>0&&offset+n<=rows&&env->GetArrayLength(output)==w*n,"local output shape");
        auto start=Ns::now();
        if(inject&&stat[9]>0){inject=false;throw std::runtime_error("injected after ordered GPU dispatch");}
        auto fence=glFenceSync(GL_SYNC_GPU_COMMANDS_COMPLETE,0);
        check(fence!=nullptr,"local fence");
        auto status=glClientWaitSync(fence,GL_SYNC_FLUSH_COMMANDS_BIT,1500000000ULL);
        glDeleteSync(fence);check(status==GL_CONDITION_SATISFIED||status==GL_ALREADY_SIGNALED,"local GPU fence timeout");
        stat[7]+=span(start);start=Ns::now();
        glBindBuffer(GL_SHADER_STORAGE_BUFFER,buf[0]);
        auto* mapped=static_cast<const jint*>(glMapBufferRange(GL_SHADER_STORAGE_BUFFER,GLintptr(w)*offset*4,GLsizeiptr(w)*n*4,GL_MAP_READ_BIT));
        check(mapped!=nullptr,"local read map");
        env->SetIntArrayRegion(output,0,w*n,mapped);
        check(glUnmapBuffer(GL_SHADER_STORAGE_BUFFER)==GL_TRUE,"local unmap");
        if(env->ExceptionCheck())throw std::runtime_error("local output copy");
        gl_check("local read");stat[8]+=span(start);
    }
};
inline void note(const std::exception& e){__android_log_print(ANDROID_LOG_WARN,"NLinkLocalGpu","%s",e.what());}
}
extern "C" JNIEXPORT jlong JNICALL Java_com_nikonlink_app_camera_gallery_studio_finish_LocalBandGpu_open(
    JNIEnv* env,jobject,jint w,jint h,jfloatArray args,jboolean inject){
    try{
        auto x=std::make_unique<nlink_local::Session>(w,h,inject);
        std::vector<float> stages(env->GetArrayLength(args));
        nlink_gauss::check(stages.size()>0&&stages.size()%24==0&&stages.size()<=24*40,"local mask parameters");
        env->GetFloatArrayRegion(args,0,stages.size(),stages.data());
        x->init(stages);return jlong(x.release());
    }catch(const std::exception& e){nlink_local::note(e);return 0;}
}
#define LOCAL_JNI(name) Java_com_nikonlink_app_camera_gallery_studio_finish_LocalBandGpu_##name
inline nlink_local::Session& localSession(jlong id){return *reinterpret_cast<nlink_local::Session*>(id);}
extern "C" JNIEXPORT jboolean JNICALL LOCAL_JNI(begin)(JNIEnv* env,jobject,jlong id,jintArray in){
    try{localSession(id).begin(env,in);return true;}catch(const std::exception& e){nlink_local::note(e);return false;}
}
extern "C" JNIEXPORT jboolean JNICALL LOCAL_JNI(stage)(JNIEnv* env,jobject,jlong id,jint i,jfloatArray alpha,
    jint absoluteTop,jint start,jint end,jint top,jint bottom,jint halo,jfloat tex,jfloat sharp){
    try{localSession(id).stage(env,i,alpha,absoluteTop,start,end,top,bottom,halo,tex,sharp);return true;}
    catch(const std::exception& e){nlink_local::note(e);return false;}
}
extern "C" JNIEXPORT jboolean JNICALL LOCAL_JNI(end)(JNIEnv* env,jobject,jlong id,jint row,jint n,jintArray out){
    try{localSession(id).end(env,row,n,out);return true;}catch(const std::exception& e){nlink_local::note(e);return false;}
}
extern "C" JNIEXPORT void JNICALL LOCAL_JNI(close)(JNIEnv* env,jobject,jlong id,jlongArray stats){
    if(!id)return;
    auto& s=localSession(id);
    if(stats&&env->GetArrayLength(stats)==s.stat.size())env->SetLongArrayRegion(stats,0,s.stat.size(),s.stat.data());
    delete &s;
}
#undef LOCAL_JNI

