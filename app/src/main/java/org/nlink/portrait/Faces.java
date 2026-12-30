package org.nlink.portrait;
import android.graphics.*;import android.media.FaceDetector;import java.util.*;import java.io.*;
/** OpenCV Zoo YuNet 2023mar independent geometry; SegFormer-B0/CelebAMask 19 classes. Engineered conservative alpha, not PixelMaster's desktop parser. */
public final class Faces {
 public interface Stop{boolean stop();}
 public static void check(Stop s)throws InterruptedException{if(s!=null&&s.stop())throw new InterruptedException();}
 static int clip(int v,int lo,int hi){return Math.max(lo,Math.min(hi,v));}
 public static class Region{public final Rect rect;public final byte[] alpha;public final float conf;public final int id;
 // True only if an initially usable wrinkle mask became too sparse at an overlap.
 boolean lostWrinkleSupport53;
 public boolean lostWrinkleSupport53(){return lostWrinkleSupport53;}
 private final Guides208.Box box208;
 // Same neutral bitmap coordinates as rect. Optional for older sparse snapshots.
 public float[] points257(){return box208==null?null:box208.points257();}
 private final boolean soleCandidate211;
 public final boolean soleCandidate211(){return soleCandidate211;}
 // Absence of detector metadata is not proof of an intentional size exclusion.
 public boolean confirmedSmall209(int w,int h,int percent){
    return percent>0&&percent<=30&&w>0&&h>0&&box208!=null&&
        box208.activeW>0&&box208.activeH>0&&box208.w>0&&box208.h>0&&
        Float.isFinite(box208.w)&&Float.isFinite(box208.h)&&!box208.permits(w,h,percent);
 }
 public boolean permits208(int w,int h,int percent){return percent==0||box208!=null&&box208.permits(w,h,percent);}
 Region(Rect r,byte[] a,float c,int id){this(r,a,c,id,null);}
 Region(Rect r,byte[] a,float c,int id,Guides208.Box box){this(r,a,c,id,box,false);}
 private Region(Rect r,byte[] a,float c,int id,Guides208.Box box,boolean sole){
    rect=r;alpha=a;conf=c;this.id=id;box208=box;soleCandidate211=sole;
 }}
 static int[] pixels(Bitmap im){int[] p=new int[im.getWidth()*im.getHeight()];im.getPixels(p,0,im.getWidth(),0,0,im.getWidth(),im.getHeight());return p;}
 public static float[] chw(int[] px,int W,int H,int x0,int y0,int rw,int rh,int n,boolean norm){
    try{return pack49(px,W,H,x0,y0,rw,rh,n,norm,3,null);}
    catch(InterruptedException impossible){throw new AssertionError(impossible);}
 }
 static float[] pack49(int[] px,int W,int H,int x0,int y0,int rw,int rh,int n,boolean norm,int channels,Stop stop)throws InterruptedException {
 check(stop);
 if(channels!=3&&channels!=4)throw new IllegalArgumentException("RGB or RGB+mask");
 float[] a=new float[channels*n*n];float[] mean={.485f,.456f,.406f},sd={.229f,.224f,.225f};
 for(int j=0;j<n;j++){if((j&15)==0)check(stop);float sy=y0+(j+.5f)*rh/n-.5f;int y=(int)Math.floor(sy);float fy=sy-y;for(int i=0;i<n;i++){float sx=x0+(i+.5f)*rw/n-.5f;int x=(int)Math.floor(sx);float fx=sx-x;
 int p=px[clip(y,0,H-1)*W+clip(x,0,W-1)],q=px[clip(y,0,H-1)*W+clip(x+1,0,W-1)],u=px[clip(y+1,0,H-1)*W+clip(x,0,W-1)],v=px[clip(y+1,0,H-1)*W+clip(x+1,0,W-1)];
 for(int c=0;c<3;c++){int sh=16-c*8;float z=((((p>>sh)&255)*(1-fx)+((q>>sh)&255)*fx)*(1-fy)+(((u>>sh)&255)*(1-fx)+((v>>sh)&255)*fx)*fy)/255f;a[c*n*n+j*n+i]=norm?(z-mean[c])/sd[c]:z;}}}return a;}
 public static List<Region> detect(OrtOps ort,Bitmap src,Stop stop)throws Exception{
    return detectPacked49(ort,src,stop,0,0,null);
 }
 // Only for a one-photo main-face export. Preserve the original detector ordering on
 // ties and test the exact skin coverage threshold before accepting any candidate.
 public static List<Region> detectMain25(OrtOps ort,Bitmap src,Stop stop,int outW,int outH)throws Exception {
    if(outW<1||outH<1)throw new IllegalArgumentException("invalid export dimensions");
    return detectPacked49(ort,src,stop,outW,outH,null);
 }
 static long projectedArea25(float[] g,int w,int h,int ow,int oh){
    int size=Math.max(40,Math.round(3.95f*g[2]));
    int x=Math.round(g[0]-size/2f),y=Math.round(g[1]-1.70f*g[2]);
    int l=Math.max(x,0),t=Math.max(y,0),r=Math.min(w,x+size),b=Math.min(h,y+size);
    if(l>=r||t>=b)return 0;
    long dx=(long)Math.ceil((double)r*ow/w)-(long)Math.floor((double)l*ow/w);
    long dy=(long)Math.ceil((double)b*oh/h)-(long)Math.floor((double)t*oh/h);
    return dx*dy;
 }
 /** packed, if supplied, is the opaque sRGB array used to construct src in this invocation. */
 public static List<Region> detectPacked49(OrtOps ort,Bitmap src,Stop stop,int ow,int oh,int[] packed)throws Exception{
 return detectPacked108(ort,src,stop,ow,oh,packed,null);
 }
 public static List<Region> detectPacked108(OrtOps ort,Bitmap src,Stop stop,int ow,int oh,int[] packed,Body46.Call108 body)throws Exception{
 check(stop);
 int W=src.getWidth(),H=src.getHeight();
 if(ow<0||oh<0||(ow==0)!=(oh==0))throw new IllegalArgumentException("invalid export dimensions");
 if(packed!=null&&(long)W*H!=packed.length)throw new IllegalArgumentException("neutral raster");
 if(W<8||H<8)return Collections.emptyList();
 long yStart=ort.start();
 List<float[]> detected=YuNet.guides(ort,src,stop);
 final List<float[]> raw208=detected;
 if(body!=null){ort.measure("Body108FrontYuNet",yStart);body.remember207(src,detected,ort.detectorId185());}
 if(ow>0){
    detected=new ArrayList<>(detected);
    detected.sort((a,b)->Long.compare(projectedArea25(b,W,H,ow,oh),projectedArea25(a,W,H,ow,oh)));
    ort.counter("Main25Candidates",detected.size());
 }
 check(stop);
 List<Region> res=new ArrayList<>();
 if(detected.isEmpty())return res;
 if(packed!=null)ort.counter("GeometryReadBytesSaved49",4L*packed.length);
 int[] px=packed==null?pixels(src):packed;
 for(float[] guide:detected){
    check(stop);
    float ex=guide[0],ey=guide[1],eye=guide[2],confidence=guide[3];
    int side=Math.max(40,Math.round(3.95f*eye));
    int sx=Math.round(ex-side/2f),sy=Math.round(ey-1.70f*eye);
    Rect r=new Rect(Math.max(0,sx),Math.max(0,sy),Math.min(W,sx+side),Math.min(H,sy+side));
    if(r.isEmpty())continue;
    // Ranked export still parses every candidate which can veto part of the winner.
    // Disjoint candidates below the first accepted face never affect that mask.
    if(ow>0&&!res.isEmpty()&&!overlaps53(res.get(0).rect,r))continue;
    long pack195=ort.start();
    float[] packed195=pack49(px,W,H,sx,sy,side,side,512,true,3,stop);
    ort.measure("segformer_b0Pack195",pack195);
    byte[] small=ort.segmentationAlpha(packed195,stop);
    byte[] mask=new byte[r.width()*r.height()];
    int covered=0;
 for(int y=r.top;y<r.bottom;y++){if(((y-r.top)&15)==0)check(stop);for(int x=r.left;x<r.right;x++){int ax=clip((x-sx)*512/side,2,509),ay=clip((y-sy)*512/side,2,509),v=small[ay*512+ax]&255; // only inward feather: never add outside semantic support
 int i=ay*512+ax;
 int s=v*4+(small[i-2]&255)+(small[i+2]&255)+(small[i-1024]&255)+(small[i+1024]&255);v=v*s/(8*255);mask[(y-r.top)*r.width()+x-r.left]=(byte)v;if(v>64)covered++;}}
    if(covered>r.width()*r.height()*.045)
        res.add(new Region(r,mask,confidence,res.size(),Guides208.box(raw208,guide),raw208.size()==1));
 }
 // Gate on the original semantic support before applying any ownership exclusions.
 // Region IDs, main-face ranking and projected boxes must survive partial occlusion.
 separateOwners53(res,stop);
 if(ow>0&&res.size()>1)res.subList(1,res.size()).clear();
 return res;
 }
 private static boolean overlaps53(Rect a,Rect b){
    return a.left<b.right&&b.left<a.right&&a.top<b.bottom&&b.top<a.bottom;
 }
 /** Mutates only unpublished alpha arrays. Disallow another accepted face's
  * whole crop including semantic holes. A one-sample margin prevents bilinear
  * reprojection from leaking a neighboring delta back into that crop. */
 static void separateOwners53(List<Region> accepted,Stop stop)throws InterruptedException {
    for(Region a:accepted){
        check(stop);
        Rect r=a.rect;
        boolean touched=false,wasUsable=false;
        for(Region b:accepted){
            if(a==b || !overlaps53(r,b.rect))continue;
            if(!touched){wasUsable=wrinkleSupport53(a,stop);touched=true;}
            int left=Math.max(r.left,b.rect.left-1)-r.left;
            int right=Math.min(r.right,b.rect.right+1)-r.left;
            int top=Math.max(r.top,b.rect.top-1);
            int bottom=Math.min(r.bottom,b.rect.bottom+1);
            for(int y=top;y<bottom;y++){
                if(((y-top)&15)==0)check(stop);
                int base=(y-r.top)*r.width();
                Arrays.fill(a.alpha,base+left,base+right,(byte)0);
            }
        }
        if(wasUsable&&!wrinkleSupport53(a,stop))a.lostWrinkleSupport53=true;
    }
 }
 // Exactly Wrinkle44.bounds' support criteria. Do not downgrade an initially
 // malformed or unsegmented mask to an overlap skip. Only intersecting faces pay.
 private static boolean wrinkleSupport53(Region a,Stop stop)throws InterruptedException {
    int w=a.rect.width(),h=a.rect.height(),left=w,top=h,right=-1,bottom=-1,n=0;
    boolean hole=false;
    for(int y=0;y<h;y++){
        if((y&31)==0)check(stop);
        for(int x=0;x<w;x++){
            if((a.alpha[y*w+x]&255)<=12){hole=true;continue;}
            left=Math.min(left,x);right=Math.max(right,x);
            top=Math.min(top,y);bottom=y;n++;
        }
        if(hole&&n>=64&&right-left>=7&&bottom-top>=7)return true;
    }
    return false;
 }
}
