package org.nlink.portrait;

import java.util.List;

/** Optional entry for already verified model installation, on the existing ORT owner thread.
 * Supply current measured face regions, selected targets only, in neutral SDR coordinates.
 * The host remains responsible for source identity, model epoch, cache lifetime and publication. */
public final class WrinkleField44 {
    private WrinkleField44() {}
    public static PortraitCore.Field prepare(OrtOps ops,int[] px,int width,int height,
            List<Faces.Region> selected,boolean afterWarp,Faces.Stop stop)throws Exception {
        return prepareWithModel53(px,width,height,selected,afterWarp,stop,
            input->ops.forward(Wrinkle44.MODEL,input,Wrinkle44.N,4,stop));
    }
    static PortraitCore.Field prepareWithModel53(int[] px,int width,int height,
            List<Faces.Region> selected,boolean afterWarp,Faces.Stop stop,Wrinkle44.Model model)throws Exception {
        Faces.check(stop);
        if(selected==null || selected.isEmpty() || selected.size()>16)throw new IllegalArgumentException("selection");
        if(width<1||height<1||width>2048||height>2048||(long)width*height!=px.length)
            throw new IllegalArgumentException("analysis geometry");
        PortraitCore.Field field=new PortraitCore.Field(width,height);
        int inferred=0;
        for(Faces.Region region:selected) {
            Faces.check(stop);
            android.graphics.Rect r=region.rect;
            Wrinkle44.Area a=new Wrinkle44.Area(r.left,r.top,r.width(),r.height(),region.alpha);
            if(a.x>width-a.w || a.y>height-a.h)throw new IllegalArgumentException("analysis geometry");
            if(region.lostWrinkleSupport53){
                // Preserve detector order and patch identity in a mixed result.
                // Never publish this field unless another selected face succeeds.
                field.patches.add(new PortraitCore.Patch(region,new short[3*region.alpha.length]));
                continue;
            }
            short[] delta=Wrinkle44.prepare(px,width,height,a,afterWarp,model,()->Faces.check(stop));
            inferred++;
            field.patches.add(new PortraitCore.Patch(region,delta));
        }
        Faces.check(stop);
        if(inferred==0)throw new IllegalStateException("LOW_CONFIDENCE");
        return field;
    }
}
