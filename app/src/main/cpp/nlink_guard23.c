// Strict FP64 pass over the pixels explicitly declined by the GLES BasicTone pass.
// No exposure approximation, contraction, relaxed arithmetic or altered colour tables.
#include <jni.h>
#include <math.h>
#include <stdint.h>
#define TILE 2048
#define MAX_EDGE 512
static inline double base(const double *a,int x,int u,int v,double tx,double ty) {
    double p=a[x], q=a[x+u];
    return p+(q-p)*tx + ((a[v+x]+(a[v+x+u]-a[v+x])*tx)-(p+(q-p)*tx))*ty;
}
static inline double unit(double v){return v<0?0:(v>1?1:v);}
// Match BasicTone.gamutSparse25, including the exact number of bisections.
// A decision near a branch or quantization boundary goes back to Kotlin.
typedef struct { double r,g,b; } Triple;
static inline Triple rgb_at(double L,double a,double b) {
    double l=L+.3963377774*a+.2158037573*b;
    double m=L-.1055613458*a-.0638541728*b;
    double s=L-.0894841775*a-1.2914855480*b;
    l=l*l*l; m=m*m*m; s=s*s*s;
    return (Triple){4.0767416621*l-3.3077115913*m+.2309699292*s,
                    -1.2684380046*l+2.6097574011*m-.3413193965*s,
                    -.0041960863*l-.7034186147*m+1.7076147010*s};
}
static inline double excess(Triple v) {
    return fmax(fmax(fmax(v.r,v.g),v.b)-1,-fmin(fmin(v.r,v.g),v.b));
}
static inline int fit(double *r,double *g,double *v){
    double hiErr=excess((Triple){*r,*g,*v});
    if(fabs(hiErr-1.e-6)<1.e-10)return 0;
    if(hiErr<=1.e-6)return 1;
    const double l=cbrt(.4122214708 * (*r)+.5363325363 * (*g)+.0514459929 * (*v));
    const double m=cbrt(.2119034982 * (*r)+.6806995451 * (*g)+.1073969566 * (*v));
    const double s=cbrt(.0883024619 * (*r)+.2817188376 * (*g)+.6299787005 * (*v));
    const double L=.2104542553*l+.7936177850*m-.0040720468*s;
    const double a=1.9779984951*l-2.4285922050*m+.4505937099*s;
    const double b=.0259040371*l+.7827717662*m-.8086757660*s;
    const double d=L-.5, x=.5+fabs(d)+.4*hypot(a,b);
    const double disc=x*x-2*fabs(d);
    if(fabs(d)<1e-10 || disc<1e-10)return 0;
    const double gray=.5*(1+(d<0?-1:1)*(x-sqrt(disc)));
    double lo=0,hi=1,loErr=excess(rgb_at(gray,0,0));
    for(int k=0;k<10;++k){
        const double t=(lo+hi)/2;
        const double e=excess(rgb_at(gray+(L-gray)*t,a*t,b*t));
        if(fabs(e-1.e-6)<1.e-10)return 0;
        if(e<=1.e-6){lo=t;loErr=e;}else{hi=t;hiErr=e;}
    }
    if(hiErr-loErr<1e-7)return 0;
    const double t=lo+(hi-lo)*unit(-loErr/(hiErr-loErr));
    const Triple result=rgb_at(gray+(L-gray)*t,a*t,b*t);
    *r=result.r;*g=result.g;*v=result.b;
    return isfinite(*r)&&isfinite(*g)&&isfinite(*v);
}
static inline int code(double v,const uint8_t *enc) {
    const double z=unit(v)*65536.0;
    // Leave any last-bit ambiguity at a half-step to the reference implementation.
    const double f=floor(z);
    if(fabs((z-f)-.5)<1e-6)return -1;
    return enc[(int)(z+.5)];
}
/* Strict pairwise FP64: one lane per pixel, no horizontal arithmetic.
 * Only finite, strictly over-gamut, positive inputs enter.  The original
 * scalar fit handles endpoint guards, odd tails and ambiguous rays. */
