package org.nlink.portrait;

import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.function.BooleanSupplier;

/** Optional ARM64 mask reduction on an existing, validated ORT output lease. */
final class SkinAlpha77 {
    private SkinAlpha77() {}
    private static class Library {
        static final boolean loaded=load();
        private static boolean load(){
            try{System.loadLibrary("nlinkskin77");return true;}
            catch(UnsatisfiedLinkError | SecurityException unavailable){return false;}
        }
    }

    private static native boolean compute(FloatBuffer source,int count,int offset,int length,byte[] output);

    // Do not change tensor ownership, repeat inference, or use a partial mask after a failed chunk.
    static byte[] reduce(FloatBuffer source,int n,BooleanSupplier cancel,OrtOps stack)throws InterruptedException {
        SegAlphaLease12.requireLayout(source,n);
        SegAlphaLease12.check(cancel);
        if(n==512*512 && source.isDirect() && source.capacity()==source.remaining() &&
                source.order()==ByteOrder.nativeOrder() && Library.loaded){
            byte[] out=new byte[n];
            boolean ok=true;
            for(int i=0;i<n;i+=16384){
                SegAlphaLease12.check(cancel);
                try{ok=compute(source,n,i,Math.min(n-i,16384),out);}
                catch(UnsatisfiedLinkError missing){ok=false;}
                if(!ok)break;
            }
            SegAlphaLease12.check(cancel);
            if(ok){
                if(stack!=null)stack.counter("segformer_b0HalidePixels",n);
                return out;
            }
        }
        if(stack!=null)stack.counter("segformer_b0BoundJavaPixels",n);
        return SegAlphaLease12.tiledSkin(source,n,cancel);
    }
}
