package org.nlink.portrait;

import ai.onnxruntime.OnnxJavaType;
import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtSession;
import ai.onnxruntime.TensorInfo;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.FloatBuffer;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

/** PixelMaster 6dd21f4 body_skin_unify, four inputs and two residual heads.
 * Only Body46.prepare208 owns the neutral pixels, detector evidence and permission.
 * No global reference, derived tensor or ORT session survives that preparation. */
public final class Body257 {
    public static final String ID="body_skin_affine257", REV="pm-hf-6dd21f4-body-r1";
    public static final String SHA="05fa0b44b5883c85663febdc66603340081844b3aba0a5db4babc5a2c86c3d5c";
    public static final int BYTES=22827807;
    private static final int N=BodySkin46.SIDE,S=BodySkin46.B,P=S*S;
    private Body257(){}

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

    /** Called after the full six-class validation and ownership checks in permitted().
     * Require face support close to the eyes. Never replace it with a rectangle. */
    static byte[] face(float[] p,byte[] support,float[] eye,int w,int h){
        byte[] mask=new byte[N*N];
        int hits=0;
        for(int i=0;i<mask.length;i++){
            float v=p[6*i+3];
            if(v<.92f || support[i]!=0)continue;
            double x=((i%N+.5)*w/N-eye[0])/eye[2], y=((i/N+.5)*h/N-eye[1])/eye[2];
            if(Math.abs(x)>1.65 || y< -1.6 || y>1.75)continue;
            mask[i]=(byte)Math.round(v*255);
            hits++;
        }
        return hits>=24?mask:null;
    }

    static void context257(int[] src,int[] dst,int w,int h,int[] range){
        int left=(range[0]*w+N-1)/N, right=range[1]*w/N;
        Arrays.fill(dst,0xff808080);
        if(right<=left)throw new IllegalArgumentException("body span");
        for(int y=0;y<h;y++)System.arraycopy(src,y*w+left,dst,y*w+left,right-left);
    }
    static boolean guard257(byte[] mask,java.util.List<float[]> eyes,int index,int w,int h){
        for(int i=0;i<eyes.size();i++)if(i!=index){
            float[] g=eyes.get(i);
            int side=Math.max(40,Math.round(3.95f*g[2]));
            int x=Math.round(g[0]-side/2f),y=Math.round(g[1]-1.70f*g[2]);
            int x0=Math.max(0,x-1)*N/w,x1=(Math.min(x+side+1,w)*N+w-1)/w;
            int y0=Math.max(0,y-1)*N/h,y1=(Math.min(y+side+1,h)*N+h-1)/h;
            for(int row=y0;row<y1;row++)Arrays.fill(mask,row*N+x0,row*N+x1,(byte)0);
        }
        int used=0;
        for(byte v:mask)if(v!=0)used++;
        return used>=64;
    }

    // Private CHW pack from Window.input only. The first three planes become [-1,1].
    // Both probability masks stay in [0,1]. Keep the two RGB domains distinct.
    private static byte[] convert(float[] data,byte[] mask,Faces.Stop stop) throws InterruptedException{
        byte[] rgb=new byte[3*P];
        for(int i=0;i<P;i++){
            if((i&8191)==0)Faces.check(stop);
            mask[i]=(byte)Math.round(255*data[3*P+i]);
            for(int c=0;c<3;c++){
                float f=data[c*P+i];
                rgb[3*i+c]=(byte)Math.round(255*f);
                data[c*P+i]=f*2f-1f;
            }
        }
        return rgb;
    }

