#include <android/hardware_buffer.h>
#include <android/hardware_buffer_jni.h>
#include <jni.h>
#include <cerrno>
#include <cstdint>
#include <cstring>
#include <limits>
#include <time.h>

// One ingress copy of known YUV samples. No RGB shader, CPU color transform or forced compositor backend.
namespace {
long long stamp() {
    timespec x{};
    clock_gettime(CLOCK_MONOTONIC, &x);
    return static_cast<long long>(x.tv_sec)*1000000000LL+x.tv_nsec;
}
bool plane(const AHardwareBuffer_Plane &p, uint32_t count, uint32_t bytes) {
    if (!p.data || p.pixelStride<bytes || count==0) return false;
    return static_cast<uint64_t>(count-1)*p.pixelStride+bytes<=p.rowStride;
}
void rowCopy(uint8_t *dst,uint32_t step,const uint8_t *src,uint32_t srcStep,
             uint32_t width,uint32_t bytes) {
    if (step==bytes && srcStep==bytes) {
        std::memcpy(dst,src,static_cast<size_t>(width)*bytes); return;
    }
    for (uint32_t x=0;x<width;x++)
        std::memcpy(dst+static_cast<size_t>(x)*step,src+static_cast<size_t>(x)*srcStep,bytes);
}
constexpr uint64_t use=AHARDWAREBUFFER_USAGE_CPU_WRITE_OFTEN |
    AHARDWAREBUFFER_USAGE_GPU_SAMPLED_IMAGE | AHARDWAREBUFFER_USAGE_COMPOSER_OVERLAY;
constexpr uint32_t p010=0x36; // public AHARDWAREBUFFER_FORMAT_YCbCr_P010 / HardwareBuffer.YCBCR_P010.
}
extern "C" JNIEXPORT jobject JNICALL
Java_com_nikonlink_app_HardwareBufferWitness11A_nativeAllocate(JNIEnv *env,jclass,
        jint width,jint height,jint mode,jint requestedUsage,jlongArray out) {
    jlong m[9]{};
    if (!out || env->GetArrayLength(out)<9) return nullptr;
    if ((mode<0||mode>2)||requestedUsage<0||requestedUsage>4||width<16||height<16||width>3840||height>2160||(width%2)||(height%2)) {
        m[0]=-EINVAL;env->SetLongArrayRegion(out,0,9,m);return nullptr;
    }
    AHardwareBuffer_Desc d{};
    d.width=static_cast<uint32_t>(width);
    d.height=static_cast<uint32_t>(height);
    d.layers=1;
    d.format=mode==2?p010:AHARDWAREBUFFER_FORMAT_Y8Cb8Cr8_420;
    d.usage=(requestedUsage&1)?(use & ~AHARDWAREBUFFER_USAGE_COMPOSER_OVERLAY):use;
    if(requestedUsage&2)d.usage=(d.usage & ~AHARDWAREBUFFER_USAGE_CPU_WRITE_MASK)|AHARDWAREBUFFER_USAGE_CPU_WRITE_RARELY;
    if(requestedUsage&4)d.usage|=AHARDWAREBUFFER_USAGE_CPU_READ_RARELY;
    m[1]=AHardwareBuffer_isSupported(&d);
    m[2]=d.format;m[3]=static_cast<jlong>(d.usage);
    if (!m[1]) {m[0]=-ENOTSUP;env->SetLongArrayRegion(out,0,9,m);return nullptr;}
    AHardwareBuffer* b=nullptr;
    const auto t=stamp();
    m[0]=AHardwareBuffer_allocate(&d,&b);m[4]=stamp()-t;
    jobject obj=nullptr;
    if (m[0]==0 && b) {
        AHardwareBuffer_describe(b,&d);
        m[5]=d.width;m[6]=d.height;m[7]=d.stride;
        uint64_t id=0; m[8]=AHardwareBuffer_getId(b,&id)==0?static_cast<jlong>(id):0;
        obj=AHardwareBuffer_toHardwareBuffer(env,b);
        AHardwareBuffer_release(b);
    }
    env->SetLongArrayRegion(out,0,9,m);
    return obj;
}
extern "C" JNIEXPORT jint JNICALL
Java_com_nikonlink_app_HardwareBufferWitness11A_nativeImport(JNIEnv *env,jclass,
        jobject direct,jobject obj,jint mode,jlong exactBytes,jlongArray out) {
    constexpr int n=16;
    if (!direct || !obj || !out || env->GetArrayLength(out)<n || mode<0 || mode>2) return -EINVAL;
    jlong m[n]{};
    auto* src=static_cast<const uint8_t*>(env->GetDirectBufferAddress(direct));
    const jlong cap=env->GetDirectBufferCapacity(direct);
    auto* b=AHardwareBuffer_fromHardwareBuffer(env,obj);
    if(!b || !src || exactBytes<=0 || cap<exactBytes) return -EINVAL;
    uint64_t id=0;
    if(AHardwareBuffer_getId(b,&id)!=0)return -ENOTSUP;
    AHardwareBuffer_Desc desc{};
    AHardwareBuffer_describe(b,&desc);
    const uint32_t w=desc.width,h=desc.height,cbytes=(mode==2?2u:1u);
    const uint32_t f=mode==2?p010:AHARDWAREBUFFER_FORMAT_Y8Cb8Cr8_420;
    const uint64_t base=static_cast<uint64_t>(w)*h*cbytes;
    if(!w||!h||(w%2)||(h%2)||w>3840||h>2160||desc.format!=f||desc.layers!=1||
       static_cast<uint64_t>(exactBytes)!=base+base/2) return -EINVAL;
    m[0]=static_cast<jlong>(id);
    AHardwareBuffer_Planes ps{};
    const auto t0=stamp();
    const int locked=AHardwareBuffer_lockPlanes(b,desc.usage & AHARDWAREBUFFER_USAGE_CPU_WRITE_MASK,-1,nullptr,&ps);
    m[1]=stamp()-t0; m[2]=ps.planeCount; m[3]=locked;
    if(locked){env->SetLongArrayRegion(out,0,n,m);return locked;}
    int status=0;
    if(!plane(ps.planes[0],w,cbytes))status=-EINVAL;
    const auto t1=stamp();
    if(!status) {
        if(ps.planeCount==3) {
            if(!plane(ps.planes[1],w/2,cbytes)||!plane(ps.planes[2],w/2,cbytes))status=-EINVAL;
        } else if(ps.planeCount==2 && mode==2) {
            if(!plane(ps.planes[1],w/2,4))status=-EINVAL;
        } else status=-ENOTSUP;
    }
    if(!status) {
        for(uint32_t y=0;y<h;y++)
            rowCopy(static_cast<uint8_t*>(ps.planes[0].data)+static_cast<size_t>(y)*ps.planes[0].rowStride,
                ps.planes[0].pixelStride,src+static_cast<size_t>(y)*w*cbytes,cbytes,w,cbytes);
        auto* uv=src+base;
        for(uint32_t y=0;y<h/2;y++){
            auto* dst=static_cast<uint8_t*>(ps.planes[1].data)+static_cast<size_t>(y)*ps.planes[1].rowStride;
            const auto* line=uv+static_cast<size_t>(y)*w*cbytes;
            if(ps.planeCount==2)
                rowCopy(dst,ps.planes[1].pixelStride,line,4,w/2,4);
            else {
                auto* other=static_cast<uint8_t*>(ps.planes[2].data)+static_cast<size_t>(y)*ps.planes[2].rowStride;
                rowCopy(dst,ps.planes[1].pixelStride,line+(mode==1?cbytes:0),2*cbytes,w/2,cbytes);
                rowCopy(other,ps.planes[2].pixelStride,line+(mode==1?0:cbytes),2*cbytes,w/2,cbytes);
            }
        }
        m[6]=exactBytes;
    }
    m[4]=stamp()-t1;
    const auto t2=stamp();
    // Intentionally synchronous producer finish. Report its wait; do NOT claim an acquire FD was passed.
    const int unlocked=AHardwareBuffer_unlock(b,nullptr);
    m[5]=stamp()-t2;
    m[7]=unlocked;
    for(uint32_t i=0;i<ps.planeCount&&i<3;i++){m[8+i*2]=ps.planes[i].rowStride;m[9+i*2]=ps.planes[i].pixelStride;}
    m[14]=desc.format;
    m[15]=desc.stride;
    env->SetLongArrayRegion(out,0,n,m);
    return status?status:unlocked;
}

