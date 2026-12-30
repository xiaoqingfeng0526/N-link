// Experimental N-Link display-color / local path, same algorithm boundaries as BasicTone,
// ColorPipeline, LumenColor, LocalDevelop, and SpatialDevelop. MIT upstream notices retained.
#pragma once
#include <android/bitmap.h>
#include <android/log.h>
#include <cstdint>
#include <memory>
#include <vector>
#include "nlink_export_gaussian.hpp"

namespace nlink_color {
using namespace nlink_gauss;
inline constexpr char COLOR_SHADER[]=R"COLOR(#version 310 es
layout(local_size_x=16,local_size_y=8) in;
precision highp float;
precision highp int;
layout(std430,binding=0) readonly buffer InputData { uint src[]; };
layout(std430,binding=1) writeonly buffer OutputData { uint dst[]; };
layout(std430,binding=2) readonly buffer ParamsData { float p[]; };
layout(std430,binding=3) readonly buffer ReferenceData { uint ref[]; };
uniform ivec2 shape;
uniform int post,baseX,baseY;
const vec3 y709=vec3(.2126,.7152,.0722);
const vec3 y601=vec3(.299,.587,.114);
const float PI=3.141592653589793;
float un(float t) {return clamp(t,0.0,1.0);}
vec3 s01(vec3 c){return clamp(c,0.0,1.0);}
uint q(float x){return uint(floor(un(x)*255.0+0.5));}
vec3 q8(vec3 c){return vec3(q(c.r),q(c.g),q(c.b))/255.0;}
vec3 rgba(uint c){return vec3(c&255u,(c>>8)&255u,(c>>16)&255u)/255.0;}
uvec3 bytesRGB(uint c){return uvec3(c&255u,(c>>8)&255u,(c>>16)&255u);}
uint rgbaCode(vec3 v,uint a){return a|(q(v.b)<<16)|(q(v.g)<<8)|q(v.r);}
uint argbCode(vec3 v,uint a){return a|(q(v.r)<<16)|(q(v.g)<<8)|q(v.b);}
float smooth01(float t){t=un(t);return t*t*(3.0-2.0*t);}
float lin1(float x){return x<=.04045?x/12.92:pow((x+.055)/1.055,2.4);}
float enc1(float x){return x<=.0031308?x*12.92:1.055*pow(x,1.0/2.4)-.055;}
vec3 lin(vec3 c){return vec3(lin1(c.r),lin1(c.g),lin1(c.b));}
vec3 enc(vec3 c){return vec3(enc1(c.r),enc1(c.g),enc1(c.b));}
vec3 encSigned(vec3 c){return sign(c)*enc(abs(c));}
vec3 linSigned(vec3 c){return sign(c)*lin(abs(c));}
vec3 labIn(vec3 c){
    vec3 z=vec3(dot(c,vec3(.4122214708,.5363325363,.0514459929)),
        dot(c,vec3(.2119034982,.6806995451,.1073969566)),
        dot(c,vec3(.0883024619,.2817188376,.6299787005)));
    z=sign(z)*pow(abs(z),vec3(1.0/3.0));
    return vec3(dot(z,vec3(.2104542553,.7936177850,-.0040720468)),
        dot(z,vec3(1.9779984951,-2.4285922050,.4505937099)),
        dot(z,vec3(.0259040371,.7827717662,-.8086757660)));
}
vec3 labOut(vec3 c){
    vec3 z=vec3(c.x+.3963377774*c.y+.2158037573*c.z,
        c.x-.1055613458*c.y-.0638541728*c.z,c.x-.0894841775*c.y-1.2914855480*c.z);
    z=z*z*z;
    return vec3(dot(z,vec3(4.0767416621,-3.3077115913,.2309699292)),
        dot(z,vec3(-1.2684380046,2.6097574011,-.3413193965)),
        dot(z,vec3(-.0041960863,-.7034186147,1.7076147010)));
}
float excess(vec3 c){return max(max(c.r,max(c.g,c.b))-1.0,-min(c.r,min(c.g,c.b)));}
vec3 atGamut(vec3 lab,float gray,float t){return labOut(vec3(gray+(lab.x-gray)*t,lab.yz*t));}
vec3 gamut(vec3 c){
    float outErr=excess(c);
    if(outErr<=1.e-6)return c;
    vec3 v=labIn(c);
    float d=v.x-.5;
    float x=.5+abs(d)+.4*length(v.yz);
    float gray=.5*(1.0+sign(d)*(x-sqrt(max(0.0,x*x-2.0*abs(d)))));
    float low=0.0,high=1.0;
    float lowErr=excess(atGamut(v,gray,low)),highErr=outErr;
    for(int i=0;i<10;++i){
        float m=(low+high)*.5;
        float e=excess(atGamut(v,gray,m));
        if(e<=1.e-6){low=m;lowErr=e;}else{high=m;highErr=e;}
    }
    return atGamut(v,gray,low+(high-low)*un(-lowErr/max(highErr-lowErr,1.e-12)));
}
float angle(vec2 x) {return dot(x,x)<1.e-24?0.0:mod(atan(x.y,x.x)*180.0/PI+360.0,360.0);}
float lookup(int of,float x,int n) {
    float k=clamp(x,0.0,float(n-1)); int i=min(int(k),n-2);return p[of+i]+(p[of+i+1]-p[of+i])*(k-float(i));
}
vec3 config3(int a){return vec3(p[a],p[a+1],p[a+2]);}
vec3 cubeAt(ivec3 i,int n) {return config3(32+3*(i.x+n*(i.y+n*i.z)));}
vec3 cube(vec3 c,int n){
    vec3 f=c*float(n-1);ivec3 i=ivec3(f),j=min(i+1,ivec3(n-1));
    f-=vec3(i);vec3 m=1.0-f;
    // Exact e38 node domain (3D LUT, red-fastest) and first-stage code quantization.
    return cubeAt(i,n)*(m.x*m.y*m.z)+cubeAt(ivec3(j.x,i.y,i.z),n)*(f.x*m.y*m.z)
      +cubeAt(ivec3(i.x,j.y,i.z),n)*(m.x*f.y*m.z)+cubeAt(ivec3(j.xy,i.z),n)*(f.x*f.y*m.z)
      +cubeAt(ivec3(i.xy,j.z),n)*(m.x*m.y*f.z)+cubeAt(ivec3(j.x,i.y,j.z),n)*(f.x*m.y*f.z)
      +cubeAt(ivec3(i.x,j.yz),n)*(m.x*f.y*f.z)+cubeAt(j,n)*(f.x*f.y*f.z);
}
vec3 look(vec3 c) {
    int kind=int(p[0]);
    if(kind==1)return q8(cube(c,int(p[1])));
    if(kind==2) {
        float y=dot(c,y601),t=p[32+int(floor(y*4095.0+0.5))];
        vec3 rgb=c*(y>1.e-5?t/y:0.0);float m=max(rgb.r,max(rgb.g,rgb.b));
        float gray=y<=1.e-5?1.0:(m>1.0?un((1.0-t)/max(m-t,1.e-5)):0.0);
        return q8(rgb+gray*(vec3(t)-rgb));
    }
    if(kind!=3)return c;
    vec3 x=c*255.0;
    float y=dot(x,y601);
    vec3 b=x;
    switch(int(p[2])) {
        case 1: b=x*vec3(.92,.91,.84)+y*vec3(.06,.06,.08)+vec3(14,7,5);break;
        case 2: b=x*vec3(.94,1.0,1.03)+(1.0-abs(y/127.5-1.0))*vec3(-7,6,8);break;
        case 3: b=x*.65+y*.17+vec3(27,26,25);break;
        case 4: {float g=(dot(x,vec3(.4,.48,.12))-128.0)*1.07+128.0;b=vec3(g)+(g-128.0)/48.0*vec3(1,0,-1);break;}
        case 5: b=vec3(y+(y-127.5)*.14*(1.0-abs(y/127.5-1.0)))+1.17*(x-y);break;
    }
    return q8(c+p[3]*(s01(b/255.0)-c));
}
vec2 guidePair(int at,int width,ivec2 q){
    int i=at+2*(q.y*width+q.x);
    return vec2(p[i],p[i+1]);
}
vec2 cachedGuide(ivec2 pixel,int at,ivec2 dims){
    vec2 q=clamp((vec2(pixel)+.5)*vec2(dims)/vec2(shape)-.5,vec2(0.0),vec2(dims-1));
    ivec2 s=ivec2(q),t=min(s+1,dims-1);
    vec2 f=fract(q);
    vec2 a=mix(guidePair(at,dims.x,s),guidePair(at,dims.x,ivec2(t.x,s.y)),f.x);
    vec2 b=mix(guidePair(at,dims.x,ivec2(s.x,t.y)),guidePair(at,dims.x,t),f.x);
    return mix(a,b,f.y);
}
vec3 baseTone(vec3 c,ivec2 loc){
    c=look(c);
    if(p[4]!=0.0||p[5]!=0.0||p[6]!=0.0){
        c=q8(c+p[4]*.25);
        c=q8((c-.5)*(1.0+p[5])+.5);
        float y=dot(c,y601);c=q8(y+(c-y)*(1.0+p[6]));
    }
    if(p[7]==0.0)return c;
    vec3 x=lin(c)*config3(8);
    float lum=dot(x,y709);
    float stops=0.0;
    if(p[16]>0.0){
        vec2 q=cachedGuide(loc,int(p[16]),ivec2(p[17],p[18]));
        float luma=exp2(q.x*log2(max(lum,1.0/65536.0))+q.y+p[19]*(1.0-q.x));
        float u=pow(un(luma),.45),v=1.0-u;
        stops=v*v*p[20]+u*u*u*p[21];
    }
    if(p[11]!=0.0||p[12]!=0.0) {
        float qv=pow(un(lum),.45),l=1.0-qv;
        float b=l*l*l,t=qv*qv*qv;
        stops+=b*b*p[11]+t*t*p[12];
    }
    if(stops!=0.0){float k=exp2(stops);x*=k;lum*=k;}
    x*=un(lum)/max(1.e-7,lum);
    if(p[13]!=1.0)x=linSigned((encSigned(x)-.5)*p[13]+.5);
    x=s01(gamut(x));
    if(p[14]!=1.0||p[15]!=0.0){
        vec3 l=labIn(x);
        float h=angle(l.yz),j=floor(h);
        float da=(mod(j-58.0+540.0,360.0)-180.0)/22.0;
        float db=(mod(j+1.0-58.0+540.0,360.0)-180.0)/22.0;
        float skin=1.0-.5*mix(exp(-da*da),exp(-db*db),h-j);
        l.yz*=max(0.0,p[14]+p[15]*(1.0-min(1.0,length(l.yz)/.3))*skin);
        x=gamut(labOut(l));
    }
    return enc(floor(s01(x)*65536.0+.5)/65536.0);
}
vec3 develop(uvec3 c){
    vec3 x=vec3(p[64+int(c.r)],p[320+int(c.g)],p[576+int(c.b)]);
    int mode=int(p[0]);
    if(mode==0)return q8(x);
    vec3 l=labIn(lin(x));
    if((mode&1)!=0){
        float chroma=length(l.yz),h=angle(l.yz);
        l.x*=exp2(lookup(1554,h,361)*min(chroma/.04,1.0));
        float radians=(h+lookup(832,h,361))*PI/180.0;
        l.yz=chroma*max(0.0,1.0+lookup(1193,h,361))*vec2(cos(radians),sin(radians));
    }
    if((mode&2)!=0)l.yz=vec2(0);
    if((mode&8)!=0){
        float mi=p[20],w=p[21],s=1.0-smooth01((l.x-mi+w)/(1.25*w)),
            h=smooth01((l.x-mi+w*.25)/(1.25*w));
        l+=s*config3(22)+max(0.0,1.0-s-h)*config3(25)+h*config3(28)+config3(31);
    }else if((mode&4)!=0){
        float a=un(l.x+p[20]),y=1.0-a,k=.2+.8*sin(PI*un(l.x));
        l+=k*(y*y*config3(22)+2.0*a*y*config3(25)+a*a*config3(28));
    }
    return q8(enc(s01(gamut(labOut(l)))));
}
float gridAt(int pos,ivec2 size,vec2 xy){
    vec2 pt=clamp(xy,vec2(0),vec2(size-1));ivec2 i=ivec2(pt),j=min(i+1,size-1);vec2 f=pt-vec2(i);
    float a=p[pos+i.y*size.x+i.x],b=p[pos+i.y*size.x+j.x];
    float c=p[pos+j.y*size.x+i.x],d=p[pos+j.y*size.x+j.x];
    float top=a+(b-a)*f.x,bottom=c+(d-c)*f.x;
    return top+(bottom-top)*f.y;
}
float alphaAt(int k,int i,ivec2 point){
    vec2 wh=vec2(p[2],p[3]),c=vec2(point)/max(wh-1.0,vec2(1));
    vec2 one=vec2(p[k+1],p[k+2]),two=vec2(p[k+3],p[k+4]),d=two-one;
    float a=0.0;
    switch(int(p[k])){
        case 1:a=smooth01(dot(c-one,d)/max(dot(d,d),1.e-6));break;
        case 2:a=un((1.0-length((c-(one+two)*.5)/max(abs(d)*.5,vec2(.001))))/max(p[k+5]*.01,.01));break;
        case 3:{float lum=dot(rgba(ref[i]),y709),f=max(.0001,p[k+10]*.01);
                a=smooth01((lum-p[k+8]*.01+f)/f)*smooth01((p[k+9]*.01+f-lum)/f);break;}
        case 4:{ivec2 sz=ivec2(p[k+11],p[k+12]);a=gridAt(int(p[k+13]),sz,(vec2(point)+.5)*vec2(sz)/wh-.5)/255.0;break;}
    }
    return (p[k+7]!=0.0?1.0-a:a)*p[k+6]*.01;
}
vec3 maskColor(vec3 c,int k){
    vec3 x=lin(c)*config3(k+14);
    float y=max(dot(x,y709),1.e-7);
    float shade=p[k+17],high=p[k+18],black=p[k+19],white=p[k+20];
    if(shade!=0.0||high!=0.0||black!=0.0||white!=0.0){
        float qv=pow(un(y),.45),v=1.0-qv,t=qv*qv*qv;
        if(shade!=0.0||high!=0.0)x*=exp2((shade*v*v+high*t)/65.0);
        if(black!=0.0||white!=0.0){float b=v*v*v;x*=exp2((black*b*b+white*t*t)/85.0);}
    }
    float l=max(dot(x,y709),1.e-7); x*=min(l,1.0)/l;
    if(p[k+21]!=0.0)x=linSigned((encSigned(x)-.5)*(1.0+p[k+21]/125.0)+.5);
    x=gamut(x);
    if(p[k+22]!=0.0||p[k+23]!=0.0){
        // Reference encodes and decodes without 8-bit quantization here. Calculating
        // the pair preserves the tiny-negative linear transfer definition.
        vec3 lab=labIn(lin(enc(x)));float a=p[k+23]*.005;
        lab.yz=mat2(cos(a),sin(a),-sin(a),cos(a))*lab.yz*(1.0+p[k+22]*.01);
        x=gamut(labOut(lab));
    }
    return enc(x);
}
vec3 optics(vec3 display,ivec2 point,int pixel){
    int o=int(p[16]);if(o<=0)return display;
    vec3 c=vec3(p[o+12+int(q(display.r))],p[o+12+int(q(display.g))],p[o+12+int(q(display.b))]);
    vec3 x=c;
    int ac=int(p[o+3]),ar=int(p[o+4]);int count=ac*ar;
    int bc=int(p[o+6]),br=int(p[o+7]);
    const int header=12+256+65537;
    if(ac>0){
        uvec3 v=bytesRGB(ref[pixel]);
        vec3 a=vec3(p[o+12+int(v.r)],p[o+12+int(v.g)],p[o+12+int(v.b)]);
        float peak=max(max(a.r,max(a.g,a.b)),1.20*dot(a,y709));
        float center=smooth01((peak-.48)/(1.0-.48));
        float step=p[o+5];vec2 g=(vec2(point)-(step-1.0)*.5)/step;
        float first=gridAt(o+header,ivec2(ac,ar),g),second=gridAt(o+header+count,ivec2(ac,ar),g);
        float s=(max(0.0,first-center*.20)*1.45+max(0.0,second-center*.08)*.85)*p[o];
        c+=s*vec3(.55,.24,.045)*p[o+2];
    }
    if(bc>0){
        float y=p[o+1]*(1.0-.8*smooth01((max(c.r,max(c.g,c.b))-.25)/.75));
        float step=p[o+8];vec2 g=(vec2(point)-(step-1.0)*.5)/step;
        int b=o+header+2*count;int n=bc*br;
        c+=y*vec3(gridAt(b,ivec2(bc,br),g),gridAt(b+n,ivec2(bc,br),g),gridAt(b+2*n,ivec2(bc,br),g));
    }
    if(all(equal(c,x)))return display;
    ivec3 k=ivec3(floor(clamp(c,0.0,1.0)*65536.0+.5));
    int d=o+12+256;
    return vec3(p[d+k.r],p[d+k.g],p[d+k.b])/255.0;
}
vec3 finishColor(vec3 c,ivec2 g){
    if(p[4]!=0.0){
        vec2 uv=vec2(g)/max(vec2(p[2],p[3])-1.0,vec2(1));
        float radius=length((uv-vec2(p[9],p[10]))/vec2(p[11],p[12]))/1.41421356;
        float edge=smooth01((radius-p[5])/p[6]);
        if(p[4]<0.0){
            float s=exp2(edge*p[4]/55.0);
            if(p[8]==0.0)c*=s;
            else{
                float keep=smooth01((dot(lin(c),y709)-.4)/.6)*p[8]/100.0;
                if(keep==0.0)c*=s;
                else c=enc(mix(lin(c*s),lin(c),keep));
            }
        }else c+=(1.0-c)*(edge*p[4]/170.0);
    }
    if(p[7]>0.0){
        ivec2 sz=ivec2(p[13],p[14]);
        float v=gridAt(int(p[15]),sz,(vec2(g)+.5)*vec2(sz)/vec2(p[2],p[3])-.5);
        float lum=(c.r+c.g+c.b)/3.0;
        c+=v*(.35+.65*4.0*lum*(1.0-lum))*p[7]/2200.0;
    }
    return c;
}
void main(){
    ivec2 loc=ivec2(gl_GlobalInvocationID.xy);
    if(any(greaterThanEqual(loc,shape)))return;
    int i=loc.y*shape.x+loc.x;uint code=src[i],a=code&0xff000000u;
    if(post!=1&&post!=3){vec3 color=baseTone(rgba(code),loc);dst[i]=post==2?argbCode(color,a):rgbaCode(color,a);return;}
    vec3 c=develop(bytesRGB(code));
    ivec2 g=loc+ivec2(baseX,baseY);
    for(int j=0;j<int(p[1]);++j){
        int k=1915+24*j;
        float v=alphaAt(k,i,g);
        if(v!=0.0)c=q8(c+v*(maskColor(c,k)-c));
    }
    vec3 finalColor=finishColor(optics(c,g,i),g);dst[i]=post==3?rgbaCode(finalColor,a):argbCode(finalColor,a);
}
)COLOR";

