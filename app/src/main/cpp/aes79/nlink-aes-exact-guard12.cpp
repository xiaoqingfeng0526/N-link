/* N-Link 12: bounded optional exact ARGB32 Aes CPU repair. No Android Bitmap,
 * decoder, I/O, graphics context, model loader, or publication in this function.
 * Compare against original Kotlin on every selected word until device qualified. */
#include <jni.h>
#include <stdint.h>
#include <math.h>
#include <vector>
#include <algorithm>
#include <limits>

static inline float lim(float v,float a,float b){return std::min(b,std::max(a,v));}
static inline float lerp(float x,float y,float u){return x+(y-x)*u;}
static inline float th(float v){return static_cast<float>(::tanh(static_cast<double>(v)));}
static inline float ex(float v){return static_cast<float>(::exp(static_cast<double>(v)));}
static inline float diag(float raw,float s){return ex(0.6931471805599453094f*s*th(raw));}
// Diagnostic only. Fully separate JNI path. Requires current IEEE nearest
// rounding and a qualified reference libm. See result for error/fallback bounds.
#include <cstring>
#include <fenv.h>
#if defined(__FAST_MATH__)
#error "This diagnostic requires no fast math and disabled FMA contraction."
#endif
static_assert(std::numeric_limits<double>::is_iec559 && std::numeric_limits<double>::digits==53 &&
              std::numeric_limits<float>::is_iec559 && std::numeric_limits<float>::digits==24);
static inline bool inside94(double p) {
    // For ordinary values that also remain normal FP32, the low 29 FP64
    // significand bits encode distance to the nearest FP32 midpoint.
    uint64_t b;
    std::memcpy(&b,&p,sizeof b);
    constexpr unsigned half=1U<<28, margin=1U<<19;
    const unsigned frac=unsigned(b)&((1U<<29)-1);
    return frac-(half-margin)>2*margin;
}
static inline bool boundedTh94(float v,float* out) {
    const double x=v;
    if(!(fabs(x)<=.25 && fabs(x)>=0x1p-110))return false;
    const double u=x*x;
    const double a=1.+u*(-1./3+u*(2./15+u*(-17./315+u*(62./2835+u*(-1382./155925+u*(21844./6081075))))));
    const double p=x*a;
    if(!inside94(p))return false;
    *out=static_cast<float>(p);
    return true;
}
static inline bool boundedEx94(float v,float* out) {
    const double x=v;
    if(!(fabs(x)<=.25))return false;
    const double p=1.+x*(1.+x*(.5+x*(1./6+x*(1./24+x*(1./120+x*(1./720+x*(1./5040+x*(1./40320+x*(1./362880)))))))));
    if(!inside94(p))return false;
    *out=static_cast<float>(p);
    return true;
}
template<bool enabled> static inline float th94(float v){
    float out;
    if constexpr (enabled) { if(boundedTh94(v,&out))return out; }
    return th(v);
}
template<bool enabled> static inline float diag94(float raw,float s){
    if constexpr (!enabled)return diag(raw,s);
    const float v=0.6931471805599453094f*s*th94<true>(raw);
    float out;
    return boundedEx94(v,&out) ? out : ex(v);
}

