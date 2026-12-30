#include <stddef.h>
#include <stdint.h>
#ifdef __ANDROID__
#include <jni.h>
#endif
#ifdef _WIN32
extern "C" int _fltused=0;
#endif

namespace raw12packed {
constexpr double unit=1.0/65535.0;
static bool valid_params(const float* mat, const double* gain, const uint32_t* srgb) noexcept {
    if (!gain||!srgb)return false;
    for(int i=0;i<4;++i)if(!__builtin_isfinite(gain[i])||gain[i]<0.0||gain[i]>1024.0)return false;
    if(mat)for(int i=0;i<9;++i)if(!__builtin_isfinite(mat[i])||mat[i]<-64.0f||mat[i]>64.0f)return false;
    for(int i=0;i<65537;++i)if(srgb[i]>255)return false;
    return true;
}
static uint32_t argb_be16(const uint8_t* p,const float* mat,const double* gain,const uint32_t* table) noexcept {
    #pragma clang fp contract(off)
    const double v[3]={double((p[0]<<8)|p[1]),double((p[2]<<8)|p[3]),double((p[4]<<8)|p[5])};
    uint32_t result=0xff000000U;
    // The float cast of LibRaw matrix output, left-to-right FP64 gain products
    // and 16-bit interpolation index are identical to nlink_raw_bands.hpp.
    // The destination is *Java ARGB words*, not Android Bitmap RGBA bytes.
    for(int c=0;c<3;++c){
       const float lin=mat?float((mat[3*c]*v[0]+mat[3*c+1]*v[1]+mat[3*c+2]*v[2])*unit):float(v[c]*unit);
       const double scaled=double(lin)*gain[c]*gain[3];
       const double scale=(scaled<0.0?0.0:scaled>1.0?1.0:scaled)*65536.0;
       const auto i=static_cast<unsigned>(scale+.5);
       result|=table[i]<<(16-8*c);
    }
    return result;
}
static bool disjoint(const void* src,size_t ns,const void* dst,size_t nd) noexcept {
    const auto a=reinterpret_cast<uintptr_t>(src),b=reinterpret_cast<uintptr_t>(dst);
    const auto cap=UINTPTR_MAX;
    return a<=cap-ns&&b<=cap-nd&&(a+ns<=b||b+nd<=a);
}
}
extern "C" int p6_direct_argb12(const uint8_t* input,int w,int h,int bytesStride,uint32_t* output,
        size_t inputBytes,size_t outputWords,const float* cam,const double* gain,const uint32_t* gamma) noexcept {
    using namespace raw12packed;
    if(w<=0||w>12000||h<=0||h>128||bytesStride<w*6||bytesStride>12000*6+4096||
       !input||!output||reinterpret_cast<uintptr_t>(output)%alignof(uint32_t)!=0||!valid_params(cam,gain,gamma))return -1;
    const size_t needIn=size_t(h-1)*bytesStride+size_t(w)*6,needOut=size_t(w)*h;
    if(inputBytes<needIn||outputWords<needOut||!disjoint(input,needIn,output,needOut*4)||
       !disjoint(gamma,65537*4,output,needOut*4)||!disjoint(gain,4*8,output,needOut*4)||
       (cam&&!disjoint(cam,9*4,output,needOut*4)))return -2;
    // All validation precedes the first write. Source and return addresses belong
    // to this single ticket; no globals, mutable shared scratch, or retained JNI handle.
    for(int y=0;y<h;++y){
        const auto* row=input+size_t(bytesStride)*y;
        auto* target=output+size_t(w)*y;
        for(int x=0;x<w;++x)target[x]=argb_be16(row+6*x,cam,gain,gamma);
    }
    return int(needOut);
}
#ifdef __ANDROID__
extern "C" JNIEXPORT jint JNICALL
Java_com_nikonlink_app_camera_gallery_studio_finish_Raw12PrefixNative18_convertNative(
        JNIEnv* env,jclass,jobject pixels,jint w,jint h,jint stride,jobject result,
        jobject camera,jobject gains,jobject gamma){
    if(!pixels||!result||!gains||!gamma)return -1;
    const auto* input=static_cast<const uint8_t*>(env->GetDirectBufferAddress(pixels));
    auto* output=static_cast<uint32_t*>(env->GetDirectBufferAddress(result));
    const auto* g=static_cast<const double*>(env->GetDirectBufferAddress(gains));
    const auto* t=static_cast<const uint32_t*>(env->GetDirectBufferAddress(gamma));
    const auto* m=camera?static_cast<const float*>(env->GetDirectBufferAddress(camera)):nullptr;
    jlong nb=env->GetDirectBufferCapacity(pixels),nw=env->GetDirectBufferCapacity(result);
    if(nb<0||nw<0||!g||!t||env->GetDirectBufferCapacity(gains)<32||env->GetDirectBufferCapacity(gamma)<4*65537||
        reinterpret_cast<uintptr_t>(g)%alignof(double)||reinterpret_cast<uintptr_t>(t)%alignof(uint32_t)||
        (camera&&(!m||env->GetDirectBufferCapacity(camera)<36||reinterpret_cast<uintptr_t>(m)%alignof(float))))return -1;
    return p6_direct_argb12(input,w,h,stride,output,size_t(nb),size_t(nw/4),m,g,t);
}
#endif