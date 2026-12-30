package org.nlink.portrait;

import android.graphics.Bitmap;
import android.graphics.Rect;
import java.lang.ref.WeakReference;
import java.util.List;

/**
 * Prepared-field scope only. Serial worker; never publishes a caller-owned buffer.
 * P4-v1 full-frame neutral sRGB, opaque, source and output raster dimensions equal.
 * It does not alter Model/ROI inference, preview resolution, or the old band/export method.
 */
public final class StrengthRaster {
    private static final int MAX_PIXELS = 2097152;

    private final int w, h, sourceW, sourceH;
    private final boolean preparedGrid, sourceGrid;
    private final int[] rowStart;
    // One entry for changed pixel, and 3 unrounded float coefficients, row-major.
    private final int[] xIndex;
    private final float[] coeff;
    private WeakReference<Bitmap> previous = new WeakReference<>(null);
    private int stamp = -1;
    private int[] input;
    public final int affectedPixels;

    private StrengthRaster(int w, int h, int sourceW, int sourceH, int[] rows,
                           int[] xIndex, float[] coeff, int n, boolean preparedGrid) {
        this.w=w;this.h=h;this.sourceW=sourceW;this.sourceH=sourceH;rowStart=rows;
        this.xIndex=xIndex;this.coeff=coeff;affectedPixels=n;
        this.preparedGrid=preparedGrid;this.sourceGrid=w==sourceW&&h==sourceH;
    }

    // No scratch is displayed; leave space for the original app, live surface and reference fallback.
    public static boolean supported(Bitmap src) {
        if(src==null||src.isRecycled()||src.getConfig()!=Bitmap.Config.ARGB_8888 ||
            src.hasAlpha()||src.getColorSpace()==null||!src.getColorSpace().isSrgb()) return false;
        return Math.max(src.getWidth(),src.getHeight())<=2048&&(long)src.getWidth()*src.getHeight()<=MAX_PIXELS;
    }

