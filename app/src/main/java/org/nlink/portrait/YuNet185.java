package org.nlink.portrait;

import java.io.*;
import java.nio.file.Files;
import java.security.MessageDigest;

/**
 * Official OpenCV Zoo YuNet. 2026may is the dynamic-shape re-export of the
 * 2023mar weights, commit 26cc381e4d2594bb9f47a26eb8fd96c94a13660d.
 * Both run the original 640x640 contract. Files/sessions are NOT aliases.
 */
public final class YuNet185 {
    private YuNet185() {}
    public static final String OLD="yunet_2023mar";
    public static final String NEW="face_detection_yunet_2026may";
    public static final String SHA_OLD="8f2383e4dd3cfbb4553ea8718107fc0423210dc964f9f4280604804ed2552fa4";
    public static final String SHA_NEW="ebafce4e3c118d6554634be5c27ab333b4c047a9a8c3faf1d7cf93101c22f0f0";
    public static boolean supports(String id) { return OLD.equals(id)||NEW.equals(id); }
    public static String expected(String id) {
        if(NEW.equals(id))return SHA_NEW;
        if(OLD.equals(id))return SHA_OLD;
        throw new IllegalArgumentException("unknown detector");
    }
    public static int bytes(String id){
        if(NEW.equals(id))return 229738;
        if(OLD.equals(id))return 232589;
        throw new IllegalArgumentException("unknown detector");
    }
    /** A corrupt newer installation must not silently downgrade to a stale detector. */
    public static String preferred(File root) {
        File newer=new File(root,NEW+".onnx");
        return newer.exists() || Files.isSymbolicLink(newer.toPath()) ? NEW : OLD;
    }
    /** Read bounded bytes once. Hand exactly the bytes verified here to ORT, not a reopened path. */
    static byte[] snapshot(File root,String id)throws Exception {
        int n=bytes(id);
        File f=new File(root,id+".onnx");
        if(Files.isSymbolicLink(f.toPath()))throw new IOException("linked detector "+id);
        if(!f.isFile())throw new FileNotFoundException(id);
        if(f.length()!=n)throw new IOException("wrong detector length "+id);
        ModelCheck123 scope=ModelCheck123.active();
        Portrait195 meter195=Portrait195.current();long start=scope==null&&meter195==null?0L:System.nanoTime();
        byte[] data=new byte[n];
        try(DataInputStream in=new DataInputStream(new BufferedInputStream(new FileInputStream(f)))){
            in.readFully(data);
            if(in.read()!=-1)throw new IOException("detector grew "+id);
        }
        byte[] digest=MessageDigest.getInstance("SHA-256").digest(data);
        String want=expected(id);
        for(int i=0;i<digest.length;i++){
            int b=digest[i]&255;
            if(Character.forDigit(b>>>4,16)!=want.charAt(2*i)||Character.forDigit(b&15,16)!=want.charAt(2*i+1))
                throw new IOException("MODEL_CORRUPT "+id);
        }
        if(scope!=null)scope.record(f,n,System.nanoTime()-start);
   Portrait195.hash(meter195,f,n,start);
        return data;
    }
}
