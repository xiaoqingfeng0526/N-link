package org.nlink.portrait;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.util.Objects;
import java.util.function.BooleanSupplier;

/** Allocates only bound full-frame NCHW tensors; owns them until close. Never returns a live buffer. */
final class SegAlphaLease12 implements AutoCloseable {
    interface Producer {
        // For trusted adapters only. Views belong to the call; no retention after return.
        void fill(FloatBuffer input, FloatBuffer output) throws Exception;
    }
    static final int CHANNELS=19, INPUT_CHANNELS=3;
    private final int n;
    private FloatBuffer input, output;
    private boolean closed, busy;

    SegAlphaLease12(int width,int height) {
        if(width<=0||height<=0)throw new IllegalArgumentException("invalid raster");
        this.n=Math.multiplyExact(width,height);
        input=allocate(Math.multiplyExact(n,INPUT_CHANNELS));
        output=allocate(Math.multiplyExact(n,CHANNELS));
    }
    private static FloatBuffer allocate(int count) {
        return ByteBuffer.allocateDirect(Math.multiplyExact(count,Float.BYTES))
                         .order(ByteOrder.nativeOrder()).asFloatBuffer();
    }

    // Package-internal for constructing prebound ORT descriptors only; one descriptor per lease buffer.
    synchronized FloatBuffer bindingInput() { ensure(); return input.duplicate(); }
    synchronized FloatBuffer bindingOutput() { ensure(); return output.duplicate(); }
    synchronized long heldDirectBytes() { ensure(); return ((long)input.capacity()+output.capacity())*Float.BYTES; }

    static void check(BooleanSupplier cancel)throws InterruptedException {
        if(Thread.currentThread().isInterrupted()||cancel.getAsBoolean())throw new InterruptedException("face parsing canceled; no mask");
    }

    synchronized byte[] run(float[] chw,BooleanSupplier cancel,Producer producer)throws Exception {
        return run(chw,cancel,producer,null);
    }
    synchronized byte[] run(float[] chw,BooleanSupplier cancel,Producer producer,OrtOps stack)throws Exception {
        ensure();
        Objects.requireNonNull(cancel);Objects.requireNonNull(producer);
        if(chw.length!=input.capacity())throw new IllegalArgumentException("unexpected dense NCHW input geometry");
        check(cancel);
        busy=true;
        try {
            FloatBuffer i=input.duplicate();
            long since=stack==null?0:stack.start();
            i.clear();i.put(chw);
            if(stack!=null)stack.measure("segformer_b0BoundInputCopy",since);
            check(cancel);
            // A failed/canceled call's logits never escape. A successful producer must fill all channels.
            producer.fill(input.asReadOnlyBuffer(),output.duplicate());
            check(cancel);
            long maskSince=stack==null?0:stack.start();
            try{return SkinAlpha77.reduce(output.asReadOnlyBuffer(),n,cancel,stack);}
            finally{if(stack!=null)stack.measure("segformer_b0MaskCpu",maskSince);}
        } finally {busy=false;}
    }

