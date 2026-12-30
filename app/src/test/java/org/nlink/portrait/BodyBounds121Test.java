package org.nlink.portrait;

import com.nikonlink.portrait.api.FrameKey;
import com.nikonlink.portrait.api.MappedRgb8;
import com.nikonlink.portrait.api.RectPx;
import com.nikonlink.portrait.api.Rgb8;
import java.util.Arrays;
import java.util.Random;
import org.junit.Test;
import static org.junit.Assert.*;

public final class BodyBounds121Test {
    private static Body46.Prepared prepare(FrameKey frame, byte[] mask, short[] delta) {
        return new Body46.Prepared(frame,Body46.State.READY,mask,
            new BodySkin46.Window(mask,frame.getWidth(),frame.getHeight()),delta);
    }
    private static FrameKey frame(int w,int h) {
        return new FrameKey("b".repeat(64),w,h,1,"off","srgb");
    }
    @Test public void skipsEmptyStripsButIncludesEdgePixels() {
        FrameKey f=frame(8280,5520);
        byte[] mask=new byte[256*256];
        mask[0]=1;mask[mask.length-1]=(byte)255;
        Body46.Prepared p=prepare(f,mask,new short[3*BodySkin46.D]);
        assertNull(p.supportInBand121(new RectPx(41,0,8100,5520)));
        assertNull(p.supportInBand121(new RectPx(0,64,8280,64)));
        assertEquals(new RectPx(0,0,1,1),p.supportInBand121(new RectPx(0,0,1,1)));
        assertEquals(new RectPx(8279,5519,1,1),p.supportInBand121(new RectPx(8279,5519,1,1)));
        assertNull(Body46.Prepared.rejected(f,Body46.State.NO_FACE).supportInBand121(f.getBounds()));
    }
    @Test public void croppedAndFullRenderSamePixelsEvenAtOddBoundaries() throws Exception {
        Random random=new Random(121);
        short[] q=new short[3*BodySkin46.D];
        for(int i=0;i<q.length;i++)q[i]=(short)(random.nextInt(16000)-8000);
        int narrower=0, skipped=0;
        for(int[] size:new int[][]{{1,1},{93,117},{256,256},{701,457},{8280,5520},{4040,6064}}){
            FrameKey f=frame(size[0],size[1]);
            byte[] mask=new byte[256*256];
            for(int y=39;y<=205;y++)for(int x=58;x<164;x++)if(random.nextInt(5)!=0)mask[256*y+x]=1;
            Body46.Prepared p=prepare(f,mask,q);
            for(int i=0;i<39;i++){
                int w=Math.min(size[0],i%2==0?size[0]:1+random.nextInt(283));
                int h=Math.min(size[1],new int[]{1,24,65,97}[i%4]);
                RectPx band=new RectPx(random.nextInt(size[0]-w+1),random.nextInt(size[1]-h+1),w,h);
                RectPx clipped=p.supportInBand121(band);
                int stride=w*3+5;
                byte[] buf=new byte[9+stride*h];
                random.nextBytes(buf);
                byte[] ref=buf.clone();
                p.apply(f,new MappedRgb8(new Rgb8(ref,w,h,stride,7),band),65,()->false);
                if(clipped!=null){
                    assertTrue(band.contains(clipped));
                    int offset=7+stride*(clipped.getTop()-band.getTop())+3*(clipped.getLeft()-band.getLeft());
                    p.apply(f,new MappedRgb8(new Rgb8(buf,clipped.getWidth(),clipped.getHeight(),stride,offset),clipped),65,()->false);
                    if(clipped.getWidth()<w)narrower++;
                }else skipped++;
                assertTrue(Arrays.equals(ref,buf));
            }
        }
        assertTrue(narrower>30 && skipped>30);
    }
}
