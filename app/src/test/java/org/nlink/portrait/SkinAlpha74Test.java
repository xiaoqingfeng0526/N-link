package org.nlink.portrait;

import java.nio.FloatBuffer;
import java.util.Arrays;
import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Test;
import static org.junit.Assert.*;

public class SkinAlpha74Test {
    private void verify(float[] p) throws Exception {
        int n=p.length/19;
        float[] before=p.clone();
        byte[] ref=SegAlphaLease12.collapseReference(FloatBuffer.wrap(p),n,()->false);
        assertArrayEquals(ref,SegAlphaLease12.skinAlpha74(p,n,()->false));
        assertTrue(Arrays.equals(before,p));
    }
    @Test public void everyWinnerRunnerUpTieAndBoundary() throws Exception {
        int n=19*19*257;
        float[] p=new float[19*n];
        Arrays.fill(p,-3f);
        for(int i=0;i<n;i++){
            int a=(i/257)%19,b=i/257/19;
            p[n*b+i]=-.2f;
            p[n*a+i]=(i%257)*1.8f/255f-.1f;
            if(i%7==0)p[n*b+i]=p[n*a+i];
        }
        verify(p);
    }
    @Test public void oddLengthFloatsAndSpecialValues() throws Exception {
        Random r=new Random(7401);
        for(int n:new int[]{1,3,257,4095,4096,4097,512*512}){
            float[] p=new float[n*19];
            for(int i=0;i<p.length;i++)p[i]=Float.intBitsToFloat(r.nextInt());
            verify(p);
            Arrays.fill(p,Float.NaN);
            p[10*n]=Float.POSITIVE_INFINITY;
            p[n]=Float.NEGATIVE_INFINITY;
            verify(p);
            p[n]=Float.POSITIVE_INFINITY;
            verify(p);
        }
    }
    @Test public void cancelBeforeDuringAndAtEnd() {
        float[] p=new float[19*8192];
        for(int stop=1;stop<=4;stop++){
            int limit=stop;
            AtomicInteger calls=new AtomicInteger();
            assertThrows(InterruptedException.class,()->SegAlphaLease12.skinAlpha74(p,8192,()->calls.incrementAndGet()>=limit));
        }
    }
    @Test public void refusesPartialExtraEmptyAndOverflow() {
        for(int n:new int[]{0,1,3,-1})
            assertThrows(IllegalArgumentException.class,()->SegAlphaLease12.skinAlpha74(new float[38],n,()->false));
        assertThrows(ArithmeticException.class,()->SegAlphaLease12.skinAlpha74(new float[0],Integer.MAX_VALUE,()->false));
    }
}