struct Axis{int l,h;float f;};
static inline Axis axis(float q,int dim){
    const float c=lim(q*dim-.5f,0.f,float(dim-1));
    const int i=static_cast<int>(c);
    return {i,std::min(i+1,dim-1),c-i};
}
static inline uint32_t code(float v){
    const float scaled=lim(v,0.f,1.f)*255.f;
    const uint32_t whole=static_cast<uint32_t>(scaled);
    const float rest=scaled-float(whole);
    return whole+(rest>.5f||(rest==.5f&&(whole&1u)));
}
// Four independent coefficients of one output channel, not four spatial
// samples. Keep axis and operation order identical to value(). No fused FMA.
using Four86 = float __attribute__((vector_size(16)));
// Private repair106 specialization only. Exact same boundedTh94 arithmetic and
// midpoint check per lane, two evaluations per 128-bit register. Invalid pairs
// (including NaN, inf, signed zero and subnormals) take the original path.
using Two124 = double __attribute__((vector_size(16)));
static inline Two124 thPair124(double a,double b) {
    const Two124 x={a,b};
    const Two124 u=x*x;
    const Two124 f=1.+u*(-1./3+u*(2./15+u*(-17./315+u*(62./2835+u*(-1382./155925+u*(21844./6081075))))));
    return x*f;
}
static inline bool probe124(Four86 x,Four86& out) {
    const auto valid=[](float f) {
        uint32_t u;std::memcpy(&u,&f,sizeof u);
        // Exactly 2^-110 ... 0.25 inclusive. Check magnitude before arithmetic.
        return ((u&0x7fffffffu)-0x08800000u)<=0x3e800000u-0x08800000u;
    };
    if(!(valid(x[0])&valid(x[1])&valid(x[2])&valid(x[3])))
        return false;
    const Two124 a=thPair124(x[0],x[1]),b=thPair124(x[2],x[3]);
    if(!(inside94(a[0])&inside94(a[1])&inside94(b[0])&inside94(b[1])))return false;
    out=Four86{float(a[0]),float(a[1]),float(b[0]),float(b[1])};
    return true;
}
struct Grid86 final {
    int y0,dy;
    std::vector<Four86> rows;
    Grid86(const float* g,int low,int high) : y0(low),dy(high-low+1),rows(3*8*dy*16) {
        for(int q=0;q<3;q++) for(int z=0;z<8;z++) for(int y=0;y<dy;y++) {
            const float* p=g+(q*4*8*16+z*16+y+y0)*16;
            Four86* line=rows.data()+((q*8+z)*dy+y)*16;
            for(int x=0;x<16;x++)
                line[x]=Four86{p[x],p[2048+x],p[4096+x],p[6144+x]};
        }
    }
    Four86 sample(int q,Axis x,Axis y,Axis z) const {
        const auto row=[&](int sy,int sz) {
            const Four86* a=rows.data()+((q*8+sz)*dy+sy-y0)*16;
            return a[x.l]+(a[x.h]-a[x.l])*x.f;
        };
        const auto plane=[&](int sz){
            const Four86 v=row(y.l,sz);
            return v+(row(y.h,sz)-v)*y.f;
        };
        const Four86 v=plane(z.l);
        return v+(plane(z.h)-v)*z.f;
    }
};
struct Aes final {
    int gx,gy,gz;
    const float* g;
    float matrix[12];
    float curve[3][256];
    explicit Aes(const float* cv,const float* a,const float* grid,int knots,int nx,int ny,int nz):
        gx(nx),gy(ny),gz(nz),g(grid) {
        for(int i=0;i<12;i++){
            const float x=th(a[i]);
            matrix[i]=i%4==3?.10f*x:(i%4==i/4?ex(0.6931471805599453094f*2.f*x):.25f*x);
        }
        for(int c=0;c<3;c++)for(int i=0;i<256;i++){
            const float p=(float(i)/255.f)*float(knots-1);
            const int n=std::min(static_cast<int>(p),knots-2);
            const int base=c*knots+n;
            curve[c][i]=lerp(cv[base],cv[base+1],p-n);
        }
    }
    float value(int c,Axis x,Axis y,Axis z) const {
        const auto row=[&](int sy,int sz) {
            const float* a=g+((c*gz+sz)*gy+sy)*gx;
            return lerp(a[x.l],a[x.h],x.f);
        };
        const float before=lerp(row(y.l,z.l),row(y.h,z.l),y.f);
        const float after=lerp(row(y.l,z.h),row(y.h,z.h),y.f);
        return lerp(before,after,z.f);
    }
    template<bool packed=false,bool bounded94=false,typename Grid=Grid86,bool paired124=false>
    uint32_t pixel(uint32_t word,Axis x,Axis y,float s,float strengthLocal,const Grid* grid=nullptr) const {
        const auto r=(word>>16)&255u,g0=(word>>8)&255u,b=word&255u;
        const float r0=float(r)/255.f,g1=float(g0)/255.f,b0=float(b)/255.f;
        const float cr=curve[0][r],cg=curve[1][g0],cb=curve[2][b];
        const float br=matrix[0]*cr+matrix[1]*cg+matrix[2]*cb+matrix[3];
        const float bg=matrix[4]*cr+matrix[5]*cg+matrix[6]*cb+matrix[7];
        const float bb=matrix[8]*cr+matrix[9]*cg+matrix[10]*cb+matrix[11];
        float rr=br,gg=bg,lb=bb;
        if(strengthLocal>0.f){
            const Axis z=axis(r0*.2126f+g1*.7152f+b0*.0722f,gz);
            Four86 interp[3];
            if constexpr (packed) {
                for(int q=0;q<3;q++)interp[q]=grid->sample(q,x,y,z);
            }
            const auto c=[&](int i){
                if constexpr (packed) return interp[i/4][i%4];
                else return value(i,x,y,z);
            };
            Four86 v124[3];
            if(paired124 && probe124(interp[0],v124[0]) && probe124(interp[1],v124[1]) && probe124(interp[2],v124[2])) {
                const auto paired=[&](int i){return v124[i/4][i%4];};
                const auto identity124=[](float f){return f;};
                const auto diag124=[](float t,float d){
                    const float v=0.6931471805599453094f*d*t;
                    float out;
                    return boundedEx94(v,&out)?out:ex(v);
                };
                rr=lerp(br,diag124(paired(0),1.5f)*br+.20f*identity124(paired(1))*bg+.20f*identity124(paired(2))*bb+.12f*identity124(paired(3)),strengthLocal);
                gg=lerp(bg,.20f*identity124(paired(4))*br+diag124(paired(5),1.5f)*bg+.20f*identity124(paired(6))*bb+.12f*identity124(paired(7)),strengthLocal);
                lb=lerp(bb,.20f*identity124(paired(8))*br+.20f*identity124(paired(9))*bg+diag124(paired(10),1.5f)*bb+.12f*identity124(paired(11)),strengthLocal);
            }else{
                rr=lerp(br,diag94<bounded94>(c(0),1.5f)*br+.20f*th94<bounded94>(c(1))*bg+.20f*th94<bounded94>(c(2))*bb+.12f*th94<bounded94>(c(3)),strengthLocal);
                gg=lerp(bg,.20f*th94<bounded94>(c(4))*br+diag94<bounded94>(c(5),1.5f)*bg+.20f*th94<bounded94>(c(6))*bb+.12f*th94<bounded94>(c(7)),strengthLocal);
                lb=lerp(bb,.20f*th94<bounded94>(c(8))*br+.20f*th94<bounded94>(c(9))*bg+diag94<bounded94>(c(10),1.5f)*bb+.12f*th94<bounded94>(c(11)),strengthLocal);
            }
        }
        return (word&0xff000000u)|(code(lerp(r0,rr,s))<<16)|(code(lerp(g1,gg,s))<<8)|code(lerp(b0,lb,s));
    }
    uint32_t selected(uint32_t proposal,uint32_t word,Axis x,Axis y,float s,float strengthLocal) const {
        const uint32_t mask=(proposal>>24)&7u;
        const auto r=(word>>16)&255u,g0=(word>>8)&255u,b=word&255u;
        const float r0=float(r)/255.f,g1=float(g0)/255.f,b0=float(b)/255.f;
        const float cr=curve[0][r],cg=curve[1][g0],cb=curve[2][b];
        const float br=matrix[0]*cr+matrix[1]*cg+matrix[2]*cb+matrix[3];
        const float bg=matrix[4]*cr+matrix[5]*cg+matrix[6]*cb+matrix[7];
        const float bb=matrix[8]*cr+matrix[9]*cg+matrix[10]*cb+matrix[11];
        float rr=br,gg=bg,lb=bb;
        if(strengthLocal>0.f){
            const Axis z=axis(r0*.2126f+g1*.7152f+b0*.0722f,gz);
            const auto c=[&](int i){return value(i,x,y,z);};
            if(mask&4u)rr=lerp(br,diag(c(0),1.5f)*br+.20f*th(c(1))*bg+.20f*th(c(2))*bb+.12f*th(c(3)),strengthLocal);
            if(mask&2u)gg=lerp(bg,.20f*th(c(4))*br+diag(c(5),1.5f)*bg+.20f*th(c(6))*bb+.12f*th(c(7)),strengthLocal);
            if(mask&1u)lb=lerp(bb,.20f*th(c(8))*br+.20f*th(c(9))*bg+diag(c(10),1.5f)*bb+.12f*th(c(11)),strengthLocal);
        }
        return (word&0xff000000u)|((mask&4u)?code(lerp(r0,rr,s))<<16:proposal&0xff0000u)|((mask&2u)?code(lerp(g1,gg,s))<<8:proposal&0xff00u)|((mask&1u)?code(lerp(b0,lb,s)):proposal&255u);
    }
};
static bool eligible(int k,int dx,int dy,int dz,int x,int y,int w,int rows,int fullW,int fullH,int n,float s,float l){
    return k>=2&&k<=257&&dx>=2&&dx<=64&&dy>=2&&dy<=64&&dz>=2&&dz<=32&&x>=0&&y>=0&&
      w>=1&&w<=13000&&rows>=1&&rows<=128&&fullW>=w&&fullH>=rows&&x<=fullW-w&&y<=fullH-rows&&
      n>=0&&n<=w*rows&&isfinite(s)&&isfinite(l)&&s>=0.f&&s<=1.f&&l>=0.f&&l<=1.f;
}
template<bool vectorized,bool bounded94=false>
static jint block86(
 JNIEnv* e,jclass,jfloatArray params,jint knots,jint dx,jint dy,jint dz,
 jobject src,jobject index,jobject dst,jint n,jint x,jint y,jint w,jint rows,jint fw,jint fh,jfloat s,jfloat l) {
    if(!params||!src||!index||!dst||!eligible(knots,dx,dy,dz,x,y,w,rows,fw,fh,n,s,l))return -1;
    const int curveCount=3*knots, gridCount=12*dx*dy*dz,total=curveCount+12+gridCount;
    if(e->GetArrayLength(params)!=total||e->GetDirectBufferCapacity(src)<4LL*w*rows||
       e->GetDirectBufferCapacity(index)<4LL*n||e->GetDirectBufferCapacity(dst)<4LL*n)return -2;
    const auto* srcp=static_cast<const uint32_t*>(e->GetDirectBufferAddress(src));
    const auto* indices=static_cast<const uint32_t*>(e->GetDirectBufferAddress(index));
    auto* outputs=static_cast<uint32_t*>(e->GetDirectBufferAddress(dst));
    if(!srcp||!indices||!outputs||outputs==srcp||outputs==indices)return -3;
    for(int j=0;j<n;j++)if(indices[j]>=static_cast<uint32_t>(w*rows)||(j&&indices[j]<=indices[j-1]))return -4;
    try {
        std::vector<float> p(total);
        e->GetFloatArrayRegion(params,0,total,p.data());
        if(e->ExceptionCheck())return -5;
        for(int j=0;j<total;j++)if(!isfinite(p[j]))return -6;
        Aes aes(p.data(),p.data()+curveCount,p.data()+curveCount+12,knots,dx,dy,dz);
        // Ticket-owned immutable inputs; this proof uses a bounded chunk only.
        std::vector<Axis> xs(w),ys(rows);
        for(int j=0;j<w;j++)xs[j]=axis((float(x+j)+.5f)/float(fw),dx);
        for(int j=0;j<rows;j++)ys[j]=axis((float(y+j)+.5f)/float(fh),dy);
        // Bounds follow from the checked, strictly increasing sparse indices.
        // Narrow blocks use at most three adjacent Y grid rows (18 KiB).
        if(vectorized&&dx==16&&dy==16&&dz==8&&n>=2048&&l>0.f){
            const int y0=ys[indices[0]/w].l, y1=ys[indices[n-1]/w].h;
            if(y1-y0<=2){
                const Grid86 grid(aes.g,y0,y1);
                for(int j=0;j<n;j++){
                    const uint32_t i=indices[j], r=i/w,c=i-r*w;
                    outputs[j]=aes.pixel<true,bounded94>(srcp[i],xs[c],ys[r],s,l,&grid);
                }
                return n+65536; // Private ABI, hit marker only for 1..8192 entries.
            }
        }
        for(int j=0;j<n;j++){
            const uint32_t i=indices[j], r=i/w,c=i-r*w;
            outputs[j]=aes.pixel<false,bounded94>(srcp[i],xs[c],ys[r],s,l);
        }
        return n;
    }catch(...){return -7;}
}
extern "C" JNIEXPORT jint JNICALL
Java_com_nikonlink_app_camera_gallery_studio_finish_Raw12ExactNative_repair(
 JNIEnv* e,jclass,jfloatArray params,jint knots,jint dx,jint dy,jint dz,
 jobject src,jobject index,jobject dst,jint n,jint x,jint y,jint w,jint rows,jint fw,jint fh,jfloat s,jfloat l) {
    return block86<false>(
        e,nullptr,params,knots,dx,dy,dz,src,index,dst,n,x,y,w,rows,fw,fh,s,l);
}
extern "C" JNIEXPORT jint JNICALL
Java_com_nikonlink_app_camera_gallery_studio_finish_Raw12ExactNative_repair86(
 JNIEnv* e,jclass,jfloatArray params,jint knots,jint dx,jint dy,jint dz,
 jobject src,jobject index,jobject dst,jint n,jint x,jint y,jint w,jint rows,jint fw,jint fh,jfloat s,jfloat l) {
    if(n>8192)return -1;
    return block86<true>(
        e,nullptr,params,knots,dx,dy,dz,src,index,dst,n,x,y,w,rows,fw,fh,s,l);
}
extern "C" JNIEXPORT jint JNICALL
Java_com_nikonlink_app_camera_gallery_studio_finish_Raw12ExactNative_repair94(
 JNIEnv* e,jclass,jfloatArray params,jint knots,jint dx,jint dy,jint dz,
 jobject src,jobject index,jobject dst,jint n,jint x,jint y,jint w,jint rows,jint fw,jint fh,jfloat s,jfloat l) {
    if(n>8192 || fegetround()!=FE_TONEAREST)return -1;
    return block86<true,true>(
        e,nullptr,params,knots,dx,dy,dz,src,index,dst,n,x,y,w,rows,fw,fh,s,l);
}
extern "C" JNIEXPORT jint JNICALL
Java_com_nikonlink_app_camera_gallery_studio_finish_Raw12ExactNative_repair94Scalar(
 JNIEnv* e,jclass,jfloatArray params,jint knots,jint dx,jint dy,jint dz,
 jobject src,jobject index,jobject dst,jint n,jint x,jint y,jint w,jint rows,jint fw,jint fh,jfloat s,jfloat l) {
    if(n>8192 || fegetround()!=FE_TONEAREST)return -1;
    return block86<false,true>(
        e,nullptr,params,knots,dx,dy,dz,src,index,dst,n,x,y,w,rows,fw,fh,s,l);
}
// Z79. Source and index buffers must be immutable until this call returns.
// Destination is a private, writable direct ByteBuffer. Its input words are either
// 0 (old all-channel correction) or 0x09..0x0f in the high byte plus pre-LUT RGB.
// Never pass an alpha flag to a downstream photo LUT or encoder.
extern "C" JNIEXPORT jint JNICALL
Java_com_nikonlink_app_camera_gallery_studio_finish_Raw12ExactNative_version79(
 JNIEnv*, jclass) { return 79; }

