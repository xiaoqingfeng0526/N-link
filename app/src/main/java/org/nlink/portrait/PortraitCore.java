package org.nlink.portrait;
import android.graphics.*;import java.io.*;import java.util.*;
/** Computes actual model deltas from a neutral RGB raster. The caller supplies geometry/colour stage, never a previously beautified preview. */
public final class PortraitCore {
 public static class Patch{public final Faces.Region face;public final short[] delta;public byte[] blemishHeads;Patch(Faces.Region f,short[] d){face=f;delta=d;}}
 public static class Field{public final int w,h;public final List<Patch> patches=new ArrayList<>();public Field(int w,int h){this.w=w;this.h=h;}}
 public static Field prepare(OrtOps o,Bitmap bm,List<Faces.Region> regions,String alg,Faces.Stop stop)throws Exception{
 return preparePacked(o,Faces.pixels(bm),bm.getWidth(),bm.getHeight(),regions,regions.size(),alg,stop);}
 /** The RGB8 adapter already has this opaque ARGB array. It remains immutable across
  * all effects. A single requested face in a group is NOT a single-face proof. */
 public static final int UNCOUNTED_25=-1; // main-only export, never eligible for a single-person shortcut
 public static Field preparePacked(OrtOps o,int[] px,int W,int H,List<Faces.Region> regions,int allCount,String alg,Faces.Stop stop)throws Exception{
 if(W<=0||H<=0||(long)W*H!=px.length||(allCount!=UNCOUNTED_25&&allCount<regions.size()))throw new IllegalArgumentException("invalid neutral raster or target count");
 if(Textured257.ID.equals(alg))return Textured257.prepare(o,px,W,H,regions,stop);
 if(Wrinkles257.ID.equals(alg))return Wrinkles257.prepare(o,px,W,H,regions,stop);
 if(Unify187.MODEL.equals(alg))return Unify187.prepare(o,px,W,H,regions,stop);
 if(Wrinkle44.MODEL.equals(alg)) return WrinkleField44.prepare(o,px,W,H,regions,false,stop);
 Field field=new Field(W,H);
 boolean tiled=alg.equals("textured")||alg.equals("neutral_gray");boolean blem=Blemish231.supports(alg);if(!tiled&&!blem&&!alg.equals("face_skin_unify"))throw new UnsupportedOperationException(alg);
 Faces.check(stop);
 if(tiled){
    SmoothPlan49<Patch> plan=new SmoothPlan49<>(80,0);
    for(Faces.Region reg:regions){
        Faces.check(stop);
        Rect r=reg.rect;
        int rw=r.width();
        Patch patch=new Patch(reg,new short[reg.alpha.length*3]);
        field.patches.add(patch);
        plan.add(patch,r.left,r.top,r.right,r.bottom,
            (x,y)->reg.alpha[(y-r.top)*rw+x-r.left]!=0,stop);
    }
    o.counter(alg+"SharedTileSavings49",plan.savedRuns());
    final int edge=SmoothPlan49.EDGE;
    float[] tileInput=null;
    for(SmoothPlan49.Tile<Patch> tile:plan.tiles()){
        Faces.check(stop);
        int ox=tile.x,oy=tile.y;
        SmoothPlan49.Part<Patch> first=tile.parts.get(0);
        if(allCount==1&&alg.equals("textured")&&tryNarrow512(o,px,W,H,first.target.face,
            first.target.delta,ox,oy,first.left,first.top,first.right,first.bottom,stop))continue;
        long sampleStart=o.start();
        float[] in=tileInput=TexturedTile832.sample(px,W,H,ox-80,oy-80,tileInput);
        o.measure(alg+"TileSampleWall",sampleStart);
        Faces.check(stop);
        float[] out=o.forward(alg,in,edge,3,stop);
        Faces.check(stop);
        if(out.length!=in.length)throw new IOException("bad smoother shape");
        for(SmoothPlan49.Part<Patch> part:tile.parts){
            Patch patch=part.target;
            Rect r=patch.face.rect;
            for(int y=part.top;y<part.bottom;y++){
                if(((y-part.top)&15)==0)Faces.check(stop);
                for(int x=part.left;x<part.right;x++){
                    int j=(y-r.top)*r.width()+x-r.left;
                    if(patch.face.alpha[j]==0)continue;
                    float a=(patch.face.alpha[j]&255)/255f;
                    int i=(y-oy+80)*edge+x-ox+80;
                    for(int c=0;c<3;c++){
                        int z=i+c*edge*edge;
                        patch.delta[j*3+c]=quant((out[z]-in[z])*255*a);
                    }
                }
            }
        }
    }
 }else for(Faces.Region reg:regions){
    Faces.check(stop);
    Rect r=reg.rect;
    int rw=r.width(),rh=r.height(),n=512,S=n*n;
    long pack195=o.start();
    float[] in=Faces.pack49(px,W,H,r.left,r.top,rw,rh,n,false,blem?4:3,stop);
    Faces.check(stop);
    if(blem){
        for(int j=0;j<n;j++)for(int i=0;i<n;i++)
            in[3*S+j*n+i]=(reg.alpha[Math.min(rh-1,j*rh/n)*rw+Math.min(rw-1,i*rw/n)]&255)/255f;
    }
    Faces.check(stop);
    o.measure(alg+"Pack195",pack195);
    float[] out=o.forward(alg,in,n,blem?4:3,stop);
    Faces.check(stop);
    if(out.length!=(blem?6:3)*S)throw new IOException("model output shape");
    short[] delta=new short[rw*rh*3];
    byte[] gateHeads=blem?new byte[rw*rh*3]:null;
    for(int y=0;y<rh;y++){
        if((y&15)==0)Faces.check(stop);
        for(int x=0;x<rw;x++){
            int j=y*rw+x;
            if(reg.alpha[j]==0)continue;
            float xx=(x+.5f)*n/rw-.5f, yy=(y+.5f)*n/rh-.5f,a=(reg.alpha[j]&255)/255f;
            if(blem){
                float blemScore=unit(bi(out,3*S,n,n,xx,yy))*a;
                float am=unit(bi(out,4*S,n,n,xx,yy))*a,fm=unit(bi(out,5*S,n,n,xx,yy))*a;
                gateHeads[j*3]=(byte)Math.round(255*blemScore);
                gateHeads[j*3+1]=(byte)Math.round(255*am);
                gateHeads[j*3+2]=(byte)Math.round(255*fm);
                a=blemishAlpha(blemScore,am,fm,1,1);
            }
            for(int c=0;c<3;c++){
                float v=unit(bi(out,c*S,n,n,xx,yy))-bi(in,c*S,n,n,xx,yy);
                delta[j*3+c]=quant(v*255*a);
            }
        }
    }
    Patch patch=new Patch(reg,delta);patch.blemishHeads=gateHeads;field.patches.add(patch);
 }
 Faces.check(stop);
 return field;
 }
 static boolean tryNarrow512(OrtOps o,int[] px,int W,int H,Faces.Region reg,short[] delta,int ox,int oy,
    int l,int t,int right,int bottom,Faces.Stop stop)throws Exception {
  PortraitMetrics12 log=o.proof12();
  if(log==null)return false;
  boolean shadow=log.textured512Shadow();
  // Measurements may compare both models but a past digest never substitutes a live 832 run.
  if(!shadow)return false;
  String scope=log.textured512Scope(),source=log.textured512ReadOnlySource();
  long generation=log.textured512CurrentModelGeneration();
  if(!Textured512Probe12.bound(source,scope,generation))return false;
  Rect r=reg.rect;int rw=r.width(),rh=r.height();
  Textured512Probe12.Window crop=Textured512Probe12.choose(reg.alpha,rw,rh,l-r.left,t-r.top,right-r.left,
      bottom-r.top,r.left-ox+80,r.top-oy+80);
  if(crop==null){o.counter("Textured512GeometryRejected",1);return false;}
  int[] info={r.left,r.top,r.right,r.bottom,ox,oy,crop.x,crop.y,512,crop.live,reg.id};
  String identity=Textured512Probe12.snapshot(scope,source,generation,px,W,H,reg.alpha,info,crop);
  long expected=3L*crop.live;
  long begin=o.start();
  float[] in=Faces.chw(px,W,H,ox-80+crop.x,oy-80+crop.y,512,512,512,false);
  o.measure("Textured512PackWall",begin);
  Faces.check(stop);
  final float[] out;
  try {
    begin=o.start();out=o.forwardTextureProbe12(in,512);o.measure("Textured512ModelAndReadWall",begin);
    if(out.length!=in.length){o.counter("Textured512ShapeRejected",1);return false;}
  } catch(ai.onnxruntime.OrtException|IOException e) {
    o.counter("Textured512ProviderRejected",1);Faces.check(stop);return false;
  }
  Faces.check(stop);
  float[] fullIn=null,fullOut=null;
  {
    begin=o.start();
    fullIn=Faces.chw(px,W,H,ox-80,oy-80,832,832,832,false);
    try {fullOut=o.forwardTextureProbe12(fullIn,832);}
    catch(ai.onnxruntime.OrtException|IOException e) {
      o.counter("Textured832ShadowSignatureRejected",1);Faces.check(stop);return false;
    }
    o.measure("Textured832ShadowModelAndReadWall",begin);
  }
  long checked=0,idiff=0,fdiff=0,qdiff=0;
  final int fullS=832*832,s=512*512;
  for(int y=t;y<bottom;y++){
    Faces.check(stop);
    for(int x=l;x<right;x++){
      int j=(y-r.top)*rw+x-r.left;
      if(reg.alpha[j]==0)continue;
      int ox0=x-ox+80,oy0=y-oy+80;
      int sx=ox0-crop.x,sy=oy0-crop.y;
      if(ox0<0||ox0>=832||oy0<0||oy0>=832||sx<0||sx>=512||sy<0||sy>=512){
        o.counter("Textured512IndexRejected",1);return false;
      }
      int old=oy0*832+ox0,i=sy*512+sx;
      float alpha=(reg.alpha[j]&255)/255f;
      for(int c=0;c<3;c++){
        int q=i+c*s,z=old+c*fullS;
        if(!Float.isFinite(out[q])){o.counter("Textured512NonFiniteRejected",1);return false;}
        short v=quant((out[q]-in[q])*255*alpha);
        {
          if(!Float.isFinite(fullIn[z])||!Float.isFinite(fullOut[z])){
            o.counter("Textured832ShadowNonFiniteRejected",1);return false;
          }
          short prior=quant((fullOut[z]-fullIn[z])*255*alpha);
          if(Float.floatToRawIntBits(in[q])!=Float.floatToRawIntBits(fullIn[z]))idiff++;
          if(Float.floatToRawIntBits(out[q])!=Float.floatToRawIntBits(fullOut[z]))fdiff++;
          if(v!=prior)qdiff++;
          delta[j*3+c]=prior; // retain stock output in shadow even if candidate matches
        }
        checked++;
      }
    }
  }
  if(!source.equals(log.textured512ReadOnlySource())||!scope.equals(log.textured512Scope())||
      generation!=log.textured512CurrentModelGeneration()||checked!=expected){
    o.counter("Textured512ScopeOrCoverageChanged",1);return false;
  }
  {
    String alpha=Textured512Probe12.hex(java.security.MessageDigest.getInstance("SHA-256").digest(reg.alpha));
    Textured512Probe12.ApprovedProof approved=Textured512Probe12.observed(identity,source,scope,generation,
        832,512,expected,checked,idiff,fdiff,qdiff);
    log.textured512Result(approved,alpha,info,expected,checked,idiff,fdiff,qdiff);
    o.counter(approved!=null?"Textured512ShadowExact":"Textured512ShadowRejected",1);
  }
  return true;
 }
 static float unit(float v){return Math.max(0,Math.min(1,v));}
 /** Upstream RGB endpoint and three independently clipped score channels: blemish, acne, spot. With default acne=1,spot=1,texture=0 the effective gate is max(bm,am,fm). Exactly one semantic alpha contributes via those scores. */
 public static float blemishAlpha(float bm,float am,float fm,float acne,float spot){return unit(Math.max(am*acne,fm*spot)+Math.max(0,bm-Math.max(am,fm))*acne*spot);}
 static short quant(float codes){return(short)Math.round(Math.max(-255,Math.min(255,codes))*128f);}
 public static float bi(float[] p,int off,int w,int h,float x,float y){int a=(int)Math.floor(x),b=(int)Math.floor(y);float u=x-a,v=y-b;int l=Faces.clip(a,0,w-1),r=Faces.clip(a+1,0,w-1),t=Faces.clip(b,0,h-1),d=Faces.clip(b+1,0,h-1);return((1-u)*p[off+t*w+l]+u*p[off+t*w+r])*(1-v)+((1-u)*p[off+d*w+l]+u*p[off+d*w+r])*v;}
 public static float dx(Patch p,float x,float y,int c){Rect r=p.face.rect;if(x<r.left||x>r.right-1||y<r.top||y>r.bottom-1)return 0;int x0=(int)x,y0=(int)y;float u=x-x0,v=y-y0;int j=(y0-r.top)*r.width()+x0-r.left;int j1=x0+1<r.right?j+1:j,k=y0+1<r.bottom?r.width():0;short[] d=p.delta;return(((1-u)*d[j*3+c]+u*d[j1*3+c])*(1-v)+((1-u)*d[(j+k)*3+c]+u*d[(j1+k)*3+c])*v)/128f;}
 /** Fast exact preview at the prepared raster scale: one pixel copy; do not resample photo, scan only the union of edited faces; retain strongest absolute delta for overlaps. */
 static Bitmap direct(Bitmap src,Field field,float amount,int selected){Bitmap out=src.copy(Bitmap.Config.ARGB_8888,true);Rect union=new Rect();List<Patch> active=new ArrayList<>();for(Patch p:field.patches){if(selected!=-1&&selected!=p.face.id)continue;union.union(p.face.rect);active.add(p);}if(amount==0||union.isEmpty())return out;int w=union.width(),h=union.height();int[] row=new int[w*24];short[] d=new short[row.length*3];for(int y=union.top;y<union.bottom;y+=24){int n=Math.min(24,union.bottom-y);Arrays.fill(d,(short)0);Rect strip=new Rect(union.left,y,union.right,y+n);for(Patch p:active){Rect z=new Rect(strip);if(!z.intersect(p.face.rect))continue;for(int yy=z.top;yy<z.bottom;yy++){int a=3*((yy-y)*w+z.left-union.left),b=3*((yy-p.face.rect.top)*p.face.rect.width()+z.left-p.face.rect.left);for(int k=0;k<z.width()*3;k++)if(Math.abs(p.delta[b+k])>Math.abs(d[a+k]))d[a+k]=p.delta[b+k];}}out.getPixels(row,0,w,union.left,y,w,n);for(int j=0;j<w*n;j++){int rgb=row[j],edited=0xff000000;for(int c=0;c<3;c++){int sh=16-8*c;edited|=Faces.clip(Math.round((rgb>>sh&255)+d[j*3+c]*(amount/128f)),0,255)<<sh;}row[j]=edited;}out.setPixels(row,0,w,union.left,y,w,n);}return out;}
 public static Bitmap render(Bitmap original,Field field,float strength,int selected){int w=original.getWidth(),h=original.getHeight();if(w==field.w&&h==field.h)return direct(original,field,strength,selected);int[] p=Faces.pixels(original);for(int y=0;y<h;y++)for(int x=0;x<w;x++){int i=y*w+x,color=p[i],out=0xff000000;float xx=(x+.5f)*field.w/w-.5f,yy=(y+.5f)*field.h/h-.5f;
 for(int c=0;c<3;c++){int sh=16-8*c;float d=0;for(Patch q:field.patches)if(selected<0||selected==q.face.id){float v=dx(q,xx,yy,c);if(Math.abs(v)>Math.abs(d))d=v;}out|=Faces.clip(Math.round(((color>>sh)&255)+d*strength),0,255)<<sh;}p[i]=out;}return Bitmap.createBitmap(p,w,h,Bitmap.Config.ARGB_8888);}
}