    public static StrengthRaster create(int w,int h,int fw,int fh,PortraitCore.Field f,
                                        List<PortraitCore.Patch> patches,boolean demoPreparedGrid,
                                        Faces.Stop stop) throws InterruptedException {
        return create(w,h,fw,fh,f,patches,demoPreparedGrid,stop,null);
    }
    // A budget belongs to this analysis, never a process-wide mutable flag.
    public static StrengthRaster create(int w,int h,int fw,int fh,PortraitCore.Field f,
                                        List<PortraitCore.Patch> patches,boolean demoPreparedGrid,
                                        Faces.Stop stop,java.util.function.LongSupplier budget) throws InterruptedException {
        final long pixels=(long)w*h;
        if(w<=0||h<=0||fw<=0||fh<=0||pixels>MAX_PIXELS||patches.isEmpty())return null;
        if(demoPreparedGrid&&(w!=f.w||h!=f.h))return null;
        final float[] xs=new float[w], ys=new float[h];
        if(demoPreparedGrid){
            for(int x=0;x<w;x++)xs[x]=x;
            for(int y=0;y<h;y++)ys[y]=y;
        }else{
            for(int x=0;x<w;x++)xs[x]=(float)(((x+.5)*fw/w)*f.w/fw-.5);
            for(int y=0;y<h;y++)ys[y]=(float)(((y+.5)*fh/h)*f.h/fh-.5);
        }
        final int pcount=patches.size();
        final int[] starts=new int[pcount], ends=new int[pcount];
        for(int i=0;i<pcount;i++){
            Rect r=patches.get(i).face.rect;
            starts[i]=lower(xs,r.left);ends[i]=lower(xs,r.right-1);
            if(ends[i]<w&&xs[ends[i]]==r.right-1)ends[i]++;
        }
        final long available=budget==null
            ? Runtime.getRuntime().maxMemory()-Runtime.getRuntime().totalMemory()+Runtime.getRuntime().freeMemory()
            : budget.getAsLong();
        long cap=0;
        for(int i=0;i<pcount;i++){
            Rect r=patches.get(i).face.rect;
            int y0=lower(ys,r.top),y1=lower(ys,r.bottom-1);
            if(y1<h&&ys[y1]==r.bottom-1)y1++;
            cap+=Math.max(0,ends[i]-starts[i])*(long)(y1-y0);
        }
        cap=Math.min(cap,pixels);
        if(available<((48L<<20)+16L*cap+12L*pixels))return null;
        final int[] ix=new int[(int)cap], rows=new int[h+1];
        final float[] coeff=new float[(int)cap*3];
        final int[] rowPatches=new int[pcount];
        int n=0;
        for(int y=0;y<h;y++){
            Faces.check(stop);rows[y]=n;
            float fy=ys[y];int active=0,xStart=w,xEnd=0;
            for(int i=0;i<pcount;i++){
                Rect r=patches.get(i).face.rect;
                if(fy>=r.top&&fy<=r.bottom-1&&starts[i]<ends[i]){
                    rowPatches[active++]=i;xStart=Math.min(xStart,starts[i]);xEnd=Math.max(xEnd,ends[i]);
                }
            }
            for(int x=xStart;x<xEnd;x++){
                float d0=0,d1=0,d2=0,fx=xs[x];
                for(int j=0;j<active;j++){
                    int id=rowPatches[j];
                    if(x<starts[id]||x>=ends[id])continue;
                    PortraitCore.Patch p=patches.get(id);
                    float a,b,c;
                    if(demoPreparedGrid){
                        int k=3*((y-p.face.rect.top)*p.face.rect.width()+x-p.face.rect.left);
                        a=p.delta[k]/128f;b=p.delta[k+1]/128f;c=p.delta[k+2]/128f;
                    }else{
                        a=PortraitCore.dx(p,fx,fy,0);b=PortraitCore.dx(p,fx,fy,1);c=PortraitCore.dx(p,fx,fy,2);
                    }
                    if(Math.abs(a)>Math.abs(d0))d0=a;
                    if(Math.abs(b)>Math.abs(d1))d1=b;
                    if(Math.abs(c)>Math.abs(d2))d2=c;
                }
                if(d0!=0||d1!=0||d2!=0){ix[n]=x;coeff[3*n]=d0;coeff[3*n+1]=d1;coeff[3*n+2]=d2;n++;}
            }
        }
        Faces.check(stop);rows[h]=n;
        return new StrengthRaster(w,h,fw,fh,rows,ix,coeff,n,demoPreparedGrid);
    }

    /** Caller owns a bounded, immutable upload buffer. Do not expose the raster's backing arrays. */
    public void put109(int[] target,int first) throws InterruptedException {
        if(preparedGrid || first<0 || ((long) first + affectedPixels)*4>target.length)
            throw new IllegalArgumentException("preview packet bounds");
        int at=first*4;
        for(int y=0;y<h;y++){
            if((y&31)==0 && Thread.currentThread().isInterrupted())throw new InterruptedException();
            for(int i=rowStart[y];i<rowStart[y+1];i++){
                target[at++]=y*w+xIndex[i];
                for(int c=0;c<3;c++)target[at++]=Float.floatToRawIntBits(coeff[i*3+c]);
            }
        }
    }

    private static int lower(float[] arr,float k) {
        int l=0,r=arr.length;
        while(l<r){int m=(l+r)>>>1;if(arr[m]<k)l=m+1;else r=m;}
        return l;
    }

    public Bitmap draw(Bitmap source,float strength,Faces.Stop stop)throws InterruptedException {
        Faces.check(stop);
        if(!supported(source)||source.getWidth()!=w||source.getHeight()!=h) return null;
        if(strength==0||affectedPixels==0)return source;
        int id=source.getGenerationId();
        if(previous.get()!=source||id!=stamp||input==null){
            int[] s=new int[w*h];
            source.getPixels(s,0,w,0,0,w,h);
            Faces.check(stop);
            // A concurrently edited caller bitmap is not eligible to publish this snapshot.
            if(id!=source.getGenerationId())return null;
            input=s;previous=new WeakReference<>(source);stamp=id;
        }
        int[] next=input.clone();
        for(int y=0;y<h;y++){
            Faces.check(stop);
            mixRow30(input,next,y*w,y,strength);
        }
        Faces.check(stop);
        if(id!=source.getGenerationId())return null;
        final Bitmap result=Bitmap.createBitmap(next,w,h,Bitmap.Config.ARGB_8888);
        result.setHasAlpha(false);
        if(stop!=null&&stop.stop()){result.recycle();throw new InterruptedException();}
        return result;
    }

