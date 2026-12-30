// Neighborhood stages ported from LUMEN RAW engine.py at ebe7a8a (MIT, in-app notice).
// Uses OpenCV 5.1.0 (Apache-2.0) CPU operations, not substitute filters.
#include <jni.h>
#include <opencv2/core.hpp>
#include <opencv2/imgproc.hpp>
#include <opencv2/photo.hpp>
#include <opencv2/geometry/2d.hpp>
#include <algorithm>
#include <array>
#include <cmath>
#include <numeric>
#include <stdexcept>
#include <vector>
#include "nlink_export_gaussian.hpp"
#include "nlink_export_color.hpp"
#include "nlink_export_resident.hpp"
#include "nlink_raw_bands.hpp"

namespace {
void fail(JNIEnv *env,const char *msg) {
    if (!env->ExceptionCheck()) env->ThrowNew(env->FindClass("java/lang/IllegalStateException"),msg);
}
void frame(int w,int h) {
    if(w<1||h<1||w>12000||h>12000||int64_t(w)*h>65000000) throw std::runtime_error("invalid image shape");
}
cv::Mat from_argb(JNIEnv *env,jintArray values,int w,int h,std::vector<jint> &codes) {
    frame(w,h);
    if (int64_t(w)*h>2500000||!values||env->GetArrayLength(values)!=w*h) throw std::runtime_error("invalid tile size");
    codes.resize(size_t(w)*h);
    env->GetIntArrayRegion(values,0,w*h,codes.data());
    if (env->ExceptionCheck()) throw std::runtime_error("could not read tile pixels");
    cv::Mat rgb(h,w,CV_32FC3);
    constexpr float f=1.f/255;
    auto rgbp=rgb.ptr<cv::Vec3f>();
    for(size_t i=0;i<codes.size();++i) {
        auto p=uint32_t(codes[i]);
        rgbp[i]=cv::Vec3f(float((p>>16)&255)*f,float((p>>8)&255)*f,float(p&255)*f);
    }
    return rgb;
}
void clamp_rgb(cv::Mat &rgb) { cv::max(rgb,0,rgb); cv::min(rgb,1,rgb); }
cv::Mat min_channels(const cv::Mat &src,cv::Vec3f air=cv::Vec3f(1,1,1)) {
    cv::Mat d(src.rows,src.cols,CV_32FC1);
    for (int y=0;y<src.rows;y++) {
        auto s=src.ptr<cv::Vec3f>(y); auto p=d.ptr<float>(y);
        for(int x=0;x<src.cols;x++) p[x]=std::min({s[x][0]/air[0],s[x][1]/air[1],s[x][2]/air[2]});
    }
    return d;
}
float sample(const float *map,int w,int h,double x,double y) {
    x=std::clamp(x,0.,double(w-1)); y=std::clamp(y,0.,double(h-1));
    const int j=int(x); const int i=int(y);
    const int x2=std::min(j+1,w-1), y2=std::min(i+1,h-1);
    const float u=float(x-j), v=float(y-i);
    return (1-v)*((1-u)*map[i*w+j]+u*map[i*w+x2]) + v*((1-u)*map[y2*w+j]+u*map[y2*w+x2]);
}
void lab_denoise(cv::Mat &rgb,float luma,float color) {
    cv::Mat lab;
    cv::cvtColor(rgb,lab,cv::COLOR_RGB2Lab);
    std::vector<cv::Mat> ch;
    cv::split(lab,ch);
    cv::Mat smooth;
    if(luma>0) {
        cv::bilateralFilter(ch[0],smooth,7,std::max(1.f,luma/4),3);
        cv::addWeighted(ch[0],1-luma/100,smooth,luma/100,0,ch[0]);
    }
    if(color>0) for(int i=1;i<=2;++i) {
        cv::bilateralFilter(ch[i],smooth,9,std::max(1.f,color/3),4);
        cv::addWeighted(ch[i],1-color/100,smooth,color/100,0,ch[i]);
    }
    cv::merge(ch,lab);
    cv::cvtColor(lab,rgb,cv::COLOR_Lab2RGB);
    clamp_rgb(rgb);
}
}

extern "C" JNIEXPORT jfloatArray JNICALL
Java_com_nikonlink_app_camera_gallery_studio_finish_SpatialNative_atmosphere(
    JNIEnv *env,jobject,jintArray pixels,jint w,jint h,jfloat amount) {
    try {
        if(w>900||h>900||!(amount>0&&amount<=100)) throw std::runtime_error("invalid atmospheric sample");
        std::vector<jint> codes;
        const cv::Mat src=from_argb(env,pixels,w,h,codes);
        cv::Mat kernel(15,15,CV_8U,cv::Scalar(1)), dark;
        cv::erode(min_channels(src),dark,kernel);
        auto v=dark.ptr<float>();
        const int count=w*h, top=std::max(1,count/500);
        std::vector<int> rank(count);
        std::iota(rank.begin(),rank.end(),0);
        std::nth_element(rank.begin(),rank.end()-top,rank.end(),
            [v](int a,int b) {return v[a]==v[b] ? a<b : v[a]<v[b];});
        cv::Vec3f air(.35f,.35f,.35f);
        auto rgb=src.ptr<cv::Vec3f>();
        for(auto p=rank.end()-top;p!=rank.end();++p)
            for(int c=0;c<3;++c) air[c]=std::max(air[c],rgb[*p][c]);
        cv::Mat t;
        cv::erode(min_channels(src,air),t,kernel);
        t=1-std::min(.9f,amount/110)*t;
        cv::GaussianBlur(t,t,cv::Size(0,0),7);
        std::vector<float> result(size_t(count)+5);
        result[0]=float(w); result[1]=float(h);
        for(int c=0;c<3;++c) result[2+c]=air[c];
        std::copy_n(t.ptr<float>(),count,result.data()+5);
        auto out=env->NewFloatArray(result.size());
        if(out) env->SetFloatArrayRegion(out,0,result.size(),result.data());
        return out;
    } catch(const std::exception &e) { fail(env,e.what()); return nullptr; }
}

