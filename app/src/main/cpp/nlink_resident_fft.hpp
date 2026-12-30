// Exact-kernel overlap-save trial. No reduction in image dimensions, tap count, or effect strength.
#pragma once
inline constexpr char RESIDENT_FFT_BODY[]=R"FFT(
layout(local_size_x=128) in;
precision highp float; precision highp int;
layout(std430,binding=0) readonly buffer Primary { uint src[]; };
layout(std430,binding=1) buffer Cache { float line[]; };
layout(std430,binding=2) readonly buffer Filter { vec2 coeff[]; };
layout(std430,binding=3) writeonly buffer Vertical { vec4 outColor[]; };
uniform ivec4 shape; // width, height, ring rows, current start row
uniform ivec2 band; // output rows, exact Gaussian radius
uniform int vertical;
uniform float gain;
shared vec2 work[SIGNAL];
int reflect101(int i,int n){if(n<=1)return 0;uint q=2u*(uint(n)-1u);uint mag=i<0?uint(-(i+1))+1u:uint(i);uint j=mag%q;return int(min(j,q-j));}
vec3 rgb(uint c){return vec3(c&255u,(c>>8)&255u,(c>>16)&255u)*(1.0/255.0);}
vec2 mul(vec2 a,vec2 b){return vec2(a.x*b.x-a.y*b.y,a.x*b.y+a.y*b.x);}
int reverse(int x){return int(bitfieldReverse(uint(x))>>(32-LEVELS));}
void butterfly(int lane,bool inverse){
 for(int stage=1;stage<=LEVELS;++stage){
   int n=1<<stage,halfN=n/2;
   for(int r=lane;r<SIGNAL/2;r+=128){
      int inGroup=r%halfN, at=(r/halfN)*n+inGroup;
      vec2 w=coeff[inGroup*(SIGNAL/n)];
      if(inverse)w.y=-w.y;
      vec2 a=work[at],b=mul(work[at+halfN],w);
      work[at]=a+b;work[at+halfN]=a-b;
   }
   barrier();
 }
}
void main(){
 int lane=int(gl_LocalInvocationID.x),w=shape.x,h=shape.y,rad=band.y;
 int gx=int(gl_WorkGroupID.x),gy=int(gl_WorkGroupID.y);
 int n=SIGNAL-2*rad;
 int base=gx*n;int rr=(shape.w+gy)%shape.z;
 for(int i=lane;i<SIGNAL;i+=128){
   float v=0.0;
   if(vertical==0){
     // Same luma and reflected support as the direct GPU and OpenCV kernels.
     v=dot(rgb(src[rr*w+reflect101(base+i-rad,w)]),vec3(.299,.587,.114));
   }else if(i<band.x+2*rad){
     int y=reflect101(shape.w+i-rad,h)%shape.z;
     v=line[y*w+gx];
   }
   work[reverse(i)]=vec2(v,0.0);
 }
 barrier();
 butterfly(lane,false);
 for(int i=lane;i<SIGNAL;i+=128)work[i]*=coeff[SIGNAL/2+i].x;
 barrier();
 for(int i=lane;i<SIGNAL;i+=128){
   int j=reverse(i);
   if(i<j){vec2 v=work[i];work[i]=work[j];work[j]=v;}
 }
 barrier();
 butterfly(lane,true);
 if(vertical==0){
   for(int i=lane;i<n&&base+i<w;i+=128)line[rr*w+base+i]=work[rad+i].x/float(SIGNAL);
 }else{
   for(int i=lane;i<band.x;i+=128){
     vec3 c=rgb(src[((shape.w+i)%shape.z)*w+gx]);
     float lum=dot(c,vec3(.299,.587,.114));
     outColor[i*w+gx]=vec4(clamp(c+(lum-work[rad+i].x/float(SIGNAL))*gain,0.0,1.0),1.0);
   }
 }
}
)FFT";