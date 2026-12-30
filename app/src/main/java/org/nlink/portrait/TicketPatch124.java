package org.nlink.portrait;

import android.graphics.Rect;

/** Private export handoff only. The face catalogue remains the original, full one.
 * Planning costs no raster allocation. The source patch is never modified. */
public final class TicketPatch124 {
    private final PortraitCore.Patch source;
    private final int x, y, width, height;

    private TicketPatch124(PortraitCore.Patch p, int x, int y, int w, int h) {
        source=p; this.x=x; this.y=y; width=w; height=h;
    }

    public static TicketPatch124 plan(PortraitCore.Patch p) {
        Rect r=p.face.rect;
        int w=r.width(), h=r.height();
        if(w<=0 || h<=0 || (long)w*h!=p.face.alpha.length || (long)w*h*3!=p.delta.length ||
            (p.blemishHeads!=null && p.blemishHeads.length!=p.delta.length)) return null;
        int l=w, t=h, last=-1, b=-1;
        short[] d=p.delta;
        for(int y=0,i=0;y<h;y++){
            if((y&31)==0 && Thread.currentThread().isInterrupted()) return null;
            for(int x=0;x<w;x++,i+=3){
                if((d[i]|d[i+1]|d[i+2])==0) continue;
                if(x<l)l=x;
                if(x>last)last=x;
                if(y<t)t=y;
                b=y;
            }
        }
        // Preserve the zero neighbour on each side for exact bilinear interpolation.
        // An all-zero slot is still a prepared face and must keep its ID and order.
        if(last<0)return new TicketPatch124(p,0,0,1,1);
        int x0=Math.max(0,l-1),y0=Math.max(0,t-1);
        return new TicketPatch124(p,x0,y0,Math.min(w,last+2)-x0,Math.min(h,b+2)-y0);
    }

    public long bytes(){return (source.blemishHeads==null?7L:10L)*width*height+256L;}

    public PortraitCore.Patch materialize(){
        Faces.Region old=source.face;
        Rect r=old.rect;
        if(width==r.width() && height==r.height())return source;
        byte[] alpha=new byte[width*height];
        short[] rgb=new short[alpha.length*3];
        byte[] heads=source.blemishHeads==null?null:new byte[rgb.length];
        for(int j=0;j<height;j++){
            int from=(y+j)*r.width()+x;
            System.arraycopy(old.alpha,from,alpha,j*width,width);
            if(heads!=null)System.arraycopy(source.blemishHeads,from*3,heads,j*width*3,width*3);
            System.arraycopy(source.delta,from*3,rgb,j*width*3,width*3);
        }
        int left=r.left+x, top=r.top+y;
        Faces.Region face=new Faces.Region(new Rect(left,top,left+width,top+height),alpha,old.conf,old.id);
        face.lostWrinkleSupport53=old.lostWrinkleSupport53;
        PortraitCore.Patch dst=new PortraitCore.Patch(face,rgb);
        dst.blemishHeads=heads;
        return dst;
    }
}
