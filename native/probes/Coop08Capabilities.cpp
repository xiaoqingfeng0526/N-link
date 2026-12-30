#include <jni.h>
#include <android/performance_hint.h>
#include <dlfcn.h>
#include <cerrno>
extern "C" JNIEXPORT jintArray JNICALL Java_com_nikonlink_app_Coop08Native_capabilities(JNIEnv* env,jclass) {
    jint v[8]={0,0,-1,-1,-1,-1,-1,EBUSY};
    void* so=dlopen("libandroid.so",RTLD_NOW|RTLD_LOCAL);
    if(so){
        const auto feat=reinterpret_cast<decltype(&APerformanceHint_isFeatureSupported)>(dlsym(so,"APerformanceHint_isFeatureSupported"));
        const auto mgr=reinterpret_cast<decltype(&APerformanceHint_getManager)>(dlsym(so,"APerformanceHint_getManager"));
        const auto max=reinterpret_cast<decltype(&APerformanceHint_getMaxGraphicsPipelineThreadsCount)>(dlsym(so,"APerformanceHint_getMaxGraphicsPipelineThreadsCount"));
        if(feat){
            v[0]=1;
            v[2]=feat(APERF_HINT_SURFACE_BINDING);
            v[3]=feat(APERF_HINT_GRAPHICS_PIPELINE);
            v[4]=feat(APERF_HINT_AUTO_CPU);
            v[5]=feat(APERF_HINT_AUTO_GPU);
        }
        auto* m=mgr?mgr():nullptr;
        v[1]=m!=nullptr;
        if(m&&max)v[6]=max(m);
        dlclose(so);
    }
    auto a=env->NewIntArray(8);
    if(a)env->SetIntArrayRegion(a,0,8,v);
    return a;
}
