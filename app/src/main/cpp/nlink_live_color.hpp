#pragma once
#include <android/native_window_jni.h>
#include <EGL/eglext.h>
#include <GLES2/gl2ext.h>
#include "nlink_export_color.hpp"
#include "nlink_live_detail.hpp"
#include "nlink_live_local.hpp"
#include "nlink_p3_guide.hpp"
#include "nlink_aes_live.hpp"
#include "nlink_portrait109.hpp"
namespace nlink_live_color {
using namespace nlink_color;
struct Session {
    ANativeWindow* window=nullptr;
    Engine egl;
    std::unique_ptr<Color> color;
    std::unique_ptr<nlink_aes_live::Stage> aes;
    std::unique_ptr<nlink_portrait109::Field> portrait;
    bool leavingPortrait=false, first122=false;
    GLuint original=0, mid=0, displayBuffer=0, tex=0, displayProg=0, vao=0;
    int w=0,h=0;
    std::unique_ptr<nlink_live_detail::Detail> detail;
    GLuint raw=0,rawRgb=0,rawConfig=0,rawProg=0;
    bool rawDirty=false,localDirty=false;
    std::unique_ptr<LiveLocal> local;
    std::unique_ptr<nlink_p3_guide::Guide> gpuGuide;
    jlong guideSequence=-1;
    float clarity=0,texture=0,sharpness=0;
    GLuint lastImage=0;
    bool postDirty=true;
    PFNEGLPRESENTATIONTIMEANDROIDPROC stamp=nullptr;
    // Nonblocking query ring only for the isolated diagnostics companion. CPU elapsed around GL
    // submissions and swap is always separate from device elapsed timer-query data.
    struct ProfileGpu {
        PFNGLGENQUERIESEXTPROC create=nullptr;
        PFNGLDELETEQUERIESEXTPROC drop=nullptr;
        PFNGLBEGINQUERYEXTPROC begin=nullptr;
        PFNGLENDQUERYEXTPROC end=nullptr;
        PFNGLGETQUERYOBJECTUIVEXTPROC avail=nullptr;
        PFNGLGETQUERYOBJECTUI64VEXTPROC read=nullptr;
        std::array<GLuint,8> ids{};
        std::array<int,8> kind{};
        std::array<bool,8> used{};
        bool attempted=false;
        void setup(){
            if(attempted)return;attempted=true;
            GLint n=0;glGetIntegerv(GL_NUM_EXTENSIONS,&n);bool timed=false;
            for(int i=0;i<n;++i){auto q=reinterpret_cast<const char*>(glGetStringi(GL_EXTENSIONS,i));
                if(q&&std::strcmp(q,"GL_EXT_disjoint_timer_query")==0){timed=true;break;}}
            if(!timed)return;
#define P2_PROC(member,type,name) member=reinterpret_cast<type>(eglGetProcAddress(name))
            P2_PROC(create,PFNGLGENQUERIESEXTPROC,"glGenQueriesEXT");
            P2_PROC(drop,PFNGLDELETEQUERIESEXTPROC,"glDeleteQueriesEXT");
            P2_PROC(begin,PFNGLBEGINQUERYEXTPROC,"glBeginQueryEXT");
            P2_PROC(end,PFNGLENDQUERYEXTPROC,"glEndQueryEXT");
            P2_PROC(avail,PFNGLGETQUERYOBJECTUIVEXTPROC,"glGetQueryObjectuivEXT");
            P2_PROC(read,PFNGLGETQUERYOBJECTUI64VEXTPROC,"glGetQueryObjectui64vEXT");
#undef P2_PROC
            if(create&&drop&&begin&&end&&avail&&read)create(ids.size(),ids.data());
        }
        void release(){if(ids[0]&&drop)drop(ids.size(),ids.data());}
        void poll(jlong* stats){
            setup();if(!ids[0])return;
            GLint disjoint=0;glGetIntegerv(GL_GPU_DISJOINT_EXT,&disjoint);
            if(disjoint){ stats[9]=1; /* Discard returned samples from the disjoint interval. */ }
            for(size_t i=0;i<ids.size();++i)if(used[i]){
                GLuint ready=0;avail(ids[i],GL_QUERY_RESULT_AVAILABLE_EXT,&ready);
                if(ready){GLuint64 v=0;read(ids[i],GL_QUERY_RESULT_EXT,&v);used[i]=false;
                    if(!disjoint)stats[6+kind[i]]=static_cast<jlong>(v);}
            }
        }
        int start(int k){
            if(ids[0])for(size_t i=0;i<ids.size();++i)if(!used[i]){
                used[i]=true;kind[i]=k;begin(GL_TIME_ELAPSED_EXT,ids[i]);return int(i);}
            return -1;
        }
        void stop(int at){if(at>=0)end(GL_TIME_ELAPSED_EXT);}
    } profiler;
    const int swapInterval;
    explicit Session(ANativeWindow* win,int interval):window(win),swapInterval(interval){}
    Session(const Session&)=delete;
    ~Session(){
        if(eglGetCurrentContext()==egl.c&&egl.c!=EGL_NO_CONTEXT){
            profiler.release();portrait.reset();aes.reset();gpuGuide.reset();local.reset();detail.reset();color.reset(); GLuint buffers[]{original,mid,displayBuffer,raw,rawRgb,rawConfig};
            glDeleteBuffers(6,buffers);if(rawProg)glDeleteProgram(rawProg);glDeleteTextures(1,&tex);
            glDeleteVertexArrays(1,&vao);if(displayProg)glDeleteProgram(displayProg);
        }
        if(window)ANativeWindow_release(window);
    }
    static GLuint shader(GLenum type,const char* text){
        GLuint sh=glCreateShader(type);glShaderSource(sh,1,&text,nullptr);glCompileShader(sh);
        GLint ok=0;glGetShaderiv(sh,GL_COMPILE_STATUS,&ok);
        if(!ok){Color::recordShader(sh,true);glDeleteShader(sh);throw std::runtime_error("preview display shader");}
        return sh;
    }
    void init(JNIEnv* env,jobject bmp,jfloatArray linear,jfloatArray camera,jfloat chroma,jfloat scale){
        check(window!=nullptr,"preview window");
        egl.d=Engine::display();check(egl.d!=EGL_NO_DISPLAY&&eglBindAPI(EGL_OPENGL_ES_API),"preview EGL display");
        EGLint attrs[]{EGL_SURFACE_TYPE,EGL_WINDOW_BIT,EGL_RENDERABLE_TYPE,0x0040,
                       EGL_RED_SIZE,8,EGL_GREEN_SIZE,8,EGL_BLUE_SIZE,8,EGL_NONE};
        EGLConfig cfg{};EGLint n=0;
        check(eglChooseConfig(egl.d,attrs,&cfg,1,&n)&&n==1,"preview EGL config");
        EGLint version[]{EGL_CONTEXT_CLIENT_VERSION,3,EGL_NONE};
        egl.c=eglCreateContext(egl.d,cfg,EGL_NO_CONTEXT,version);
        check(egl.c!=EGL_NO_CONTEXT,"preview EGL context");
        egl.s=eglCreateWindowSurface(egl.d,cfg,window,nullptr);
        check(egl.s!=EGL_NO_SURFACE&&eglMakeCurrent(egl.d,egl.s,egl.s,egl.c),"preview EGL window");
        // A given TextureView window uses normal vsync plus BufferQueue back pressure.
        if(!eglSwapInterval(egl.d,swapInterval))eglSwapInterval(egl.d,1);
        stamp=reinterpret_cast<PFNEGLPRESENTATIONTIMEANDROIDPROC>(eglGetProcAddress("eglPresentationTimeANDROID"));
        GLint major=0,minor=0;
        glGetIntegerv(GL_MAJOR_VERSION,&major);glGetIntegerv(GL_MINOR_VERSION,&minor);
        glGetIntegerv(GL_MAX_SHADER_STORAGE_BLOCK_SIZE,&egl.limit);
        check(major>3||(major==3&&minor>=1),"preview requires GLES 3.1");
        check(stamp!=nullptr,"preview presentation clock unavailable");
        const auto* renderer=reinterpret_cast<const char*>(glGetString(GL_RENDERER));
        check(renderer!=nullptr,"preview GL renderer");
        const std::string rn(renderer);
        check(rn.find("SwiftShader")==std::string::npos&&rn.find("llvmpipe")==std::string::npos,"preview software renderer");
        color=std::make_unique<Color>(&egl);color->init(env,nullptr,nullptr);
        LockedBitmap source(env,bmp);w=source.info.width;h=source.info.height;
        auto bytes=GLsizeiptr(w)*h*4;
        check(bytes>0&&bytes<=16*1024*1024&&bytes<=egl.limit,"preview resident source budget");
        GLuint slots[3]{};glGenBuffers(3,slots);original=slots[0];mid=slots[1];displayBuffer=slots[2];
        glBindBuffer(GL_SHADER_STORAGE_BUFFER,original);
        glBufferData(GL_SHADER_STORAGE_BUFFER,bytes,source.data,GL_STATIC_DRAW);
        for(auto id:{mid,displayBuffer}){
            glBindBuffer(GL_SHADER_STORAGE_BUFFER,id);glBufferData(GL_SHADER_STORAGE_BUFFER,bytes,nullptr,GL_DYNAMIC_DRAW);
        }
        detail=std::make_unique<nlink_live_detail::Detail>(egl,w,h,scale);
        local=std::make_unique<LiveLocal>(egl,w,h,scale);
        if(linear){
            const int count=env->GetArrayLength(linear);
            check(count==w*h*3&&size_t(count)*4<=size_t(egl.limit),"RAW preview linear storage");
            rawProg=nlink_live_detail::make(nlink_live_detail::rawSource());
            GLuint bufs[3];glGenBuffers(3,bufs);raw=bufs[0];rawRgb=bufs[1];rawConfig=bufs[2];
            std::vector<float> v(count);env->GetFloatArrayRegion(linear,0,count,v.data());
            check(!env->ExceptionCheck(),"RAW preview source");
            glBindBuffer(GL_SHADER_STORAGE_BUFFER,raw);glBufferData(GL_SHADER_STORAGE_BUFFER,count*4,v.data(),GL_STATIC_DRAW);
            glBindBuffer(GL_SHADER_STORAGE_BUFFER,rawRgb);glBufferData(GL_SHADER_STORAGE_BUFFER,bytes,nullptr,GL_DYNAMIC_DRAW);
            std::vector<float> cfg(65542,1.f);
            cfg[3]=chroma;cfg[4]=camera?1.f:0.f;
            if(camera) {
                check(env->GetArrayLength(camera)==65537,"RAW camera table");
                env->GetFloatArrayRegion(camera,0,65537,cfg.data()+5);
            }else {
                // Exact original NikonRaw.gamma rounded 16-bit LUT; no alternate transfer.
                for(int i=0;i<=65536;++i){double x=double(i)/65536.;
                    cfg[i+5]=float(std::floor((x<=.0031308?12.92*x:1.055*std::pow(x,1./2.4)-.055)*255.+.5));
                }
            }
            check(!env->ExceptionCheck(),"RAW preview camera data");
            glBindBuffer(GL_SHADER_STORAGE_BUFFER,rawConfig);glBufferData(GL_SHADER_STORAGE_BUFFER,cfg.size()*4,cfg.data(),GL_DYNAMIC_DRAW);
            rawDirty=true;
        }
        glGenTextures(1,&tex);glBindTexture(GL_TEXTURE_2D,tex);
        glTexStorage2D(GL_TEXTURE_2D,1,GL_RGBA8,w,h);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MIN_FILTER,GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MAG_FILTER,GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_S,GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_T,GL_CLAMP_TO_EDGE);
        const char* vertex=R"V(#version 300 es
out vec2 uv;
void main(){ vec2 p=vec2((gl_VertexID<<1)&2,gl_VertexID&2);uv=vec2(p.x,1.-p.y);gl_Position=vec4(p*2.-1.,0.,1.); }
)V";
        const char* fragment=R"F(#version 300 es
precision highp float;
in vec2 uv;uniform sampler2D picture;out vec4 outputColor;
uniform vec3 roiX,roiY;uniform vec4 roiLimits;
void main(){ vec3 q=vec3(uv,1.);vec2 p=vec2(dot(roiX,q),dot(roiY,q));
    outputColor=texture(picture,clamp(p,roiLimits.xy,roiLimits.zw)); }
)F";
        auto vs=shader(GL_VERTEX_SHADER,vertex),fs=shader(GL_FRAGMENT_SHADER,fragment);
        displayProg=glCreateProgram();glAttachShader(displayProg,vs);glAttachShader(displayProg,fs);
        glLinkProgram(displayProg);glDeleteShader(vs);glDeleteShader(fs);
        GLint ok=0;glGetProgramiv(displayProg,GL_LINK_STATUS,&ok);
        check(ok,"preview display link");
        glGenVertexArrays(1,&vao);gl_check("preview init");
        __android_log_print(ANDROID_LOG_INFO,"NLinkLiveGpu","resident %dx%d (%s), original upload=%lld bytes, LibRaw linear=%d",w,h,renderer,(long long)bytes,linear?1:0);
    }
    void pass(GLuint src,GLuint dst,int kind,int param){
        glUseProgram(color->program);glUniform2i(color->sh,w,h);glUniform1i(color->mode,kind);
        glUniform1i(color->start,0);
        glBindBufferBase(GL_SHADER_STORAGE_BUFFER,0,src);glBindBufferBase(GL_SHADER_STORAGE_BUFFER,1,dst);
        glBindBufferBase(GL_SHADER_STORAGE_BUFFER,2,color->bufs[param]);
        glBindBufferBase(GL_SHADER_STORAGE_BUFFER,3,original);
        glDispatchCompute((w+15)/16,(h+7)/8,1);
        glMemoryBarrier(GL_SHADER_STORAGE_BARRIER_BIT|GL_PIXEL_BUFFER_BARRIER_BIT);
    }
    bool hasBase=false,hasPost=false,baseDirty=true;
    void packet(JNIEnv* env,jfloatArray base,jint baseMode,jfloatArray post,int postMode,jfloatArray optical,jfloatArray localConfig,jobjectArray alpha,jfloat c,jfloat t,jfloat s){
        color->context();
        if(base){color->config(env,base,2);baseDirty=true;}
        if(baseMode>=0&&hasBase!=(baseMode==1)){hasBase=baseMode==1;postDirty=true;}
        if(post){color->config(env,post,3);postDirty=true;}
        if(postMode>=0){hasPost=postMode!=0;postDirty=true;}
        if(optical&&raw){check(env->GetArrayLength(optical)==3,"preview RAW gains");float v[3];
            env->GetFloatArrayRegion(optical,0,3,v);check(!env->ExceptionCheck(),"preview RAW params");
            glBindBuffer(GL_SHADER_STORAGE_BUFFER,rawConfig);glBufferSubData(GL_SHADER_STORAGE_BUFFER,0,sizeof(v),v);
            rawDirty=true;
        }
        if(localConfig){local->set(env,localConfig,alpha);localDirty=true;}
        if(c!=clarity||t!=texture||s!=sharpness)postDirty=true;
        clarity=c;texture=t;sharpness=s;

    }
    static jlong finishProfile(Ns::time_point start){
        GLsync sync=glFenceSync(GL_SYNC_GPU_COMMANDS_COMPLETE,0);
        if(!sync)return -1;
        GLenum value=glClientWaitSync(sync,GL_SYNC_FLUSH_COMMANDS_BIT,50000000);
        glDeleteSync(sync);
        return (value==GL_ALREADY_SIGNALED||value==GL_CONDITION_SATISFIED)?span(start):-1;
    }
    void draw(jlong timestamp,jlong* stats,const float* roi,bool fence,jlong guideEpoch,bool preLook){
        if(stats)profiler.poll(stats);
        const auto calc=Ns::now();
        auto image=original;bool changed=false;
        const bool workRaw=raw&&rawDirty;
        int compute=stats?profiler.start(0):-1;
        if(stats)stats[8]=workRaw?1:0;
        if(raw){
            if(rawDirty){
                glUseProgram(rawProg);nlink_live_detail::b2(rawProg,"shape",w,h);
                nlink_live_detail::bind(0,raw);nlink_live_detail::bind(1,rawRgb);nlink_live_detail::bind(2,rawConfig);
                glDispatchCompute((w+15)/16,(h+7)/8,1);nlink_live_detail::dependency();
                rawDirty=false;baseDirty=true;changed=true;
            }
            image=rawRgb;
        }
        if(portrait){
            image=portrait->apply(image,w,h,changed);
            changed=true;baseDirty=true;
        }else if(leavingPortrait){
            leavingPortrait=false;
            changed=true;baseDirty=true;
        }
        if(aes){
            const bool changedAes=aes->dirty||changed;
            image=aes->apply(image,changed);
            if(changedAes){aes->dirty=false;baseDirty=true;changed=true;}
        }
        if(hasBase){
            if(baseDirty){
                if(guideEpoch>=0&&raw){
                    if(!gpuGuide)gpuGuide=std::make_unique<nlink_p3_guide::Guide>(w,h);
                    if(guideSequence!=guideEpoch||workRaw){
                        const auto guideStart=Ns::now();
                        gpuGuide->build(image,color->bufs[2],preLook);
                        if(stats)stats[11]=span(guideStart);
                        guideSequence=guideEpoch;
                    }
                    gpuGuide->use(preLook?gpuGuide->pre:image,mid,color->bufs[2],5);
                }else pass(image,mid,0,2);
                baseDirty=false;changed=true;
            }
            image=mid;
        }
        auto stage=detail->render(image,changed,clarity,texture,sharpness);
        bool update=lastImage==0||changed||postDirty||stage!=lastImage;
        image=stage;
        if(hasPost){
            if(update)pass(image,displayBuffer,3,3);
            image=displayBuffer;
        }
        const bool localUpload=localDirty;
        if(update||localUpload){
            image=local->render(image,update);localDirty=false;
        }
        profiler.stop(compute);
        if(stats)stats[2]=span(calc);
        if(fence&&stats)stats[9]=finishProfile(calc);
        if(update||localUpload){
            const auto transfer=Ns::now();
            const auto transferQuery=stats?profiler.start(1):-1;
            glBindBuffer(GL_PIXEL_UNPACK_BUFFER,image);glBindTexture(GL_TEXTURE_2D,tex);
            glTexSubImage2D(GL_TEXTURE_2D,0,0,0,w,h,GL_RGBA,GL_UNSIGNED_BYTE,nullptr);
            glBindBuffer(GL_PIXEL_UNPACK_BUFFER,0);
            lastImage=stage;postDirty=false;
            profiler.stop(transferQuery);
            if(stats)stats[3]=span(transfer);
            if(fence&&stats)stats[10]=finishProfile(transfer);
        }
        const auto show=Ns::now();
        EGLint sw=0,sh=0;eglQuerySurface(egl.d,egl.s,EGL_WIDTH,&sw);eglQuerySurface(egl.d,egl.s,EGL_HEIGHT,&sh);
        check(sw>0&&sh>0,"preview dimensions");
        glViewport(0,0,sw,sh);glUseProgram(displayProg);
        if(roi){
            glUniform3fv(glGetUniformLocation(displayProg,"roiX"),1,roi);
            glUniform3fv(glGetUniformLocation(displayProg,"roiY"),1,roi+3);
            glUniform4fv(glGetUniformLocation(displayProg,"roiLimits"),1,roi+6);
        }
        glBindVertexArray(vao);glDrawArrays(GL_TRIANGLES,0,3);
        gl_check("preview display draw");
        if(stamp)stamp(egl.d,egl.s,timestamp);
        const auto swap=Ns::now();
        if(stats)stats[4]=span(show);
        check(eglSwapBuffers(egl.d,egl.s),"preview swap");
        if(stats)stats[5]=span(swap);
    }
};
}
extern "C" JNIEXPORT jlong JNICALL
Java_com_nikonlink_app_camera_gallery_studio_finish_LiveColorPreview_nativeOpen(JNIEnv* e,jobject,jobject surface,jobject bitmap,jfloatArray linear,jfloatArray camera,jfloat chroma,jfloat scale,jint swapInterval){
    try{
        auto s=std::make_unique<nlink_live_color::Session>(ANativeWindow_fromSurface(e,surface),swapInterval==0?0:1);
        s->init(e,bitmap,linear,camera,chroma,scale);return reinterpret_cast<jlong>(s.release());
    }catch(const std::exception& x){
        __android_log_print(ANDROID_LOG_WARN,"NLinkLiveGpu","open: %s",x.what());return 0;
    }
}
extern "C" JNIEXPORT jboolean JNICALL
Java_com_nikonlink_app_camera_gallery_studio_finish_LiveColorPreview_nativeDraw(
    JNIEnv* e,jobject,jlong handle,jfloatArray base,jint baseMode,jfloatArray post,jint postMode,jfloatArray gain,jfloatArray local,jobjectArray alpha,jfloat c,jfloat t,jfloat sharp,jlong pts,jlongArray info,jfloatArray mapping,jboolean fence,jlong guideEpoch,jboolean preLook){
    auto s=reinterpret_cast<nlink_live_color::Session*>(handle);
    if(!s)return JNI_FALSE;
    try{
        // Existing packets are 12 slots. Instrumented portrait-only observations
        // use 17 (receipts alone) or 18 (profiling plus receipts). A receipt alone
        // must not enable timer queries, fences, or any GPU read-back.
        const jsize slots=info?e->GetArrayLength(info):0;
        if(info && slots!=12 && slots!=17 && slots!=18)return JNI_FALSE;
        const bool profile=slots==12||slots==18;
        jlong a[17]{};a[6]=-1;a[7]=-1;a[9]=-1;a[10]=-1;
        jfloat roi[10]{};
        if(mapping){if(e->GetArrayLength(mapping)!=10)return JNI_FALSE;
            e->GetFloatArrayRegion(mapping,0,10,roi);if(e->ExceptionCheck())return JNI_FALSE;}
        auto start=std::chrono::steady_clock::now();
        s->packet(e,base,baseMode,post,postMode,gain,local,alpha,c,t,sharp);
        if(profile)a[1]=nlink_color::span(start);
        s->draw(pts,profile?a:nullptr,mapping?roi:nullptr,fence==JNI_TRUE,guideEpoch,preLook==JNI_TRUE);
        if(slots>=17&&s->portrait){
            const auto& field=*s->portrait;
            a[12]=field.first122?1:0;
            a[13]=field.layers;
            a[14]=field.frames122;
            a[15]=field.copied122?1:0;
            a[16]=field.copied122?jlong(s->w)*s->h*4:0;
        }
        if(info)e->SetLongArrayRegion(info,0,slots>=17?17:12,a);
        return JNI_TRUE;
    }
    catch(const std::exception& x){__android_log_print(ANDROID_LOG_WARN,"NLinkLiveGpu","draw: %s",x.what());return JNI_FALSE;}
}
extern "C" JNIEXPORT jint JNICALL
Java_com_nikonlink_app_camera_gallery_studio_finish_LiveColorPreview_nativeAes(JNIEnv* e,jobject,jlong token,
        jfloatArray params,jintArray validation,jfloat t,jfloat local){
    try{
        auto s=reinterpret_cast<nlink_live_color::Session*>(token);
        nlink_color::check(s,"AES live session");
        s->color->context();
        if(t==0.f){if(s->aes)s->aes->adjust(0.f,0.f);return 3;}
        if(params){
            if(!s->aes)s->aes=std::make_unique<nlink_aes_live::Stage>(s->w,s->h);
            s->aes->setModel(e,params,validation);
        }
        nlink_color::check(s->aes&&s->aes->mode,"AES live coefficients absent");
        s->aes->adjust(t,local);
        return static_cast<jint>(s->aes->mode);
    }catch(const std::exception& err){
        __android_log_print(ANDROID_LOG_WARN,"NLinkAes","live native fallback: %s",err.what());return 0;
    }
}