typedef double Pair __attribute__((ext_vector_type(2)));
typedef struct { Pair r,g,b; } PairRgb;
typedef struct { double L,a,b,gray,loErr,hiErr; } Ray;
static inline int prepare_ray(Triple p,Ray *ray){
    double r=p.r,g=p.g,v=p.b;
    const double l=cbrt(.4122214708*r+.5363325363*g+.0514459929*v);
    const double m=cbrt(.2119034982*r+.6806995451*g+.1073969566*v);
    const double s=cbrt(.0883024619*r+.2817188376*g+.6299787005*v);
    const double L=.2104542553*l+.7936177850*m-.0040720468*s;
    const double a=1.9779984951*l-2.4285922050*m+.4505937099*s;
    const double b=.0259040371*l+.7827717662*m-.8086757660*s;
    const double d=L-.5,x=.5+fabs(d)+.4*hypot(a,b);
    const double disc=x*x-2*fabs(d);
    if(!(fabs(d)>=1e-10 && disc>=1e-10))return 0;
    const double gray=.5*(1+(d<0?-1:1)*(x-sqrt(disc)));
    *ray=(Ray){L,a,b,gray,excess(rgb_at(gray,0,0)),excess(p)};
    return 1;
}
static inline PairRgb at23(Pair L,Pair a,Pair b){
    Pair l=L+.3963377774*a+.2158037573*b;
    Pair m=L-.1055613458*a-.0638541728*b;
    Pair s=L-.0894841775*a-1.2914855480*b;
    l=l*l*l; m=m*m*m; s=s*s*s;
    return (PairRgb){4.0767416621*l-3.3077115913*m+.2309699292*s,
                     -1.2684380046*l+2.6097574011*m-.3413193965*s,
                     -.0041960863*l-.7034186147*m+1.7076147010*s};
}
// Operands are finite. Preserve the scalar operation tree and the order of ties.
static inline Pair larger(Pair x,Pair y){return x>y?x:y;}
static inline Pair smaller(Pair x,Pair y){return x<y?x:y;}
static inline Pair excess23(PairRgb p){
    return larger(larger(larger(p.r,p.g),p.b)-1.,-smaller(smaller(p.r,p.g),p.b));
}
static inline int fit23(Triple *left,Triple *right){
    Ray x,y;
    if(!prepare_ray(*left,&x)||!prepare_ray(*right,&y))return 0;
    const Pair gray={x.gray,y.gray}, L={x.L,y.L}, a={x.a,y.a}, b={x.b,y.b};
    const Pair delta=L-gray;
    Pair lo={0.,0.},hi={1.,1.},loErr={x.loErr,y.loErr},hiErr={x.hiErr,y.hiErr};
    Pair distance={2.,2.};
    #pragma clang loop unroll(disable)
    for(int k=0;k<10;++k){
        const Pair t=(lo+hi)*.5;
        const Pair e=excess23(at23(gray+delta*t,a*t,b*t));
        const Pair err=e-1.e-6;
        distance=smaller(distance,larger(err,-err));
        lo=e<=1.e-6?t:lo;
        hi=e<=1.e-6?hi:t;
        loErr=e<=1.e-6?e:loErr;
        hiErr=e<=1.e-6?hiErr:e;
    }
    const Pair gap=hiErr-loErr;
    if(distance[0]<1.e-10||distance[1]<1.e-10||gap[0]<1.e-7||gap[1]<1.e-7)return 0;
    const Pair t=lo+(hi-lo)*smaller(1.+lo*0.,larger(0.*lo,-loErr/gap));
    const PairRgb result=at23(gray+delta*t,a*t,b*t);
    *left=(Triple){result.r[0],result.g[0],result.b[0]};
    *right=(Triple){result.r[1],result.g[1],result.b[1]};
    return 1;
}
static inline uint32_t emit23(jint *dst,int i,Triple p,const uint8_t *enc,int fitted){
    if(!fitted&&!fit(&p.r,&p.g,&p.b))return 0;
    int r=code(p.r,enc),g=code(p.g,enc),b=code(p.b,enc);
    if(r<0||g<0||b<0)return 0;
    dst[i]=(jint)(0xff000000u|(r<<16)|(g<<8)|b);
    return 1;
}

