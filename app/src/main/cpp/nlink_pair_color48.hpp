// Isolated opt-in harness. No cross-call JNI references, bitmaps or mapped pointers.
#pragma once
#include "nlink_export_resident.hpp"

namespace nlink_pair48 {
using namespace nlink_gauss;
struct Session {
    const jlong id;
    const GLint stride,depth;
    nlink_resident::Resident gpu;
    nlink_color::Color color;
    nlink_color::Color::ReadTiming53 timing;
    int fed=0,submitted=0,pending=0;
    GLsizeiptr bytes[2]{};
    // Owner thread only. At most one complete group can be in flight.
    GLsync earlyFence73=nullptr;
    long long kickNs73=0, gapNs73=0;
    int kicks73=0, ready73=0;
    Ns::time_point kicked73{};
    ~Session(){ if(earlyFence73)glDeleteSync(earlyFence73); }
    bool dead=false;
    Session(Engine* e,jlong ticket,int w,int h,int n,int cap,float clarity,float sharp,int pitch,int count)
        :id(ticket),stride(pitch),depth(count),gpu(e,w,h,n,cap,clarity,sharp,false),color(e){}
};
// The managed scope retires this on the owning thread before it releases the EGL context.
// An opaque epoch rather than a pointer crosses JNI. A late close cannot delete another ticket.
static thread_local Session* active=nullptr;
static Session& current(jlong id) {
    check(active && active->id==id && !active->dead,"stale pair48 session");
    active->color.context();
    return *active;
}
static void failed(jlong id,const char* msg){
    if(active&&active->id==id)active->dead=true;
    __android_log_print(ANDROID_LOG_WARN,"NLinkPair48","aborted: %s",msg);
}
struct Mapping {
    bool mapped=false;
    long long& unmapNs;
    explicit Mapping(long long& cost):unmapNs(cost){}
    ~Mapping(){if(mapped)finish();}
    bool finish(){
        mapped=false;
        const auto t=Ns::now();
        const bool ok=glUnmapBuffer(GL_SHADER_STORAGE_BUFFER)==GL_TRUE;
        unmapNs+=span(t);
        return ok;
    }
};
static bool read(Session& s,JNIEnv *env,jintArray first,jintArray second) {
    auto &c=s.color;
    check(s.pending>=1&&s.pending<=s.depth&&first&&
        env->GetArrayLength(first)==s.bytes[0]/4,"pair48 first array shape");
    check(s.pending==1?!second:(second&&!env->IsSameObject(first,second)&&
        env->GetArrayLength(second)==s.bytes[1]/4),"pair48 second array shape");
    if(s.depth==1){
        c.finishDispatch<true>(s.gpu.width,int(s.bytes[0]/(4*s.gpu.width)),true,[&](const void* p,GLsizeiptr size){
            const auto beginCopy53=Ns::now();
            env->SetIntArrayRegion(first,0,jsize(size/4),static_cast<const jint*>(p));
            s.timing.copyNs+=span(beginCopy53);
        },&s.timing);
        check(!env->ExceptionCheck(),"single copy");
    }else{
        const auto end=(s.pending-1)*s.stride+s.bytes[s.pending-1];
        const bool early=s.earlyFence73!=nullptr;
        auto f=s.earlyFence73;
        if(early){
            s.earlyFence73=nullptr;
            s.gapNs73+=span(s.kicked73);
        }else{
            const auto signalStart53=Ns::now();
            f=glFenceSync(GL_SYNC_GPU_COMMANDS_COMPLETE,0);
            s.timing.signalNs+=span(signalStart53);
        }
        check(f!=nullptr,"pair48 fence");
        auto begin=Ns::now();
        const auto waitStart53=Ns::now();
        auto rc=glClientWaitSync(f,early?0:GL_SYNC_FLUSH_COMMANDS_BIT,2000000000ULL);
        if(early&&rc==GL_ALREADY_SIGNALED)++s.ready73;
        s.timing.waitNs+=span(waitStart53);
        const auto deleteStart53=Ns::now();
        glDeleteSync(f);
        s.timing.deleteNs+=span(deleteStart53);
        c.stat[3]+=span(begin);
        check(rc==GL_ALREADY_SIGNALED||rc==GL_CONDITION_SATISFIED,"pair48 timeout");
        auto start=Ns::now();
        glBindBuffer(GL_SHADER_STORAGE_BUFFER,c.bufs[1]);
        const auto mapStart53=Ns::now();
        auto data=static_cast<const uint8_t*>(glMapBufferRange(GL_SHADER_STORAGE_BUFFER,0,end,GL_MAP_READ_BIT));
        s.timing.mapNs+=span(mapStart53);
        check(data!=nullptr,"pair48 map");
        Mapping guard(s.timing.unmapNs);
        guard.mapped=true;
        auto copy=Ns::now();
        for(int t=0;t<s.pending;t++){
            auto pixels=reinterpret_cast<const jint*>(data+s.stride*t);
            const auto beginCopy53=Ns::now();
            env->SetIntArrayRegion(t?second:first,0,jsize(s.bytes[t]/4),pixels);
            s.timing.copyNs+=span(beginCopy53);
            check(!env->ExceptionCheck(),"pair48 copy");
        }
        c.stat[11]+=span(copy);
        check(guard.finish(),"pair48 unmap");
        gl_check("pair48 readback");
        c.stat[4]+=span(start);c.stat[6]+=s.pending;
        c.stat[8]+=(s.bytes[0]+s.bytes[1])/4;c.stat[10]+=s.bytes[0]+s.bytes[1];
    }
    s.bytes[0]=s.bytes[1]=0;
    s.pending=0;
    return true;
}
static jlong caps(Engine* e) {
    check(e&&!e->disabled&&e->owner==std::this_thread::get_id()&&e->c!=EGL_NO_CONTEXT&&
          eglGetCurrentContext()==e->c,"pair48 EGL context");
    GLint alignment=0;
    glGetIntegerv(GL_SHADER_STORAGE_BUFFER_OFFSET_ALIGNMENT,&alignment);
    gl_check("pair48 alignment");
    check(alignment>0&&e->limit>0,"pair48 storage limits");
    // GL SSBO alignment can be 1. Use a multiple of both device alignment and jint.
    check(alignment<=16777216,"pair48 unsupported alignment");
    while(alignment%4)alignment*=2;
    return (jlong(alignment)<<32)|uint32_t(e->limit);
}
}
extern "C" JNIEXPORT jlong JNICALL
Java_com_nikonlink_app_camera_gallery_studio_finish_PairColor48_nativeCaps(
    JNIEnv*,jobject,jlong owner){
    try{return nlink_pair48::caps(reinterpret_cast<nlink_gauss::Engine*>(owner));}
    catch(const std::exception&){return 0;}
}
static jint pairOpen63(
    JNIEnv* env,jlong owner,jlong id,jint w,jint h,jint rows,jint ring,jfloat clarity,jfloat sharp,
    jfloatArray post,jint pitch,jint depth,bool blocked,bool tile65=false,bool thin75=false,bool column79=false){
    using namespace nlink_pair48;
    if(active||id<=0||!post||w<=0||w>65536||h<=0||h>65536||rows<=0||rows>h||
       ring<rows||ring>h||pitch<=0||pitch>8*1024*1024||(depth!=1&&depth!=2))return 0;
    try{
        auto e=reinterpret_cast<nlink_gauss::Engine*>(owner);
        auto align=caps(e)>>32;
        const auto bytes=jlong(w)*rows*4;
        check(pitch==((bytes+align-1)/align)*align&&pitch*2<=e->limit,"pair48 stride");
        auto p=std::make_unique<Session>(e,id,w,h,rows,ring,clarity,sharp,pitch,depth);
        const int halo=p->gpu.rc+p->gpu.rs;
        check(ring>=std::min(h,rows+2*halo),"pair48 halo capacity");
        if(blocked){
            check(depth==2,"pair63 depth");
            p->gpu.group22=38; // four adjacent H/V results, old SH/SV and timer policy
        }
        if(tile65){
            check(depth==2 && p->gpu.rs==4,"pair65 mode");
            p->gpu.tile65=true;
            p->gpu.thin75=thin75;
            p->gpu.column79=column79;
        }
        p->gpu.init();
        p->color.init(env,nullptr,post);
        if(depth==2)p->color.reserve(1,2*pitch);
        gl_check("pair48 init");
        active=p.release();
        return halo;
    }catch(const std::exception& e){failed(id,e.what());return 0;}
}
extern "C" JNIEXPORT jint JNICALL
Java_com_nikonlink_app_camera_gallery_studio_finish_PairColor48_nativeOpen(
    JNIEnv* env,jobject,jlong owner,jlong id,jint w,jint h,jint rows,jint ring,jfloat clarity,jfloat sharp,
    jfloatArray post,jint pitch,jint depth){
    return pairOpen63(env,owner,id,w,h,rows,ring,clarity,sharp,post,pitch,depth,false);
}
extern "C" JNIEXPORT jint JNICALL
Java_com_nikonlink_app_camera_gallery_studio_finish_PairColor48_nativeOpenVec63(
    JNIEnv* env,jobject,jlong owner,jlong id,jint w,jint h,jint rows,jint ring,jfloat clarity,jfloat sharp,
    jfloatArray post,jint pitch,jint depth){
    return pairOpen63(env,owner,id,w,h,rows,ring,clarity,sharp,post,pitch,depth,true);
}
extern "C" JNIEXPORT jint JNICALL
Java_com_nikonlink_app_camera_gallery_studio_finish_PairColor48_nativeOpenSharp65(
    JNIEnv* env,jobject,jlong owner,jlong id,jint w,jint h,jint rows,jint ring,jfloat clarity,jfloat sharp,
    jfloatArray post,jint pitch,jint depth,jboolean vec){
    return pairOpen63(env,owner,id,w,h,rows,ring,clarity,sharp,post,pitch,depth,vec==JNI_TRUE,true);
}
extern "C" JNIEXPORT jint JNICALL
Java_com_nikonlink_app_camera_gallery_studio_finish_PairColor48_nativeOpenThin75(
    JNIEnv* env,jobject,jlong owner,jlong id,jint w,jint h,jint rows,jint ring,jfloat clarity,jfloat sharp,
    jfloatArray post,jint pitch,jint depth,jboolean vec){
    return pairOpen63(env,owner,id,w,h,rows,ring,clarity,sharp,post,pitch,depth,vec==JNI_TRUE,true,true);
}
extern "C" JNIEXPORT jint JNICALL
Java_com_nikonlink_app_camera_gallery_studio_finish_PairColor48_nativeOpenColumn79(
    JNIEnv* env,jobject,jlong owner,jlong id,jint w,jint h,jint rows,jint ring,jfloat clarity,jfloat sharp,
    jfloatArray post,jint pitch,jint depth,jboolean vec){
    return pairOpen63(env,owner,id,w,h,rows,ring,clarity,sharp,post,pitch,depth,vec==JNI_TRUE,true,true,true);
}
extern "C" JNIEXPORT jint JNICALL
Java_com_nikonlink_app_camera_gallery_studio_finish_PairColor48_nativeFeed(
    JNIEnv* env,jobject,jlong id,jint top,jobject image){
    using namespace nlink_pair48;
    try{
        auto &s=current(id);
        nlink_color::LockedBitmap bmp(env,image);
        check(top==s.fed&&bmp.info.height<=unsigned(s.gpu.limitRows)&&
              bmp.info.height<=unsigned(s.gpu.height-top),"pair48 input order");
        s.gpu.feed(bmp,top);
        s.fed+=bmp.info.height;
        return jint(bmp.info.height);
    }catch(const std::exception& e){failed(id,e.what());return 0;}
}
extern "C" JNIEXPORT jboolean JNICALL
Java_com_nikonlink_app_camera_gallery_studio_finish_PairColor48_nativeSubmit(
    JNIEnv*,jobject,jlong id,jint y,jint rows,jint offset){
    using namespace nlink_pair48;
    try{
        auto &s=current(id);
        check(s.pending<s.depth&&y==s.submitted&&rows>0&&rows<=s.gpu.limitRows&&
              rows<=s.gpu.height-y&&offset==s.pending*s.stride,"pair48 submit order");
        auto src=s.gpu.render(y,rows);
        s.color.enqueue(src,s.gpu.width,rows,nullptr,true,y,false,0,s.depth==1?-1:offset);
        s.bytes[s.pending++]=GLsizeiptr(s.gpu.width)*rows*4;
        s.submitted+=rows;
        return JNI_TRUE;
    }catch(const std::exception& e){failed(id,e.what());return JNI_FALSE;}
}
extern "C" JNIEXPORT jboolean JNICALL
Java_com_nikonlink_app_camera_gallery_studio_finish_PairColor48_nativeKick73(
    JNIEnv*,jobject,jlong id){
    using namespace nlink_pair48;
    try{
        auto &s=current(id);
        check(s.depth==2 && !s.earlyFence73 && s.pending>0 &&
            (s.pending==s.depth || s.submitted==s.gpu.height),"incomplete pair73");
        const auto begin=Ns::now();
        s.earlyFence73=glFenceSync(GL_SYNC_GPU_COMMANDS_COMPLETE,0);
        check(s.earlyFence73!=nullptr,"pair73 signal");
        glFlush();
        gl_check("pair73 flush");
        ++s.kicks73;
        s.kickNs73+=span(begin);
        s.kicked73=Ns::now();
        return JNI_TRUE;
    }catch(const std::exception& e){failed(id,e.what());return JNI_FALSE;}
}
extern "C" JNIEXPORT jboolean JNICALL
Java_com_nikonlink_app_camera_gallery_studio_finish_PairColor48_nativeRead(
    JNIEnv* env,jobject,jlong id,jintArray first,jintArray second){
    using namespace nlink_pair48;
    const auto begin53=Ns::now();
    auto timing=(active&&active->id==id)?&active->timing:nullptr;
    if(timing)++timing->calls;
    jboolean ok=JNI_FALSE;
    try{ok=read(current(id),env,first,second)?JNI_TRUE:JNI_FALSE;}
    catch(const std::exception& e){failed(id,e.what());}
    if(timing){
        timing->nativeNs+=span(begin53);
        timing->done+=ok==JNI_TRUE;
    }
    return ok;
}
extern "C" JNIEXPORT jboolean JNICALL
Java_com_nikonlink_app_camera_gallery_studio_finish_PairColor48_nativeRetire(
    JNIEnv*,jobject,jlong id){
    using namespace nlink_pair48;
    if(!active||active->id!=id)return JNI_FALSE;
    auto doomed=active;
    active=nullptr;
    // Pair-only aggregate at retirement. No surface, additional GL query, per-strip
    // callbacks or extra JNI arguments. Keep historical inclusive statistics separate.
    const auto& t=doomed->timing;
    const auto& a=doomed->color.stat;
    __android_log_print(ANDROID_LOG_INFO,"NLinkRaw12Default",
        "PAIR53 epoch=%lld depth=%d calls=%lld done=%lld dead=%d pending=%d nativeNs=%lld"
        " signalNs=%lld waitNs=%lld deleteNs=%lld mapNs=%lld copyNs=%lld unmapNs=%lld"
        " stat3Ns=%lld stat4Ns=%lld stat11Ns=%lld post=%lld pixels=%lld bytes=%lld",
        static_cast<long long>(id),int(doomed->depth),t.calls,t.done,int(doomed->dead),doomed->pending,
        t.nativeNs,t.signalNs,t.waitNs,t.deleteNs,t.mapNs,t.copyNs,t.unmapNs,
        static_cast<long long>(a[3]),static_cast<long long>(a[4]),static_cast<long long>(a[11]),
        static_cast<long long>(a[6]),static_cast<long long>(a[8]),static_cast<long long>(a[10]));
    // RAII destroys both exclusive graphs. No slot is recycled on abort.
    if(doomed->gpu.group22==38){
        __android_log_print(ANDROID_LOG_INFO,"NLinkRaw12Default",
            "PAIR63 epoch=%lld group=38 hPixels=%lld vPixels=%lld dead=%d",
            static_cast<long long>(id),static_cast<long long>(doomed->gpu.stats[9]),
            static_cast<long long>(doomed->gpu.stats[10]),int(doomed->dead));
    }
    if(doomed->gpu.column79){
        __android_log_print(ANDROID_LOG_INFO,"NLinkRaw12Default",
            "PAIR79 epoch=%lld x=2 y=64 bands=%lld pixels=%lld dead=%d",
            static_cast<long long>(id),static_cast<long long>(doomed->gpu.stats[7]),
            static_cast<long long>(doomed->gpu.stats[10]),int(doomed->dead));
    }
    if(doomed->gpu.tile65){
        __android_log_print(ANDROID_LOG_INFO,"NLinkRaw12Default",
            "PAIR65 epoch=%lld group=%d rs=%d bands=%lld pixels=%lld dead=%d",
            static_cast<long long>(id),doomed->gpu.group22,doomed->gpu.rs,static_cast<long long>(doomed->gpu.stats[7]),
            static_cast<long long>(doomed->gpu.stats[10]),int(doomed->dead));
    }
    if(doomed->kicks73){
        __android_log_print(ANDROID_LOG_INFO,"NLinkRaw12Default",
            "PAIR73 epoch=%lld kicks=%d ready=%d kickNs=%lld gapNs=%lld outstanding=%d",
            static_cast<long long>(id),doomed->kicks73,doomed->ready73,doomed->kickNs73,
            doomed->gapNs73,doomed->earlyFence73!=nullptr);
    }
    delete doomed;
    return JNI_TRUE;
}
