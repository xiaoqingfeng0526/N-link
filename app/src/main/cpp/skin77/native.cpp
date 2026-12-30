#include <jni.h>
#include "HalideBuffer.h"
#include "skin.h"
using Halide::Runtime::Buffer;
// Strong override for this statically-linked, symbol-local Halide runtime only.
// Generated code returns a non-zero status after reporting a recoverable error.
static thread_local bool reported;
extern "C" void halide_error(void *,const char *){reported=true;}
extern "C" JNIEXPORT jboolean JNICALL
Java_org_nlink_portrait_SkinAlpha77_compute(JNIEnv *env,jclass,jobject src,jint n,jint start,jint count,jbyteArray dst) {
 if(n<=0||n>512*512||start<0||count<=0||count>16384||start>n-count||
    !src||env->GetDirectBufferCapacity(src)!=19LL*n||!dst||env->GetArrayLength(dst)!=n)return JNI_FALSE;
 auto *ptr=static_cast<float*>(env->GetDirectBufferAddress(src));
 if(!ptr||reinterpret_cast<uintptr_t>(ptr)%alignof(float))return JNI_FALSE;
 Buffer<float> input(ptr,n,19);
 input.crop(0,start,count);
 input.set_min(0,0);
 uint8_t tmp[16384];
 Buffer<uint8_t> result(tmp,count);
 reported=false;
 const int status=skin77(input.raw_buffer(),result.raw_buffer());
 if(status!=0||reported)return JNI_FALSE;
 env->SetByteArrayRegion(dst,start,count,reinterpret_cast<jbyte*>(tmp));
 return !env->ExceptionCheck();
}
