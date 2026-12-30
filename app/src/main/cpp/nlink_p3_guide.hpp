#pragma once
// Preview-only target. Area weights, reflected windows and coefficient equations match the
// authoritative CPU BasicTone guide. FP32 storage is intentionally limited to the drag path.
namespace nlink_p3_guide {
using namespace nlink_color;
static const char* AREA=R"G(#version 310 es
layout(local_size_x=16,local_size_y=8) in;
precision highp float;precision highp int;
layout(std430,binding=0) readonly buffer In { uint src[]; };
layout(std430,binding=1) writeonly buffer Out { vec2 tmp[]; };
layout(std430,binding=2) readonly buffer Linear { float table[]; };
uniform ivec2 shape,grid;
void main(){
    ivec2 d=ivec2(gl_GlobalInvocationID.xy);
    if(any(greaterThanEqual(d,grid)))return;
    vec2 s=vec2(shape)/vec2(grid);
    vec2 a=vec2(d)*s,b=vec2(d+1)*s;
    ivec2 lo=max(ivec2(0),ivec2(floor(a)));
    ivec2 hi=min(shape,ivec2(ceil(b)));
    float sum=0.;
    for(int y=lo.y;y<hi.y;++y){
        float wy=max(0.,min(b.y,float(y+1))-max(a.y,float(y)));
        for(int x=lo.x;x<hi.x;++x){
            float wx=max(0.,min(b.x,float(x+1))-max(a.x,float(x)));
            uint c=src[y*shape.x+x];
            vec3 v=vec3(table[int(c&255u)],table[int((c>>8)&255u)],table[int((c>>16)&255u)]);
            sum+=dot(v,vec3(.2126,.7152,.0722))*wx*wy;
        }
    }
    float v=log2(max(1./65536.,sum/(s.x*s.y)));
    tmp[d.y*grid.x+d.x]=vec2(v,v*v);
}
)G";
static const char* BOX=R"G(#version 310 es
layout(local_size_x=64) in;
precision highp float;precision highp int;
layout(std430,binding=0) readonly buffer In { vec2 src[]; };
layout(std430,binding=1) writeonly buffer Out { vec2 dst[]; };
layout(std430,binding=2) readonly buffer Logs { vec2 orig[]; };
uniform ivec2 grid;
uniform int radius,axis,toCoefficients;
shared vec2 line[160];
int reflectAt(int k,int n) {
   if(n<=1)return 0;
   uint period=2u*uint(n);
   uint ordinal=k<0?uint(-(k+1)):uint(k);
   uint r=ordinal%period;
   return int(min(r,period-1u-r));
}
void main(){
   int lane=int(gl_LocalInvocationID.x),origin=64*int(gl_WorkGroupID.x);
   int side=int(gl_WorkGroupID.y),n=axis==0?grid.x:grid.y;
   int stride=axis==0?1:grid.x,base=axis==0?side*grid.x:side;
   for(int k=lane;k<64+2*radius;k+=64)
       line[k]=src[base+reflectAt(origin+k-radius,n)*stride];
   barrier();
   if(origin+lane>=n)return;
   vec2 v=vec2(0.);
   for(int k=0;k<=2*radius;++k)v+=line[lane+k];
   v/=float(2*radius+1);
   if(toCoefficients!=0){
      float variance=max(0.,v.y-v.x*v.x),a=variance/(variance+.05);
      v=vec2(a,v.x*(1.-a));
   }
   dst[base+(origin+lane)*stride]=v;
}
)G";
inline std::string recipeShader(){
    std::string s=COLOR_SHADER;
    auto replace=[&](const std::string& a,const std::string& b){
        auto at=s.find(a);check(at!=std::string::npos,"P3 guide kernel source mismatch");s.replace(at,a.size(),b);
    };
    replace("return vec2(p[i],p[i+1]);","return vec2(uintBitsToFloat(ref[i]),uintBitsToFloat(ref[i+1]));");
    replace("if(p[16]>0.0){","if(p[16]!=0.0){");
    replace("cachedGuide(loc,int(p[16]),","cachedGuide(loc,0,");
    replace("vec3 baseTone(vec3 c,ivec2 loc){","vec3 preBaseTone(vec3 c){");
    replace("    if(p[7]==0.0)return c;", "    return c;\n}\nvec3 baseTone(vec3 c,ivec2 loc){\n"
        "    if(post!=5)c=preBaseTone(c);\n    if(p[7]==0.0)return c;");
    replace("    if(post!=1&&post!=3){","    if(post==4){dst[i]=rgbaCode(preBaseTone(rgba(code)),a);return;}\n    if(post!=1&&post!=3){");
    return s;
}
struct Guide {
    GLuint pre=0, recipe=0, area=0, box=0, lut=0;
    std::array<GLuint,2> data{};
    int w,h,gw,gh,r;
    Guide(int x,int y):w(x),h(y) {
        double scale=std::min(1.,512./std::max(w,h));
        gw=std::max(1,int(std::floor(w*scale+.5)));gh=std::max(1,int(std::floor(h*scale+.5)));
        r=std::max(2,int(std::floor(std::min(gw,gh)/20.+.5)));
    }
    ~Guide(){
        if(pre)glDeleteBuffers(1,&pre);if(lut)glDeleteBuffers(1,&lut);
        if(data[0])glDeleteBuffers(data.size(),data.data());
        if(area)glDeleteProgram(area);if(box)glDeleteProgram(box);if(recipe)glDeleteProgram(recipe);
    }
    void init(bool preparation){
        if(!recipe){
            check(gw*gh<=512*512&&64+2*r<=160,"preview guide budget");
            recipe=nlink_live_detail::make(recipeShader());area=nlink_live_detail::make(AREA);box=nlink_live_detail::make(BOX);
            glGenBuffers(data.size(),data.data());
            for(auto b:data){nlink_live_detail::bind(1,b);glBindBuffer(GL_SHADER_STORAGE_BUFFER,b);glBufferData(GL_SHADER_STORAGE_BUFFER,gw*gh*8,nullptr,GL_DYNAMIC_DRAW);}
            std::array<float,256> v{};
            for(int i=0;i<256;++i){double x=i/255.;v[i]=float(x<=.04045?x/12.92:std::pow((x+.055)/1.055,2.4));}
            glGenBuffers(1,&lut);glBindBuffer(GL_SHADER_STORAGE_BUFFER,lut);glBufferData(GL_SHADER_STORAGE_BUFFER,sizeof(v),v.data(),GL_STATIC_DRAW);
            gl_check("P3 guide init");
        }
        if(preparation&&!pre){
            glGenBuffers(1,&pre);glBindBuffer(GL_SHADER_STORAGE_BUFFER,pre);glBufferData(GL_SHADER_STORAGE_BUFFER,w*h*4,nullptr,GL_DYNAMIC_DRAW);
            gl_check("P3 guide pre-look buffer");
        }
    }
    void use(GLuint src,GLuint dst,GLuint param,int mode){
        auto p=recipe;glUseProgram(p);nlink_live_detail::b2(p,"shape",w,h);
        nlink_live_detail::b1(p,"post",mode);nlink_live_detail::b1(p,"baseY",0);
        nlink_live_detail::bind(0,src);nlink_live_detail::bind(1,dst);nlink_live_detail::bind(2,param);
        nlink_live_detail::bind(3,data[0]);
        glDispatchCompute((w+15)/16,(h+7)/8,1);nlink_live_detail::dependency();
    }
    void blur(GLuint src,GLuint dst,int axis,bool coefficients){
        glUseProgram(box);nlink_live_detail::b2(box,"grid",gw,gh);nlink_live_detail::b1(box,"axis",axis);
        nlink_live_detail::b1(box,"radius",r);nlink_live_detail::b1(box,"toCoefficients",coefficients?1:0);
        nlink_live_detail::bind(0,src);nlink_live_detail::bind(1,dst);
        nlink_live_detail::bind(2,lut); // reserved, not read
        glDispatchCompute(((axis==0?gw:gh)+63)/64,axis==0?gh:gw,1);nlink_live_detail::dependency();
    }
    void build(GLuint image,GLuint param,bool preparation){
        init(preparation);
        if(preparation){use(image,pre,param,4);image=pre;}
        glUseProgram(area);nlink_live_detail::b2(area,"shape",w,h);nlink_live_detail::b2(area,"grid",gw,gh);
        nlink_live_detail::bind(0,image);nlink_live_detail::bind(1,data[0]);nlink_live_detail::bind(2,lut);
        glDispatchCompute((gw+15)/16,(gh+7)/8,1);nlink_live_detail::dependency();
        blur(data[0],data[1],0,false);blur(data[1],data[0],1,true);
        blur(data[0],data[1],0,false);blur(data[1],data[0],1,false);
        gl_check("P3 resident guide result");
    }
};
}