JNIEXPORT jlong JNICALL Java_com_nikonlink_app_camera_gallery_studio_finish_CodedGuard23_repair(
    JNIEnv *env,jobject self,jintArray dst,jintArray src,jint w,jint h,jint top,jint n,jint parity,
    jint gw,jint gh,jdoubleArray ga,jdoubleArray gb,jdoubleArray parameters,jobject encoding,jlongArray meter){
    if(!meter||(*env)->GetArrayLength(env,meter)!=3)return -1;
    jlong counters[3]={0};
    (void)self;
    if(w<=0||w>65536||h<=0||h>100000000||n<=0||n>4096||((int64_t)w*n)>6000000||top<0||top>h-n||parity<0||parity>1||
       gw<1||gw>MAX_EDGE||gh<1||gh>MAX_EDGE||!dst||!src||!parameters||!ga||!gb||!encoding||
       (*env)->GetArrayLength(env,dst)<w*n||(*env)->GetArrayLength(env,src)<w*n||
       (*env)->GetArrayLength(env,ga)!=gw*gh||(*env)->GetArrayLength(env,gb)!=gw*gh||
       (*env)->GetArrayLength(env,parameters)!=773||(*env)->GetDirectBufferCapacity(env,encoding)!=65537)return -1;
    const uint8_t *enc=(*env)->GetDirectBufferAddress(env,encoding);
    if(!enc)return -1;
    double t[773], a[2*MAX_EDGE], b[2*MAX_EDGE];
    jint in[TILE], out[TILE];
    (*env)->GetDoubleArrayRegion(env,parameters,0,773,t);
    if((*env)->ExceptionCheck(env))return -1;
    const double ev=t[768],sh=t[769],hi=t[770],bl=t[771],wh=t[772];
    int prev=-1;
    uint32_t seen=0,done=0;
    for(int y=parity;y<n;y+=2){
        double yy=unit((y+top+.5)/h)*gh-.5;
        yy=fmin(gh-1,fmax(0,yy));
        int j=(int)yy, stride=j+1==gh?0:gw;
        if(prev!=j){
            (*env)->GetDoubleArrayRegion(env,ga,j*gw,gw+stride,a);
            if((*env)->ExceptionCheck(env))return -1;
            (*env)->GetDoubleArrayRegion(env,gb,j*gw,gw+stride,b);
            if((*env)->ExceptionCheck(env))return -1;
            prev=j;
        }
        for(int start=0;start<w;start+=TILE){
            int len=w-start<TILE?w-start:TILE, offset=y*w+start;
            (*env)->GetIntArrayRegion(env,dst,offset,len,out);
            if((*env)->ExceptionCheck(env))return -1;
            int k=0;
            for(;k<len&&out[k]!=0;k++){}
            if(k==len)continue;
            (*env)->GetIntArrayRegion(env,src,offset,len,in);
            if((*env)->ExceptionCheck(env))return -1;
            int pending=-1; Triple saved={0};
            for(;k<len;k++){
                if(out[k])continue;
                seen++;
                const uint32_t rgb=(uint32_t)in[k];
                if((rgb>>24)!=255)continue;
                double r=t[(rgb>>16)&255],g=t[256+((rgb>>8)&255)],blue=t[512+(rgb&255)];
                double l=.2126*r+.7152*g+.0722*blue;
                double xx=fmin(gw-1,fmax(0,((start+k+.5)/w)*gw-.5));
                int i=(int)xx, next=i+1==gw?0:1;
                double m=base(a,i,next,stride,xx-i,yy-j);
                double bias=base(b,i,next,stride,xx-i,yy-j);
                double local=pow(2.0,m*(log(fmax(l,1.0/65536.0))/0x1.62e42fefa39efp-1)+bias+ev*(1-m));
                if(!isfinite(local))continue;
                double q=pow(unit(local),.45);
                double stops=(1-q)*(1-q)*sh+q*q*q*hi;
                if(bl!=0||wh!=0){
                    double z=pow(unit(l),.45),lo=(1-z)*(1-z)*(1-z),high=z*z*z;
                    stops+=lo*lo*bl+high*high*wh;
                }
                if(stops!=0){
                    double gain=pow(2.,stops);
                    r*=gain;g*=gain;blue*=gain;l*=gain;
                }
                double scale=unit(l)/fmax(1e-7,l);
                r*=scale;g*=scale;blue*=scale;
                if(!isfinite(r)||!isfinite(g)||!isfinite(blue))continue;
                Triple p={r,g,blue};
                const double hiR=fmax(fmax(r,g),blue);
                if(!(hiR>1.00000101&&hiR<=8192&&r>=0&&g>=0&&blue>=0)){
                    done+=emit23(out,k,p,enc,0);
                    continue;
                }
                ++counters[0];
                if(pending<0){pending=k;saved=p;continue;}
                const int fitted=fit23(&saved,&p);
                if(fitted)counters[1]+=2;else counters[2]+=2;
                done+=emit23(out,pending,saved,enc,fitted);
                done+=emit23(out,k,p,enc,fitted);
                pending=-1;
            }
            if(pending>=0)done+=emit23(out,pending,saved,enc,0);
            (*env)->SetIntArrayRegion(env,dst,offset,len,out);
            if((*env)->ExceptionCheck(env))return -1;
        }
    }
    (*env)->SetLongArrayRegion(env,meter,0,3,counters);
    return ((jlong)seen<<32)|done;
}
