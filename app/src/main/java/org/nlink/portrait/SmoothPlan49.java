package org.nlink.portrait;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

/**
 * One neutral source, model and alignment per invocation. Both smoothers consume
 * RGB alone. Only the post-inference scatter depends on the selected face.
 * Keep coordinates and targets here, never decoded tiles or model outputs.
 */
final class SmoothPlan49<T> {
    static final int EDGE = 832;
    interface Support { boolean contains(int x, int y); }
    static final class Part<T> {
        final int left,top,right,bottom;
        final T target;
        Part(T target,int l,int t,int r,int b) {
            this.target=target; left=l; top=t; right=r; bottom=b;
        }
    }
    static final class Tile<T> {
        final int x,y;
        final List<Part<T>> parts=new ArrayList<>();
        Tile(int x,int y){this.x=x;this.y=y;}
    }
    private final int shift,core;
    private final LinkedHashMap<Long,Tile<T>> jobs=new LinkedHashMap<>();
    private int count;
    SmoothPlan49(int halo,int shift) {
        if(halo<16 || halo>240 || halo%16!=0)throw new IllegalArgumentException("unaligned halo");
        core=EDGE-2*halo;
        this.shift=Math.floorMod(shift,core);
    }
    Iterable<Tile<T>> tiles(){return jobs.values();}
    int savedRuns(){return count-jobs.size();}
    void add(T target,int left,int top,int right,int bottom,Support support,Faces.Stop stop)
            throws InterruptedException {
        Faces.check(stop);
        int gx=Math.floorDiv(left-shift,core)*core+shift;
        int gy=Math.floorDiv(top-shift,core)*core+shift;
        for(int y=gy;y<bottom;y+=core)for(int x=gx;x<right;x+=core){
            int l=Math.max(left,x),t=Math.max(top,y),r=Math.min(right,x+core),b=Math.min(bottom,y+core);
            boolean live=false;
            for(int j=t;j<b&&!live;j++){
                if(((j-t)&15)==0)Faces.check(stop);
                for(int i=l;i<r;i++)if(support.contains(i,j)){live=true;break;}
            }
            if(!live)continue;
            long key=((long)y<<32)|(x&0xffffffffL);
            Tile<T> tile=jobs.get(key);
            if(tile==null){tile=new Tile<>(x,y);jobs.put(key,tile);}
            tile.parts.add(new Part<>(target,l,t,r,b));
            count++;
        }
    }
}
