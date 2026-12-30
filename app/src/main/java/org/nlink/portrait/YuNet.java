package org.nlink.portrait;
import android.graphics.*;import java.util.*;import java.nio.*;import ai.onnxruntime.*;
/** Independent public MIT/OpenCV Zoo YuNet 2023mar. RGB→BGR code values, zero-padded bottom/right after longest-edge=640 resize. Returns geometric guides, never a skin mask. */
public final class YuNet{
 static final int side=640;static class Hit{float x,y,w,h,ex,ey,gap,p;float[] points257;Hit(float[] a){x=a[0];y=a[1];w=a[2];h=a[3];ex=a[4];ey=a[5];gap=a[6];p=a[7];}}
 static float[] arr(OrtSession.Result out,String name){FloatBuffer f=((OnnxTensor)out.get(name).get()).getFloatBuffer();float[] a=new float[f.remaining()];f.get(a);return a;}
 static float sat(float v){return Math.max(0,Math.min(1,v));}static float iou(Hit p,Hit q){float w=Math.max(0,Math.min(p.x+p.w,q.x+q.w)-Math.max(p.x,q.x)),h=Math.max(0,Math.min(p.y+p.h,q.y+q.h)-Math.max(p.y,q.y));return w*h/(p.w*p.h+q.w*q.h-w*h+1e-8f);}
 static List<float[]> guides(OrtOps ops,Bitmap src,Faces.Stop stop)throws Exception{long pack195=ops.start();int w=src.getWidth(),h=src.getHeight();double ratio=Math.min((double)side/w,(double)side/h);int tw=Math.max(1,(int)Math.round(w*ratio)),th=Math.max(1,(int)Math.round(h*ratio));Bitmap scaled=Bitmap.createScaledBitmap(src,tw,th,true);int[] px=Faces.pixels(scaled);if(scaled!=src)scaled.recycle();float[] in=new float[3*side*side];for(int y=0;y<th;y++)for(int x=0;x<tw;x++){int c=px[y*tw+x];in[y*side+x]=c&255;in[side*side+y*side+x]=(c>>8)&255;in[2*side*side+y*side+x]=(c>>16)&255;}
 String detector=ops.detectorId185();ops.measure(detector+"Pack195",pack195);OrtSession sess=ops.session(detector);ArrayList<Hit> all=new ArrayList<>();Faces.check(stop);try(OnnxTensor t=OnnxTensor.createTensor(OrtEnvironment.getEnvironment(),FloatBuffer.wrap(in),new long[]{1,3,side,side});OrtSession.Result r=ops.runModel(detector,sess,Collections.singletonMap(sess.getInputNames().iterator().next(),t))){for(int stride:new int[]{8,16,32}){long fetch195=ops.start();float[] cl=arr(r,"cls_"+stride),ob=arr(r,"obj_"+stride),bb=arr(r,"bbox_"+stride),kp=arr(r,"kps_"+stride);ops.measure(detector+"HeapOutputWall",fetch195);int cols=side/stride;
 for(int i=0;i<cl.length;i++){float p=(float)Math.sqrt(sat(cl[i])*sat(ob[i]));if(p<.85f)continue;int gx=i%cols,gy=i/cols;float cx=(gx+bb[i*4])*stride,cy=(gy+bb[i*4+1])*stride;float bw=(float)Math.exp(bb[i*4+2])*stride,bh=(float)Math.exp(bb[i*4+3])*stride;if(cx>=tw||cy>=th||bw<14||bh<14)continue;float x1=(gx+kp[i*10])*stride,y1=(gy+kp[i*10+1])*stride,x2=(gx+kp[i*10+2])*stride,y2=(gy+kp[i*10+3])*stride;
 float gap=(float)Math.hypot(x1-x2,y1-y2);if(gap<4||gap>.95f*bw)continue;Hit hit=new Hit(new float[]{cx-bw/2,cy-bh/2,bw,bh,(x1+x2)/2,(y1+y2)/2,gap,p});
 // Preserve the original eye vector, detector order, score, NMS and ranking.
 hit.points257=new float[10];
 for(int k=0;k<10;k+=2){
    hit.points257[k]=(gx+kp[i*10+k])*stride*w/tw;
    hit.points257[k+1]=(gy+kp[i*10+k+1])*stride*h/th;
 }
 all.add(hit);}}}
 Collections.sort(all,(a,b)->Float.compare(b.p,a.p));ArrayList<Hit> accepted=new ArrayList<>();for(Hit a:all){boolean overlap=false;for(Hit b:accepted)if(iou(a,b)>.3f){overlap=true;break;}if(!overlap){accepted.add(a);if(accepted.size()==16)break;}}Collections.sort(accepted,(a,b)->Float.compare(a.ex,b.ex));Guides208 guides=new Guides208();for(Hit a:accepted)guides.add208(new float[]{a.ex*w/tw,a.ey*h/th,a.gap*w/tw,a.p},new Guides208.Box(a.w,a.h,tw,th,a.points257));return guides;}
}