    static byte[] collapse(FloatBuffer scores,int pixels,BooleanSupplier cancel)throws InterruptedException {
        requireLayout(scores,pixels);
        check(cancel);
        float[] best=new float[pixels],next=new float[pixels];
        java.util.Arrays.fill(best,-Float.MAX_VALUE);
        java.util.Arrays.fill(next,-Float.MAX_VALUE);
        byte[] label=new byte[pixels];
        java.util.Arrays.fill(label,(byte)-1);
        for(int c=0;c<CHANNELS;c++){
            int base=c*pixels;
            for(int i=0;i<pixels;i++){
                if((i&16383)==0)check(cancel);
                float v=scores.get(base+i);
                if(v>best[i]){next[i]=best[i];best[i]=v;label[i]=(byte)c;}
                else if(v>next[i])next[i]=v;
            }
        }
        for(int i=0;i<pixels;i++){
            if((i&16383)==0)check(cancel);
            byte id=label[i];
            label[i]=(id==1||id==10)?(byte)(int)(255*Math.min(1,Math.max(0,(best[i]-next[i]-.1f)/1.8f))):0;
        }
        check(cancel);
        return label;
    }
    static void requireLayout(FloatBuffer scores,int pixels){
        if(pixels<=0 || scores.position()!=0 || scores.remaining()!=Math.multiplyExact(pixels,CHANNELS))
            throw new IllegalArgumentException("invalid dense 19xHxW logit layout");
    }
    // Only channels 1 and 10 contribute alpha. Once any outsider ties or
    // beats the strongest skin score, the reference's top-two margin is
    // non-positive or its winner is outside skin. No need to rank the rest.
    static byte[] skinAlpha74(float[] scores,int pixels,BooleanSupplier cancel)throws InterruptedException {
        if(pixels<=0 || scores.length!=Math.multiplyExact(pixels,CHANNELS))
            throw new IllegalArgumentException("invalid dense 19xHxW logit layout");
        check(cancel);
        byte[] alpha=new byte[pixels];
        skinTile(scores,pixels,alpha,0,cancel);
        return alpha;
    }
    // Bulk reads avoid per-value JNI/direct-buffer access. Each tile writes
    // a disjoint slice of the initially zeroed destination, including ties.
    static byte[] tiledSkin(FloatBuffer scores,int pixels,BooleanSupplier cancel)throws InterruptedException {
        requireLayout(scores,pixels);
        check(cancel);
        FloatBuffer cursor=scores.duplicate();
        final int block=4096;
        float[] scratch=new float[CHANNELS*Math.min(block,pixels)];
        byte[] alpha=new byte[pixels];
        for(int start=0;start<pixels;start+=block){
            check(cancel);
            int count=Math.min(pixels-start,block);
            for(int c=0;c<CHANNELS;c++){
                cursor.position(c*pixels+start);
                cursor.get(scratch,c*count,count);
            }
            skinTile(scratch,count,alpha,start,cancel);
        }
        return alpha;
    }
    private static void skinTile(float[] scores,int pixels,byte[] alpha,int offset,
                                 BooleanSupplier cancel)throws InterruptedException {
        pixelsLoop: for(int i=0;i<pixels;i++){
            if((i&4095)==0)check(cancel);
            float a=scores[pixels+i], b=scores[10*pixels+i];
            // The scalar oracle ignores NaN and negative infinity.
            if(!(a>-Float.MAX_VALUE))a=-Float.MAX_VALUE;
            if(!(b>-Float.MAX_VALUE))b=-Float.MAX_VALUE;
            float best=a>b?a:b, next=a>b?b:a;
            if(best==next)continue;
            float outside=scores[i];
            if(outside>=best)continue;
            if(outside>next)next=outside;
            for(int c=2;c<CHANNELS;c++){
                if(c==10)continue;
                float v=scores[c*pixels+i];
                if(v>=best)continue pixelsLoop;
                if(v>next)next=v;
            }
            alpha[offset+i]=(byte)(int)(255*Math.min(1,Math.max(0,(best-next-.1f)/1.8f)));
        }
        check(cancel);
    }

    static byte[] collapseReference(FloatBuffer scores,int pixels,BooleanSupplier cancel)throws InterruptedException {
        if(pixels<=0 || scores.position()!=0 || scores.remaining()!=Math.multiplyExact(pixels,CHANNELS))
            throw new IllegalArgumentException("invalid dense 19xHxW logit layout");
        check(cancel);
        byte[] alpha=new byte[pixels];
        for(int i=0;i<pixels;i++){
            if((i&4095)==0)check(cancel);
            float best=-Float.MAX_VALUE,next=-Float.MAX_VALUE;int id=-1;
            for(int c=0;c<CHANNELS;c++){
                float v=scores.get(i+c*pixels);
                if(v>best){next=best;best=v;id=c;}else if(v>next)next=v;
            }
            if(id==1||id==10)alpha[i]=(byte)(int)(255*Math.min(1,Math.max(0,(best-next-.1f)/1.8f)));
        }
        check(cancel);
        return alpha;
    }

    private void ensure(){if(closed||busy)throw new IllegalStateException("closed or active parser binding");}
    @Override public synchronized void close(){
        if(closed)return;
        ensure();closed=true;input=null;output=null;
    }
}
