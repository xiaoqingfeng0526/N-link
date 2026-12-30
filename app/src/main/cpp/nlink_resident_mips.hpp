#pragma once
// Locally implemented area reduction + separable Gaussian + center-aligned gain reconstruction.
namespace nlink_resident_mip {
inline constexpr char AREA[]=R"GLS(#version 310 es
layout(local_size_x=16,local_size_y=8) in;
precision highp float; precision highp int;
layout(std430,binding=0) readonly buffer Source {uint src[];};
layout(std430,binding=1) writeonly buffer Area {float l[];};
uniform ivec4 shape;   // input width,height,ring,factor
uniform ivec4 low;     // reduced width, ring, first group, row count
void main(){
 ivec2 a=ivec2(gl_GlobalInvocationID.xy);
 if(a.x>=low.x||a.y>=low.w)return;
 int cy=low.z+a.y, n=0;float sum=0.0;
 for(int j=0;j<4;j++)for(int i=0;i<4;i++){
  if(j>=shape.w||i>=shape.w)continue;
  int x=a.x*shape.w+i, y=cy*shape.w+j;
  if(x>=shape.x||y>=shape.y)continue;
  uint c=src[(y%shape.z)*shape.x+x];
  sum+=dot(vec3(c&255u,(c>>8)&255u,(c>>16)&255u)*(1.0/255.0),vec3(.299,.587,.114));n++;
 }
 l[(cy%low.y)*low.x+a.x]=sum/float(n);
}
)GLS";
inline constexpr char AXIS[]=R"GLS(#version 310 es
layout(local_size_x=16,local_size_y=8) in;
precision highp float; precision highp int;
layout(std430,binding=0) readonly buffer Source {float src[];};
layout(std430,binding=1) writeonly buffer Target {float dst[];};
layout(std430,binding=2) readonly buffer Weights {float k[];};
uniform ivec4 shape; // width,height,source ring,first row
uniform ivec3 band;  // rows,radius,axis (0 horizontal, 1 vertical)
int mirror(int i,int n){if(n<=1)return 0;uint q=2u*(uint(n)-1u);uint mag=i<0?uint(-(i+1))+1u:uint(i);uint j=mag%q;return int(min(j,q-j));}
void main(){
 ivec2 a=ivec2(gl_GlobalInvocationID.xy);if(a.x>=shape.x||a.y>=band.x)return;
 int y=shape.w+a.y,x=a.x,r=band.y,w=shape.x, row=(y%shape.z)*w;
 float v=src[row+x]*k[r];
 for(int j=1;j<=r;j++){
  if(band.z==0)v+=(src[row+mirror(x-j,w)]+src[row+mirror(x+j,w)])*k[r+j];
  else v+=(src[(mirror(y-j,shape.y)%shape.z)*w+x]+src[(mirror(y+j,shape.y)%shape.z)*w+x])*k[r+j];
 }
 dst[(band.z==0?row:a.y*w)+x]=v;
}
)GLS";
inline constexpr char RECON[]=R"GLS(#version 310 es
layout(local_size_x=16,local_size_y=8) in;
precision highp float; precision highp int;
layout(std430,binding=0) readonly buffer Source {uint src[];};
layout(std430,binding=1) readonly buffer Reduced {float v[];};
layout(std430,binding=3) writeonly buffer Result {vec4 outColor[];};
uniform ivec4 shape;  // width,ring,first full row,full output rows
uniform ivec4 low;    // low width,low height,first low output row,factor
uniform float gain;
void main(){
 ivec2 a=ivec2(gl_GlobalInvocationID.xy);
 if(a.x>=shape.x||a.y>=shape.w)return;
 int y=shape.z+a.y;
 vec2 p=clamp((vec2(a.x,y)+.5)/float(low.w)-.5,vec2(0),vec2(low.xy-1));
 ivec2 q=ivec2(floor(p)),r=min(q+1,low.xy-1);vec2 f=fract(p);
 int t=(q.y-low.z)*low.x,b=(r.y-low.z)*low.x;
 float smoothL=mix(mix(v[t+q.x],v[t+r.x],f.x),mix(v[b+q.x],v[b+r.x],f.x),f.y);
 uint c=src[(y%shape.y)*shape.x+a.x];vec3 rgb=vec3(c&255u,(c>>8)&255u,(c>>16)&255u)*(1.0/255.0);
 float lum=dot(rgb,vec3(.299,.587,.114));
 outColor[a.y*shape.x+a.x]=vec4(clamp(rgb+(lum-smoothL)*gain,0.0,1.0),1.0);
}
)GLS";
}
