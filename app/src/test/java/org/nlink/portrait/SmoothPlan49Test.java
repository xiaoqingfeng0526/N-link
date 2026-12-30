package org.nlink.portrait;

import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import org.junit.Test;
import static org.junit.Assert.*;

public final class SmoothPlan49Test {
    @Test public void overlapKeepsFaceOrderAndIgnoresEmptyAndUnselectedAreas() throws Exception {
        SmoothPlan49<Integer> p=new SmoothPlan49<>(80,0);
        p.add(7,10,10,745,25,(x,y)->x>20,null);
        p.add(2,100,10,675,25,(x,y)->x<672,null);
        p.add(3,680,10,820,25,(x,y)->false,null);
        List<Integer> order=new ArrayList<>();
        for(SmoothPlan49.Tile<Integer> t:p.tiles()){
            assertEquals(0,t.y);
            for(SmoothPlan49.Part<Integer> part:t.parts)order.add(part.target);
        }
        assertEquals(Arrays.asList(7,2,7),order);
        assertEquals(1,p.savedRuns());
    }

    @Test public void eachSupportedPixelHasExactlyOneCoreAcrossSignedShifts() throws Exception {
        int w=1397,h=795;
        Random random=new Random(83249);
        for(int halo:new int[]{16,80,240})for(int shift:new int[]{-71,0,157,1000}){
            int core=832-2*halo;
            int left=random.nextInt(50),top=random.nextInt(100);
            SmoothPlan49<Integer> p=new SmoothPlan49<>(halo,shift);
            p.add(0,left,top,w,h,(x,y)->true,null);
            byte[] touched=new byte[w*h];
            for(SmoothPlan49.Tile<Integer> tile:p.tiles()){
                assertEquals(0,Math.floorMod(tile.x-shift,core));
                assertEquals(0,Math.floorMod(tile.y-shift,core));
                for(SmoothPlan49.Part<Integer> b:tile.parts){
                    assertTrue(b.left>=tile.x&&b.top>=tile.y);
                    assertTrue(b.right<=tile.x+core&&b.bottom<=tile.y+core);
                    for(int y=b.top;y<b.bottom;y++)for(int x=b.left;x<b.right;x++)
                        touched[y*w+x]++;
                }
            }
            for(int y=0;y<h;y++)for(int x=0;x<w;x++)
                if(touched[y*w+x]!=(x>=left&&y>=top?1:0))fail("missing or duplicate core");
        }
    }

    @Test public void cancelWhileSearchingEmptyMask() throws Exception {
        SmoothPlan49<Integer> p=new SmoothPlan49<>(80,0);
        int[] searched={0};
        try{
            p.add(1,0,0,2048,2048,(x,y)->{searched[0]++;return false;},()->searched[0]>=672*16);
            fail("cancel ignored");
        }catch(InterruptedException expected){
            assertEquals(672*16,searched[0]);
            assertFalse(p.tiles().iterator().hasNext());
        }
    }

    @Test public void detachedHeapMayTransferButNeverExposeSlicesOrNativeStorage(){
        float[] all={0f,1f,2f,3f};
        assertSame(all,OrtOps.takeOutput49(FloatBuffer.wrap(all)));
        FloatBuffer section=FloatBuffer.wrap(all,1,2);
        assertArrayEquals(new float[]{1,2},OrtOps.takeOutput49(section.slice()),0);
        assertArrayEquals(new float[]{1,2},OrtOps.takeOutput49(section),0);
        assertNotSame(all,OrtOps.takeOutput49(FloatBuffer.wrap(all).asReadOnlyBuffer()));
        FloatBuffer direct=ByteBuffer.allocateDirect(16).asFloatBuffer();
        direct.put(all).rewind();
        float[] result=OrtOps.takeOutput49(direct);
        direct.put(0,42f);
        assertArrayEquals(all,result,0);
    }
}
