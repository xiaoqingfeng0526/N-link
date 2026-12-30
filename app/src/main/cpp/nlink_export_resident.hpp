// Clarity/sharpening GPU resident strips. The exact OpenCV Gaussian kernels used
// by the previous CPU/GPU paths are retained; boundary policy is BORDER_REFLECT_101.
#pragma once
#include "nlink_export_color.hpp"
#include "nlink_resident_mips.hpp"

namespace nlink_resident {
using namespace nlink_gauss;
#include "nlink_resident_fft.hpp"
inline constexpr char RESIDENT_H[]=R"GLS(#version 310 es
layout(local_size_x=128,local_size_y=1) in;
precision highp float; precision highp int;
layout(std430,binding=0) readonly buffer Packed { uint src[]; };
layout(std430,binding=1) writeonly buffer Cache { float dst[]; };
layout(std430,binding=2) readonly buffer Weights { float k[]; };
uniform ivec4 shape;       // width totalHeight ringRows sourceStart
uniform ivec2 band;        // rows sigmaRadius
shared float luma[128+2*368];
int reflect101(int i,int n){if(n<=1)return 0;uint q=2u*(uint(n)-1u);uint mag=i<0?uint(-(i+1))+1u:uint(i);uint j=mag%q;return int(min(j,q-j));}
void main(){
 int w=shape.x, rad=band.y;
 int y=int(gl_WorkGroupID.y);
 int bx=int(gl_WorkGroupID.x)*128;int lx=int(gl_LocalInvocationID.x);
 int pitch=min(128,w-bx)+2*rad, s=0;
 int rr=(shape.w+y)%shape.z;
 for(int local=lx;local<pitch;local+=128){
   int sx=bx+local-rad;
   if(sx<0||sx>=w)sx=reflect101(sx,w);
   uint v=src[rr*w+sx];
   vec3 rgb=vec3(v&255u,(v>>8)&255u,(v>>16)&255u)*(1.0/255.0);
   luma[s+local]=dot(rgb,vec3(.299,.587,.114));
 }
 barrier();
 int x=bx+lx;
 if(x>=w||y>=band.x)return;
 int i=s+lx+rad;float g=luma[i]*k[rad];
 for(int j=1;j<=rad;j++)g+=(luma[i-j]+luma[i+j])*k[rad+j];
 dst[rr*w+x]=g;
}
)GLS";
// Column79 uses more adjacent rows per workgroup. Same 128 invocations and FP32 order.
inline constexpr char RESIDENT_COLUMN79[]=R"GLS(#version 310 es
layout(local_size_x=2,local_size_y=64) in;
precision highp float; precision highp int;
layout(std430,binding=0) readonly buffer Packed { uint src[]; };
layout(std430,binding=1) readonly buffer Cache { float a[]; };
layout(std430,binding=2) readonly buffer Weights { float k[]; };
#ifdef THIN75
layout(std430,binding=3) writeonly buffer Inflated { uvec2 outColor[]; };
#else
layout(std430,binding=3) writeonly buffer Inflated { vec4 outColor[]; };
#endif
uniform ivec4 shape;
uniform ivec2 band;
uniform float gain;
shared float v[2*(64+2*368)];
int reflect101(int i,int n){if(n<=1)return 0;uint q=2u*(uint(n)-1u);uint mag=i<0?uint(-(i+1))+1u:uint(i);uint j=mag%q;return int(min(j,q-j));}
void main(){
 int lx=int(gl_LocalInvocationID.x),ly=int(gl_LocalInvocationID.y),w=shape.x,rad=band.y;
 int bx=int(gl_WorkGroupID.x)*2, by=int(gl_WorkGroupID.y)*64, x=min(bx+lx,w-1);
 int pitch=min(64,band.x-by)+2*rad, step=lx*pitch;
 for(int j=ly;j<pitch;j+=64){
   int sy=shape.w+by+j-rad;
   if(sy<0||sy>=shape.y)sy=reflect101(sy,shape.y);
   int row=sy%shape.z;
   v[step+j]=a[row*w+x];
 }
 barrier();
 int oy=by+ly;
 if(bx+lx>=w||oy>=band.x)return;
 int i=step+ly+rad;float s=v[i]*k[rad];
 for(int j=1;j<=rad;j++)s+=(v[i-j]+v[i+j])*k[rad+j];
 uint c=src[((shape.w+oy)%shape.z)*w+x];
 vec3 rgb=vec3(c&255u,(c>>8)&255u,(c>>16)&255u)*(1.0/255.0);
 float lum=dot(rgb,vec3(.299,.587,.114));
 #ifdef THIN75
outColor[oy*w+x]=uvec2(c,floatBitsToUint(s));
#else
outColor[oy*w+x]=vec4(clamp(rgb+(lum-s)*gain,0.0,1.0),1.0);
#endif
}
)GLS";
inline constexpr char RESIDENT_V[]=R"GLS(#version 310 es
layout(local_size_x=4,local_size_y=32) in;
precision highp float; precision highp int;
layout(std430,binding=0) readonly buffer Packed { uint src[]; };
layout(std430,binding=1) readonly buffer Cache { float a[]; };
layout(std430,binding=2) readonly buffer Weights { float k[]; };
#ifdef THIN75
layout(std430,binding=3) writeonly buffer Inflated { uvec2 outColor[]; };
#else
layout(std430,binding=3) writeonly buffer Inflated { vec4 outColor[]; };
#endif
uniform ivec4 shape;
uniform ivec2 band;
uniform float gain;
shared float v[4*(32+2*368)];
int reflect101(int i,int n){if(n<=1)return 0;uint q=2u*(uint(n)-1u);uint mag=i<0?uint(-(i+1))+1u:uint(i);uint j=mag%q;return int(min(j,q-j));}
void main(){
 int lx=int(gl_LocalInvocationID.x),ly=int(gl_LocalInvocationID.y),w=shape.x,rad=band.y;
 int bx=int(gl_WorkGroupID.x)*4, by=int(gl_WorkGroupID.y)*32, x=min(bx+lx,w-1);
 int pitch=min(32,band.x-by)+2*rad, step=lx*pitch;
 for(int j=ly;j<pitch;j+=32){
   int sy=shape.w+by+j-rad;
   if(sy<0||sy>=shape.y)sy=reflect101(sy,shape.y);
   int row=sy%shape.z;
   v[step+j]=a[row*w+x];
 }
 barrier();
 int oy=by+ly;
 if(bx+lx>=w||oy>=band.x)return;
 int i=step+ly+rad;float s=v[i]*k[rad];
 for(int j=1;j<=rad;j++)s+=(v[i-j]+v[i+j])*k[rad+j];
 uint c=src[((shape.w+oy)%shape.z)*w+x];
 vec3 rgb=vec3(c&255u,(c>>8)&255u,(c>>16)&255u)*(1.0/255.0);
 float lum=dot(rgb,vec3(.299,.587,.114));
 #ifdef THIN75
outColor[oy*w+x]=uvec2(c,floatBitsToUint(s));
#else
outColor[oy*w+x]=vec4(clamp(rgb+(lum-s)*gain,0.0,1.0),1.0);
#endif
}
)GLS";
// Same 128 lanes and 12 KiB shared as V. For radius <= 320, a group
// can cover up to four strips of 32 rows using just one halo load. Each
// output follows the original ascending tap order with no cross-lane sum.
inline constexpr char RESIDENT_V19[]=R"GLS(#version 310 es
layout(local_size_x=4,local_size_y=32) in;
precision highp float; precision highp int;
layout(std430,binding=0) readonly buffer Packed { uint src[]; };
layout(std430,binding=1) readonly buffer Cache { float a[]; };
layout(std430,binding=2) readonly buffer Weights { float k[]; };
layout(std430,binding=3) writeonly buffer Inflated { vec4 outColor[]; };
uniform ivec4 shape;
uniform ivec2 band;
uniform float gain;
shared float v[4*(32+2*368)];
int reflect101(int i,int n){if(n<=1)return 0;uint q=2u*(uint(n)-1u);uint mag=i<0?uint(-(i+1))+1u:uint(i);uint j=mag%q;return int(min(j,q-j));}
void main(){
 int lx=int(gl_LocalInvocationID.x),ly=int(gl_LocalInvocationID.y),w=shape.x,rad=band.y;
 int bx=int(gl_WorkGroupID.x)*4, by=int(gl_WorkGroupID.y)*128, x=min(bx+lx,w-1);
 int extent=min(128,band.x-by), pitch=extent+2*rad, step=lx*pitch;
 for(int j=ly;j<pitch;j+=32){
   int sy=shape.w+by+j-rad;
   if(sy<0||sy>=shape.y)sy=reflect101(sy,shape.y);
   int row=sy%shape.z;
   v[step+j]=a[row*w+x];
 }
 barrier();
 if(bx+lx>=w)return;
 for(int dy=ly;dy<extent;dy+=32){
 int oy=by+dy;
 int i=step+dy+rad;float s=v[i]*k[rad];
 for(int j=1;j<=rad;j++)s+=(v[i-j]+v[i+j])*k[rad+j];
 uint c=src[((shape.w+oy)%shape.z)*w+x];
 vec3 rgb=vec3(c&255u,(c>>8)&255u,(c>>16)&255u)*(1.0/255.0);
 float lum=dot(rgb,vec3(.299,.587,.114));
 outColor[oy*w+x]=vec4(clamp(rgb+(lum-s)*gain,0.0,1.0),1.0);
 }
}
)GLS";
inline constexpr char RESIDENT_V_COALESCED[]=R"GLS(#version 310 es
layout(local_size_x=4,local_size_y=32) in;
precision highp float; precision highp int;
layout(std430,binding=0) readonly buffer Packed { uint src[]; };
layout(std430,binding=1) readonly buffer Cache { float a[]; };
layout(std430,binding=2) readonly buffer Weights { float k[]; };
layout(std430,binding=3) writeonly buffer Inflated { vec4 outColor[]; };
uniform ivec4 shape;
uniform ivec2 band;
uniform float gain;
shared float v[4*(32+2*368)];
int reflect101(int i,int n){if(n<=1)return 0;uint q=2u*(uint(n)-1u);uint mag=i<0?uint(-(i+1))+1u:uint(i);uint j=mag%q;return int(min(j,q-j));}
void main(){
 int lx=int(gl_LocalInvocationID.x),ly=int(gl_LocalInvocationID.y),w=shape.x,rad=band.y;
 int bx=int(gl_WorkGroupID.x)*4, by=int(gl_WorkGroupID.y)*32, x=min(bx+lx,w-1);
 int pitch=min(32,band.x-by)+2*rad;
 for(int j=ly;j<pitch;j+=32){
   int sy=shape.w+by+j-rad;
   if(sy<0||sy>=shape.y)sy=reflect101(sy,shape.y);
   int row=sy%shape.z;
   v[j*4+lx]=a[row*w+x];
 }
 barrier();
 int oy=by+ly;
 if(bx+lx>=w||oy>=band.x)return;
 int i=(ly+rad)*4+lx;float s=v[i]*k[rad];
 for(int j=1;j<=rad;j++)s+=(v[i-j*4]+v[i+j*4])*k[rad+j];
 uint c=src[((shape.w+oy)%shape.z)*w+x];
 vec3 rgb=vec3(c&255u,(c>>8)&255u,(c>>16)&255u)*(1.0/255.0);
 float lum=dot(rgb,vec3(.299,.587,.114));
 outColor[oy*w+x]=vec4(clamp(rgb+(lum-s)*gain,0.0,1.0),1.0);
}
)GLS";
// Each lane computes four adjacent outputs. A new coefficient requires two
// new shared samples; the other six are still in the two sliding windows.
// Last group loads at most three reflected padding elements after the last pixel.
inline constexpr char H4[]=R"GLS(#version 310 es
layout(local_size_x=128) in;
precision highp float; precision highp int;
layout(std430,binding=0) readonly buffer Packed { uint src[]; };
layout(std430,binding=1) writeonly buffer Cache { float dst[]; };
layout(std430,binding=2) readonly buffer Weights { float k[]; };
uniform ivec4 shape;
uniform ivec2 band;
shared float a[512+2*368];
int edge(int i,int n){if(n<=1)return 0;uint q=2u*(uint(n)-1u);uint mag=i<0?uint(-(i+1))+1u:uint(i);uint j=mag%q;return int(min(j,q-j));}
void main(){
 int w=shape.x,r=band.y,row=(shape.w+int(gl_WorkGroupID.y))%shape.z;
 int bx=int(gl_WorkGroupID.x)*512,lx=int(gl_LocalInvocationID.x);
 int pitch=min(512,((w-bx+3)/4)*4)+2*r;
 for(int j=lx;j<pitch;j+=128){
   int x=bx+j-r;
   if(x<0||x>=w)x=edge(x,w);
   uint u=src[row*w+x];
   vec3 c=vec3(u&255u,(u>>8)&255u,(u>>16)&255u)*(1.0/255.0);
   a[j]=dot(c,vec3(.299,.587,.114));
 }
 barrier();
 int x=bx+4*lx;
 if(x>=w)return;
 int i=4*lx+r;
 vec4 left=vec4(a[i],a[i+1],a[i+2],a[i+3]),right=left,s=left*k[r];
 for(int j=1;j<=r;++j){
   left=vec4(a[i-j],left.xyz);
   right=vec4(right.yzw,a[i+3+j]);
   s+=(left+right)*k[r+j];
 }
 for(int t=0;t<4&&x+t<w;++t)dst[row*w+x+t]=s[t];
}
)GLS";
inline constexpr char V4[]=R"GLS(#version 310 es
layout(local_size_x=4,local_size_y=32) in;
precision highp float; precision highp int;
layout(std430,binding=0) readonly buffer Packed { uint src[]; };
layout(std430,binding=1) readonly buffer Cache { float a[]; };
layout(std430,binding=2) readonly buffer Weights { float k[]; };
layout(std430,binding=3) writeonly buffer Inflated { vec4 outColor[]; };
uniform ivec4 shape;
uniform ivec2 band;
uniform float gain;
shared float v[4*(128+2*368)];
int edge(int i,int n){if(n<=1)return 0;uint q=2u*(uint(n)-1u);uint mag=i<0?uint(-(i+1))+1u:uint(i);uint j=mag%q;return int(min(j,q-j));}
void main(){
 int w=shape.x,r=band.y,lx=int(gl_LocalInvocationID.x),ly=int(gl_LocalInvocationID.y);
 int x=int(gl_WorkGroupID.x)*4+lx,by=int(gl_WorkGroupID.y)*128;
 int span=min(128,band.x-by);
 int pitch=span+2*r;
 for(int j=ly;j<pitch;j+=32){
   int sy=shape.w+by+j-r;
   if(sy<0||sy>=shape.y)sy=edge(sy,shape.y);
   v[lx+4*j]=a[(sy%shape.z)*w+min(x,w-1)];
 }
 barrier();
 int y=by+ly*4;
 if(x>=w||y>=band.x)return;
 int i=lx+4*(ly*4+r);
 int last=lx+4*(pitch-1);
 vec4 left=vec4(v[i],v[min(i+4,last)],v[min(i+8,last)],v[min(i+12,last)]),right=left,s=left*k[r];
 for(int j=1;j<=r;++j){
   left=vec4(v[i-4*j],left.xyz);
   right=vec4(right.yzw,v[min(i+4*(3+j),last)]);
   s+=(left+right)*k[r+j];
 }
 for(int t=0;t<4&&y+t<band.x;++t){
   uint c=src[((shape.w+y+t)%shape.z)*w+x];
   vec3 rgb=vec3(c&255u,(c>>8)&255u,(c>>16)&255u)*(1.0/255.0);
   float lum=dot(rgb,vec3(.299,.587,.114));
   outColor[(y+t)*w+x]=vec4(clamp(rgb+(lum-s[t])*gain,0.0,1.0),1.0);
 }
}
)GLS";
inline constexpr char BLOCKED_H44[]=R"GLS(#version 310 es
layout(local_size_x=128) in;
precision highp float; precision highp int;
layout(std430,binding=0) readonly buffer Packed { uint src[]; };
layout(std430,binding=1) writeonly buffer Cache { float dst[]; };
layout(std430,binding=2) readonly buffer Weights { float k[]; };
uniform ivec4 shape;
uniform ivec2 band;
shared vec4 T[312];
int edge(int i,int n){if(n<=1)return 0;uint q=2u*(uint(n)-1u);uint mag=i<0?uint(-(i+1))+1u:uint(i);uint j=mag%q;return int(min(j,q-j));}
void main(){
 int w=shape.x,r=band.y,row=(shape.w+int(gl_WorkGroupID.y))%shape.z;
 int bx=int(gl_WorkGroupID.x)*512,lx=int(gl_LocalInvocationID.x);

 int halo=(r+3)/4;
 int pitch=min(128,(w-bx+3)/4)+2*halo;
 for(int j=lx;j<pitch;j+=128){
   int base=bx+(j-halo)*4;
   vec4 piece;
   for(int t=0;t<4;t++){
     int x=base+t;
     if(x<0||x>=w)x=edge(x,w);
     uint u=src[row*w+x];
     vec3 c=vec3(u&255u,(u>>8)&255u,(u>>16)&255u)*(1.0/255.0);
     piece[t]=dot(c,vec3(.299,.587,.114));
   }
   T[j]=piece;
 }
 barrier();
 int x=bx+4*lx;
 if(x>=w)return;
 int center=lx+halo;

 vec4 left=T[center],right=left,s=left*k[r];
 int j=0;
 for(;j+4<=r;j+=4){
   vec4 lo=T[center-(j/4+1)*1],hi=T[center+(j/4+1)*1];
   s+=(vec4(lo.w,left.xyz)+vec4(right.yzw,hi.x))*k[r+j+1];
   s+=(vec4(lo.zw,left.xy)+vec4(right.zw,hi.xy))*k[r+j+2];
   s+=(vec4(lo.yzw,left.x)+vec4(right.w,hi.xyz))*k[r+j+3];
   s+=(lo+hi)*k[r+j+4];
   left=lo;right=hi;
 }
 if(j<r){
   vec4 lo=T[center-(j/4+1)*1],hi=T[center+(j/4+1)*1];
   s+=(vec4(lo.w,left.xyz)+vec4(right.yzw,hi.x))*k[r+j+1];
   if(j+1<r)s+=(vec4(lo.zw,left.xy)+vec4(right.zw,hi.xy))*k[r+j+2];
   if(j+2<r)s+=(vec4(lo.yzw,left.x)+vec4(right.w,hi.xyz))*k[r+j+3];
 }
 for(int t=0;t<4&&x+t<w;++t)dst[row*w+x+t]=s[t];
}
)GLS";
inline constexpr char BLOCKED_V44[]=R"GLS(#version 310 es
layout(local_size_x=4,local_size_y=32) in;
precision highp float; precision highp int;
layout(std430,binding=0) readonly buffer Packed { uint src[]; };
layout(std430,binding=1) readonly buffer Cache { float a[]; };
layout(std430,binding=2) readonly buffer Weights { float k[]; };
#ifdef THIN75
layout(std430,binding=3) writeonly buffer Inflated { uvec2 outColor[]; };
#else
layout(std430,binding=3) writeonly buffer Inflated { vec4 outColor[]; };
#endif
uniform ivec4 shape;
uniform ivec2 band;
uniform float gain;
shared vec4 T[864];
int edge(int i,int n){if(n<=1)return 0;uint q=2u*(uint(n)-1u);uint mag=i<0?uint(-(i+1))+1u:uint(i);uint j=mag%q;return int(min(j,q-j));}
void main(){
 int w=shape.x,r=band.y,lx=int(gl_LocalInvocationID.x),ly=int(gl_LocalInvocationID.y);
 int x=int(gl_WorkGroupID.x)*4+lx,by=int(gl_WorkGroupID.y)*128;
 int span=min(128,band.x-by);

 int halo=(r+3)/4;
 int pitch=(span+3)/4+2*halo;
 for(int j=ly;j<pitch;j+=32){
   int base=(j-halo)*4;
   vec4 piece;
   for(int t=0;t<4;t++){
     // Bounded to exactly the same source rows as the resident support test.
     int sy=shape.w+by+clamp(base+t,-r,span-1+r);
     if(sy<0||sy>=shape.y)sy=edge(sy,shape.y);
     piece[t]=a[(sy%shape.z)*w+min(x,w-1)];
   }
   T[lx+4*j]=piece;
 }
 barrier();
 int y=by+ly*4;
 if(x>=w||y>=band.x)return;
 int center=lx+4*(ly+halo);

 vec4 left=T[center],right=left,s=left*k[r];
 int j=0;
 for(;j+4<=r;j+=4){
   vec4 lo=T[center-(j/4+1)*4],hi=T[center+(j/4+1)*4];
   s+=(vec4(lo.w,left.xyz)+vec4(right.yzw,hi.x))*k[r+j+1];
   s+=(vec4(lo.zw,left.xy)+vec4(right.zw,hi.xy))*k[r+j+2];
   s+=(vec4(lo.yzw,left.x)+vec4(right.w,hi.xyz))*k[r+j+3];
   s+=(lo+hi)*k[r+j+4];
   left=lo;right=hi;
 }
 if(j<r){
   vec4 lo=T[center-(j/4+1)*4],hi=T[center+(j/4+1)*4];
   s+=(vec4(lo.w,left.xyz)+vec4(right.yzw,hi.x))*k[r+j+1];
   if(j+1<r)s+=(vec4(lo.zw,left.xy)+vec4(right.zw,hi.xy))*k[r+j+2];
   if(j+2<r)s+=(vec4(lo.yzw,left.x)+vec4(right.w,hi.xyz))*k[r+j+3];
 }
 for(int t=0;t<4&&y+t<band.x;++t){
   uint c=src[((shape.w+y+t)%shape.z)*w+x];
   vec3 rgb=vec3(c&255u,(c>>8)&255u,(c>>16)&255u)*(1.0/255.0);
   float lum=dot(rgb,vec3(.299,.587,.114));
   #ifdef THIN75
outColor[(y+t)*w+x]=uvec2(c,floatBitsToUint(s[t]));
#else
outColor[(y+t)*w+x]=vec4(clamp(rgb+(lum-s[t])*gain,0.0,1.0),1.0);
#endif
 }
}
)GLS";
inline constexpr char SHSV65[]=R"GLS(#version 310 es
layout(local_size_x=16,local_size_y=8) in;
precision highp float; precision highp int;
#ifdef THIN75
layout(std430,binding=0) readonly buffer Source { uvec2 src[]; };
uniform float gain;
#else
layout(std430,binding=0) readonly buffer Source { vec4 src[]; };
#endif
layout(std430,binding=2) readonly buffer Weights { float k[]; };
layout(std430,binding=3) writeonly buffer Packed { uint outColor[]; };
uniform ivec4 shape;   // width, output band height, global height, source work start
uniform ivec2 roi;     // output start, radius=4 only
uniform float strength;
shared vec4 S[24*16];
shared vec4 H[16*16];
int reflect101(int i,int n){if(n<=1)return 0;uint q=2u*(uint(n)-1u);uint mag=i<0?uint(-(i+1))+1u:uint(i);uint j=mag%q;return int(min(j,q-j));}
uint packOpaque(vec3 f){uvec3 c=uvec3(floor(clamp(f,0.0,1.0)*255.0+.5));return 0xff000000u|c.r|(c.g<<8)|(c.b<<16);}
void main(){
 ivec2 tile=ivec2(gl_WorkGroupID.xy)*ivec2(16,8);
 int lane=int(gl_LocalInvocationIndex);
 for(int t=lane;t<24*16;t+=128){
   int x=tile.x+t%24-4;
   int y=roi.x+min(tile.y+t/24-4,shape.y-1+4);
   if(x<0||x>=shape.x)x=reflect101(x,shape.x);
   if(y<0||y>=shape.z)y=reflect101(y,shape.z);
   #ifdef THIN75
  uvec2 code=src[(y-shape.w)*shape.x+x];
  vec3 rgb=vec3(code.x&255u,(code.x>>8)&255u,(code.x>>16)&255u)*(1.0/255.0);
  float lum=dot(rgb,vec3(.299,.587,.114));
  S[t]=vec4(clamp(rgb+(lum-uintBitsToFloat(code.y))*gain,0.0,1.0),1.0);
#else
S[t]=src[(y-shape.w)*shape.x+x];
#endif
 }
 barrier();
 for(int t=lane;t<16*16;t+=128){
   int i=t/16*24+t%16+4;
   vec4 v=S[i]*k[4];
   for(int j=1;j<=roi.y;++j)v+=(S[i-j]+S[i+j])*k[4+j];
   H[t]=v;
 }
 barrier();
 ivec2 p=ivec2(gl_GlobalInvocationID.xy);
 if(any(greaterThanEqual(p,shape.xy)))return;
 int row=lane/16+4, col=lane%16;
 int idx=row*16+col;
 vec3 c=S[row*24+col+4].rgb;
 vec3 s=H[idx].rgb*k[4];
 for(int j=1;j<=roi.y;++j)s+=(H[idx-16*j].rgb+H[idx+16*j].rgb)*k[4+j];
 vec3 d=c-s;
 c+=d*min(vec3(1),abs(d)/.008)*strength;
 outColor[p.y*shape.x+p.x]=packOpaque(c);
}

)GLS";
inline constexpr char RESIDENT_SH[]=R"GLS(#version 310 es
layout(local_size_x=16,local_size_y=8) in;
precision highp float; precision highp int;
layout(std430,binding=0) readonly buffer Source { vec4 src[]; };
layout(std430,binding=1) writeonly buffer Horizontal { vec4 blur[]; };
layout(std430,binding=2) readonly buffer Weights { float k[]; };
uniform ivec2 shape;
uniform int radius;
int reflect101(int i,int n){if(n<=1)return 0;uint q=2u*(uint(n)-1u);uint mag=i<0?uint(-(i+1))+1u:uint(i);uint j=mag%q;return int(min(j,q-j));}
void main(){
 ivec2 p=ivec2(gl_GlobalInvocationID.xy);
 if(any(greaterThanEqual(p,shape)))return;
 int i=p.y*shape.x+p.x;vec4 s=src[i]*k[radius];
 for(int j=1;j<=radius;j++) s+=(src[p.y*shape.x+reflect101(p.x-j,shape.x)]+src[p.y*shape.x+reflect101(p.x+j,shape.x)])*k[radius+j];
 blur[i]=s;
}
)GLS";
inline constexpr char RESIDENT_SV[]=R"GLS(#version 310 es
layout(local_size_x=16,local_size_y=8) in;
precision highp float; precision highp int;
layout(std430,binding=0) readonly buffer Source { vec4 src[]; };
layout(std430,binding=1) readonly buffer Horizontal { vec4 blur[]; };
layout(std430,binding=2) readonly buffer Weights { float k[]; };
layout(std430,binding=3) writeonly buffer Packed { uint outColor[]; };
uniform ivec4 shape;   // width outputHeight globalHeight globalTopOfWork
uniform ivec2 roi;     // absolute y start, radius
uniform float strength;
int reflect101(int i,int n){if(n<=1)return 0;uint q=2u*(uint(n)-1u);uint mag=i<0?uint(-(i+1))+1u:uint(i);uint j=mag%q;return int(min(j,q-j));}
uint packOpaque(vec3 f){uvec3 c=uvec3(floor(clamp(f,0.0,1.0)*255.0+.5));return 0xff000000u|c.r|(c.g<<8)|(c.b<<16);}
void main(){
 ivec2 p=ivec2(gl_GlobalInvocationID.xy);
 if(any(greaterThanEqual(p,shape.xy)))return;
 int y=roi.x+p.y, w=shape.x, i=(y-shape.w)*w+p.x;
 vec3 c=src[i].rgb;
 if(roi.y>0){
   vec3 s=blur[i].rgb*k[roi.y];
   for(int j=1;j<=roi.y;j++) {
     int ta=reflect101(y-j,shape.z)-shape.w,tb=reflect101(y+j,shape.z)-shape.w;
     s+=(blur[ta*w+p.x].rgb+blur[tb*w+p.x].rgb)*k[roi.y+j];
   }
   vec3 d=c-s;
   c+=d*min(vec3(1),abs(d)/.008)*strength;
 }
 outColor[p.y*w+p.x]=packOpaque(c);
}
)GLS";