struct LockedBitmap {
    JNIEnv* env; jobject bitmap; AndroidBitmapInfo info{}; void* data=nullptr;
    LockedBitmap(JNIEnv* e,jobject b):env(e),bitmap(b) {
        check(bitmap&&AndroidBitmap_getInfo(env,bitmap,&info)==ANDROID_BITMAP_RESULT_SUCCESS &&
             info.format==ANDROID_BITMAP_FORMAT_RGBA_8888 && info.width>0 && info.height>0 &&
             info.stride==info.width*4,"invalid packed RGBA band");
        check(AndroidBitmap_lockPixels(env,bitmap,&data)==ANDROID_BITMAP_RESULT_SUCCESS && data!=nullptr,"RGBA lock");
    }
    ~LockedBitmap(){if(data)AndroidBitmap_unlockPixels(env,bitmap);}
};

struct Color {
    // Only instantiated by the opt-in pair session. Normal dispatch never reads a clock for this.
    struct ReadTiming53 {
        long long calls=0,done=0,nativeNs=0,signalNs=0,waitNs=0,deleteNs=0;
        long long mapNs=0,copyNs=0,unmapNs=0;
    };
    Engine* shared;
    GLuint program=0;
    std::array<GLuint,5> bufs{}; // src,dst,base recipe,post recipe,luminance reference
    std::array<GLsizeiptr,5> capacities{};
    std::array<jlong,12> stat{}; // init/upload/enqueue/wait/read/base/post/fail/pixels/up bytes/down bytes/native copy
    GLint sh=-1,mode=-1,start=-1,startX=-1;
    explicit Color(Engine* e):shared(e){}
    ~Color(){
        if(shared&&eglGetCurrentContext()==shared->c&&shared->c!=EGL_NO_CONTEXT){
            glDeleteBuffers(bufs.size(),bufs.data());if(program)glDeleteProgram(program);
        }
    }
    static void recordShader(GLuint item,bool compile) {
        std::array<char,1536> msg{};
        if(compile)glGetShaderInfoLog(item,msg.size(),nullptr,msg.data());
        else glGetProgramInfoLog(item,msg.size(),nullptr,msg.data());
        __android_log_print(ANDROID_LOG_WARN,"NLinkColorGpu","%s %s",compile?"compile":"link",msg.data());
    }
    void context() {
        check(shared && !shared->disabled && shared->c!=EGL_NO_CONTEXT &&
             shared->owner==std::this_thread::get_id() && eglGetCurrentContext()==shared->c,"color context unavailable");
    }
    void reserve(int index,GLsizeiptr bytes) {
        check(bytes>0 && bytes<=shared->limit && bytes<=16*1024*1024,"color buffer budget");
        glBindBuffer(GL_SHADER_STORAGE_BUFFER,bufs[index]);
        if(bytes>capacities[index]){
            glBufferData(GL_SHADER_STORAGE_BUFFER,bytes,nullptr,GL_DYNAMIC_DRAW);gl_check("color allocation");
            capacities[index]=bytes;
        }
    }
    void config(JNIEnv* env,jfloatArray a,int k){
        if(!a)return;
        auto n=env->GetArrayLength(a);
        check(n>=32&&n<=4000000,"color config size");
        std::vector<jfloat> v(n);
        env->GetFloatArrayRegion(a,0,n,v.data());
        check(!env->ExceptionCheck(),"color config read");
        reserve(k,GLsizeiptr(n)*sizeof(float));
        glBufferSubData(GL_SHADER_STORAGE_BUFFER,0,GLsizeiptr(n)*sizeof(float),v.data());
        gl_check("color config transfer");
        stat[9]+=GLsizeiptr(n)*sizeof(float);
    }
    void init(JNIEnv* e,jfloatArray base,jfloatArray post) {
        auto begun=Ns::now();context();
        GLint blocks=0;glGetIntegerv(GL_MAX_COMPUTE_SHADER_STORAGE_BLOCKS,&blocks);
        check(blocks>=4,"color storage bindings");
        GLuint s=glCreateShader(GL_COMPUTE_SHADER);
        const char* source=COLOR_SHADER;glShaderSource(s,1,&source,nullptr);glCompileShader(s);
        GLint ok=0;glGetShaderiv(s,GL_COMPILE_STATUS,&ok);
        if(!ok){recordShader(s,true);glDeleteShader(s);throw std::runtime_error("color compute shader");}
        program=glCreateProgram();glAttachShader(program,s);glLinkProgram(program);glDeleteShader(s);
        glGetProgramiv(program,GL_LINK_STATUS,&ok);
        if(!ok){recordShader(program,false);throw std::runtime_error("color program link");}
        sh=glGetUniformLocation(program,"shape");mode=glGetUniformLocation(program,"post");start=glGetUniformLocation(program,"baseY");startX=glGetUniformLocation(program,"baseX");
        check(sh>=0&&mode>=0&&start>=0&&startX>=0,"color uniform layout");glGenBuffers(bufs.size(),bufs.data());gl_check("color init");
        config(e,base,2);config(e,post,3);
        stat[0]+=span(begun);
    }
    GLuint submitBase(const LockedBitmap& bmp) {
        context();auto up=Ns::now();const int w=bmp.info.width,h=bmp.info.height;
        auto size=GLsizeiptr(w)*h*4;
        reserve(0,size);glBufferSubData(GL_SHADER_STORAGE_BUFFER,0,size,bmp.data);
        gl_check("resident base upload");stat[1]+=span(up);stat[9]+=size;
        enqueue(bufs[0],w,h,nullptr,false,0);
        stat[5]++;stat[8]+=GLsizeiptr(w)*h;
        return bufs[1];
    }
    template<class Read>
    void apply(const LockedBitmap& bmp,LockedBitmap* ref,bool late,int y,Read reader,bool javaCodes=false,int x=0) {
        context();
        const auto begun=Ns::now();
        const auto w=bmp.info.width,h=bmp.info.height;
        auto size=GLsizeiptr(w)*h*4;
        reserve(0,size);glBufferSubData(GL_SHADER_STORAGE_BUFFER,0,size,bmp.data);
        gl_check("color source upload");stat[1]+=span(begun);stat[9]+=size;
        dispatch(bufs[0],w,h,ref,late,y,reader,javaCodes,x);
    }
    void enqueue(GLuint source,int w,int h,LockedBitmap* ref,bool late,int y,bool javaCodes=false,int x=0,GLsizeiptr pairOffset=-1) {
        context();
        auto size=GLsizeiptr(w)*h*4;
        const auto begun=Ns::now();
        if(pairOffset<0)reserve(1,size);
        else check(late&&!ref&&!javaCodes&&!x&&size>0&&pairOffset<=capacities[1]-size,"pair48 color binding");
        if(ref){
            check(ref->info.width==w&&ref->info.height==h,"invalid reference shape");
            reserve(4,size);
            glBufferSubData(GL_SHADER_STORAGE_BUFFER,0,size,ref->data);
        }
        gl_check("color upload");stat[1]+=span(begun);stat[9]+=ref?size:0;
        const auto queued=Ns::now();
        glUseProgram(program);glUniform2i(sh,w,h);glUniform1i(mode,late?1:(javaCodes?2:0));glUniform1i(start,y);glUniform1i(startX,x);
        glBindBufferBase(GL_SHADER_STORAGE_BUFFER,0,source);
        if(pairOffset<0)glBindBufferBase(GL_SHADER_STORAGE_BUFFER,1,bufs[1]);
        else glBindBufferRange(GL_SHADER_STORAGE_BUFFER,1,bufs[1],pairOffset,size);
        glBindBufferBase(GL_SHADER_STORAGE_BUFFER,2,bufs[late?3:2]);glBindBufferBase(GL_SHADER_STORAGE_BUFFER,3,ref?bufs[4]:source);
        glDispatchCompute((w+15)/16,(h+7)/8,1);
        glMemoryBarrier(GL_SHADER_STORAGE_BARRIER_BIT|GL_BUFFER_UPDATE_BARRIER_BIT);
        gl_check("color dispatch");stat[2]+=span(queued);
    }
    template<class Read>
    void dispatch(GLuint source,int w,int h,LockedBitmap* ref,bool late,int y,Read reader,bool javaCodes=false,int x=0) {
        enqueue(source,w,h,ref,late,y,javaCodes,x);
        finishDispatch(w,h,late,reader);
    }
    template<bool Profile53=false,class Read>
    void finishDispatch(int w,int h,bool late,Read reader,ReadTiming53* timer=nullptr) {
        Ns::time_point t53;
        const auto size=GLsizeiptr(w)*h*4;
        if constexpr(Profile53)t53=Ns::now();
        GLsync fence=glFenceSync(GL_SYNC_GPU_COMMANDS_COMPLETE,0);
        if constexpr(Profile53)timer->signalNs+=span(t53);
        check(fence!=nullptr,"color GL fence");
        auto wait=Ns::now();
        if constexpr(Profile53)t53=Ns::now();
        auto status=glClientWaitSync(fence,GL_SYNC_FLUSH_COMMANDS_BIT,2000000000ULL);
        if constexpr(Profile53)timer->waitNs+=span(t53);
        if constexpr(Profile53)t53=Ns::now();
        glDeleteSync(fence);
        if constexpr(Profile53)timer->deleteNs+=span(t53);
        stat[3]+=span(wait);
        check(status==GL_CONDITION_SATISFIED||status==GL_ALREADY_SIGNALED,"color GPU timeout");
        auto read=Ns::now();
        glBindBuffer(GL_SHADER_STORAGE_BUFFER,bufs[1]);
        if constexpr(Profile53)t53=Ns::now();
        const auto map=glMapBufferRange(GL_SHADER_STORAGE_BUFFER,0,size,GL_MAP_READ_BIT);
        if constexpr(Profile53)timer->mapNs+=span(t53);
        check(map!=nullptr,"color GL readback");
        auto copy=Ns::now();
        reader(map,size);
        stat[11]+=span(copy);
        if constexpr(Profile53)t53=Ns::now();
        const auto ok53=glUnmapBuffer(GL_SHADER_STORAGE_BUFFER);
        if constexpr(Profile53)timer->unmapNs+=span(t53);
        check(ok53,"color unmap");
        gl_check("color readback");
        stat[4]+=span(read);stat[late?6:5]++;stat[8]+=GLsizeiptr(w)*h;stat[10]+=size;
    }
};
}
