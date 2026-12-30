#pragma once
#include "nlink_local_band.hpp"
#include "nlink_live_detail.hpp"
namespace nlink_live_color {
using namespace nlink_live_detail;
struct LiveLocal {
    struct Stage {
        GLuint params=0,alpha=0;
        bool hasAlpha=false;
        std::array<float,27> p{};
    };
    nlink_color::Engine& gl;
    int w,h;
    float scale;
    GLuint prog=0,image=0,tone=0,dummy=0;
    std::vector<Stage> stages;
    std::unique_ptr<Detail> spatial;
    std::array<float,8> toneKey{};
    GLuint prevSource=0;
    bool toneCached=false;
    LiveLocal(nlink_color::Engine& e,int x,int y,float sc):gl(e),w(x),h(y),scale(sc){}
    ~LiveLocal(){
        spatial.reset();
        for(auto& s:stages){glDeleteBuffers(1,&s.params);glDeleteBuffers(1,&s.alpha);}
        GLuint bufs[]{image,tone,dummy};glDeleteBuffers(3,bufs);
        if(prog)glDeleteProgram(prog);
    }
    static std::string source(){
        std::string s=nlink_local::colorSource();
        const std::string argb="vec3((x>>16)&255u,(x>>8)&255u,x&255u)";
        s.replace(s.find(argb),argb.size(),"vec3(x&255u,(x>>8)&255u,(x>>16)&255u)");
        const std::string call="argbCode(";
        auto n=s.find("void main()");
        while((n=s.find(call,n))!=std::string::npos){s.replace(n,call.size(),"rgbaCode(");n+=9;}
        return s;
    }
    GLsizeiptr bytes() const{return GLsizeiptr(w)*h*4;}
    void makeBuffer(GLuint& id,GLsizeiptr size){
        nlink_color::check(size<=gl.limit,"live mask buffer size");
        glGenBuffers(1,&id);glBindBuffer(GL_SHADER_STORAGE_BUFFER,id);
        glBufferData(GL_SHADER_STORAGE_BUFFER,size,nullptr,GL_DYNAMIC_DRAW);
    }
    void init(){
        if(prog)return;
        prog=nlink_local::program(source());
        makeBuffer(image,bytes());makeBuffer(dummy,4);
        nlink_color::gl_check("live mask init");
        __android_log_print(ANDROID_LOG_INFO,"NLinkLiveGpu","precise local GPU graph %dx%d",w,h);
    }
    void set(JNIEnv* env,jfloatArray packet,jobjectArray updates){
        if(!packet)return;
        const int n=env->GetArrayLength(packet)/27;
        nlink_color::check(n<=8&&n*27==env->GetArrayLength(packet)&&updates&&env->GetArrayLength(updates)==n,
            "live mask plan");
        if(n)init();
        while(int(stages.size())>n){
            auto& s=stages.back();
            glDeleteBuffers(1,&s.params);glDeleteBuffers(1,&s.alpha);stages.pop_back();
        }
        stages.resize(n);
        int alphaBytes=0;
        for(int i=0;i<n;++i){
            auto& s=stages[i];
            env->GetFloatArrayRegion(packet,i*27,27,s.p.data());
            nlink_color::check(!env->ExceptionCheck(),"live mask params");
            if(!s.params)makeBuffer(s.params,24*4);
            glBindBuffer(GL_SHADER_STORAGE_BUFFER,s.params);glBufferSubData(GL_SHADER_STORAGE_BUFFER,0,24*4,s.p.data());
            auto a=(jfloatArray)env->GetObjectArrayElement(updates,i);
            if(s.p[0]==0){
                alphaBytes+=int(bytes());
                nlink_color::check(alphaBytes<=32*1024*1024,"live mask coverage budget");
                if(a){
                    nlink_color::check(env->GetArrayLength(a)==w*h,"live mask alpha shape");
                    if(!s.alpha)makeBuffer(s.alpha,bytes());
                    std::vector<jfloat> v(w*h);
                    env->GetFloatArrayRegion(a,0,w*h,v.data());
                    nlink_color::check(!env->ExceptionCheck(),"live mask alpha copy");
                    glBindBuffer(GL_SHADER_STORAGE_BUFFER,s.alpha);glBufferSubData(GL_SHADER_STORAGE_BUFFER,0,bytes(),v.data());
                    s.hasAlpha=true;
                }
                nlink_color::check(s.hasAlpha,"live mask alpha not resident");
            }else if(s.alpha) {glDeleteBuffers(1,&s.alpha);s.alpha=0;s.hasAlpha=false;}
            if(a)env->DeleteLocalRef(a);
        }
        nlink_color::gl_check("live mask configure");
    }
    void pass(Stage& s,int mode,GLuint adjust){
        glUseProgram(prog);b2(prog,"shape",w,h);b1(prog,"post",mode);b1(prog,"baseY",0);
        glUniform4i(glGetUniformLocation(prog,"area"),0,0,w,h);glUniform4i(glGetUniformLocation(prog,"work"),0,0,w,h);
        bind(0,image);bind(1,adjust);bind(2,s.params);bind(3,s.alpha?s.alpha:dummy);
        glDispatchCompute((w+15)/16,(h+7)/8,1);dependency();
    }
    GLuint render(GLuint src,bool upstream){
        if(stages.empty()){toneCached=false;return src;}
        glMemoryBarrier(GL_BUFFER_UPDATE_BARRIER_BIT|GL_SHADER_STORAGE_BARRIER_BIT);
        glBindBuffer(GL_COPY_READ_BUFFER,src);glBindBuffer(GL_COPY_WRITE_BUFFER,image);
        glCopyBufferSubData(GL_COPY_READ_BUFFER,GL_COPY_WRITE_BUFFER,0,0,bytes());dependency();
        for(size_t i=0;i<stages.size();++i){
            auto& s=stages[i];float c=s.p[24],t=s.p[25],a=s.p[26];
            if(c==0&&t==0&&a==0){pass(s,0,dummy);continue;}
            if(!tone)makeBuffer(tone,bytes());
            if(!spatial)spatial=std::make_unique<Detail>(gl,w,h,scale);
            std::array<float,8> key{};
            std::copy_n(s.p.begin()+14,8,key.begin());
            const bool resident=!upstream&&i==0&&stages.size()==1&&toneCached&&prevSource==src&&toneKey==key;
            if(!resident)pass(s,1,tone);
            const auto detailed=spatial->render(tone,!resident,c,t,a);
            pass(s,2,detailed);
            toneCached=i==0&&stages.size()==1;prevSource=src;toneKey=key;
        }
        // A single point-only recipe cannot reuse last frame's spatial source.
        if(stages.size()!=1||(stages[0].p[24]==0&&stages[0].p[25]==0&&stages[0].p[26]==0))toneCached=false;
        nlink_color::gl_check("live mask render");
        return image;
    }
};
}
