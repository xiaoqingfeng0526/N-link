package org.nlink.portrait;

import java.util.Random;
import org.junit.Test;
import static org.junit.Assert.*;

public final class TexturedTile832Test {
    private static void compare(int w, int h, int x0, int y0) {
        int[] px = new int[w*h];
        Random r = new Random(140832L);
        for (int i=0; i<px.length; i++) px[i]=r.nextInt();
        float[] expected=Faces.chw(px,w,h,x0,y0,832,832,832,false);
        float[] actual=TexturedTile832.sample(px,w,h,x0,y0);
        assertEquals(expected.length,actual.length);
        for(int i=0;i<expected.length;i++)
            if(Float.floatToRawIntBits(expected[i])!=Float.floatToRawIntBits(actual[i]))
                fail("Different float at CHW index "+i+" for tile "+x0+","+y0);
    }

    @Test public void insideAndGridOverlap() {
        compare(832,832,0,0);
        compare(1800,1900,592,592);
        compare(1800,1900,1264,592);
    }

    @Test public void clampsBothAxesAndTinyImages() {
        compare(1,1,-80,-80);
        compare(960,902,592,592);
        compare(750,200,-80,0);
        compare(1120,1230,-80,592);
    }

    @Test public void allCodesAndRgbOrderIgnoreAlpha() {
        int[] px = new int[256];
        for(int i=0;i<256;i++)px[i]=(i<<24)|(i<<16)|((255-i)<<8)|(i^85);
        float[] rgb=TexturedTile832.sample(px,256,1,0,0);
        for(int i=0;i<256;i++){
            assertEquals(i/255f,rgb[i],0f);
            assertEquals((255-i)/255f,rgb[832*832+i],0f);
            assertEquals((i^85)/255f,rgb[2*832*832+i],0f);
        }
    }
}
