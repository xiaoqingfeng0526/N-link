// Strict FP32 companion for CubeLut.packedExact, intensity 1 only.
// Table starts with 256 Kotlin-computed coordinates. All buffers private to one owner.
#include <jni.h>
#include <stdint.h>
#define MAX_BATCH 8192
#define API(name) Java_com_nikonlink_app_camera_gallery_studio_finish_PhotoBatch19_##name
static void *buf(JNIEnv *e,jobject b,int64_t n){
    if(!b||(*e)->GetDirectBufferCapacity(e,b)<n)return NULL;
    void *p=(*e)->GetDirectBufferAddress(e,b);
    return (uintptr_t)p%4?NULL:p;
}
static inline uint32_t lookup(uint32_t argb,const float *axis,int g,uint32_t *memo,int *hits){
    const uint32_t at=2*((argb*UINT32_C(2654435769))>>16);
    const int opaque=(argb>>24)==255;
    if(opaque&&memo[at]==argb){++*hits;return memo[at+1];}
    const float r=axis[(argb>>16)&255],v=axis[(argb>>8)&255],b=axis[argb&255];
    const int x=(int)r,y=(int)v,z=(int)b;
    const float i=r-x,j=v-y,k=b-z,u=1.f-i,s=1.f-j,t=1.f-k;
    const float a0=u*s*t,a1=i*s*t,a2=u*j*t,a3=i*j*t,a4=u*s*k,a5=i*s*k,a6=u*j*k,a7=i*j*k;
    const int dx=x+1<g?3:0,dy=y+1<g?3*g:0,dz=z+1<g?3*g*g:0;
    const float *d=axis+256+3*((z*g+y)*g+x);
    uint32_t out=argb&0xff000000u;
    for(int c=0;c<3;c++,d++){
        float f=d[0]*a0+d[dx]*a1+d[dy]*a2+d[dy+dx]*a3+
                d[dz]*a4+d[dz+dx]*a5+d[dz+dy]*a6+d[dz+dy+dx]*a7;
        float norm=f<0.f?0.f:(f>1.f?1.f:f);
        out|=((uint32_t)(norm*255.f+.5f))<<(16-8*c);
    }
    if(opaque){memo[at]=argb;memo[at+1]=out;}
    return out;
}
JNIEXPORT jlong JNICALL API(step19)(JNIEnv *e,jobject self,jobject image,jint count,jobject indices,
    jobject computed,jobject table,jobject cache,jint g,jint start,jint pending,jboolean scatter){
    (void)self;
    if(g<2||g>33||count<=0||count>6000000||start<0||start>=count||pending<0||pending>MAX_BATCH)return -1;
    uint32_t *pixels=buf(e,image,4LL*count),*ix=buf(e,indices,4*MAX_BATCH);
    const uint32_t *values=buf(e,computed,4*MAX_BATCH);
    const float *axis=buf(e,table,4*(256+3*g*g*g));
    uint32_t *memo=buf(e,cache,8*65536);
    if(!pixels||!ix||!values||!axis||!memo)return -1;
    int hits=0;
    if(scatter){
        for(int j=0;j<pending;j++){
            const uint32_t at=ix[j];
            if(at>=(uint32_t)count||pixels[at]!=0)return -1;
            pixels[at]=lookup(values[j],axis,g,memo,&hits);
        }
        return hits;
    }
    int end=start+MAX_BATCH<count?start+MAX_BATCH:count;
    int i=start,only=0;
    for(;i<end&&pending<MAX_BATCH;i++){
        uint32_t p=pixels[i];
        if(p==0)ix[pending++]=(uint32_t)i;
        else if((p>>24)==1){
            pixels[i]=lookup(p|0xff000000u,axis,g,memo,&hits);
            only++;
        }else if((p>>24)!=255)return -1;
    }
    return ((jlong)(i-start)<<48)|((jlong)pending<<32)|((jlong)only<<16)|hits;
}