    private static OnnxTensor part(OrtEnvironment env,float[] packed,boolean mask)throws Exception{
        int c=mask?1:3;
        return OnnxTensor.createTensor(env,FloatBuffer.wrap(packed,mask?3*P:0,c*P).slice(),
                new long[]{1,c,S,S});
    }
    private static float[] head(OrtSession.Result out,String name,int channels)throws Exception{
        Object value=out.get(name).orElse(null);
        if(!(value instanceof OnnxTensor))throw new IOException("Missing "+ID+" "+name);
        OnnxTensor t=(OnnxTensor)value;
        TensorInfo info=t.getInfo();
        if(info.type!=OnnxJavaType.FLOAT||!Arrays.equals(info.getShape(),new long[]{1,channels,S,S}))
            throw new IOException("Bad "+ID+" "+name+" shape");
        FloatBuffer buf=t.getFloatBuffer();
        if(buf==null||buf.remaining()!=channels*P)throw new IOException("Truncated "+ID+" "+name);
        return OrtOps.takeOutput49(buf);
    }

    /** The common affine decoder returns interleaved Q7. Prepared.apply uses planar Q7. */
    static short[] planar(short[] rgb,Faces.Stop stop)throws InterruptedException{
        if(rgb.length!=3*P)throw new IllegalArgumentException("body field");
        short[] q=new short[3*P];
        for(int i=0;i<P;i++){
            if((i&8191)==0)Faces.check(stop);
            q[i]=rgb[i*3];q[P+i]=rgb[i*3+1];q[P*2+i]=rgb[i*3+2];
        }
        return q;
    }

    static short[] run(OrtOps ops,float[] body,BodySkin46.Window win,int[] px,int w,int h,
                       byte[] face,float[] eye,Faces.Stop stop)throws Exception{
        Faces.check(stop);
        if(face==null)return null;
        byte[] mask=new byte[P],neck=new byte[P],fm=new byte[P];
        byte[] src=convert(body,mask,stop);
        long neckSum=0;
        for(int y=0;y<S;y++){
            double ny=((win.y0+(y+.5)*(win.y1-win.y0)/S)*h-eye[1])/eye[2];
            if(ny<=1.3||ny>=3.4)continue;
            for(int x=0;x<S;x++){
                double nx=((win.x0+(x+.5)*(win.x1-win.x0)/S)*w-eye[0])/eye[2];
                if(Math.abs(nx)>.85)continue;
                int i=y*S+x;
                neck[i]=mask[i];
                neckSum+=neck[i]&255;
            }
        }
        if(neckSum<48L*255)return null;
        Faces.check(stop);
        float[] ref=new BodySkin46.Window(face,w,h).input(px,w,h,face);
        PortraitBalance186.Ticket ticket=new PortraitBalance186.Ticket(1);
        PortraitBalance186.FaceMean mean=PortraitBalance186.reference(ticket,convert(ref,fm,stop),fm);
        if(mean==null)return null;
        ops.barrier257();
        Faces.check(stop);
        OrtSession session=ops.session(ID);
        Faces.check(stop);
        OrtEnvironment env=ops.environment257();
        float[] alpha,affine;
        try(OnnxTensor br=part(env,body,false);OnnxTensor bm=part(env,body,true);
            OnnxTensor rr=part(env,ref,false);OnnxTensor rm=part(env,ref,true)){
            Map<String,OnnxTensor> feed=new HashMap<>();
            feed.put("body_rgb",br);feed.put("body_mask",bm);
            feed.put("ref_rgb",rr);feed.put("ref_mask",rm);
            if(!session.getInputNames().equals(feed.keySet()))throw new IOException("Bad "+ID+" inputs");
            Faces.check(stop);
            try(OrtSession.Result out=ops.run108(ID,session,feed,stop)){
                Faces.check(stop);
                if(out.size()!=2)throw new IOException("Bad "+ID+" outputs");
                alpha=head(out,"alpha_raw",1);
                Faces.check(stop);
                affine=head(out,"affine9",9);
            }
        }
        Runnable checkpoint=()->{
            if(stop!=null&&stop.stop())throw new Cancelled();
        };
        try{
            short[] result=PortraitHeads186.body(ticket,mean,src,S,S,mask,neck,alpha,affine,checkpoint);
            Faces.check(stop);
            return result==null?null:planar(result,stop);
        }catch(Cancelled cancelled){
            throw new InterruptedException("cancelled body processing");
        }
    }
    private static final class Cancelled extends RuntimeException {}
}