// Diagnostic-only: the same AHB is relocked for a second, read-only mapping after nativeImport
// has synchronously unlocked it. Compare every 16bit source sample, including the actual 10-bit low bits.
extern "C" JNIEXPORT jint JNICALL
Java_com_nikonlink_app_HardwareBufferWitness11A_nativeVerifyP010(JNIEnv* e,jclass,
        jobject direct,jobject object,jlong byteCount,jlongArray out) {
    constexpr int N=12;
    jlong data[N]{};
    if(!direct||!object||!out||e->GetArrayLength(out)<N)return -EINVAL;
    auto* src=static_cast<const uint8_t*>(e->GetDirectBufferAddress(direct));
    auto* b=AHardwareBuffer_fromHardwareBuffer(e,object);
    if(!src||!b||byteCount<=0||e->GetDirectBufferCapacity(direct)<byteCount)return -EINVAL;
    AHardwareBuffer_Desc d{};
    AHardwareBuffer_describe(b,&d);
    const uint32_t w=d.width,h=d.height;
    if(d.format!=p010||d.layers!=1||w<16||h<16||w>3840||h>2160||(w&1)||(h&1)||
       (d.usage&AHARDWAREBUFFER_USAGE_CPU_READ_MASK)!=AHARDWAREBUFFER_USAGE_CPU_READ_RARELY ||
       static_cast<uint64_t>(byteCount)!=static_cast<uint64_t>(w)*h*3)return -EINVAL;
    uint64_t id=0;
    if(AHardwareBuffer_getId(b,&id)!=0)return -ENOTSUP;
    data[8]=static_cast<jlong>(id);
    AHardwareBuffer_Planes p{};
    const auto begin=stamp();
    const int status=AHardwareBuffer_lockPlanes(b,AHARDWAREBUFFER_USAGE_CPU_READ_RARELY,-1,nullptr,&p);
    data[0]=status;
    int result=status;
    if(!status){
        bool usable=(p.planeCount==3||p.planeCount==2) && plane(p.planes[0],w,2);
        if(p.planeCount==2)usable=usable&&plane(p.planes[1],w/2,4);
        if(p.planeCount==3)usable=usable&&plane(p.planes[1],w/2,2)&&plane(p.planes[2],w/2,2);
        if(usable) {
            auto compare=[&](const uint8_t* actual,const uint8_t* expected){
                const uint16_t a=static_cast<uint16_t>(actual[0])|(static_cast<uint16_t>(actual[1])<<8);
                const uint16_t s=static_cast<uint16_t>(expected[0])|(static_cast<uint16_t>(expected[1])<<8);
                ++data[1]; if(a!=s)++data[2]; ++data[3+((a>>6)&3)];
                if(a&63)++data[7];
            };
            for(uint32_t y=0;y<h;y++) for(uint32_t x=0;x<w;x++) {
                compare(static_cast<const uint8_t*>(p.planes[0].data)+static_cast<size_t>(y)*p.planes[0].rowStride+x*p.planes[0].pixelStride,
                        src+2*(static_cast<size_t>(y)*w+x));
            }
            const auto* uv=src+static_cast<size_t>(w)*h*2;
            for(uint32_t y=0;y<h/2;y++)for(uint32_t x=0;x<w/2;x++){
                const uint8_t* u=static_cast<const uint8_t*>(p.planes[1].data)+static_cast<size_t>(y)*p.planes[1].rowStride+x*p.planes[1].pixelStride;
                const uint8_t* v=p.planeCount==2?u+2:
                    static_cast<const uint8_t*>(p.planes[2].data)+static_cast<size_t>(y)*p.planes[2].rowStride+x*p.planes[2].pixelStride;
                const auto* ref=uv+static_cast<size_t>(y)*w*2+x*4;
                compare(u,ref);compare(v,ref+2);
            }
            if(data[2]||data[7])result=-EILSEQ;
        }else result=-EINVAL;
        data[10]=AHardwareBuffer_unlock(b,nullptr);
        if(!result&&data[10])result=static_cast<int>(data[10]);
    }
    data[9]=stamp()-begin;
    data[11]=p.planeCount;
    e->SetLongArrayRegion(out,0,N,data);
    return result;
}
