/* Exact BasicTone guide box input only. The Java side supplies canonical packed
 * SDR rows and the original FP64 per-channel linear contributions. This block
 * never sees a modeled half-resolution image and does not perform guide fits. */
#include <jni.h>
#include <algorithm>
#include <cmath>
#include <cstdint>
#include <vector>

struct XWeight {int a,b;double left;};
static inline double weight(int a,double scale,int position) {
    return std::clamp(std::min(1.0,(a+1)*scale-position),0.0,1.0);
}
extern "C" JNIEXPORT jboolean JNICALL
Java_com_nikonlink_app_camera_gallery_studio_finish_Raw12NativeGuideStats_add(
 JNIEnv* e,jclass,jobject argb,jint w,jint h,jint gw,jint gh,jint top,jint rows,
 jobject running,jdoubleArray inputs) {
    if(!argb||!running||!inputs||w<1||h<1||w>16000||h>16000||
       gw<1||gh<1||gw>512||gh>512||top<0||rows<1||rows>128||rows>h-top||
       e->GetArrayLength(inputs)!=768||
       e->GetDirectBufferCapacity(argb)<4LL*w*rows||e->GetDirectBufferCapacity(running)<8LL*gw*gh) return JNI_FALSE;
    const auto* pixels=static_cast<const uint32_t*>(e->GetDirectBufferAddress(argb));
    auto* target=static_cast<double*>(e->GetDirectBufferAddress(running));
    if(!pixels||!target)return JNI_FALSE;
    const auto a0=reinterpret_cast<uintptr_t>(pixels),b0=reinterpret_cast<uintptr_t>(target);
    const uintptr_t a1=a0+4ULL*w*rows,b1=b0+8ULL*gw*gh;
    if(a1<a0||b1<b0||(a0<b1&&b0<a1))return JNI_FALSE;
    double contrib[768];
    e->GetDoubleArrayRegion(inputs,0,768,contrib);
    if(e->ExceptionCheck())return JNI_FALSE;
    for(double v:contrib)if(!std::isfinite(v))return JNI_FALSE;
    const double sx=double(w)/gw,sy=double(h)/gh,area=1./(sx*sy);
    try{
        std::vector<XWeight> cols(static_cast<size_t>(w));
        for(int x=0;x<w;x++){
            const int a=std::min(int(x/sx),gw-1);
            cols[x]={a,std::min(a+1,gw-1),weight(a,sx,x)};
        }
        // All reject conditions above precede the first write. Within the
        // accepted batch the source order and even same-cell additions at
        // the right/bottom edge are exactly the Kotlin loop order.
        for(int z=0;z<rows;z++){
            const int y=top+z;
            const int a=std::min(int(y/sy),gh-1),b=std::min(a+1,gh-1);
            const double wa=weight(a,sy,y),wb=1.-wa;
            double* upper=target+a*gw;double* lower=target+b*gw;
            const uint32_t* row=pixels+z*w;
            for(int x=0;x<w;x++){
                const auto c=cols[x];const auto p=row[x];
                const double v=(contrib[(p>>16u)&255u]+contrib[256+((p>>8u)&255u)]+contrib[512+(p&255u)])*area;
                upper[c.a]+=v*wa*c.left;
                upper[c.b]+=v*wa*(1.-c.left);
                lower[c.a]+=v*wb*c.left;
                lower[c.b]+=v*wb*(1.-c.left);
            }
        }
        return JNI_TRUE;
    }catch(...){return JNI_FALSE;}
}