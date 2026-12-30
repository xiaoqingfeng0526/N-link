package org.nlink.portrait;

import ai.onnxruntime.OnnxJavaType;
import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtSession;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.security.MessageDigest;
import java.util.Arrays;

/** PixelMaster 6dd21f4312b677545e42dab4e2d396c8f03971c7 models/retouch/face_blemish.onnx. */
public final class Blemish231 {
    public static final String ID="face_blemish", REV="pm-hf-6dd21f4-blemish-r1";
    public static final String SHA="60bd3ea0c67f2be3373d64a34d1ca64f0dce7e2b403d05ba11445909dfb45bc9";
    public static final int BYTES=17491899;
    private Blemish231() {}

    public static boolean supports(String id) {
        return "blemish_multihead".equals(id) || ID.equals(id);
    }

    // Verification streams. A cold ORT load takes the exact byte snapshot it verified.
    static byte[] checked(File dir, boolean load) throws Exception {
        File f=new File(dir,ID+".onnx");
        if(!Files.isRegularFile(f.toPath(),LinkOption.NOFOLLOW_LINKS)) throw new FileNotFoundException(ID);
        if(f.length()!=BYTES) throw new IOException("MODEL_CORRUPT "+ID);
        Runtime rt=Runtime.getRuntime();
        if(load && rt.maxMemory()-rt.totalMemory()+rt.freeMemory()<BYTES+(64L<<20))
            throw new IOException("Insufficient memory for "+ID);
        byte[] data=new byte[load?BYTES:65536];
        MessageDigest hash=MessageDigest.getInstance("SHA-256");
        try(InputStream input=Files.newInputStream(f.toPath(),LinkOption.NOFOLLOW_LINKS)) {
            for(int count=0;count<BYTES;) {
                int offset=load?count:0;
                int n=input.read(data,offset,Math.min(65536,BYTES-count));
                if(n<=0) throw new IOException("MODEL_CORRUPT "+ID);
                hash.update(data,offset,n);
                count+=n;
            }
            if(input.read()!=-1) throw new IOException("MODEL_CORRUPT "+ID);
        }
        byte[] digest=hash.digest();
        for(int i=0;i<digest.length;i++)
            if((digest[i]&255)!=Integer.parseInt(SHA.substring(i*2,i*2+2),16))
                throw new IOException("MODEL_CORRUPT "+ID);
        return load?data:null;
    }

    static void output(OrtSession.Result r) throws Exception {
        if(r.size()!=1 || !r.get("repair_and_masks").isPresent() || !(r.get(0) instanceof OnnxTensor))
            throw new IOException("Invalid output "+ID);
        OnnxTensor t=(OnnxTensor)r.get(0);
        if(t.getInfo().type!=OnnxJavaType.FLOAT || !Arrays.equals(t.getInfo().getShape(),new long[]{1,6,512,512}))
            throw new IOException("Invalid output contract "+ID);
    }

    static void finite(float[] y,Faces.Stop stop) throws Exception {
        if(y.length!=6*512*512) throw new IOException("Incomplete output "+ID);
        for(int i=0;i<y.length;i++){
            if((i&65535)==0) Faces.check(stop);
            if(!Float.isFinite(y[i])) throw new IOException("Invalid repair or mask "+ID);
        }
    }
}
