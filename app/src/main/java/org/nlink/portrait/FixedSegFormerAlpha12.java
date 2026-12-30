package org.nlink.portrait;

import ai.onnxruntime.*;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;

/** Android/ORT 1.23.2 candidate for existing pinned SegFormer FP32 only, not an NPU path. */
public final class FixedSegFormerAlpha12 implements AutoCloseable {
    private static final int SIDE=512;
    private static final String IN="input", OUT="output";
    private final OrtSession session;
    private final OrtOps stack;
    private final SegAlphaLease12 scratch;
    private final OnnxTensor inTensor,outTensor;
    private final Map<String,OnnxTensor> inputs,outputs;
    private boolean closed;

    /** Caller uses the existing verified SegFormer session, keeps its options alive, and closes this binding first. */
    public FixedSegFormerAlpha12(OrtEnvironment env,OrtSession session,OrtOps stack)throws OrtException {
        this.session=session;this.stack=stack;
        validate(session.getInputInfo(),IN,3);
        validate(session.getOutputInfo(),OUT,19);
        scratch=new SegAlphaLease12(SIDE,SIDE);
        OnnxTensor i=null,o=null;
        try {
            i=OnnxTensor.createTensor(env,scratch.bindingInput(),new long[]{1,3,SIDE,SIDE});
            o=OnnxTensor.createTensor(env,scratch.bindingOutput(),new long[]{1,19,SIDE,SIDE});
            inputs=Map.of(IN,i);outputs=Map.of(OUT,o);
        } catch(OrtException|RuntimeException|Error e) {
            if(o!=null)o.close();if(i!=null)i.close();scratch.close();throw e;
        }
        inTensor=i;outTensor=o;
    }
    static void validate(Map<String,NodeInfo> map,String name,int ch) {
        if(map.size()!=1||!map.containsKey(name)||!(map.get(name).getInfo() instanceof TensorInfo))
            throw new IllegalArgumentException("expected one named "+name+" tensor");
        TensorInfo t=(TensorInfo)map.get(name).getInfo();
        if(t.type!=OnnxJavaType.FLOAT)throw new IllegalArgumentException("expected FP32 "+name);
        long[] shape=t.getShape();
        if(shape.length!=4||(shape[0]!=1&&shape[0]!=-1)||shape[1]!=ch||shape[2]!=SIDE||shape[3]!=SIDE)
            throw new IllegalArgumentException("expected fixed dense NCHW "+name+" with optional dynamic batch");
    }
    public synchronized long directBytes(){if(closed)throw new IllegalStateException("closed");return scratch.heldDirectBytes();}
    public synchronized byte[] alpha(float[] chw,BooleanSupplier cancel)throws Exception {
        if(closed)throw new IllegalStateException("closed");
        return scratch.run(chw,cancel,(in,out)->{
            try(OrtSession.RunOptions run=new OrtSession.RunOptions()) {
                long since=stack.start();stack.counter("segformer_b0InferenceAttempt",1);
                try(OrtSession.Result output=session.run(inputs,Set.of(),outputs,run)) {
                    if(output.size()!=1||output.get(0)!=outTensor)
                        throw new IllegalStateException("bound output was not returned under its declared ownership");
                    stack.counter("segformer_b0InferenceSuccess",1);
                } finally { stack.measure("segformer_b0InferenceWall",since); }
            }
        },stack);
    }
    @Override public synchronized void close(){
        if(closed)return;
        closed=true;
        try{outTensor.close();}finally{try{inTensor.close();}finally{scratch.close();}}
    }
}
