// N-Link UI-50: OpenCV-compatible separable Gaussian. The GLSL implementation is local;
// filter coefficients are cv::getGaussianKernel(CV_32F), border is BORDER_REFLECT_101.
#pragma once
#include <EGL/egl.h>
#include <GLES3/gl31.h>
#include <opencv2/core.hpp>
#include <opencv2/imgproc.hpp>
#include <algorithm>
#include <array>
#include <chrono>
#include <cstring>
#include <memory>
#include <stdexcept>
#include <string>
#include <thread>

namespace nlink_gauss {
using Ns=std::chrono::steady_clock;
inline long long span(Ns::time_point a) {
    return std::chrono::duration_cast<std::chrono::nanoseconds>(Ns::now()-a).count();
}
inline void check(bool v,const char* msg){if(!v)throw std::runtime_error(msg);}
inline void gl_check(const char* msg){if(glGetError()!=GL_NO_ERROR)throw std::runtime_error(msg);}
inline constexpr char compute[]=R"COMPUTE(#version 310 es
layout(local_size_x=16,local_size_y=8) in;
precision highp float;
precision highp int;
layout(std430,binding=0) readonly buffer Source { float src[]; };
layout(std430,binding=1) writeonly buffer Dest { float dst[]; };
layout(std430,binding=2) readonly buffer Kernel { float k[]; };
uniform ivec2 shape;
uniform ivec4 roi;
uniform int axis,rad;
shared float stripe[128+2*384]; // ks <= 769
int reflect101(int i,int n){
    if(n<=1)return 0;
    uint period=2u*(uint(n)-1u);
    uint mag=i<0?uint(-(i+1))+1u:uint(i);
    uint j=mag%period;
    return int(min(j,period-j));
}
int idx(ivec2 p){return p.y*shape.x+p.x;}
void main(){
    if(axis==0){
        // Reinterpret the same 16x8 lanes as one 128-pixel row. All lanes
        // participate in the load and barrier, including the partial last group.
        int lane=int(gl_LocalInvocationIndex);
        int first=int(gl_WorkGroupID.x)*128;
        int y=int(gl_WorkGroupID.y);
        for(int t=lane;t<128+2*rad;t+=128){
            int x=roi.x+first+t-rad;
            if(x<0||x>=shape.x)x=reflect101(x,shape.x);
            stripe[t]=src[y*shape.x+x];
        }
        barrier();
        if(first+lane>=roi.z)return;
        int center=lane+rad;
        float s=stripe[center]*k[rad];
        for(int a=1;a<=rad;++a)s+=(stripe[center+a]+stripe[center-a])*k[rad+a];
        dst[y*shape.x+roi.x+first+lane]=s;
        return;
    }
    ivec2 outp=ivec2(gl_GlobalInvocationID.xy);
    if(outp.x>=roi.z||outp.y>=roi.w)return;
    ivec2 p=outp+roi.xy;
    float s=src[idx(p)]*k[rad];
    if(p.y>=rad && p.y+rad<shape.y){
        for(int a=1;a<=rad;++a)s+=(src[idx(p)+a*shape.x]+src[idx(p)-a*shape.x])*k[rad+a];
    }else{
        for(int a=1;a<=rad;++a)s+=(src[idx(ivec2(p.x,reflect101(p.y+a,shape.y)))]+src[idx(ivec2(p.x,reflect101(p.y-a,shape.y)))])*k[rad+a];
    }
    dst[outp.y*roi.z+outp.x]=s;
})COMPUTE";
struct Engine {
    EGLDisplay d=EGL_NO_DISPLAY;
    EGLContext c=EGL_NO_CONTEXT;
    EGLSurface s=EGL_NO_SURFACE;
    GLuint program=0;
    std::array<GLuint,4> buffers{};
    std::array<GLsizeiptr,4> capacities{};
    std::array<jlong,10> metrics{}; // init,upload,submit,completion,read,cpuFallback,success,failure,in,out
    std::thread::id owner=std::this_thread::get_id();
    GLint limit=0;
    GLint shape=-1,roi=-1,axis=-1,rad=-1;
    double last_sigma=0;
    bool disabled=false;
    static EGLDisplay display() {
        // One display reference for the process, not one per task. Never terminate the
        // default display here, because Android's GL UI may share the connection.
        static const EGLDisplay ref=[] {
            const auto q=eglGetDisplay(EGL_DEFAULT_DISPLAY);
            if(q==EGL_NO_DISPLAY||!eglInitialize(q,nullptr,nullptr))return EGL_NO_DISPLAY;
            return q;
        }();
        return ref;
    }
    void init() {
        const auto t=Ns::now();
        d=display();check(d!=EGL_NO_DISPLAY,"export EGL display");
        check(eglGetCurrentContext()==EGL_NO_CONTEXT,"export EGL owner already has a context");
        check(eglBindAPI(EGL_OPENGL_ES_API),"export eglBindAPI");
        EGLint configv[]={EGL_SURFACE_TYPE,EGL_PBUFFER_BIT,EGL_RENDERABLE_TYPE,0x0040,EGL_NONE};
        EGLConfig conf{};EGLint n=0;
        check(eglChooseConfig(d,configv,&conf,1,&n)&&n==1,"export EGL config");
        EGLint ctx[]={EGL_CONTEXT_CLIENT_VERSION,3,EGL_NONE},surf[]={EGL_WIDTH,1,EGL_HEIGHT,1,EGL_NONE};
        c=eglCreateContext(d,conf,EGL_NO_CONTEXT,ctx);check(c!=EGL_NO_CONTEXT,"export EGL context");
        s=eglCreatePbufferSurface(d,conf,surf);check(s!=EGL_NO_SURFACE,"export EGL surface");
        check(eglMakeCurrent(d,s,s,c),"export EGL current");
        GLint major=0,minor=0,inv=0;
        glGetIntegerv(GL_MAJOR_VERSION,&major);glGetIntegerv(GL_MINOR_VERSION,&minor);
        glGetIntegerv(GL_MAX_COMPUTE_WORK_GROUP_INVOCATIONS,&inv);
        glGetIntegerv(GL_MAX_SHADER_STORAGE_BLOCK_SIZE,&limit);
        check((major>3||(major==3&&minor>=1))&&inv>=128&&limit>0,"export GLES3.1 limits");
        const char* renderer=reinterpret_cast<const char*>(glGetString(GL_RENDERER));
        check(renderer!=nullptr,"export GL_RENDERER");
        std::string rn(renderer);
        check(rn.find("SwiftShader")==std::string::npos&&rn.find("llvmpipe")==std::string::npos&&rn.find("softpipe")==std::string::npos,"software rendering");
        const auto sh=glCreateShader(GL_COMPUTE_SHADER);
        const char* source=compute;
        glShaderSource(sh,1,&source,nullptr);glCompileShader(sh);
        GLint ok=0;glGetShaderiv(sh,GL_COMPILE_STATUS,&ok);
        if(!ok){glDeleteShader(sh);throw std::runtime_error("export gaussian shader compile");}
        program=glCreateProgram();glAttachShader(program,sh);glLinkProgram(program);glDeleteShader(sh);
        glGetProgramiv(program,GL_LINK_STATUS,&ok);check(ok,"export gaussian shader link");
        shape=glGetUniformLocation(program,"shape");roi=glGetUniformLocation(program,"roi");
        axis=glGetUniformLocation(program,"axis");rad=glGetUniformLocation(program,"rad");
        check(shape>=0&&roi>=0&&axis>=0&&rad>=0,"export gaussian uniforms");
        glGenBuffers(buffers.size(),buffers.data());gl_check("export gaussian init");
        metrics[0]+=span(t);
    }
    ~Engine(){
        if(std::this_thread::get_id()!=owner)return;
        if(c!=EGL_NO_CONTEXT&&eglGetCurrentContext()==c){
            if(program)glDeleteProgram(program);
            glDeleteBuffers(buffers.size(),buffers.data());
            eglMakeCurrent(d,EGL_NO_SURFACE,EGL_NO_SURFACE,EGL_NO_CONTEXT);
        }
        if(s!=EGL_NO_SURFACE)eglDestroySurface(d,s);
        if(c!=EGL_NO_CONTEXT)eglDestroyContext(d,c);
    }
    void reserve(unsigned i,GLsizeiptr bytes) {
        check(bytes>0&&bytes<=limit&&bytes<=12*1024*1024,"export gaussian buffer budget");
        glBindBuffer(GL_SHADER_STORAGE_BUFFER,buffers[i]);
        if(bytes>capacities[i]){
            glBufferData(GL_SHADER_STORAGE_BUFFER,bytes,nullptr,GL_DYNAMIC_DRAW);
            gl_check("export gaussian allocate");
            capacities[i]=bytes;
        }
    }
    cv::Mat blur(const cv::Mat& src,cv::Rect out,double sigma){
        check(owner==std::this_thread::get_id(),"export GL owner changed");
        check(src.type()==CV_32FC1&&src.isContinuous()&&eglGetCurrentContext()==c,"export gaussian invalid input/context");
        const auto ks=cvRound(sigma*8+1)|1;
        check(ks>=3&&ks<=769,"export gaussian kernel budget");
        cv::Mat result(out.height,out.width,CV_32F);
        const auto upload=Ns::now();
        const auto input_bytes=GLsizeiptr(src.total())*4,output_bytes=GLsizeiptr(result.total())*4;
        reserve(0,input_bytes); glBufferSubData(GL_SHADER_STORAGE_BUFFER,0,input_bytes,src.ptr<float>());
        reserve(1,input_bytes);reserve(2,output_bytes);
        if(sigma!=last_sigma) {
            const auto k=cv::getGaussianKernel(ks,sigma,CV_32F);
            reserve(3,GLsizeiptr(k.total())*4);glBufferSubData(GL_SHADER_STORAGE_BUFFER,0,k.total()*4,k.ptr<float>());
            last_sigma=sigma;
        }
        gl_check("export gaussian upload"); metrics[1]+=span(upload);
        const auto work=Ns::now();
        glUseProgram(program);
        glUniform2i(shape,src.cols,src.rows);glUniform4i(roi,out.x,out.y,out.width,out.height);glUniform1i(rad,ks/2);
        glBindBufferBase(GL_SHADER_STORAGE_BUFFER,2,buffers[3]);
        glBindBufferBase(GL_SHADER_STORAGE_BUFFER,0,buffers[0]);glBindBufferBase(GL_SHADER_STORAGE_BUFFER,1,buffers[1]);
        glUniform1i(axis,0); glDispatchCompute((out.width+127)/128,src.rows,1);
        glMemoryBarrier(GL_SHADER_STORAGE_BARRIER_BIT);
        glBindBufferBase(GL_SHADER_STORAGE_BUFFER,0,buffers[1]);glBindBufferBase(GL_SHADER_STORAGE_BUFFER,1,buffers[2]);
        glUniform1i(axis,1);glDispatchCompute((out.width+15)/16,(out.height+7)/8,1);
        glMemoryBarrier(GL_SHADER_STORAGE_BARRIER_BIT|GL_BUFFER_UPDATE_BARRIER_BIT);
        const auto fence=glFenceSync(GL_SYNC_GPU_COMMANDS_COMPLETE,0);
        check(fence!=nullptr,"export gaussian fence");
        metrics[2]+=span(work);
        const auto status=glClientWaitSync(fence,GL_SYNC_FLUSH_COMMANDS_BIT,1500000000ULL);
        glDeleteSync(fence);
        check(status==GL_CONDITION_SATISFIED||status==GL_ALREADY_SIGNALED,"export gaussian GPU timeout");
        metrics[3]+=span(work);
        const auto read=Ns::now();
        glBindBuffer(GL_SHADER_STORAGE_BUFFER,buffers[2]);
        const auto mapped=glMapBufferRange(GL_SHADER_STORAGE_BUFFER,0,output_bytes,GL_MAP_READ_BIT);
        check(mapped!=nullptr,"export gaussian read map");
        std::memcpy(result.ptr<float>(),mapped,output_bytes);
        check(glUnmapBuffer(GL_SHADER_STORAGE_BUFFER),"export gaussian unmap");
        gl_check("export gaussian read");
        check(cv::checkRange(result,true,nullptr,-0.002,1.002),"export gaussian finite range");
        metrics[4]+=span(read);metrics[6]++;metrics[8]+=src.total();metrics[9]+=result.total();
        return result;
    }
};
}
