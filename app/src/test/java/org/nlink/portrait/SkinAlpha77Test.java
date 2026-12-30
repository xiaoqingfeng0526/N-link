package org.nlink.portrait;

import java.nio.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Test;
import static org.junit.Assert.*;

public class SkinAlpha77Test {
    @Test public void fallbackPreservesMarginTiesAndLayout() throws Exception {
        int n=33;
        float[] x=new float[19*n];
        x[n]=1.9f;x[n+1]=Float.NaN;x[10*n+1]=.9f;
        x[n+2]=x[10*n+2]=4f;
        x[n+3]=Float.POSITIVE_INFINITY;
        FloatBuffer direct=ByteBuffer.allocateDirect(x.length*4).order(ByteOrder.nativeOrder()).asFloatBuffer();
        direct.put(x);direct.rewind();
        for(FloatBuffer b:new FloatBuffer[]{FloatBuffer.wrap(x),direct}){
            assertArrayEquals(SegAlphaLease12.skinAlpha74(x,n,()->false),
                 SkinAlpha77.reduce(b.asReadOnlyBuffer(),n,()->false,null));
            assertEquals(0,b.position());
        }
    }

    @Test public void neverPublishPartialResult() throws Exception {
        int n=33000;
        FloatBuffer x=FloatBuffer.allocate(n*19);
        AtomicInteger calls=new AtomicInteger();
        try{SkinAlpha77.reduce(x,n,()->calls.incrementAndGet()==4,null);fail();}
        catch(InterruptedException expected){assertEquals(4,calls.get());}
        x.position(1);
        try{SkinAlpha77.reduce(x,n,()->false,null);fail();}
        catch(IllegalArgumentException expected){}
    }
    @Test public void boundLeaseWorksWithLibraryAbsent() throws Exception {
        int n=512*512;
        FloatBuffer x=ByteBuffer.allocateDirect(n*19*4).order(ByteOrder.nativeOrder()).asFloatBuffer();
        x.put(10*n+17,1f);x.put(n+17,.5f);
        byte[] out=SkinAlpha77.reduce(x.asReadOnlyBuffer(),n,()->false,null);
        assertEquals(n,out.length);assertEquals(56,out[17]&255);
    }

    @Test public void tileTailAndSpecialValuesMatchReference() throws Exception {
        java.util.Random random=new java.util.Random(78);
        for(int n:new int[]{1,4095,4096,4097,8193,17971}){
            FloatBuffer source=ByteBuffer.allocateDirect(n*19*4)
                .order(ByteOrder.nativeOrder()).asFloatBuffer();
            for(int i=0;i<n*19;i++)source.put(i,random.nextFloat()*4-2);
            for(int i=0;i<n;i+=41)source.put(i,Float.NaN);
            for(int i=0;i<n;i+=67)source.put(i+n,Float.POSITIVE_INFINITY);
            for(int i=0;i<n;i+=101)source.put(i+10*n,Float.POSITIVE_INFINITY);
            source.put(n-1,Float.NEGATIVE_INFINITY);
            source.put(2*n-1,5f);
            if(n>1)source.put(11*n-1,3f);
            FloatBuffer frozen=source.asReadOnlyBuffer();
            assertArrayEquals(SegAlphaLease12.collapseReference(frozen,n,()->false),
                    SegAlphaLease12.tiledSkin(frozen,n,()->false));
            assertEquals(0,frozen.position());
        }
    }

    @Test public void cancellationWithLaterTileNeverPublishes() throws Exception {
        int n=12289;
        FloatBuffer scores=FloatBuffer.allocate(n*19);
        scores.put(n+4096,4);
        AtomicInteger polls=new AtomicInteger();
        try{
            SegAlphaLease12.tiledSkin(scores,n,()->polls.incrementAndGet()==6);
            fail("cancelled tile exposed a mask");
        }catch(InterruptedException expected){assertEquals(6,polls.get());}
        assertEquals(0,scores.position());
        assertEquals(255,SegAlphaLease12.tiledSkin(scores,n,()->false)[4096]&255);
    }
}