    // Owner-only, whole-preview SDR. Each pass reads the preceding rounded result.
    // At a half-code tie, channel() can read the previous or next scanline.
    // Row y-1 is safe to commit only AFTER computing all of row y.
    public void compose30(int[] pixels,int[] pending,boolean[] activeRows,float strength,
                          Faces.Stop stop)throws InterruptedException {
        if(pixels.length!=w*h || pending.length<2*w || pixels==pending ||
            (activeRows!=null && activeRows.length!=h))throw new IllegalArgumentException();
        Faces.check(stop);
        if(strength==0 || affectedPixels==0)return;
        for(int y=0;y<=h;y++){
            Faces.check(stop);
            if(y<h && rowStart[y]!=rowStart[y+1]){
                mixRow30(pixels,pending,(y&1)*w,y,strength);
                if(activeRows!=null)activeRows[y]=true;
            }
            if(y>0){
                int at=(y-1)*w, src=((y-1)&1)*w;
                for(int i=rowStart[y-1];i<rowStart[y];i++){
                    int x=xIndex[i];
                    pixels[at+x]=pending[src+x];
                }
            }
        }
    }

    private void mixRow30(int[] input,int[] next,int dst,int y,float strength) {
        double iy=((y+.5)*sourceH/h)*h/sourceH-.5;
        for(int i=rowStart[y];i<rowStart[y+1];i++){
            int x=xIndex[i],k=i*3,p=input[y*w+x];
            float a=coeff[k]*strength,b=coeff[k+1]*strength,c=coeff[k+2]*strength;
            int r,g,u;
            if(preparedGrid){
                r=Math.round(((p>>>16)&255)+a);g=Math.round(((p>>>8)&255)+b);u=Math.round((p&255)+c);
            }else{
                // P4 computes a double source interpolation even when the full-grid input
                // and output mathematically use identical centers. Retain the same weighted
                // base and order at half-code ties. The integer base is exact elsewhere:
                // fp source-coordinate error is under 1e-10 at our <=1.45MP dimensions.
                double ix=((x+.5)*sourceW/w)*w/sourceW-.5;
                r=channel(input,p,16,a,ix,iy);g=channel(input,p,8,b,ix,iy);u=channel(input,p,0,c,ix,iy);
            }
            next[dst+x]=0xff000000|(clip(r)<<16)|(clip(g)<<8)|clip(u);
        }
    }

    private int channel(int[] input,int p,int shift,float d,double ix,double iy) {
        final int center=code(p,shift);
        final double v=center+(double)d;
        // Guard even uncommon center-resampling half ties across camera resolutions.
        if(sourceGrid || Math.abs((v-Math.floor(v))-.5)>1e-9)return (int)Math.round(v);
        int x0=(int)Math.floor(ix),y0=(int)Math.floor(iy);
        double ux=ix-x0,uy=iy-y0;
        int l=Faces.clip(x0,0,w-1),r=Faces.clip(x0+1,0,w-1),t=Faces.clip(y0,0,h-1),b=Faces.clip(y0+1,0,h-1);
        double base=(code(input[t*w+l],shift)*(1-ux)+code(input[t*w+r],shift)*ux)*(1-uy)
                    +(code(input[b*w+l],shift)*(1-ux)+code(input[b*w+r],shift)*ux)*uy;
        return (int)Math.round(base+d);
    }
    private static int clip(int c){return Math.max(0,Math.min(255,c));}
    private static int code(int p,int s){return (p>>>s)&255;}
}