static jintArray neighborhood(
    JNIEnv *env,jintArray pixels,jint w,jint h,
    jint fullw,jint fullh,jint gx,jint gy,jint x0,jint y0,jint ow,jint oh,
    jfloat denoise,jfloat colorNoise,jfloat dehaze,jfloat clarity,jfloat texture,jfloat sharpness,
    jfloat detailScale,jfloatArray atmosphere,nlink_gauss::Engine* gpu,jlongArray profiling=nullptr) {
    try {
        frame(fullw,fullh);
        if(gx<0||gy<0||gx+w>fullw||gy+h>fullh||x0<0||y0<0||ow<1||oh<1||x0+ow>w||y0+oh>h)
            throw std::runtime_error("invalid tile boundaries");
        std::array<jlong,8> parts{};
        auto timer=[&]{return profiling?nlink_gauss::Ns::now():nlink_gauss::Ns::time_point{};};
        auto record=[&](int i,nlink_gauss::Ns::time_point t){if(profiling)parts[i]+=nlink_gauss::span(t);};
        const auto input=timer();
        std::vector<jint> codes;
        auto rgb=from_argb(env,pixels,w,h,codes);
        record(0,input);
        const auto denoise_start=timer();
        if(denoise>0||colorNoise>0) lab_denoise(rgb,denoise,colorNoise);
        record(1,denoise_start);
        const auto haze_start=timer();
        if(dehaze>0) {
            if(!atmosphere) throw std::runtime_error("no whole-frame haze sample");
            const int n=env->GetArrayLength(atmosphere);
            if(n<=5||n>810005) throw std::runtime_error("invalid haze field");
            std::vector<float> ctx(n);
            env->GetFloatArrayRegion(atmosphere,0,n,ctx.data());
            const int sw=int(ctx[0]),sh=int(ctx[1]);
            if(sw<1||sh<1||sw>900||sh>900||sw*sh+5!=n) throw std::runtime_error("invalid haze field dimensions");
            const cv::Vec3f air(ctx[2],ctx[3],ctx[4]);
            for(int y=0;y<h;++y) {
                auto p=rgb.ptr<cv::Vec3f>(y);
                for(int x=0;x<w;++x) {
                    const float t=std::max(.22f,sample(ctx.data()+5,sw,sh,
                        (gx+x+.5)*sw/fullw-.5,(gy+y+.5)*sh/fullh-.5));
                    p[x]=(p[x]-air)/t+air;
                }
            }
            clamp_rgb(rgb);
        } else if (dehaze<0) rgb=rgb*(1+dehaze/220)-cv::Scalar::all(dehaze/220);

        record(2,haze_start);
        const double shortest=std::min(fullw,fullh);
        auto addGray=[&rgb](const cv::Mat &delta,float gain) {
            for(int y=0;y<rgb.rows;++y) {
                auto p=rgb.ptr<cv::Vec3f>(y); auto g=delta.ptr<float>(y);
                for(int x=0;x<rgb.cols;++x) p[x]+=cv::Vec3f::all(g[x]*gain);
            }
            clamp_rgb(rgb);
        };
        if(clarity!=0) {
            const auto clarity_start=timer();
            cv::Mat l,blur;
            cv::cvtColor(rgb,l,cv::COLOR_RGB2GRAY);
            const double sigma=std::max(1.,shortest/90);
            bool used_gpu=false;
            if(gpu&&!gpu->disabled) {
                try {
                    // Remaining neighborhood support (texture's largest Gaussian and sharpness).
                    const int pad=(texture!=0 ? cvRound(8*3.5*std::max(.65,shortest/800)+1)/2+2 : 0)
                        +(sharpness>0 ? cvRound(8*std::max(.45f,detailScale)+1)/2+2 : 0);
                    const cv::Rect core=cv::Rect(x0-pad,y0-pad,ow+2*pad,oh+2*pad)&cv::Rect(0,0,w,h);
                    blur=gpu->blur(l,core,sigma);
                    cv::Mat delta=l(core)-blur;
                    const float gain=clarity/65;
                    for(int j=0;j<core.height;j++){
                        auto p=rgb.ptr<cv::Vec3f>(j+core.y)+core.x;
                        auto g=delta.ptr<float>(j);
                        for(int i=0;i<core.width;i++)p[i]+=cv::Vec3f::all(g[i]*gain);
                    }
                    clamp_rgb(rgb);
                    used_gpu=true;
                }catch(const std::exception&){gpu->disabled=true;gpu->metrics[7]++;}
            }
            if(!used_gpu){
                const auto start=gpu?nlink_gauss::Ns::now():nlink_gauss::Ns::time_point{};
                cv::GaussianBlur(l,blur,cv::Size(0,0),sigma);
                l-=blur;
                addGray(l,clarity/65);
                if(gpu)gpu->metrics[5]+=nlink_gauss::span(start);
            }
            record(3,clarity_start);
        }
        if(texture!=0) {
            const auto texture_start=timer();
            cv::Mat l,a,b;
            cv::cvtColor(rgb,l,cv::COLOR_RGB2GRAY);
            const double r=std::max(.65,shortest/800);
            cv::GaussianBlur(l,a,cv::Size(0,0),r);
            cv::GaussianBlur(l,b,cv::Size(0,0),r*3.5);
            a-=b; cv::max(a,-.08,a); cv::min(a,.08,a);
            addGray(a,texture/65);
            record(4,texture_start);
        }
        if(sharpness>0) {
            const auto sharp_start=timer();
            cv::Mat blur;
            // At sigma=1 the CV_32F blur has radius 4. Keep two additional
            // rows and the full SIMD row width. Never change the upstream guide.
            const bool crop=gpu&&!gpu->disabled&&profiling&&clarity!=0&&texture==0&&detailScale==1.f;
            const int first=crop?std::max(0,y0-6):0, last=crop?std::min(h,y0+oh+6):h;
            cv::Mat rows(last-first,w,rgb.type(),rgb.ptr(first),rgb.step[0]);
            cv::GaussianBlur(rows,blur,cv::Size(0,0),std::max(.45f,detailScale));
            for(int y=first;y<last;++y) {
                auto p=rgb.ptr<cv::Vec3f>(y); auto q=blur.ptr<cv::Vec3f>(y-first);
                for(int x=0;x<w;++x) for(int c=0;c<3;++c) {
                    const float d=p[x][c]-q[x][c];
                    p[x][c]+=d*std::min(1.f,std::abs(d)/.008f)*(sharpness/40);
                }
            }
            clamp_rgb(rows);
            record(5,sharp_start);
        }
        const auto pack=timer();
        std::vector<jint> out(size_t(ow)*oh);
        for(int y=0;y<oh;++y) {
            auto p=rgb.ptr<cv::Vec3f>(y+y0)+x0;
            for(int x=0;x<ow;++x) {
                uint32_t argb=uint32_t(codes[(y+y0)*w+x+x0])&0xff000000u;
                for(int c=0;c<3;++c) argb|=uint32_t(std::clamp(std::lround(p[x][c]*255),0l,255l))<<(16-8*c);
                out[y*ow+x]=jint(argb);
            }
        }
        record(6,pack);
        const auto copy=timer();
        auto dst=env->NewIntArray(out.size());
        if(dst) env->SetIntArrayRegion(dst,0,out.size(),out.data());
        record(7,copy);
        if(profiling&&!env->ExceptionCheck())env->SetLongArrayRegion(profiling,0,parts.size(),parts.data());
        return dst;
    } catch(const std::exception &e) { fail(env,e.what()); return nullptr; }
}
extern "C" JNIEXPORT jintArray JNICALL
Java_com_nikonlink_app_camera_gallery_studio_finish_SpatialNative_neighborhood(
    JNIEnv* env,jobject,jintArray pixels,jint w,jint h,jint fullw,jint fullh,jint gx,jint gy,
    jint x0,jint y0,jint ow,jint oh,jfloat denoise,jfloat colorNoise,jfloat dehaze,jfloat clarity,jfloat texture,jfloat sharpness,
    jfloat detailScale,jfloatArray atmosphere) {
    return neighborhood(env,pixels,w,h,fullw,fullh,gx,gy,x0,y0,ow,oh,denoise,colorNoise,dehaze,clarity,
                        texture,sharpness,detailScale,atmosphere,nullptr);
}
extern "C" JNIEXPORT jlong JNICALL
Java_com_nikonlink_app_camera_gallery_studio_finish_SpatialNative_openExportGpu(JNIEnv* env,jobject,jboolean forceFailure){
    try {
        auto gpu=std::make_unique<nlink_gauss::Engine>();
        try { if(forceFailure)throw std::runtime_error("test unavailability"); gpu->init(); }
        catch(const std::exception&) { gpu->disabled=true; gpu->metrics[7]++; }
        return reinterpret_cast<jlong>(gpu.release());
    }catch(const std::exception& e){fail(env,e.what());return 0;}
}
extern "C" JNIEXPORT jlongArray JNICALL
Java_com_nikonlink_app_camera_gallery_studio_finish_SpatialNative_closeExportGpu(JNIEnv* env,jobject,jlong value){
    if(!value)return nullptr;
    std::unique_ptr<nlink_gauss::Engine> gpu(reinterpret_cast<nlink_gauss::Engine*>(value));
    auto a=env->NewLongArray(gpu->metrics.size());
    if(a)env->SetLongArrayRegion(a,0,gpu->metrics.size(),gpu->metrics.data());
    return a;
}
extern "C" JNIEXPORT jintArray JNICALL
Java_com_nikonlink_app_camera_gallery_studio_finish_SpatialNative_neighborhoodGpu(
    JNIEnv* env,jobject,jlong gpu,jintArray pixels,jint w,jint h,jint fullw,jint fullh,jint gx,jint gy,
    jint x0,jint y0,jint ow,jint oh,jfloat denoise,jfloat colorNoise,jfloat dehaze,jfloat clarity,jfloat texture,jfloat sharpness,
    jfloat detailScale) {
    return neighborhood(env,pixels,w,h,fullw,fullh,gx,gy,x0,y0,ow,oh,denoise,colorNoise,dehaze,clarity,
                        texture,sharpness,detailScale,nullptr,reinterpret_cast<nlink_gauss::Engine*>(gpu));
}
extern "C" JNIEXPORT jintArray JNICALL
Java_com_nikonlink_app_camera_gallery_studio_finish_SpatialNative_neighborhoodTimed(
    JNIEnv* env,jobject,jlong gpu,jintArray pixels,jint w,jint h,jint fullw,jint fullh,jint gx,jint gy,
    jint x0,jint y0,jint ow,jint oh,jfloat denoise,jfloat colorNoise,jfloat dehaze,jfloat clarity,jfloat texture,jfloat sharpness,
    jfloat detailScale,jlongArray stats) {
    if(!stats||env->GetArrayLength(stats)!=8){fail(env,"invalid export profiling buffer");return nullptr;}
    return neighborhood(env,pixels,w,h,fullw,fullh,gx,gy,x0,y0,ow,oh,denoise,colorNoise,dehaze,clarity,
                        texture,sharpness,detailScale,nullptr,reinterpret_cast<nlink_gauss::Engine*>(gpu),stats);
}
// Manual LumenRAW retouch.stroke/apply, localized source reads, OpenCV NS and linear remap.
extern "C" JNIEXPORT jboolean JNICALL
Java_com_nikonlink_app_camera_gallery_studio_finish_LocalDevelop_editPatch(JNIEnv *env,jobject,
        jintArray pixels,jint w,jint h,jfloatArray coords,jfloat radius,jfloat feather,jfloat strength,
        jintArray source,jint sw,jint sh,jfloat dx,jfloat dy) {
    try {
        const int n=coords?env->GetArrayLength(coords):0;
        if(n<2||n>512||n%2||!std::isfinite(radius)||radius<1) throw std::runtime_error("invalid patch geometry");
        std::vector<jint> codes, source_codes;
        auto current=from_argb(env,pixels,w,h,codes);
        const auto to_linear=[](float z){return z<=.04045f?z/12.92f:std::pow((z+.055f)/1.055f,2.4f);};
        const auto to_srgb=[](float z){return z<=.0031308f?z*12.92f:1.055f*std::pow(std::max(0.f,z),1.f/2.4f)-.055f;};
        auto convert=[&](cv::Mat &rgb){for(int y=0;y<rgb.rows;y++){
            auto p=rgb.ptr<cv::Vec3f>(y);for(int x=0;x<rgb.cols;x++)for(int c=0;c<3;c++)p[x][c]=to_linear(p[x][c]);}};
        convert(current);
        std::vector<float> raw(n);
        env->GetFloatArrayRegion(coords,0,n,raw.data());
        if(env->ExceptionCheck())return JNI_FALSE;
        std::vector<cv::Point> points;
        for(int i=0;i<n;i+=2) {
            if(!std::isfinite(raw[i])||!std::isfinite(raw[i+1]))throw std::runtime_error("invalid point");
            points.emplace_back(cvRound(raw[i]),cvRound(raw[i+1]));
        }
        const int r=std::max(1,cvRound(radius));
        cv::Mat mask=cv::Mat::zeros(h,w,CV_8UC1), dist, replacement;
        cv::polylines(mask,std::vector<std::vector<cv::Point>>{points},false,cv::Scalar(255),r*2,cv::LINE_8);
        cv::circle(mask,points.front(),r,cv::Scalar(255),-1);
        cv::circle(mask,points.back(),r,cv::Scalar(255),-1);
        cv::distanceTransform(mask,dist,cv::DIST_L2,5);
        if(source) {
            auto src=from_argb(env,source,sw,sh,source_codes);convert(src);
            cv::Mat maps(h,w,CV_32FC2);
            for(int y=0;y<h;y++){auto p=maps.ptr<cv::Vec2f>(y);for(int x=0;x<w;x++)p[x]=cv::Vec2f(dx+x,dy+y);}
            cv::remap(src,replacement,maps,cv::Mat(),cv::INTER_LINEAR,cv::BORDER_REPLICATE);
        } else {
            std::vector<cv::Mat> channels,out(3);
            cv::split(current,channels);
            for(int c=0;c<3;c++)cv::inpaint(channels[c],mask,out[c],std::clamp(radius/3.f,2.f,12.f),cv::INPAINT_NS);
            cv::merge(out,replacement);
        }
        const float soft=std::max(1.f,radius*feather/100.f);
        for(int y=0;y<h;y++) {
            auto l=current.ptr<cv::Vec3f>(y);auto q=replacement.ptr<cv::Vec3f>(y);auto d=dist.ptr<float>(y);
            for(int x=0;x<w;x++) {
                if(d[x]==0.f||(source&&(dx+x<0||dx+x>sw-1||dy+y<0||dy+y>sh-1)))continue;
                const float a=std::clamp(d[x]/soft,0.f,1.f)*strength/100.f;
                uint32_t v=uint32_t(codes[y*w+x])&0xff000000u;
                for(int c=0;c<3;c++)v|=uint32_t(std::clamp(std::lround(to_srgb(l[x][c]*(1-a)+q[x][c]*a)*255),0l,255l))<<(16-8*c);
                codes[y*w+x]=jint(v);
            }
        }
        env->SetIntArrayRegion(pixels,0,w*h,codes.data());
        return env->ExceptionCheck()?JNI_FALSE:JNI_TRUE;
    }catch(const std::exception &e){fail(env,e.what());return JNI_FALSE;}
}
extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_nikonlink_app_camera_gallery_studio_finish_LocalDevelop_colorComponent(JNIEnv *env,jobject,
        jintArray pixels,jint w,jint h,jint x,jint y,jfloat tolerance) {
    try {
        if(x<0||x>=w||y<0||y>=h||!std::isfinite(tolerance))throw std::runtime_error("invalid color selection seed");
        std::vector<jint> codes;
        cv::Mat rgb=from_argb(env,pixels,w,h,codes),lab,allowed(h,w,CV_8UC1);
        cv::cvtColor(rgb,lab,cv::COLOR_RGB2Lab);
        const auto base=lab.at<cv::Vec3f>(y,x);
        for(int row=0;row<h;row++){auto p=lab.ptr<cv::Vec3f>(row);auto q=allowed.ptr<uchar>(row);
            for(int col=0;col<w;col++){auto d=p[col]-base;q[col]=d.dot(d)<=tolerance*tolerance?1:0;}}
        cv::floodFill(allowed,cv::Point(x,y),cv::Scalar(2),nullptr,cv::Scalar(),cv::Scalar(),8|cv::FLOODFILL_FIXED_RANGE);
        std::vector<jbyte> out(size_t(w)*h);
        for(int row=0;row<h;row++){auto q=allowed.ptr<uchar>(row);
            for(int col=0;col<w;col++)out[row*w+col]=q[col]==2?jbyte(-1):jbyte(0);}
        auto result=env->NewByteArray(out.size());
        if(result)env->SetByteArrayRegion(result,0,out.size(),out.data());
        return result;
    }catch(const std::exception &e){fail(env,e.what());return nullptr;}
}
// LumenRAW selection.automatic(subject): exact INTER_AREA resize, max normalization and RGB CHW.
static jfloatArray selection_tensor(JNIEnv *env,jintArray src,jint w,jint h,int n,bool normalize_max) {
    try{
        std::vector<jint> codes;auto rgb=from_argb(env,src,w,h,codes);
        cv::Mat resized;cv::resize(rgb,resized,cv::Size(n,n),0,0,cv::INTER_AREA);
        double mx=1;
        if(normalize_max)cv::minMaxLoc(resized.reshape(1),nullptr,&mx);
        const float peak=std::max(float(mx),1e-5f);
        const std::array<float,3> mu{.485f,.456f,.406f},sigma{.229f,.224f,.225f};
        std::vector<jfloat> out(3*n*n);
        for(int y=0;y<n;y++){auto row=resized.ptr<cv::Vec3f>(y);for(int x=0;x<n;x++)for(int c=0;c<3;c++)
            out[c*n*n+y*n+x]=(row[x][c]/peak-mu[c])/sigma[c];}
        auto a=env->NewFloatArray(out.size());
        if(a)env->SetFloatArrayRegion(a,0,out.size(),out.data());
        return a;
    }catch(const std::exception &e){fail(env,e.what());return nullptr;}
}

