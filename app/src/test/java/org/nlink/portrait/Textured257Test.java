package org.nlink.portrait;

import org.junit.Test;
import java.io.IOException;
import java.util.Arrays;
import static org.junit.Assert.*;

public final class Textured257Test {
    private static float[] canonical() {
        return new float[]{92.54978f,165.30096f,197.79192f,167.87724f,143.14313f,
                231.40852f,103.27446f,280.2872f,174.32204f,283.15894f};
    }
    @Test public void fivePointsIndependentOfLegacyBoxAndCaller() throws Exception {
        float[] p=canonical();
        Guides208.Box box=new Guides208.Box(28,23,500,320,p);
        Guides208.Box old=new Guides208.Box(28,23,500,320);
        assertNull(old.points257());
        p[0]=0;
        float[] leaked=box.points257();
        leaked[1]=Float.NaN;
        assertArrayEquals(canonical(),box.points257(),0f);
        for(int threshold=0;threshold<=30;threshold++)
            assertEquals(old.permits(2500,1600,threshold),box.permits(2500,1600,threshold));
        float[] rotated=canonical();
        for(int i=0;i<10;i+=2){
            float x=rotated[i];
            rotated[i]=640-rotated[i+1]*2;
            rotated[i+1]=2*x+7;
        }
        Textured257.Fit fit=new Textured257.Fit(rotated);
        assertEquals(0,fit.a,1e-6);
        assertEquals(-.5,fit.b,1e-6);
        assertEquals(-3.5,fit.tx,.0001);
        assertEquals(320,fit.ty,.0001);
    }
    @Test public void rejectsMissingCollapsedMirroredAndDamagedLandmarks(){
        assertThrows(IOException.class,()->new Textured257.Fit(null));
        assertThrows(IOException.class,()->new Textured257.Fit(new float[10]));
        float[] p=canonical();
        for(int i=0;i<10;i+=2)p[i]=288-p[i];
        assertThrows(IOException.class,()->new Textured257.Fit(p));
        p[0]=Float.NaN;
        assertThrows(IOException.class,()->new Textured257.Fit(p));
    }
    @Test public void signedRgbBlackPaddingAndZeroFourthPlane() throws Exception {
        int[] px=new int[288*384];
        Arrays.fill(px,0xff0080ff);
        Textured257.Fit fit=new Textured257.Fit(canonical());
        float[] in=Textured257.pack(px,288,384,fit,null);
        int plane=320*384;
        assertEquals(4*plane,in.length);
        for(int i=0;i<plane;i++){
            boolean pad=i%320<16||i%320>=304;
            assertEquals(-1f,in[i],1e-6f);
            assertEquals(pad?-1f:1f/255,in[plane+i],1e-6f);
            assertEquals(pad?-1f:1f,in[plane*2+i],1e-6f);
            assertEquals(0,Float.floatToIntBits(in[3*plane+i]));
        }
        assertThrows(InterruptedException.class,()->Textured257.pack(px,288,384,fit,()->true));
    }
    @Test public void signedMaskAndMalformedOutputAreNotSilentNoops() throws Exception {
        int p=320*384;
        float[] input=new float[4*p], out=new float[4*p];
        Arrays.fill(out,0,p,.5f);
        out[3*p+17]=-1f; out[3*p+18]=1f;
        Textured257.changes(input,out,null);
        assertEquals(0f,input[15],0f);
        assertEquals(31.875f,input[16],0f);
        assertEquals(0f,input[17],0f);
        assertEquals(63.75f,input[18],0f);
        assertThrows(InterruptedException.class,()->Textured257.changes(input,out,()->true));
        assertThrows(IOException.class,()->Textured257.changes(input,new float[3*p],null));
        out[4*p-1]=Float.NaN;
        assertThrows(IOException.class,()->Textured257.changes(input,out,null));
        out[4*p-1]=1.01f;
        assertThrows(IOException.class,()->Textured257.changes(input,out,null));
        assertEquals(31.875f,input[16],0f);
    }
}
