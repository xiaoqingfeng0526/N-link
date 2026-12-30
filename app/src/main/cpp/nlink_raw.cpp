// The Nikon sensor decode uses LibRaw 0.22.3 (unmodified; CDDL 1.0, separate notices/source).
// This wrapper is part of N-Link. It does not use the embedded image as a development input.
#include <jni.h>
#include <libraw/libraw.h>
#include <cmath>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <array>
#include <chrono>
#include <exception>
#include <memory>
#include <strings.h>

namespace {
void fail(JNIEnv *env, const char *stage, const char *detail) {
    if (env->ExceptionCheck()) return;
    char buf[200];
    snprintf(buf, sizeof(buf), "LibRaw %s: %s", stage, detail);
    if (auto c = env->FindClass("java/lang/IllegalStateException")) env->ThrowNew(c, buf);
}
bool passed(JNIEnv *env, const char *stage, const int code) {
    if (code == LIBRAW_SUCCESS) return true;
    fail(env, stage, libraw_strerror(code));
    return false;
}
using Clock=std::chrono::steady_clock;
double elapsed(Clock::time_point t){
    return double(std::chrono::duration_cast<std::chrono::nanoseconds>(Clock::now()-t).count());
}
struct Stop {
    JNIEnv *env;
    jobject signal;
    jmethodID method;
    std::array<Clock::time_point,3> phaseBegin{};
    std::array<double,3> phaseSpan{};
};
int progress(void *ctx, enum LibRaw_progress phase, int pass, int) {
    auto &p = *static_cast<Stop *>(ctx);
    const auto i=phase==LIBRAW_PROGRESS_SCALE_COLORS?0:
            phase==LIBRAW_PROGRESS_INTERPOLATE?1:phase==LIBRAW_PROGRESS_CONVERT_RGB?2:-1;
    if(i>=0){
        if(pass==0)p.phaseBegin[i]=Clock::now();
        else if(p.phaseBegin[i]!=Clock::time_point{})p.phaseSpan[i]=elapsed(p.phaseBegin[i]);
    }
    const bool stop = p.env->CallBooleanMethod(p.signal, p.method);
    return stop || p.env->ExceptionCheck() ? 1 : 0;
}
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_nikonlink_app_camera_gallery_studio_finish_RawNative_version(JNIEnv *env, jobject) {
    return env->NewStringUTF(LibRaw::version());
}

extern "C" JNIEXPORT jdoubleArray JNICALL
Java_com_nikonlink_app_camera_gallery_studio_finish_RawNative_extract(
        JNIEnv *env, jobject, jint descriptor, jstring output, jboolean half,
        jlong allowance, jobject signal) {
    try {
        if (descriptor < 0) { fail(env, "open", "invalid input descriptor"); return nullptr; }
        char source[80];
        snprintf(source, sizeof(source), "/proc/self/fd/%d", descriptor);
        auto raw = std::make_unique<LibRaw>();
        auto &d = raw->imgdata;
        Stop p{env, signal, nullptr};
        if (signal) {
            jclass type = env->GetObjectClass(signal);
            p.method = env->GetMethodID(type, "stopped", "()Z");
            env->DeleteLocalRef(type);
            if (!p.method || env->ExceptionCheck()) return nullptr;
            raw->set_progress_handler(progress, &p);
        }
        auto tick=Clock::now();
        if (!passed(env, "open", raw->open_file(source))) return nullptr;
        const auto openNs=elapsed(tick);
        if (strcasecmp(d.idata.make, "Nikon") != 0 || d.idata.filters == 0 || d.idata.colors != 3) {
            fail(env, "validate", "not a Nikon Bayer NEF"); return nullptr;
        }
        const int width = d.sizes.width, height = d.sizes.height;
        const int sensor_width = d.sizes.raw_width, sensor_height = d.sizes.raw_height;
        const int flip = d.sizes.flip;
        if (width < 22 || height < 22 || width > 12000 || height > 12000 ||
            sensor_width < width || sensor_height < height || sensor_width > 14000 || sensor_height > 14000 ||
            (flip != 0 && flip != 3 && flip != 5 && flip != 6)) {
            fail(env, "validate", "invalid sensor dimensions or orientation"); return nullptr;
        }
        const int64_t peak = int64_t(sensor_width) * sensor_height * 2 +
            int64_t(width) * height * (half ? 3 : 9) + (50LL << 20);
        constexpr double srgb[3][3] = {{.412453,.357580,.180423}, {.212671,.715160,.072169}, {.019334,.119193,.950227}};
        bool hasMatrix = true;
        for (int a = 0; a < 3; ++a) {
            double sum = 0;
            for (int k = 0; k < 3; ++k)
                for (int b = 0; b < 3; ++b) sum += d.color.cam_xyz[a][b] * srgb[b][k];
            if (!std::isfinite(sum) || fabs(sum) < 1e-9) hasMatrix = false;
        }
        // Capture pre-postprocess sensor and colour facts. The PPM writer applies flip once.
        double values[] = {
            double(flip == 5 || flip == 6 ? height : width),
            double(flip == 5 || flip == 6 ? width : height), double(flip),
            double(sensor_width), double(sensor_height), double(d.color.raw_bps), double(peak), hasMatrix ? 1.0 : 0.0,
            d.color.cam_mul[0], d.color.cam_mul[1], d.color.cam_mul[2], d.color.cam_mul[3],
            d.color.cam_xyz[0][0], d.color.cam_xyz[0][1], d.color.cam_xyz[0][2],
            d.color.cam_xyz[1][0], d.color.cam_xyz[1][1], d.color.cam_xyz[1][2],
            d.color.cam_xyz[2][0], d.color.cam_xyz[2][1], d.color.cam_xyz[2][2],
            openNs,0,0,0,0,0,0,
        };
        if (output) {
            if (peak > allowance) { fail(env, "budget", "sensor development exceeds checked native budget"); return nullptr; }
            d.rawparams.max_raw_memory_mb = static_cast<unsigned>(allowance >> 20);
            d.params.half_size = half;
            d.params.user_flip = -1;
            d.params.output_tiff = 0;
            d.params.output_bps = 16;
            d.params.output_color = hasMatrix ? 0 : 1;
            d.params.no_auto_bright = 1;
            d.params.use_camera_wb = 1;
            d.params.use_auto_wb = 0;
            d.params.gamm[0] = d.params.gamm[1] = 1.;
            d.params.highlight = 2; // rawpy.HighlightMode.Blend
            tick=Clock::now();
            if (!passed(env, "unpack", raw->unpack())) return nullptr;
            values[22]=elapsed(tick);tick=Clock::now();
            if (!passed(env, "demosaic", raw->dcraw_process())) return nullptr;
            values[23]=elapsed(tick);
            const char *dest = env->GetStringUTFChars(output, nullptr);
            if (!dest) return nullptr;
            tick=Clock::now();
            const int code = raw->dcraw_ppm_tiff_writer(dest); // streams rows; no second whole RGB16 raster.
            values[24]=elapsed(tick);
            for(int i=0;i<3;i++)values[25+i]=p.phaseSpan[i];
            env->ReleaseStringUTFChars(output, dest);
            if (!passed(env, "RGB16 spool", code)) return nullptr;
        }
        jdoubleArray out = env->NewDoubleArray(sizeof(values)/sizeof(values[0]));
        if (out) env->SetDoubleArrayRegion(out, 0, sizeof(values)/sizeof(values[0]), values);
        return out;
    } catch (const std::exception &e) {
        fail(env, "error", e.what());
        return nullptr;
    } catch (...) {
        fail(env, "error", "unexpected native error");
        return nullptr;
    }
}