static bool overlap79(const void* a, size_t asz, const void* b, size_t bsz) {
    const uintptr_t pa = reinterpret_cast<uintptr_t>(a), pb = reinterpret_cast<uintptr_t>(b);
    return asz && bsz && (pa <= pb ? pb-pa < asz : pa-pb < bsz);
}

extern "C" JNIEXPORT jint JNICALL
Java_com_nikonlink_app_camera_gallery_studio_finish_Raw12ExactNative_repair79(
 JNIEnv* e,jclass,jfloatArray params,jint knots,jint dx,jint dy,jint dz,
 jobject src,jobject index,jobject dst,jint n,jint x,jint y,jint w,jint rows,jint fw,jint fh,jfloat s,jfloat l) {
    if(!params||!src||!index||!dst||n>8192||
       !eligible(knots,dx,dy,dz,x,y,w,rows,fw,fh,n,s,l))return -1;
    const int curveCount=3*knots, gridCount=12*dx*dy*dz,total=curveCount+12+gridCount;
    if(e->GetArrayLength(params)!=total||e->GetDirectBufferCapacity(src)<4LL*w*rows||
       e->GetDirectBufferCapacity(index)<4LL*n||e->GetDirectBufferCapacity(dst)<4LL*n)return -2;
    const auto* srcp=static_cast<const uint32_t*>(e->GetDirectBufferAddress(src));
    const auto* indices=static_cast<const uint32_t*>(e->GetDirectBufferAddress(index));
    auto* outputs=static_cast<uint32_t*>(e->GetDirectBufferAddress(dst));
    if(!srcp||!indices||!outputs||
       (reinterpret_cast<uintptr_t>(srcp)|reinterpret_cast<uintptr_t>(indices)|
        reinterpret_cast<uintptr_t>(outputs))%alignof(uint32_t)||
       overlap79(outputs,4*n,srcp,4*w*rows)||overlap79(outputs,4*n,indices,4*n)||
       overlap79(indices,4*n,srcp,4*w*rows))return -3;
    jclass cls=e->GetObjectClass(dst);
    if(!cls)return -3;
    jmethodID ro=e->GetMethodID(cls,"isReadOnly","()Z");
    e->DeleteLocalRef(cls);
    if(!ro)return -3;
    const jboolean readonly=e->CallBooleanMethod(dst,ro);
    if(e->ExceptionCheck() || readonly)return -3;
    // Check every proposal and index before overwriting any of them.
    for(int j=0;j<n;j++) {
        const uint32_t i=indices[j];
        if(i>=static_cast<uint32_t>(w*rows)||(j&&i<=indices[j-1]))return -4;
        const uint32_t word=outputs[j], marker=word>>24;
        if(word && (marker<9 || marker>15 || (srcp[i]>>24)!=255))return -8;
    }
    try {
        std::vector<float> p(total);
        e->GetFloatArrayRegion(params,0,total,p.data());
        if(e->ExceptionCheck())return -5;
        for(int j=0;j<total;j++)if(!isfinite(p[j]))return -6;
        Aes aes(p.data(),p.data()+curveCount,p.data()+curveCount+12,knots,dx,dy,dz);
        std::vector<Axis> xs(w),ys(rows);
        for(int j=0;j<w;j++)xs[j]=axis((float(x+j)+.5f)/float(fw),dx);
        for(int j=0;j<rows;j++)ys[j]=axis((float(y+j)+.5f)/float(fh),dy);
        for(int j=0;j<n;j++){
            const uint32_t i=indices[j], r=i/w,c=i-r*w;
            const uint32_t proposal=outputs[j];
            outputs[j]=proposal ? aes.selected(proposal,srcp[i],xs[c],ys[r],s,l)
                                : aes.pixel(srcp[i],xs[c],ys[r],s,l);
        }
        return n;
    }catch(...){return -7;}
}