// Optional lab measurements. Only poll after the normal color pass fence.
// A miss or disjoint interval is not a measurement of zero elapsed time.
struct StripTimers {
    static constexpr GLenum elapsed=0x88BF,disjoint=0x8FBB;
    struct Entry { GLuint id=0; int pass=0; };
    std::array<Entry,32> q{};
    std::array<uint64_t,5> ns{},count{};
    int used=0,lost=0;
    bool on=false,active=false;
    void init(){
        GLint n=0;glGetIntegerv(GL_NUM_EXTENSIONS,&n);
        for(int i=0;i<n;++i) {
            const char* e=(const char*)glGetStringi(GL_EXTENSIONS,i);
            if(e&&std::string(e)=="GL_EXT_disjoint_timer_query")on=true;
        }
        if(!on){__android_log_print(ANDROID_LOG_INFO,"NLinkTimer40","unsupported");return;}
        GLint ignored;glGetIntegerv(disjoint,&ignored);
        for(auto &item:q)glGenQueries(1,&item.id);
    }
    void begin(int pass){
        if(!on)return;
        if(used==q.size()){++lost;return;}
        auto &item=q[used++];item.pass=pass;
        glBeginQuery(elapsed,item.id);active=true;
    }
    void end(){
        if(active){glEndQuery(elapsed);active=false;}
    }
    void collect(){
        if(!on||!used)return;
        std::array<GLuint,32> values{};
        for(int i=0;i<used;++i){
            GLuint ready=0;glGetQueryObjectuiv(q[i].id,GL_QUERY_RESULT_AVAILABLE,&ready);
            if(ready)glGetQueryObjectuiv(q[i].id,GL_QUERY_RESULT,&values[i]);
        }
        GLint bad=0;glGetIntegerv(disjoint,&bad);
        for(int i=0;i<used;++i){
            if(bad||!values[i]||values[i]==0xffffffffu){++lost;continue;}
            ns[q[i].pass]+=values[i];count[q[i].pass]++;
        }
        used=0;
    }
    void close(){
        if(!on)return;
        end();collect();
        for(auto &item:q)glDeleteQueries(1,&item.id);
        for(int i=0;i<5;++i)
            __android_log_print(ANDROID_LOG_INFO,"NLinkTimer40","pass=%s ns=%llu samples=%llu totalLost=%d",
               (const char*[]){"H","V","SH","SV","POST"}[i],(unsigned long long)ns[i],(unsigned long long)count[i],lost);
    }
};
struct Resident {
    StripTimers timer;
    Engine* shared;
    int width,height,limitRows,cap,rc,rs;
    float clarity,sharp;
    bool column79=false;
    bool thin75=false; // Original RGBA8 + unmodified FP32 blur; shared sharpening only.
    bool tile65=false; // independent sharp-only experiment, radius four
    int group22=0; // bit 0 skips interior mirror math; bits 1 and 2 select H4 and V4
    int fftN=0;bool coalesced=false,vertical19=false;
    int factor=1,lw=0,lh=0,lcap=0,lr=0;
    std::vector<int> lowTags;
    std::vector<int> tags;
    std::array<GLuint,7> prog{};
    std::array<GLuint,10> buffers{}; // primary, horizontal clarity, C weights, V clarity, H sharpen, S weights, result RGBA
    std::array<GLsizeiptr,10> allocated{};
    std::array<jlong,12> stats{}; // init, upload, H dispatch, spatial dispatch, fence, read, feeds, renders, fail, input px, out px, peak bytes
    Resident(Engine* e,int w,int h,int rows,int ring,float c,float s,bool fft,bool coalesced=false,int reduction=1)
      :shared(e),width(w),height(h),limitRows(rows),cap(ring),clarity(c),sharp(s) {
        check(w>0&&h>0&&rows>0&&cap>=rows&&cap<=h,"resident capacity");
        rc=(cvRound(8*std::max(1.0,std::min(w,h)/90.0)+1)|1)/2;
        rs=sharp>0?(cvRound(8*1.0+1)|1)/2:0;
        check(rc>=1&&rc<=368&&rs<=8,"resident stencil budget");
        tags.assign(cap,-1);
        this->coalesced=coalesced;
        if(fft)fftN=rc<=235?1024:2048;
        const auto sigma=std::max(1.0,std::min(w,h)/90.0);
        if(!fft&&(reduction==2||reduction==4)&&sigma>=reduction*8.0){
            factor=reduction;lw=(w+factor-1)/factor;lh=(h+factor-1)/factor;
            lcap=std::min(lh,(cap+factor-1)/factor+2);lr=std::max(1,(rc-2*factor)/factor);
            lowTags.assign(lcap,-1);
        }
    }
    ~Resident(){
        if(shared&&eglGetCurrentContext()==shared->c&&shared->c!=EGL_NO_CONTEXT){
            timer.close();
            for(auto p:prog)if(p)glDeleteProgram(p);
            glDeleteBuffers(buffers.size(),buffers.data());
        }
    }
    void context() {
        check(shared&&!shared->disabled&&shared->owner==std::this_thread::get_id()&&
              eglGetCurrentContext()==shared->c&&shared->c!=EGL_NO_CONTEXT,"resident render context");
    }
    static GLuint make(const char* text) {
        auto sh=glCreateShader(GL_COMPUTE_SHADER);glShaderSource(sh,1,&text,nullptr);glCompileShader(sh);
        GLint ok=0;glGetShaderiv(sh,GL_COMPILE_STATUS,&ok);
        if(!ok){nlink_color::Color::recordShader(sh,true);glDeleteShader(sh);throw std::runtime_error("resident shader compile");}
        auto p=glCreateProgram();glAttachShader(p,sh);glLinkProgram(p);glDeleteShader(sh);
        glGetProgramiv(p,GL_LINK_STATUS,&ok);
        if(!ok){nlink_color::Color::recordShader(p,false);glDeleteProgram(p);throw std::runtime_error("resident shader link");}
        return p;
    }
    void alloc(int i,GLsizeiptr n){
        check(n>0&&n<=shared->limit&&n<=40*1024*1024,"resident SSBO limit");
        GLsizeiptr total=n;
        for(size_t j=0;j<allocated.size();++j)if(int(j)!=i)total+=allocated[j];
        check(total<=96*1024*1024,"resident 96MiB storage cap");
        glBindBuffer(GL_SHADER_STORAGE_BUFFER,buffers[i]); glBufferData(GL_SHADER_STORAGE_BUFFER,n,nullptr,GL_DYNAMIC_DRAW);
        gl_check("resident allocate"); allocated[i]=n;stats[11]=std::max(stats[11],jlong(total));
    }
    void bind(int i,int bufferIndex){glBindBufferBase(GL_SHADER_STORAGE_BUFFER,i,buffers[bufferIndex]);}
    static GLint loc(GLuint p,const char* key){auto u=glGetUniformLocation(p,key);check(u>=0,"resident uniform");return u;}
    GLuint make75(const char* shader) {
        if(!thin75)return make(shader);
        std::string text(shader);
        text.insert(text.find('\n')+1,"#define THIN75 1\n");
        return make(text.c_str());
    }
    void init(){
        check(!column79 || (thin75 && group22==0 && !vertical19 && !coalesced),"column79 mode");
        check(!thin75 || (tile65 && factor==1 && fftN==0 && rs==4 &&
              (group22==38 || (group22==0 && !coalesced && !vertical19))),"thin75 mode");
        context();const auto started=Ns::now();
        GLint memory=0;glGetIntegerv(GL_MAX_COMPUTE_SHARED_MEMORY_SIZE,&memory);
        check(memory>=12000,"resident compute shared storage");
        if(fftN){
            check(memory>=8*fftN,"resident FFT shared storage");
            auto formula=std::string("#version 310 es\n#define SIGNAL ")+std::to_string(fftN)+
                "\n#define LEVELS "+(fftN==1024?"10":"11")+"\n"+RESIDENT_FFT_BODY;
            prog[4]=make(formula.c_str());
        }else if(factor>1){
            prog[0]=make(nlink_resident_mip::AREA);
            prog[1]=make(nlink_resident_mip::AXIS);
            prog[5]=make(nlink_resident_mip::RECON);
        }else{
            check(memory>=4*4*(32+2*368),"resident vertical storage");
            if(group22&4)check(memory>=4*4*(128+2*368),"resident V4 shared storage");
            if(group22&8)timer.init();
            if(group22==38){
                prog[0]=make(BLOCKED_H44);prog[1]=make75(BLOCKED_V44);
            }else if(group22&16){
                // Half-kernel only. Same summation order; share coefficient fetches
                // between all 128 lanes using the existing tile barrier.
                auto cached=[&](const char* src){
                    std::string code(src);
                    code.insert(code.find("void main()"),"shared float coeff[369];\n");
                    code.insert(code.find(" barrier();")," for(int u=int(gl_LocalInvocationIndex);u<=rad;u+=128)coeff[u]=k[rad+u];\n");
                    code.replace(code.find("k[rad+j]"),8,"coeff[j]");
                    code.replace(code.find("k[rad]"),6,"coeff[0]");
                    return make(code.c_str());
                };
                prog[0]=cached(RESIDENT_H);prog[1]=cached(RESIDENT_V);
            }else{
                prog[0]=make((group22&2)?H4:RESIDENT_H);prog[1]=make75((group22&4)?V4:vertical19?RESIDENT_V19:(coalesced?RESIDENT_V_COALESCED:(column79?RESIDENT_COLUMN79:RESIDENT_V)));
            }
        }
        auto sharpProgram=[&](const char* shader){
            if(!(group22&1))return make(shader);
            std::string text(shader);
            text.insert(text.find("if(n<=1)"),"if(i>=0&&i<n)return i;");
            return make(text.c_str());
        };
        if(tile65){
            check(rs==4 && memory>=10240,"tile65 sharp radius/storage");
            prog[3]=make75(SHSV65);
        }else{
            if(rs)prog[2]=sharpProgram(RESIDENT_SH);
            prog[3]=sharpProgram(RESIDENT_SV);
        }
        glGenBuffers(buffers.size(),buffers.data());
        alloc(0,GLsizeiptr(width)*cap*4);
        if(factor>1){
            alloc(1,GLsizeiptr(lw)*lcap*4);
            alloc(8,GLsizeiptr(lw)*lcap*4);
            alloc(9,GLsizeiptr(lw)*((limitRows+2*rs+factor-1)/factor+3)*4);
        }else alloc(1,GLsizeiptr(width)*cap*4);
        const auto sigma=std::max(1.0,std::min(width,height)/90.0);
        const auto adjusted=factor==1?sigma:std::sqrt(sigma*sigma-(factor*factor-1)*.25)/factor;
        const auto radius=factor==1?rc:lr;
        auto k=cv::getGaussianKernel(2*radius+1,adjusted,CV_32F);
        if(fftN){
            cv::Mat filter=cv::Mat::zeros(1,fftN,CV_64FC1),freq;
            auto* circle=filter.ptr<double>();auto* taps=k.ptr<float>();circle[0]=taps[rc];
            for(int j=1;j<=rc;++j)circle[j]=circle[fftN-j]=taps[rc+j];
            cv::dft(filter,freq,cv::DFT_COMPLEX_OUTPUT);
            std::vector<float> config(3*fftN);
            for(int j=0;j<fftN/2;++j){
                double angle=-2.0*CV_PI*j/fftN;
                config[2*j]=std::cos(angle);config[2*j+1]=std::sin(angle);
            }
            for(int j=0;j<fftN;++j)config[fftN+2*j]=freq.at<cv::Vec2d>(0,j)[0];
            alloc(7,config.size()*4);glBufferSubData(GL_SHADER_STORAGE_BUFFER,0,config.size()*4,config.data());
        }else{alloc(2,k.total()*4);glBufferSubData(GL_SHADER_STORAGE_BUFFER,0,k.total()*4,k.ptr<float>());}
        alloc(3,GLsizeiptr(width)*(limitRows+2*rs)*(thin75?8:16));
        if(rs){
            if(!thin75)alloc(4,GLsizeiptr(width)*(limitRows+2*rs)*16);
            auto s=cv::getGaussianKernel(2*rs+1,1.0,CV_32F);
            alloc(5,s.total()*4);glBufferSubData(GL_SHADER_STORAGE_BUFFER,0,s.total()*4,s.ptr<float>());
        }
        alloc(6,GLsizeiptr(width)*limitRows*4);
        gl_check("resident init");
        stats[0]+=span(started);
    }
    void fence(){
        auto b=Ns::now();
        auto s=glFenceSync(GL_SYNC_GPU_COMMANDS_COMPLETE,0);
        check(s!=nullptr,"resident fence");
        auto result=glClientWaitSync(s,GL_SYNC_FLUSH_COMMANDS_BIT,3000000000ULL);
        glDeleteSync(s);
        stats[4]+=span(b);
        check(result==GL_ALREADY_SIGNALED||result==GL_CONDITION_SATISFIED,"resident GPU timeout");
    }
    void feed(const nlink_color::LockedBitmap& bitmap,int start){
        context();auto up=Ns::now();
        const int rows=bitmap.info.height, k=start%cap;
        check(bitmap.info.width==width&&rows>0&&rows<=cap&&start>=0&&start+rows<=height,"resident feed shape");
        const auto step=GLsizeiptr(width)*4;
        const int n=std::min(rows,cap-k);
        glBindBuffer(GL_SHADER_STORAGE_BUFFER,buffers[0]);glBufferSubData(GL_SHADER_STORAGE_BUFFER,k*step,n*step,bitmap.data);
        if(n<rows)glBufferSubData(GL_SHADER_STORAGE_BUFFER,0,(rows-n)*step,static_cast<char*>(bitmap.data)+n*step);
        gl_check("resident upload");stats[1]+=span(up);
        horizontal(start,rows);
    }
    void feedBuffer(GLuint src,int start,int rows){
        context();auto up=Ns::now();const auto stride=GLintptr(width)*4;
        check(src&&start>=0&&rows>0&&rows<=cap&&start+rows<=height,"resident GPU source shape");
        auto k=start%cap;auto n=std::min(rows,cap-k);
        glBindBuffer(GL_COPY_READ_BUFFER,src);glBindBuffer(GL_COPY_WRITE_BUFFER,buffers[0]);
        glCopyBufferSubData(GL_COPY_READ_BUFFER,GL_COPY_WRITE_BUFFER,0,k*stride,n*stride);
        if(n<rows)glCopyBufferSubData(GL_COPY_READ_BUFFER,GL_COPY_WRITE_BUFFER,n*stride,0,(rows-n)*stride);
        glMemoryBarrier(GL_SHADER_STORAGE_BARRIER_BIT|GL_BUFFER_UPDATE_BARRIER_BIT);
        gl_check("resident internal copy");stats[1]+=span(up);
        horizontal(start,rows);
    }
    void reducedHorizontal(int lo,int count){
        if(count<=0)return;
        auto p=prog[0];glUseProgram(p);
        glUniform4i(loc(p,"shape"),width,height,cap,factor);
        glUniform4i(loc(p,"low"),lw,lcap,lo,count);
        bind(0,0);bind(1,8);glDispatchCompute((lw+15)/16,(count+7)/8,1);
        glMemoryBarrier(GL_SHADER_STORAGE_BARRIER_BIT);
        p=prog[1];glUseProgram(p);
        glUniform4i(loc(p,"shape"),lw,lh,lcap,lo);
        glUniform3i(loc(p,"band"),count,lr,0);
        bind(0,8);bind(1,1);bind(2,2);glDispatchCompute((lw+15)/16,(count+7)/8,1);
        glMemoryBarrier(GL_SHADER_STORAGE_BARRIER_BIT);
        gl_check("resident reduced horizontal");
        for(int i=lo;i<lo+count;++i)lowTags[i%lcap]=i;
    }
    static int mirror(int x,int lim){
        if(lim<=1)return 0;
        int span=2*(lim-1),v=x%span;
        if(v<0)v+=span;
        return std::min(v,span-v);
    }
    void reducedVertical(int top,int local){
        const auto lo=std::max(0,int(std::floor((top+.5)/factor-.5)));
        const auto end=std::min(lh,std::max(lo+1,int(std::floor((top+local-.5)/factor-.5))+2));
        for(int i=lo-lr;i<end+lr;++i){
            auto y=mirror(i,lh);check(lowTags[y%lcap]==y,"resident reduced halo is missing");
        }
        auto p=prog[1];glUseProgram(p);
        glUniform4i(loc(p,"shape"),lw,lh,lcap,lo);glUniform3i(loc(p,"band"),end-lo,lr,1);
        bind(0,1);bind(1,9);bind(2,2);glDispatchCompute((lw+15)/16,(end-lo+7)/8,1);
        glMemoryBarrier(GL_SHADER_STORAGE_BARRIER_BIT);
        p=prog[5];glUseProgram(p);
        glUniform4i(loc(p,"shape"),width,cap,top,local);glUniform4i(loc(p,"low"),lw,lh,lo,factor);
        glUniform1f(loc(p,"gain"),clarity/65);
        bind(0,0);bind(1,9);bind(3,3);glDispatchCompute((width+15)/16,(local+7)/8,1);
        glMemoryBarrier(GL_SHADER_STORAGE_BARRIER_BIT);
        gl_check("resident reduced vertical");
    }
    void horizontal(int start,int rows){
        auto begin=Ns::now();
        if(factor>1){
            for(int i=0;i<rows;++i)tags[(start+i)%cap]=start+i;
            int first=-1,count=0;
            for(int y=start/factor;y<=(start+rows-1)/factor;++y){
                bool good=true;
                for(int i=y*factor;i<std::min(height,(y+1)*factor);++i)if(tags[i%cap]!=i)good=false;
                if(!good||lowTags[y%lcap]==y){if(first>=0)reducedHorizontal(first,count);first=-1;count=0;continue;}
                if(first<0)first=y;
                ++count;
            }
            if(first>=0)reducedHorizontal(first,count);
            stats[2]+=span(begin);stats[6]++;stats[9]+=jlong(width)*rows;
            return;
        }
        auto p=fftN?prog[4]:prog[0];glUseProgram(p);
        glUniform4i(loc(p,"shape"),width,height,cap,start);
        glUniform2i(loc(p,"band"),rows,rc);
        bind(0,0);bind(1,1);bind(2,fftN?7:2);
        timer.begin(0);
        if(fftN){
            auto span=fftN-2*rc;
            glUniform1i(loc(p,"vertical"),0);bind(3,3);
            glDispatchCompute((width+span-1)/span,rows,1);
        }else glDispatchCompute((group22&2)?(width+511)/512:(width+127)/128,rows,1);
        glMemoryBarrier(GL_SHADER_STORAGE_BARRIER_BIT);
        timer.end();
        gl_check("resident horizontal");
        for(int i=0;i<rows;++i)tags[(start+i)%cap]=start+i;
        stats[2]+=span(begin);stats[6]++;stats[9]+=jlong(width)*rows;
    }
    GLuint render(int y,int rows){
        context();auto begin=Ns::now();
        check(y>=0&&rows>0&&rows<=limitRows&&y+rows<=height,"resident output shape");
        const int top=std::max(0,y-rs),end=std::min(height,y+rows+rs),local=end-top;
        for(int i=std::max(0,top-rc);i<std::min(height,end+rc);++i)check(tags[i%cap]==i,"resident halo is missing");
        auto p=fftN?prog[4]:prog[1];
        if(factor>1)reducedVertical(top,local);
        else {
        glUseProgram(p);
        glUniform4i(loc(p,"shape"),width,height,cap,top);
        glUniform2i(loc(p,"band"),local,rc);if(!thin75)glUniform1f(loc(p,"gain"),clarity/65);
        bind(0,0);bind(1,1);bind(2,fftN?7:2);bind(3,3);
        timer.begin(1);
        if(fftN){glUniform1i(loc(p,"vertical"),1);glDispatchCompute(width,1,1);}
        else if(column79)glDispatchCompute((width+1)/2,(local+63)/64,1);
        else glDispatchCompute((width+3)/4,(vertical19||(group22&4))?(local+127)/128:(local+31)/32,1);
        glMemoryBarrier(GL_SHADER_STORAGE_BARRIER_BIT);
        }
        timer.end();
        if(rs&&!tile65){
            p=prog[2];glUseProgram(p);glUniform2i(loc(p,"shape"),width,local);
            glUniform1i(loc(p,"radius"),rs);bind(0,3);bind(1,4);bind(2,5);
            timer.begin(2);
            glDispatchCompute((width+15)/16,(local+7)/8,1);glMemoryBarrier(GL_SHADER_STORAGE_BARRIER_BIT);
            timer.end();
        }
        p=prog[3];glUseProgram(p);
        glUniform4i(loc(p,"shape"),width,rows,height,top);glUniform2i(loc(p,"roi"),y,rs);
        if(thin75)glUniform1f(loc(p,"gain"),clarity/65);
        glUniform1f(loc(p,"strength"),sharp/40);bind(0,3);bind(1,(rs&&!thin75)?4:3);bind(2,rs?5:2);bind(3,6);
        timer.begin(3);
        glDispatchCompute((width+15)/16,(rows+7)/8,1);glMemoryBarrier(GL_SHADER_STORAGE_BARRIER_BIT|GL_BUFFER_UPDATE_BARRIER_BIT);
        timer.end();
        gl_check("resident output");stats[3]+=span(begin);stats[7]++;stats[10]+=jlong(width)*rows;
        return buffers[6];
    }
    void bitmap(int y,int n,nlink_color::LockedBitmap& dst){
        auto out=render(y,n); fence();
        auto b=Ns::now();auto size=GLsizeiptr(width)*n*4;
        glBindBuffer(GL_SHADER_STORAGE_BUFFER,out);auto m=glMapBufferRange(GL_SHADER_STORAGE_BUFFER,0,size,GL_MAP_READ_BIT);
        check(m!=nullptr,"resident readback");std::memcpy(dst.data,m,size);
        check(glUnmapBuffer(GL_SHADER_STORAGE_BUFFER),"resident unmap");gl_check("resident read");
        stats[5]+=span(b);
    }
};
}