// LumenRAW selection.refine: soft step then color guided box filter, using the same 3x3 inverse.
static jbyteArray selection_guided(JNIEnv* env,jintArray src,jint w,jint h,jfloatArray probability,int mw,int mh,int n) {
    try {
        if(!probability||env->GetArrayLength(probability)!=mw*mh||mw<1||mh<1||mw>1024||mh>1024||w>768||h>768)throw std::runtime_error("invalid subject shape");
        std::vector<float> tmp(mw*mh);
        env->GetFloatArrayRegion(probability,0,tmp.size(),tmp.data());
        if(env->ExceptionCheck())return nullptr;
        cv::Mat tiny(mh,mw,CV_32FC1,tmp.data()),p;
        cv::max(tiny,0,tiny);cv::min(tiny,1,tiny);cv::resize(tiny,p,cv::Size(w,h),0,0,cv::INTER_LINEAR);
        for(int y=0;y<h;y++){auto q=p.ptr<float>(y);for(int x=0;x<w;x++){
            const float t=std::clamp((q[x]-.5f)/.12f+.5f,0.f,1.f);q[x]=t*t*(3-2*t);
        }}
        const int radius=std::max(4,int(std::ceil(2*std::max(w,h)/double(n))));
        auto box=[&](const cv::Mat &a){cv::Mat o;cv::boxFilter(a,o,-1,cv::Size(radius*2+1,radius*2+1),cv::Point(-1,-1),true,cv::BORDER_REFLECT);return o;};
        std::vector<jint> codes;
        const auto rgb=from_argb(env,src,w,h,codes);const auto mean=box(rgb);const auto mp=box(p);
        std::vector<cv::Mat> ch,mc;
        cv::split(rgb,ch);cv::split(mean,mc);
        std::array<cv::Mat,3> cov;
        for(int i=0;i<3;i++)cov[i]=box(ch[i].mul(p))-mc[i].mul(mp);
        const cv::Mat s00=box(ch[0].mul(ch[0]))-mc[0].mul(mc[0])+.001f,s01=box(ch[0].mul(ch[1]))-mc[0].mul(mc[1]),
            s02=box(ch[0].mul(ch[2]))-mc[0].mul(mc[2]),s11=box(ch[1].mul(ch[1]))-mc[1].mul(mc[1])+.001f,
            s12=box(ch[1].mul(ch[2]))-mc[1].mul(mc[2]),s22=box(ch[2].mul(ch[2]))-mc[2].mul(mc[2])+.001f;
        cv::Mat a(h,w,CV_32FC3),b(h,w,CV_32FC1);
        for(int y=0;y<h;y++){
            const float *d00=s00.ptr<float>(y),*d01=s01.ptr<float>(y),*d02=s02.ptr<float>(y),*d11=s11.ptr<float>(y),
                *d12=s12.ptr<float>(y),*d22=s22.ptr<float>(y),*v0=cov[0].ptr<float>(y),*v1=cov[1].ptr<float>(y),*v2=cov[2].ptr<float>(y);
            auto m=mean.ptr<cv::Vec3f>(y);auto aa=a.ptr<cv::Vec3f>(y);auto bb=b.ptr<float>(y);auto mm=mp.ptr<float>(y);
            for(int x=0;x<w;x++) {
                const float c00=d11[x]*d22[x]-d12[x]*d12[x],c01=d02[x]*d12[x]-d01[x]*d22[x],
                    c02=d01[x]*d12[x]-d02[x]*d11[x],c11=d00[x]*d22[x]-d02[x]*d02[x],
                    c12=d01[x]*d02[x]-d00[x]*d12[x],c22=d00[x]*d11[x]-d01[x]*d01[x];
                const float det=d00[x]*c00+d01[x]*c01+d02[x]*c02;
                aa[x]=cv::Vec3f((c00*v0[x]+c01*v1[x]+c02*v2[x])/det,
                    (c01*v0[x]+c11*v1[x]+c12*v2[x])/det,(c02*v0[x]+c12*v1[x]+c22*v2[x])/det);
                bb[x]=mm[x]-aa[x].dot(m[x]);
            }
        }
        const auto ma=box(a),mb=box(b);std::vector<jbyte> alpha(size_t(w)*h);
        for(int y=0;y<h;y++){auto aa=ma.ptr<cv::Vec3f>(y);auto bb=mb.ptr<float>(y);auto rr=rgb.ptr<cv::Vec3f>(y);
            for(int x=0;x<w;x++)alpha[y*w+x]=jbyte(std::clamp(std::lround((aa[x].dot(rr[x])+bb[x])*255),0l,255l));}
        auto dst=env->NewByteArray(alpha.size());if(dst)env->SetByteArrayRegion(dst,0,alpha.size(),alpha.data());
        return dst;
    }catch(const std::exception &e){fail(env,e.what());return nullptr;}
}
extern "C" JNIEXPORT jfloatArray JNICALL
Java_com_nikonlink_app_camera_gallery_studio_finish_SubjectSelection_inputTensor(JNIEnv* env,jobject,jintArray src,jint w,jint h) {
    return selection_tensor(env,src,w,h,320,true);
}
extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_nikonlink_app_camera_gallery_studio_finish_SubjectSelection_guidedMask(JNIEnv* env,jobject,jintArray src,jint w,jint h,jfloatArray probability) {
    return selection_guided(env,src,w,h,probability,320,320,320);
}
extern "C" JNIEXPORT jfloatArray JNICALL
Java_com_nikonlink_app_camera_gallery_studio_finish_LocalSemanticSelection_input(JNIEnv* env,jobject,jintArray src,jint w,jint h,jint size,jboolean normalize) {
    if(size!=320&&size!=384){fail(env,"invalid semantic input size");return nullptr;}
    return selection_tensor(env,src,w,h,size,normalize==JNI_TRUE);
}
extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_nikonlink_app_camera_gallery_studio_finish_LocalSemanticSelection_guided(JNIEnv* env,jobject,jintArray src,jint w,jint h,jfloatArray prob,jint size) {
    if(size!=320&&size!=384){fail(env,"invalid semantic mask size");return nullptr;}
    return selection_guided(env,src,w,h,prob,size,size,size);
}
// Fixed ebe7a8a LumenRAW object_embedding / _object_probability (MIT).
extern "C" JNIEXPORT jfloatArray JNICALL
Java_com_nikonlink_app_camera_gallery_studio_finish_LocalObjectSelection_encodeInput(JNIEnv* env,jobject,jintArray src,jint w,jint h){
    try {
        std::vector<jint> codes;auto rgb=from_argb(env,src,w,h,codes);
        const double s=512./std::max(w,h);
        const int nw=std::max(1,int(std::nearbyint(w*s))),nh=std::max(1,int(std::nearbyint(h*s)));
        cv::Mat resized;cv::resize(rgb*255.f,resized,cv::Size(nw,nh),0,0,cv::INTER_AREA);
        constexpr float mu[]={123.675f,116.28f,103.53f},sd[]={58.395f,57.12f,57.375f};
        std::vector<jfloat> out(3*512*512,0);
        for(int y=0;y<nh;y++){auto row=resized.ptr<cv::Vec3f>(y);for(int x=0;x<nw;x++)for(int c=0;c<3;c++)
            out[c*512*512+y*512+x]=(row[x][c]-mu[c])/sd[c];}
        auto a=env->NewFloatArray(out.size());if(a)env->SetFloatArrayRegion(a,0,out.size(),out.data());return a;
    }catch(const std::exception& e){fail(env,e.what());return nullptr;}
}
extern "C" JNIEXPORT jfloatArray JNICALL
Java_com_nikonlink_app_camera_gallery_studio_finish_LocalObjectSelection_probabilities(JNIEnv* env,jobject,jfloatArray scores,jint mw,jint mh){
    try {
        if(mw<1||mw>1024||mh<1||mh>1024||!scores||env->GetArrayLength(scores)!=256*256)
            throw std::runtime_error("invalid object logits shape");
        std::vector<float> logits(256*256);
        env->GetFloatArrayRegion(scores,0,logits.size(),logits.data());
        if(env->ExceptionCheck())return nullptr;
        for(float s:logits)if(!std::isfinite(s))throw std::runtime_error("non-finite object logits");
        cv::Mat in(256,256,CV_32FC1,logits.data()),large;
        cv::resize(in,large,cv::Size(1024,1024),0,0,cv::INTER_LINEAR);
        std::vector<jfloat> out(mw*mh);
        for(int y=0;y<mh;y++){auto row=large.ptr<float>(y);for(int x=0;x<mw;x++)
            out[y*mw+x]=1.f/(1.f+std::exp(-std::clamp(row[x],-30.f,30.f)));}
        auto a=env->NewFloatArray(out.size());if(a)env->SetFloatArrayRegion(a,0,out.size(),out.data());return a;
    }catch(const std::exception& e){fail(env,e.what());return nullptr;}
}
extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_nikonlink_app_camera_gallery_studio_finish_LocalObjectSelection_refine(JNIEnv* env,jobject,jintArray src,jint w,jint h,
    jfloatArray p,jint mw,jint mh) {
    return selection_guided(env,src,w,h,p,mw,mh,256);
}
// Lumen raster_alpha applies a REFLECT Gaussian to the resized raster; work at the stored
// frame scale so preview and export share one normalized mask without allocating a full frame.
extern "C" JNIEXPORT jbyteArray JNICALL
Java_com_nikonlink_app_camera_gallery_studio_finish_LocalDevelop_softenRaster(JNIEnv *env,jobject,jbyteArray data,jint w,jint h,jfloat sigma) {
    try {
        if(!data||w<1||h<1||w>960||h>960||env->GetArrayLength(data)!=w*h||
                !std::isfinite(sigma)||sigma<0||sigma>8)throw std::runtime_error("invalid raster feather");
        std::vector<jbyte> codes(w*h);
        env->GetByteArrayRegion(data,0,w*h,codes.data());
        if(env->ExceptionCheck())return nullptr;
        cv::Mat src(h,w,CV_8UC1,codes.data()),out;
        cv::GaussianBlur(src,out,cv::Size(0,0),sigma,sigma,cv::BORDER_REFLECT);
        auto arr=env->NewByteArray(w*h);
        if(arr)env->SetByteArrayRegion(arr,0,w*h,reinterpret_cast<const jbyte*>(out.ptr<uchar>()));
        return arr;
    }catch(const std::exception &e){fail(env,e.what());return nullptr;}
}
extern "C" JNIEXPORT jlong JNICALL
Java_com_nikonlink_app_camera_gallery_studio_finish_ExportColorGpu_nativeOpen(
    JNIEnv* env,jobject,jlong context,jfloatArray base,jfloatArray post){
    try {
        auto s=std::make_unique<nlink_color::Color>(reinterpret_cast<nlink_gauss::Engine*>(context));
        s->init(env,base,post);
        return reinterpret_cast<jlong>(s.release());
    }catch(const std::exception& e){
        __android_log_print(ANDROID_LOG_WARN,"NLinkColorGpu","CPU fallback at init: %s", e.what());
        return 0;
    }
}
extern "C" JNIEXPORT jboolean JNICALL
Java_com_nikonlink_app_camera_gallery_studio_finish_ExportColorGpu_nativeBase(
    JNIEnv* env,jobject,jlong token,jobject input,jobject output){
    auto s=reinterpret_cast<nlink_color::Color*>(token);
    if(!s)return JNI_FALSE;
    try {
        nlink_color::LockedBitmap src(env,input),dst(env,output);
        nlink_color::check(src.info.width==dst.info.width&&src.info.height==dst.info.height,"color output shape");
        s->apply(src,nullptr,false,0,[&](const void* p,GLsizeiptr n){std::memcpy(dst.data,p,n);});
        return JNI_TRUE;
    }catch(const std::exception& e){
        s->stat[7]++;__android_log_print(ANDROID_LOG_WARN,"NLinkColorGpu","CPU fallback at base: %s",e.what());
        return JNI_FALSE;
    }
}
extern "C" JNIEXPORT jboolean JNICALL
Java_com_nikonlink_app_camera_gallery_studio_finish_ExportColorGpu_nativeBaseArgb(
    JNIEnv* env,jobject,jlong token,jobject input,jintArray output){
    auto s=reinterpret_cast<nlink_color::Color*>(token);
    if(!s)return JNI_FALSE;
    try{
        nlink_color::LockedBitmap src(env,input);
        nlink_color::check(output&&size_t(env->GetArrayLength(output))==size_t(src.info.width)*src.info.height,"color base array shape");
        s->apply(src,nullptr,false,0,[&](const void* p,GLsizeiptr n){
            env->SetIntArrayRegion(output,0,n/sizeof(jint),static_cast<const jint*>(p));},true);
        return JNI_TRUE;
    }catch(const std::exception& e){
        s->stat[7]++;__android_log_print(ANDROID_LOG_WARN,"NLinkColorGpu","CPU fallback at direct base: %s",e.what());
        return JNI_FALSE;
    }
}
extern "C" JNIEXPORT jboolean JNICALL
Java_com_nikonlink_app_camera_gallery_studio_finish_ExportColorGpu_nativePost(
    JNIEnv* env,jobject,jlong token,jobject input,jobject guide,jint y,jintArray output){
    auto s=reinterpret_cast<nlink_color::Color*>(token);
    if(!s)return JNI_FALSE;
    try{
        nlink_color::LockedBitmap src(env,input);
        auto ref=guide?std::make_unique<nlink_color::LockedBitmap>(env,guide):nullptr;
        nlink_color::check(output&&env->GetArrayLength(output)==src.info.width*src.info.height,"color final shape");
        s->apply(src,ref.get(),true,y,[&](const void* p,GLsizeiptr n){
            env->SetIntArrayRegion(output,0,n/sizeof(jint),static_cast<const jint*>(p));});
        return JNI_TRUE;
    }catch(const std::exception& e){
        s->stat[7]++;__android_log_print(ANDROID_LOG_WARN,"NLinkColorGpu","CPU fallback at post: %s",e.what());
        return JNI_FALSE;
    }
}
extern "C" JNIEXPORT jboolean JNICALL
Java_com_nikonlink_app_camera_gallery_studio_finish_ExportColorGpu_nativePostRegion(
    JNIEnv* env,jobject,jlong token,jobject input,jint x,jint y,jintArray output){
    auto s=reinterpret_cast<nlink_color::Color*>(token);
    if(!s)return JNI_FALSE;
    try{
        nlink_color::LockedBitmap src(env,input);
        nlink_color::check(x>=0&&y>=0&&output&&env->GetArrayLength(output)==src.info.width*src.info.height,"color ROI shape");
        s->apply(src,nullptr,true,y,[&](const void* p,GLsizeiptr n){
            env->SetIntArrayRegion(output,0,n/sizeof(jint),static_cast<const jint*>(p));},false,x);
        return JNI_TRUE;
    }catch(const std::exception& e){
        s->stat[7]++;__android_log_print(ANDROID_LOG_WARN,"NLinkColorGpu","ROI post unavailable: %s",e.what());
        return JNI_FALSE;
    }
}
extern "C" JNIEXPORT jlongArray JNICALL
Java_com_nikonlink_app_camera_gallery_studio_finish_ExportColorGpu_nativeClose(
    JNIEnv* env,jobject,jlong handle){
    std::unique_ptr<nlink_color::Color> s(reinterpret_cast<nlink_color::Color*>(handle));
    if(!s)return nullptr;
    auto a=env->NewLongArray(s->stat.size());if(a)env->SetLongArrayRegion(a,0,s->stat.size(),s->stat.data());
    return a;
}
namespace {
void resident_failure(nlink_resident::Resident* s,const char* why){
    if(s)s->stats[8]++;
    __android_log_print(ANDROID_LOG_WARN,"NLinkResidentGpu","CPU/tiled fallback: %s",why);
}
}
extern "C" JNIEXPORT jlong JNICALL
Java_com_nikonlink_app_camera_gallery_studio_finish_ExportResidentGpu_nativeOpen(
    JNIEnv*,jobject,jlong owner,jint w,jint h,jint rows,jint ring,jfloat clarity,jfloat sharpen,jboolean fft){
    try{
        auto s=std::make_unique<nlink_resident::Resident>(reinterpret_cast<nlink_gauss::Engine*>(owner),w,h,rows,ring,clarity,sharpen,fft==JNI_TRUE);
        s->init();return reinterpret_cast<jlong>(s.release());
    }catch(const std::exception& e){resident_failure(nullptr,e.what());return 0;}
}
extern "C" JNIEXPORT jlong JNICALL
Java_com_nikonlink_app_camera_gallery_studio_finish_ExportResidentGpu_nativeOpenGrouped(
    JNIEnv*,jobject,jlong owner,jint w,jint h,jint rows,jint ring,jfloat clarity,jfloat sharpen,jint mode){
    if((mode<1||mode>8)&&mode!=16&&mode!=24)return 0;
    try{
        auto s=std::make_unique<nlink_resident::Resident>(reinterpret_cast<nlink_gauss::Engine*>(owner),w,h,rows,ring,clarity,sharpen,false);
        s->group22=mode;
        s->init();return reinterpret_cast<jlong>(s.release());
    }catch(const std::exception& e){resident_failure(nullptr,e.what());return 0;}
}
extern "C" JNIEXPORT jlong JNICALL
Java_com_nikonlink_app_camera_gallery_studio_finish_ExportResidentGpu_nativeOpenV19(
    JNIEnv*,jobject,jlong owner,jint w,jint h,jint rows,jint ring,jfloat clarity,jfloat sharpen){
    try{
        auto s=std::make_unique<nlink_resident::Resident>(reinterpret_cast<nlink_gauss::Engine*>(owner),w,h,rows,ring,clarity,sharpen,false);
        // Four columns * (128 + 2 * 320) = 3072 float slots, no extra allocation.
        if(s->rc>320 || rows<=32)return 0;
        s->vertical19=true;
        s->init();return reinterpret_cast<jlong>(s.release());
    }catch(const std::exception& e){resident_failure(nullptr,e.what());return 0;}
}
extern "C" JNIEXPORT jlong JNICALL
Java_com_nikonlink_app_camera_gallery_studio_finish_ExportResidentGpu_nativeOpenCoalesced(
    JNIEnv*,jobject,jlong owner,jint w,jint h,jint rows,jint ring,jfloat clarity,jfloat sharpen){
    try{
        auto s=std::make_unique<nlink_resident::Resident>(reinterpret_cast<nlink_gauss::Engine*>(owner),w,h,rows,ring,clarity,sharpen,false,true);
        s->init();return reinterpret_cast<jlong>(s.release());
    }catch(const std::exception& e){resident_failure(nullptr,e.what());return 0;}
}
extern "C" JNIEXPORT jlong JNICALL
Java_com_nikonlink_app_camera_gallery_studio_finish_ExportResidentGpu_nativeOpenReduced(
    JNIEnv*,jobject,jlong owner,jint w,jint h,jint rows,jint ring,jfloat clarity,jfloat sharpen,jint factor){
    try{
        auto s=std::make_unique<nlink_resident::Resident>(reinterpret_cast<nlink_gauss::Engine*>(owner),w,h,rows,ring,clarity,sharpen,false,false,factor);
        if(s->factor==1)return 0;
        s->init();return reinterpret_cast<jlong>(s.release());
    }catch(const std::exception& e){resident_failure(nullptr,e.what());return 0;}
}
extern "C" JNIEXPORT jboolean JNICALL
Java_com_nikonlink_app_camera_gallery_studio_finish_ExportResidentGpu_nativeFeed(
    JNIEnv* env,jobject,jlong token,jobject bmp,jint y){
    auto s=reinterpret_cast<nlink_resident::Resident*>(token);
    if(!s)return JNI_FALSE;
    try{nlink_color::LockedBitmap src(env,bmp);s->feed(src,y);return JNI_TRUE;}
    catch(const std::exception& e){resident_failure(s,e.what());return JNI_FALSE;}
}
extern "C" JNIEXPORT jboolean JNICALL
Java_com_nikonlink_app_camera_gallery_studio_finish_ExportResidentGpu_nativeFeedBase(
    JNIEnv* env,jobject,jlong token,jlong color,jobject bmp,jint y){
    auto s=reinterpret_cast<nlink_resident::Resident*>(token);auto c=reinterpret_cast<nlink_color::Color*>(color);
    if(!s||!c)return JNI_FALSE;
    try{
        nlink_color::LockedBitmap src(env,bmp);
        nlink_color::check(s->shared==c->shared&&int(src.info.width)==s->width,"resident base shape");
        auto internal=c->submitBase(src);
        s->feedBuffer(internal,y,src.info.height);
        return JNI_TRUE;
    }catch(const std::exception& e){resident_failure(s,e.what());return JNI_FALSE;}
}
extern "C" JNIEXPORT jboolean JNICALL
Java_com_nikonlink_app_camera_gallery_studio_finish_ExportResidentGpu_nativeBitmap(
    JNIEnv* env,jobject,jlong token,jint y,jint n,jobject bmp){
    auto s=reinterpret_cast<nlink_resident::Resident*>(token);
    if(!s)return JNI_FALSE;
    try{nlink_color::LockedBitmap dst(env,bmp);s->bitmap(y,n,dst);return JNI_TRUE;}
    catch(const std::exception& e){resident_failure(s,e.what());return JNI_FALSE;}
}
extern "C" JNIEXPORT jboolean JNICALL
Java_com_nikonlink_app_camera_gallery_studio_finish_ExportResidentGpu_nativePost(
    JNIEnv* env,jobject,jlong token,jlong post,jobject guide,jint y,jint n,jintArray out){
    auto s=reinterpret_cast<nlink_resident::Resident*>(token);auto c=reinterpret_cast<nlink_color::Color*>(post);
    if(!s||!c)return JNI_FALSE;
    try{
        nlink_color::check(s->shared==c->shared&&out&&env->GetArrayLength(out)==s->width*n,"resident graph post shape");
        auto ref=guide?std::make_unique<nlink_color::LockedBitmap>(env,guide):nullptr;
        auto buffer=s->render(y,n);
        s->timer.begin(4);
        c->enqueue(buffer,s->width,n,ref.get(),true,y);
        s->timer.end();
        c->finishDispatch(s->width,n,true,[&](const void* p,GLsizeiptr size){
            env->SetIntArrayRegion(out,0,size/sizeof(jint),static_cast<const jint*>(p));});
        s->timer.collect();
        return JNI_TRUE;
    }catch(const std::exception& e){resident_failure(s,e.what());return JNI_FALSE;}
}
extern "C" JNIEXPORT jlongArray JNICALL
Java_com_nikonlink_app_camera_gallery_studio_finish_ExportResidentGpu_nativeClose(
    JNIEnv* env,jobject,jlong token){
    std::unique_ptr<nlink_resident::Resident> s(reinterpret_cast<nlink_resident::Resident*>(token));
    if(!s)return nullptr;
    auto a=env->NewLongArray(s->stats.size());if(a)env->SetLongArrayRegion(a,0,s->stats.size(),s->stats.data());return a;
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_nikonlink_app_camera_gallery_studio_finish_ExportRawBands_nativeOpen(
    JNIEnv* env,jobject,jstring path,jint w,jint h,jintArray gamma,jfloatArray matrix,jdoubleArray gains){
    try{
        nlink_rawbands::check(path&&gamma&&env->GetArrayLength(gamma)==65537&&gains&&env->GetArrayLength(gains)==4,
            "raw band arguments");
        auto s=std::make_unique<nlink_rawbands::Spool>();
        s->lut.resize(65537);env->GetIntArrayRegion(gamma,0,s->lut.size(),s->lut.data());
        env->GetDoubleArrayRegion(gains,0,4,s->gain.data());
        if(matrix){nlink_rawbands::check(env->GetArrayLength(matrix)==9,"raw band camera matrix");
            env->GetFloatArrayRegion(matrix,0,9,s->camera.data());s->matrix=true;}
        if(env->ExceptionCheck())return 0;
        auto name=env->GetStringUTFChars(path,nullptr);if(!name)return 0;
        try{s->open(name,w,h);}catch(...){env->ReleaseStringUTFChars(path,name);throw;}
        env->ReleaseStringUTFChars(path,name);
        return reinterpret_cast<jlong>(s.release());
    }catch(const std::exception& e){__android_log_print(ANDROID_LOG_WARN,"NLinkNikonRaw","CPU Kotlin rows: %s",e.what());return 0;}
}
extern "C" JNIEXPORT jboolean JNICALL
Java_com_nikonlink_app_camera_gallery_studio_finish_ExportRawBands_nativeRead(
    JNIEnv* env,jobject,jlong token,jint top,jobject dst){
    auto s=reinterpret_cast<nlink_rawbands::Spool*>(token);if(!s)return JNI_FALSE;
    try{nlink_color::LockedBitmap b(env,dst);s->read(top,b);return JNI_TRUE;}
    catch(const std::exception& e){__android_log_print(ANDROID_LOG_WARN,"NLinkNikonRaw","CPU Kotlin row fallback: %s",e.what());return JNI_FALSE;}
}
extern "C" JNIEXPORT void JNICALL
Java_com_nikonlink_app_camera_gallery_studio_finish_ExportRawBands_nativeClose(JNIEnv*,jobject,jlong token){
    delete reinterpret_cast<nlink_rawbands::Spool*>(token);
}
#include "nlink_live_color.hpp"
#include "nlink_local_band.hpp"

#include "nlink_pair_color48.hpp"