extern "C" JNIEXPORT void JNICALL
Java_com_nikonlink_app_camera_gallery_studio_finish_LiveColorPreview_nativeClose(JNIEnv*,jobject,jlong token){
    delete reinterpret_cast<nlink_live_color::Session*>(token);
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_nikonlink_app_camera_gallery_studio_finish_LiveColorPreview_nativeFirst123(
    JNIEnv*,jobject,jlong token){
    auto s=reinterpret_cast<nlink_live_color::Session*>(token);
    if(!s||s->portrait||s->first122)return JNI_FALSE;
    s->first122=true;
    return JNI_TRUE;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_nikonlink_app_camera_gallery_studio_finish_LiveColorPreview_nativePortrait109(
    JNIEnv* e,jobject,jlong token,jintArray words,jintArray counts,jfloatArray strengths){
    auto s=reinterpret_cast<nlink_live_color::Session*>(token);
    if(!s)return JNI_FALSE;
    try{
        using nlink_color::check;
        s->color->context();
        if(!strengths){
            if(s->portrait){s->portrait.reset();s->leavingPortrait=true;}
            return JNI_TRUE;
        }
        if(words){
            s->portrait.reset();
            auto stage=std::make_unique<nlink_portrait109::Field>();
            stage->first122=s->first122;
            stage->upload(e,s->w,s->h,words,counts);
            s->portrait=std::move(stage);
        }
        check(s->portrait!=nullptr,"portrait coefficients unavailable");
        s->portrait->adjust(e,strengths);
        s->leavingPortrait=false;
        return JNI_TRUE;
    }catch(const std::exception& err){
        __android_log_print(ANDROID_LOG_WARN,"NLinkPortrait109","CPU fallback: %s",err.what());
        return JNI_FALSE;
    }
}
