#include <jni.h>
#include <android/performance_hint.h>
#include <android/native_window_jni.h>
#include <EGL/egl.h>
#include <GLES3/gl3.h>
#include <GLES2/gl2ext.h>
#include <dlfcn.h>
#include <memory>
#include <new>
#include <initializer_list>
#include <cstring>

namespace {
struct AndroidHint {
    void* handle=dlopen("libandroid.so",RTLD_NOW|RTLD_LOCAL);
    template<typename T> T get(const char* name) {return reinterpret_cast<T>(handle?dlsym(handle,name):nullptr);}
// Public NDK signatures as declared in android/performance_hint.h; naming a
    // post-minSDK symbol even in decltype is rejected by the NDK. Load them only
    // by name, preserving API29-compatible linkage. Never call through a null.
    #define LOAD(fn, sig) using fn##Ptr=sig; fn##Ptr fn##_ = get<fn##Ptr>(#fn)
    LOAD(APerformanceHint_getManager,APerformanceHintManager*(*)());
    LOAD(APerformanceHint_isFeatureSupported,bool(*)(APerformanceHintFeature));
    LOAD(APerformanceHint_getMaxGraphicsPipelineThreadsCount,int(*)(APerformanceHintManager*));
    LOAD(APerformanceHint_createSessionUsingConfig,int(*)(APerformanceHintManager*,ASessionCreationConfig*,APerformanceHintSession**));
    LOAD(APerformanceHint_closeSession,void(*)(APerformanceHintSession*));
    LOAD(ASessionCreationConfig_create,ASessionCreationConfig*(*)());
    LOAD(ASessionCreationConfig_release,void(*)(ASessionCreationConfig*));
    LOAD(ASessionCreationConfig_setTids,void(*)(ASessionCreationConfig*,const pid_t*,size_t));
    LOAD(ASessionCreationConfig_setTargetWorkDurationNanos,void(*)(ASessionCreationConfig*,int64_t));
    LOAD(ASessionCreationConfig_setGraphicsPipeline,void(*)(ASessionCreationConfig*,bool));
    LOAD(ASessionCreationConfig_setNativeSurfaces,void(*)(ASessionCreationConfig*,ANativeWindow**,size_t,ASurfaceControl**,size_t));
    LOAD(ASessionCreationConfig_setUseAutoTiming,void(*)(ASessionCreationConfig*,bool,bool));
    #undef LOAD
    bool valid() {
        return APerformanceHint_getManager_&&APerformanceHint_isFeatureSupported_
            &&APerformanceHint_getMaxGraphicsPipelineThreadsCount_&&APerformanceHint_createSessionUsingConfig_
            &&APerformanceHint_closeSession_&&ASessionCreationConfig_create_&&ASessionCreationConfig_release_
            &&ASessionCreationConfig_setTids_&&ASessionCreationConfig_setTargetWorkDurationNanos_
            &&ASessionCreationConfig_setGraphicsPipeline_&&ASessionCreationConfig_setNativeSurfaces_&&ASessionCreationConfig_setUseAutoTiming_;
    }
};
AndroidHint& api(){static AndroidHint a;return a;}
struct Session {ANativeWindow* window=nullptr;APerformanceHintSession* session=nullptr;
    ~Session(){if(session)api().APerformanceHint_closeSession_(session);if(window)ANativeWindow_release(window);}
};
bool timerSupported() {
    GLint n=0;glGetIntegerv(GL_NUM_EXTENSIONS,&n);
    for(GLint i=0;i<n;++i) {
        auto ext=reinterpret_cast<const char*>(glGetStringi(GL_EXTENSIONS,static_cast<GLuint>(i)));
        if(ext&&std::strcmp(ext,"GL_EXT_disjoint_timer_query")==0)return true;
    }
    return false;
}
struct Timer {
    template<typename Fn> static Fn load(const char* n){return reinterpret_cast<Fn>(eglGetProcAddress(n));}
    PFNGLGENQUERIESEXTPROC gen=load<PFNGLGENQUERIESEXTPROC>("glGenQueriesEXT");
    PFNGLBEGINQUERYEXTPROC begin=load<PFNGLBEGINQUERYEXTPROC>("glBeginQueryEXT");
    PFNGLENDQUERYEXTPROC end=load<PFNGLENDQUERYEXTPROC>("glEndQueryEXT");
    PFNGLDELETEQUERIESEXTPROC remove=load<PFNGLDELETEQUERIESEXTPROC>("glDeleteQueriesEXT");
    PFNGLGETQUERYIVEXTPROC query=load<PFNGLGETQUERYIVEXTPROC>("glGetQueryivEXT");
    PFNGLGETQUERYOBJECTUIVEXTPROC available=load<PFNGLGETQUERYOBJECTUIVEXTPROC>("glGetQueryObjectuivEXT");
    PFNGLGETQUERYOBJECTUI64VEXTPROC get=load<PFNGLGETQUERYOBJECTUI64VEXTPROC>("glGetQueryObjectui64vEXT");
    bool usable=gen&&begin&&end&&remove&&query&&available&&get&&timerSupported();
    bool active=false;
};
thread_local Timer* timer=nullptr;
}
// Only invokable after Java verifies SDK and the actual live app-owned Surface/TID; no direct link to API36 symbols.
#define JNI_FN(name) Java_com_nikonlink_app_camera_liveview_video_NativeMonitorHint_##name
extern "C" JNIEXPORT jlong JNICALL JNI_FN(openNative)(JNIEnv* env,jobject,jobject surface,jint tid,jlong target) {
    auto& a=api();
    if(!a.valid())return -2;
    for(auto feature:{APERF_HINT_SURFACE_BINDING,APERF_HINT_GRAPHICS_PIPELINE,APERF_HINT_AUTO_CPU,APERF_HINT_AUTO_GPU})
        if(!a.APerformanceHint_isFeatureSupported_(feature))return -3-static_cast<int>(feature);
    auto manager=a.APerformanceHint_getManager_();
    if(!manager||a.APerformanceHint_getMaxGraphicsPipelineThreadsCount_(manager)<1)return -20;
    std::unique_ptr<Session> owned(new(std::nothrow) Session());
    if(!owned)return -21;
    owned->window=ANativeWindow_fromSurface(env,surface);
    if(!owned->window||ANativeWindow_getWidth(owned->window)<=0||ANativeWindow_getHeight(owned->window)<=0)return -22;
    auto config=a.ASessionCreationConfig_create_();
    if(!config)return -23;
    const pid_t owner=tid;
    a.ASessionCreationConfig_setTids_(config,&owner,1);
    a.ASessionCreationConfig_setTargetWorkDurationNanos_(config,target);
    a.ASessionCreationConfig_setGraphicsPipeline_(config,true);
    a.ASessionCreationConfig_setNativeSurfaces_(config,&owned->window,1,nullptr,0);
    a.ASessionCreationConfig_setUseAutoTiming_(config,true,true);
    const int rc=a.APerformanceHint_createSessionUsingConfig_(manager,config,&owned->session);
    a.ASessionCreationConfig_release_(config);
    if(rc!=0||!owned->session)return -100-(rc<0?-rc:rc);
    return reinterpret_cast<jlong>(owned.release());
}
extern "C" JNIEXPORT void JNICALL JNI_FN(closeNative)(JNIEnv*,jobject,jlong handle) {
    delete reinterpret_cast<Session*>(handle);
}
// Only service owner GLES worker has accessed these objects. No busy wait or glFinish.
extern "C" JNIEXPORT jint JNICALL JNI_FN(beginNative)(JNIEnv*,jobject) {
    if(eglGetCurrentContext()==EGL_NO_CONTEXT)return 0;
    // Each EGL owner starts a new Linux thread. Cache extension probe there by value.
    static thread_local Timer state;
    timer=&state;
    if(!state.usable||state.active)return 0;
    GLint caps=0;state.query(GL_TIME_ELAPSED_EXT,GL_QUERY_COUNTER_BITS_EXT,&caps);
    if(caps<=0){state.usable=false;return 0;}
    GLint disjoint=0;glGetIntegerv(GL_GPU_DISJOINT_EXT,&disjoint);
    GLuint query=0;state.gen(1,&query);
    if(!query)return 0;
    state.begin(GL_TIME_ELAPSED_EXT,query);
    state.active=true;
    return static_cast<jint>(query);
}
extern "C" JNIEXPORT void JNICALL JNI_FN(endNative)(JNIEnv*,jobject) {
    if(timer&&timer->active){timer->end(GL_TIME_ELAPSED_EXT);timer->active=false;}
}
extern "C" JNIEXPORT jlong JNICALL JNI_FN(finishNative)(JNIEnv*,jobject,jint q) {
    if(!timer||timer->active)return -1;
    GLuint query=static_cast<GLuint>(q),ready=0;
    GLint disjoint=0;
    timer->available(query,GL_QUERY_RESULT_AVAILABLE_EXT,&ready);
    glGetIntegerv(GL_GPU_DISJOINT_EXT,&disjoint);
    GLuint64 time=0;
    if(ready&&!disjoint)timer->get(query,GL_QUERY_RESULT_EXT,&time);
    timer->remove(1,&query);
    return time>0&&time<1000000000ULL?static_cast<jlong>(time):-1;
}
extern "C" JNIEXPORT void JNICALL JNI_FN(discardNative)(JNIEnv*,jobject,jint q) {
    if(!timer)return;
    if(timer->active){timer->end(GL_TIME_ELAPSED_EXT);timer->active=false;}
    GLuint query=static_cast<GLuint>(q);
    timer->remove(1,&query);
}