// The Java ticket owns this private direct buffer. It stores no process pointers,
// no global state and no image data. Only the validated 16x16x8 model is eligible.
#include <new>
#include <type_traits>
struct Grid106 final {
    Four86 rows[3*8*16*16];
    explicit Grid106(const float* g) {
        for(int q=0;q<3;++q) for(int i=0;i<2048;++i){
            const float* p=g+q*8192+i;
            rows[q*2048+i]=Four86{p[0],p[2048],p[4096],p[6144]};
        }
    }
    Four86 sample(int q,Axis x,Axis y,Axis z) const {
        const auto row=[&](int sy,int sz) {
            const auto* a=rows+((q*8+sz)*16+sy)*16;
            return a[x.l]+(a[x.h]-a[x.l])*x.f;
        };
        const auto plane=[&](int sz) {
            const Four86 v=row(y.l,sz);
            return v+(row(y.h,sz)-v)*y.f;
        };
        const Four86 v=plane(z.l);
        return v+(plane(z.h)-v)*z.f;
    }
};
struct Ticket106 final {
    uint32_t tag=0;
    int knots,x=-1,y=-1,w=0,rows=0,fw=0,fh=0;
    Grid106 grid;
    Aes aes;
    Axis xs[13000],ys[128];
    Ticket106(const float* p,int k):knots(k),grid(p+k*3+12),
        aes(p,p+3*k,nullptr,k,16,16,8) {tag=0x106ae501u;}
};
static_assert(std::is_trivially_destructible_v<Ticket106> && sizeof(Ticket106)+16<=272*1024);
template<bool pair124> static jint pack124(
 JNIEnv* e,jclass,jobject memo,jfloatArray init,jint knots,
 jobject src,jobject index,jobject dst,jint n,jint x,jint y,jint w,jint rows,jint fw,jint fh,jfloat s,jfloat l) {
    if(!memo||!src||!index||!dst||n<=0||n>8192||fegetround()!=FE_TONEAREST||
       !eligible(knots,16,16,8,x,y,w,rows,fw,fh,n,s,l))return -1;
    if(e->GetDirectBufferCapacity(memo)<static_cast<jlong>(sizeof(Ticket106)+16)||
       e->GetDirectBufferCapacity(src)<4LL*w*rows||e->GetDirectBufferCapacity(index)<4LL*n||
       e->GetDirectBufferCapacity(dst)<4LL*n)return -2;
    const auto* input=static_cast<const uint32_t*>(e->GetDirectBufferAddress(src));
    const auto* idx=static_cast<const uint32_t*>(e->GetDirectBufferAddress(index));
    auto* output=static_cast<uint32_t*>(e->GetDirectBufferAddress(dst));
    auto addr=reinterpret_cast<uintptr_t>(e->GetDirectBufferAddress(memo));
    if(!input||!idx||!output||!addr||input==output||idx==output)return -3;
    for(int i=0;i<n;i++)if(idx[i]>=static_cast<uint32_t>(w*rows)||(i&&idx[i]<=idx[i-1]))return -4;
    auto* a=reinterpret_cast<Ticket106*>((addr+15)&~uintptr_t(15));
    if(init) {
        const int total=3*knots+12+12*2048;
        if(e->GetArrayLength(init)!=total)return -2;
        try{
            std::vector<float> p(total);
            e->GetFloatArrayRegion(init,0,total,p.data());
            if(e->ExceptionCheck())return -5;
            for(float v:p)if(!isfinite(v))return -6;
            a=new(a) Ticket106(p.data(),knots);
        }catch(...){return -7;}
    }
    if(a->tag!=0x106ae501u||a->knots!=knots)return -8;
    if(a->w!=w||a->x!=x||a->fw!=fw){
        for(int i=0;i<w;i++)a->xs[i]=axis((float(x+i)+.5f)/float(fw),16);
        a->w=w;a->x=x;a->fw=fw;
    }
    if(a->rows!=rows||a->y!=y||a->fh!=fh){
        for(int i=0;i<rows;i++)a->ys[i]=axis((float(y+i)+.5f)/float(fh),16);
        a->rows=rows;a->y=y;a->fh=fh;
    }
    for(int j=0;j<n;j++){
        const uint32_t i=idx[j],r=i/w,c=i-r*w;
        output[j]=a->aes.pixel<true,true,Grid106,pair124>(input[i],a->xs[c],a->ys[r],s,l,&a->grid);
    }
    return n+65536;
}
extern "C" JNIEXPORT jint JNICALL
Java_com_nikonlink_app_camera_gallery_studio_finish_Raw12ExactNative_repair106(
 JNIEnv* e,jclass cls,jobject memo,jfloatArray init,jint knots,
 jobject src,jobject index,jobject dst,jint n,jint x,jint y,jint w,jint rows,jint fw,jint fh,jfloat s,jfloat l) {
    return pack124<false>(e,cls,memo,init,knots,src,index,dst,n,x,y,w,rows,fw,fh,s,l);
}
extern "C" JNIEXPORT jint JNICALL
Java_com_nikonlink_app_camera_gallery_studio_finish_Raw12ExactNative_repair124(
 JNIEnv* e,jclass cls,jobject memo,jfloatArray init,jint knots,
 jobject src,jobject index,jobject dst,jint n,jint x,jint y,jint w,jint rows,jint fw,jint fh,jfloat s,jfloat l) {
    return pack124<true>(e,cls,memo,init,knots,src,index,dst,n,x,y,w,rows,fw,fh,s,l);
}
