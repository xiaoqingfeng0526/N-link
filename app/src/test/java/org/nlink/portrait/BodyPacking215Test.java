package org.nlink.portrait;

import org.junit.Test;
import static org.junit.Assert.*;

public final class BodyPacking215Test {
    // Independent scalar reference from the original per-channel sampler.
    private static float sample(int[] px,int w,int h,double u,double v,int c) {
        int shift=16-8*c;
        double x=Math.max(0,Math.min(w-1,u*w-.5)),y=Math.max(0,Math.min(h-1,v*h-.5));
        int p=(int)y*w+(int)x,dx=x<w-1?1:0,dy=y<h-1?w:0;
        float a=(float)(x-(int)x),b=(float)(y-(int)y);
        return (((px[p]>>>shift)&255)*(1-a)+((px[p+dx]>>>shift)&255)*a)*(1-b)
            + (((px[p+dy]>>>shift)&255)*(1-a)+((px[p+dy+dx]>>>shift)&255)*a)*b;
    }

    @Test public void interleavedSelfieAndPlanarMaskedBodyPreserveAllBits() {
        for(int[] size:new int[][]{{1,1},{853,1280},{1000,333}}) {
            int w=size[0],h=size[1];
            int[] px=new int[w*h];
            for(int i=0;i<px.length;i++)px[i]=0xff000000|(0x9e3779b9*i);
            byte[] support=new byte[256*256];
            for(int i=0;i<support.length;i++)if(i%256<53 && i/256>72)support[i]=(byte)(i*17);
            BodySkin46.Window win=new BodySkin46.Window(support,w,h);
            float[] seg=BodySkin46.segmentInput(px,w,h);
            float[] body=win.input(px,w,h,support);
            assertEquals(3*256*256,seg.length);
            assertEquals(4*512*512,body.length);
            for(int k=0;k<256*256;k++){
                double u=(k%256+.5)/256,v=(k/256+.5)/256;
                for(int c=0;c<3;c++)equalBits(sample(px,w,h,u,v,c)/127.5f-1f,seg[3*k+c]);
            }
            for(int k=0;k<512*512;k++){
                double u=win.x0+(k%512+.5)*(win.x1-win.x0)/512;
                double v=win.y0+(k/512+.5)*(win.y1-win.y0)/512;
                for(int c=0;c<3;c++)equalBits(sample(px,w,h,u,v,c)/255f,body[c*512*512+k]);
                equalBits((support[(int)(v*256)*256+(int)(u*256)]&255)/255f,body[3*512*512+k]);
            }
        }
    }
    private static void equalBits(float expected,float actual) {
        assertEquals(Float.floatToRawIntBits(expected),Float.floatToRawIntBits(actual));
    }
}
