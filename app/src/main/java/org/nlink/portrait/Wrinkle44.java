package org.nlink.portrait;

/**
 * PixelMaster wrinkles_v2 pixel contract. Oriented SDR sRGB analysis pixels only.
 * Source contract and attribution in WRINKLE44.md. No Android or model lifecycle
 * dependencies here. One invocation, then reuse the signed motion-free RGB field.
 */
public final class Wrinkle44 {
    public static final String MODEL = "wrinkles_v2";
    public static final int N = 512;
    static final int P=N*N;
    private Wrinkle44() {}
    @FunctionalInterface public interface Cancel { void check() throws Exception; }
    @FunctionalInterface public interface Model { float[] predict(float[] rgbMask) throws Exception; }
    public static final class Area {
        public final int x,y,w,h;
        public final byte[] skin;
        public Area(int left,int top,int width,int height,byte[] input) {
            if(left<0 || top<0 || width<1 || height<1 || width>2048 || height>2048 ||
                    input==null || (long)width*height!=input.length) throw new IllegalArgumentException("region");
            x=left;y=top;w=width;h=height;skin=input;
        }
        float alpha(int px,int py) {
            if(px<x || py<y || px-x>=w || py-y>=h) return 0f;
            return (skin[(py-y)*w+px-x]&255)/255f;
        }
    }

    public static final class Crop {
        public final int x,y,w,h;
        private Crop(int x,int y,int w,int h) { this.x=x; this.y=y; this.w=w; this.h=h; }
    }

    /** Edge-clipped projection of the selected face's supported skin, never a full-frame mask. */
    public static Crop bounds(int w,int h,Area area,boolean afterWarp){
        if(w<1 || h<1 || w>2048 || h>2048 || area.x>w-area.w || area.y>h-area.h)
            throw new IllegalArgumentException("analysis geometry");
        int l=w,t=h,r=0,b=0,nn=0;
        for(int y=0;y<area.h;y++)for(int x=0;x<area.w;x++){
            if((area.skin[y*area.w+x]&255)<=12) continue;
            int ax=area.x+x,ay=area.y+y;
            nn++;l=Math.min(l,ax);t=Math.min(t,ay);r=Math.max(r,ax+1);b=Math.max(b,ay+1);
        }
        if(nn<64 || nn==area.skin.length || r-l<8 || b-t<8)
            throw new IllegalArgumentException("empty, unsegmented or insufficient facial support");
        double half=Math.max(r-l,b-t)*(afterWarp?1.30:1.26)*.5;
        double cx=(l+r)*.5,cy=(t+b)*.5;
        int x=Math.max(0,(int)Math.floor(cx-half)),y=Math.max(0,(int)Math.floor(cy-half));
        return new Crop(x,y,Math.min(w,(int)Math.ceil(cx+half))-x,Math.min(h,(int)Math.ceil(cy+half))-y);
    }
    private static int bound(int a,int edge){return Math.max(0,Math.min(a,edge-1));}
    private static float mix(float p,float q,float u,float v,float x,float y){
        return ((1f-x)*p+x*q)*(1f-y)+((1f-x)*u+x*v)*y;
    }
    static float[] pack(int[] pixels,int w,int h,Area a,Crop box,Cancel c)throws Exception {
        if((long)w*h!=pixels.length)throw new IllegalArgumentException("pixel extent");
        float[] ins=new float[4*P];
        int support=0;
        for(int j=0;j<N;j++){
            if((j&31)==0)c.check();
            float py=box.y+(j+.5f)*box.h/N-.5f;
            int iy=(int)Math.floor(py),y=bound(iy,h),b=bound(iy+1,h);
            float v=py-iy;
            for(int i=0;i<N;i++){
                float px=box.x+(i+.5f)*box.w/N-.5f;
                int ix=(int)Math.floor(px),x=bound(ix,w),r=bound(ix+1,w);
                float u=px-ix;
                int p=pixels[y*w+x],q=pixels[y*w+r],s=pixels[b*w+x],z=pixels[b*w+r],k=j*N+i;
                for(int channel=0;channel<3;channel++){
                    int shift=16-8*channel;
                    ins[channel*P+k]=mix((p>>>shift)&255,(q>>>shift)&255,
                        (s>>>shift)&255,(z>>>shift)&255,u,v)/255f;
                }
                float m=mix(a.alpha(x,y),a.alpha(r,y),a.alpha(x,b),a.alpha(r,b),u,v);
                ins[3*P+k]=m;
                if(m>0)support++;
            }
        }
        if(support==0 || support==P)throw new IllegalArgumentException("degenerate face mask");
        return ins;
    }

    /** Returns HWC signed Q7 code-value deltas exactly matching PortraitCore.Patch. */
    public static short[] prepare(int[] pixels,int w,int h,Area a,boolean afterWarp,Model model,Cancel c)
            throws Exception {
        c.check();
        Crop crop=bounds(w,h,a,afterWarp);
        Portrait195 meter195=Portrait195.current();
        long start195=meter195==null?0L:System.nanoTime();
        float[] in=pack(pixels,w,h,a,crop,c);
        if(meter195!=null)meter195.time(MODEL+"Pack195",System.nanoTime()-start195);
        c.check();
        float[] out=model.predict(in);
        c.check();
        if(out==null || out.length!=3*P)throw new IllegalStateException("expected RGB endpoint 1x3x512x512");
        // Endpoint, not a predicted residual. Zero skin permits no edit. The model already
        // consumed soft skin weights; do not multiply by the same alpha a second time.
        for(int k=0;k<out.length;k++){
            float q=out[k];
            if(!Float.isFinite(q))throw new IllegalStateException("non-finite endpoint");
            out[k]=in[3*P+(k%P)]==0f ? 0f : q-in[k];
        }
        short[] field=new short[3*a.skin.length];
        for(int y=0;y<a.h;y++){
            if((y&15)==0)c.check();
            int sy=a.y+y;
            if(sy<crop.y || sy>=crop.y+crop.h)continue;
            float fy=(sy-crop.y+.5f)*N/crop.h-.5f;
            int by=(int)Math.floor(fy),t=bound(by,N)*N,b=bound(by+1,N)*N;
            for (int x=0;x<a.w;x++){
                int pos=y*a.w+x,sx=a.x+x;
                if(a.skin[pos]==0 || sx<crop.x || sx>=crop.x+crop.w)continue;
                float fx=(sx-crop.x+.5f)*N/crop.w-.5f;
                int bx=(int)Math.floor(fx),l=bound(bx,N),r=bound(bx+1,N);
                for(int ch=0;ch<3;ch++){
                    int offset=ch*P;
                    float v=mix(out[offset+t+l],out[offset+t+r],out[offset+b+l],out[offset+b+r],fx-bx,fy-by);
                    field[3*pos+ch]=(short)Math.round(Math.max(-1f,Math.min(1f,v))*255f*128f);
                }
            }
        }
        c.check();
        return field;
    }
}

