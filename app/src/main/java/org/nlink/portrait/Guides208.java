package org.nlink.portrait;

import java.util.ArrayList;
import java.util.List;

/** Keep YuNet widths separately. Geometry, four-value eye vectors, IDs, ownership
 * masks, NMS, main-face ranking and lookup by the original vector stay unchanged. */
final class Guides208 extends ArrayList<float[]> {
    static final class Box {
        final float w,h;
        final int activeW,activeH;
        private final float[] points257;
        float[] points257(){return points257==null?null:points257.clone();}
        Box(float w,float h,int activeW,int activeH) {this(w,h,activeW,activeH,null);}
        Box(float w,float h,int activeW,int activeH,float[] points) {
            if(points!=null && points.length!=10)throw new IllegalArgumentException("YuNet five points");
            points257=points==null?null:points.clone();
            this.w=w;this.h=h;this.activeW=activeW;this.activeH=activeH;
        }
        boolean permits(int width,int height,int percent) {
            if(percent==0)return true;
            if(width<=0 || height<=0 || percent<0 || percent>30 ||
               activeW<=0 || activeH<=0 || w<=0 || h<=0 || !Float.isFinite(w) || !Float.isFinite(h))return false;
            // Undo the two independently rounded YuNet resize axes. No padding,
            // crop, skin ROI, integer rounding or eye-distance approximation.
            double cutoff=(double)percent*Math.min(width,height);
            return 100.0*w*width >= cutoff*activeW && 100.0*h*height >= cutoff*activeH;
        }
    }
    private final java.util.IdentityHashMap<float[],Box> boxes = new java.util.IdentityHashMap<>();
    void add208(float[] eye,Box box){add(eye);if(box!=null)boxes.put(eye,box);}
    static Box box(List<float[]> eyes,float[] eye){
        return eyes instanceof Guides208 ? ((Guides208)eyes).boxes.get(eye) : null;
    }
    static List<float[]> copy208(List<float[]> raw){
        Guides208 out=new Guides208();
        for(float[] g:raw)out.add208(g.clone(),box(raw,g));
        return out;
    }
    static boolean allows(List<float[]> eyes,int index,int width,int height,int percent) {
        if(percent==0)return true;
        Box b=box(eyes,eyes.get(index));
        return b!=null && b.permits(width,height,percent);
    }
}
