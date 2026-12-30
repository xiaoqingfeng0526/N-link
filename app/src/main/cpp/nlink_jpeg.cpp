// Scanline encoder using OpenCV 5.1.0's existing libjpeg-turbo 3.1.2 archive.
#include <jni.h>
#include <cstdio>
#include <cstdint>
#include <cstring>
#include <cerrno>
#include <csetjmp>
#include <new>
#include <vector>
#include "opencv_jpeg/jpeglib.h"
#include "opencv_jpeg/jmorecfg.h"
#include "nlink_srgb_icc11.h"

namespace {
struct Error {
    jpeg_error_mgr manager{};
    std::jmp_buf jump;
    char message[JMSG_LENGTH_MAX]{};
};
extern "C" void report(j_common_ptr c) {
    auto *e=reinterpret_cast<Error *>(c->err);
    (*c->err->format_message)(c,e->message);
    std::longjmp(e->jump,1);
}
struct Writer {
    jpeg_compress_struct jpeg{};
    Error error{};
    FILE *file=nullptr;
    std::vector<jint> argb;
    std::vector<unsigned char> rgb;
    ~Writer() {
        if(jpeg.mem) jpeg_destroy_compress(&jpeg);
        if(file) std::fclose(file);
    }
};
void fail(JNIEnv *env, const char *msg) {
    if(!env->ExceptionCheck()) env->ThrowNew(env->FindClass("java/io/IOException"),msg);
}
Writer *writer(jlong handle) { return reinterpret_cast<Writer *>(static_cast<intptr_t>(handle)); }
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_nikonlink_app_camera_gallery_studio_finish_ScanlineJpeg_nativeOpen(JNIEnv *env,jobject,
    jstring path,jint w,jint h,jint quality,jboolean tagNormalizedSrgb) {
    // This encoder keeps a single RGB/ARGB row and baseline MCU buffers, not a whole raster.
    // Input safety, effect halos and raster readback are checked separately on Kotlin side.
    if(!path||w<1||w>JPEG_MAX_DIMENSION||h<1||h>JPEG_MAX_DIMENSION||
        static_cast<int64_t>(w)*h>128000000LL||quality<1||quality>100){
        fail(env,"invalid stream JPEG shape or quality"); return 0;
    }
    auto *s=new(std::nothrow) Writer();
    if(!s) { fail(env,"JPEG writer allocation failed"); return 0; }
    const char *name=env->GetStringUTFChars(path,nullptr);
    if(!name){ delete s; return 0; }
    s->file=std::fopen(name,"wb");
    env->ReleaseStringUTFChars(path,name);
    if(!s->file) { delete s; fail(env,"could not create JPEG stream"); return 0; }
    try{ s->argb.resize(w); s->rgb.resize(size_t(w)*3); }
    catch(...){ delete s; fail(env,"JPEG scanline allocation failed"); return 0; }
    s->jpeg.err=jpeg_std_error(&s->error.manager);
    s->error.manager.error_exit=report;
    if(setjmp(s->error.jump)){ fail(env,s->error.message); delete s; return 0; }
    jpeg_create_compress(&s->jpeg);
    jpeg_stdio_dest(&s->jpeg,s->file);
    s->jpeg.image_width=w; s->jpeg.image_height=h;
    s->jpeg.input_components=3; s->jpeg.in_color_space=JCS_RGB;
    jpeg_set_defaults(&s->jpeg);
    jpeg_set_quality(&s->jpeg,quality,TRUE);
    // No full-frame coefficient buffer; use the standard Huffman tables.
    s->jpeg.optimize_coding=FALSE;
    jpeg_start_compress(&s->jpeg,TRUE);
    // An explicit, normalized SDR source branch only. Never copy source ICC.
    // Writes an APP2 before scanlines; does not change quantization or sampling.
    static_assert(sizeof(kNLinkSrgbMarker11) <= 65533);
    if(tagNormalizedSrgb==JNI_TRUE)
        jpeg_write_marker(&s->jpeg, JPEG_APP0 + 2, kNLinkSrgbMarker11, sizeof(kNLinkSrgbMarker11));
    return static_cast<jlong>(reinterpret_cast<intptr_t>(s));
}
extern "C" JNIEXPORT void JNICALL
Java_com_nikonlink_app_camera_gallery_studio_finish_ScanlineJpeg_nativeWrite(JNIEnv *env,jobject,
    jlong handle,jintArray band,jint rows) {
    auto *s=writer(handle);
    if(!s||!band||rows<1||rows>256||int64_t(s->jpeg.next_scanline)+rows>s->jpeg.image_height||
       int64_t(s->jpeg.image_width)*rows!=env->GetArrayLength(band)){
        fail(env,"invalid JPEG scanline batch"); return;
    }
    if(setjmp(s->error.jump)){ fail(env,s->error.message); return; }
    int w=s->jpeg.image_width;
    JSAMPROW r=s->rgb.data();
    for(int y=0;y<rows;y++){
        env->GetIntArrayRegion(band,y*w,w,s->argb.data());
        if(env->ExceptionCheck()) return;
        for(int x=0;x<w;x++){
            uint32_t c=static_cast<uint32_t>(s->argb[x]);
            s->rgb[x*3]=static_cast<unsigned char>(c>>16);
            s->rgb[x*3+1]=static_cast<unsigned char>(c>>8);
            s->rgb[x*3+2]=static_cast<unsigned char>(c);
        }
        if(jpeg_write_scanlines(&s->jpeg,&r,1)!=1){ fail(env,"JPEG scanline was not consumed"); return; }
    }
}
extern "C" JNIEXPORT void JNICALL
Java_com_nikonlink_app_camera_gallery_studio_finish_ScanlineJpeg_nativeFinish(JNIEnv *env,jobject,jlong handle) {
    auto *s=writer(handle);
    if(!s||s->jpeg.next_scanline!=s->jpeg.image_height) { fail(env,"JPEG stream incomplete"); return; }
    if(setjmp(s->error.jump)){ fail(env,s->error.message); return; }
    jpeg_finish_compress(&s->jpeg);
    auto *f=s->file; s->file=nullptr;
    if(std::fclose(f)!=0) fail(env,"could not flush JPEG");
}
extern "C" JNIEXPORT void JNICALL
Java_com_nikonlink_app_camera_gallery_studio_finish_ScanlineJpeg_nativeClose(JNIEnv *,jobject,jlong handle) {
    delete writer(handle);
}
