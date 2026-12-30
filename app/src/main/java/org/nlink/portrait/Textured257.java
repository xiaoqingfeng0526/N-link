package org.nlink.portrait;

import ai.onnxruntime.OnnxJavaType;
import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtSession;
import java.nio.FloatBuffer;
import java.util.List;
import java.util.Collections;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.security.MessageDigest;
import java.util.Arrays;

/** PixelMaster 6dd21f4 V4, with N-Link's five-point alignment and skin protection.
 * Distinct, opt-in analysis identity. Never reinterpret a legacy 832 RGB tile. */
public final class Textured257 {
    public static final String ID="face_textured_smooth",REV="pm-hf-6dd21f4-textured-v4-r1";
    public static final String SHA="bdd00f8cbc5ed8d025bfd16d3666e4820cf739ab82e2ca2d531fb98eda46c16a";
    public static final int BYTES=11433147;
    static final int W=288,H=384,STRIDE=320,PAD=16,PLANE=STRIDE*H;
    private static final String INPUT="3597708705",OUTPUT="2294125226";
    // Reference iris centres, nose tip and lip corners (26,44,57,73,83).
    // face_textured_smooth.template.json, FP32 points SHA-256 6d2f69d1...e4aec1a8.
    private static final float[] ANCHORS={92.54978f,165.30096f,197.79192f,167.87724f,143.14313f,
        231.40852f,103.27446f,280.2872f,174.32204f,283.15894f};
    private Textured257(){}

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

    /** Solve a non-reflecting similarity from neutral-image to canonical coordinates. */
    static final class Fit {
        final double a,b,tx,ty;
        Fit(float[] xy) throws IOException {
            if(xy==null||xy.length!=10)throw new IOException("新版质感磨皮需要重新检测人脸关键点");
            double sx=0,sy=0,cx=0,cy=0;
            for(int j=0;j<10;j+=2){
                sx+=xy[j];sy+=xy[j+1];cx+=ANCHORS[j];cy+=ANCHORS[j+1];
            }
            sx/=5;sy/=5;cx/=5;cy/=5;
            double dot=0,cross=0,mag=0;
            for(int j=0;j<10;j+=2){
                double u=xy[j]-sx,v=xy[j+1]-sy,x=ANCHORS[j]-cx,y=ANCHORS[j+1]-cy;
                mag+=u*u+v*v;dot+=u*x+v*y;cross+=u*y-v*x;
            }
            a=dot/mag;b=cross/mag;tx=cx-a*sx+b*sy;ty=cy-b*sx-a*sy;
            double s=Math.hypot(a,b);
            if(!Double.isFinite(s)||s<1e-6||s>128 ||
                (xy[2]-xy[0])*(xy[9]-xy[1])-(xy[3]-xy[1])*(xy[8]-xy[0])<=0)
                throw new IOException("新版质感磨皮人脸关键点不可靠");
            for(int j=0;j<10;j+=2) {
                double x=a*xy[j]-b*xy[j+1]+tx, y=b*xy[j]+a*xy[j+1]+ty;
                if(Math.hypot(x-ANCHORS[j],y-ANCHORS[j+1])>54)
                    throw new IOException("新版质感磨皮人脸对齐失败");
            }
        }
    }

    private static int rgb(int[] src,int w,int h,int x,int y){
        return x<0||y<0||x>=w||y>=h?0:src[y*w+x];
    }

    /** Sample the neutral proxy once, using a black border and 5-bit bilinear fractions. */
    static float[] pack(int[] src,int width,int height,Fit fit,Faces.Stop stop)throws Exception{
        Faces.check(stop);
        float[] input=new float[4*PLANE];
        Arrays.fill(input,0,3*PLANE,-1f);
        double det=fit.a*fit.a+fit.b*fit.b;
        double ia=fit.a/det,ib=-fit.b/det;
        double tx=ib*fit.ty-ia*fit.tx,ty=-ib*fit.tx-ia*fit.ty;
        for(int y=0;y<H;y++){
            if((y&15)==0)Faces.check(stop);
            int ox=(int)Math.rint((tx-ib*y)*1024)+16,oy=(int)Math.rint((ty+ia*y)*1024)+16;
            for(int x=0;x<W;x++){
                int fx=(ox+(int)Math.rint(ia*x*1024))>>5,fy=(oy+(int)Math.rint(ib*x*1024))>>5;
                int i=fx>>5,j=fy>>5,u=fx&31,v=fy&31;
                int p=rgb(src,width,height,i,j),q=rgb(src,width,height,i+1,j);
                int r=rgb(src,width,height,i,j+1),t=rgb(src,width,height,i+1,j+1);
                int k=y*STRIDE+x+PAD;
                for(int c=0;c<3;c++){
                    int sh=16-c*8;
                    int top=((p>>sh)&255)*(32-u)+((q>>sh)&255)*u;
                    int bottom=((r>>sh)&255)*(32-u)+((t>>sh)&255)*u;
                    int value=(top*(32-v)+bottom*v+512)>>10;
                    input[c*PLANE+k]=(value-127.5f)*(2f/255f);
                }
            }
        }
        return input;
    }

    static float[] infer(OrtOps o,float[] in,Faces.Stop stop)throws Exception {
        Faces.check(stop);
        o.barrier257();
        Faces.check(stop);
        OrtSession session=o.session(ID);
        Faces.check(stop);
        if(!session.getInputNames().equals(Collections.singleton(INPUT))||in.length!=4*PLANE)
            throw new IOException("Invalid "+ID+" input");
        try(OnnxTensor t=OnnxTensor.createTensor(o.environment257(),FloatBuffer.wrap(in),new long[]{1,4,H,STRIDE});
            OrtSession.Result r=o.runModel(ID,session,Collections.singletonMap(INPUT,t))){
            Faces.check(stop);
            if(r.size()!=1 || !r.get(OUTPUT).isPresent() || !(r.get(0) instanceof OnnxTensor))
                throw new IOException("Invalid "+ID+" output");
            OnnxTensor tensor=(OnnxTensor)r.get(0);
            if(tensor.getInfo().type!=OnnxJavaType.FLOAT ||
               !Arrays.equals(tensor.getInfo().getShape(),new long[]{1,4,H,STRIDE}))
                throw new IOException("Invalid "+ID+" tensor");
            FloatBuffer data=tensor.getFloatBuffer();
            if(data==null||data.remaining()!=4*PLANE)throw new IOException("Truncated "+ID);
            return OrtOps.takeOutput49(data);
        }
    }

    // Replace the disposable input RGB planes by premultiplied signed deltas.
    // Interpolate the change, never the face itself. Keep N-Link Q7 rounding
    // and the existing strength compositor for preview, edit and native-sized output.
    static void changes(float[] input,float[] y,Faces.Stop stop)throws Exception {
        if(input.length!=4*PLANE||y.length!=4*PLANE)throw new IOException("Incomplete "+ID);
        for(int i=0;i<y.length;i++){
            if((i&32767)==0)Faces.check(stop);
            if(!(y[i]>=-1f && y[i]<=1f))throw new IOException("Invalid "+ID+" output value");
        }
        for(int j=0;j<H;j++){
            if((j&15)==0)Faces.check(stop);
            for(int x=0;x<STRIDE;x++){
                int k=j*STRIDE+x;
                float mask=x>=PAD&&x<PAD+W?(y[k+3*PLANE]+1f)*.5f:0f;
                for(int c=0;c<3;c++){
                    int n=k+c*PLANE;
                    float d=(y[n]-input[n])*127.5f*mask;
                    input[n]=Math.max(-127f,Math.min(128f,d));
                }
            }
        }
    }

    static short[] project(Faces.Region reg, Fit fit,float[] field,Faces.Stop stop)throws Exception {
        int w=reg.rect.width(),h=reg.rect.height();
        short[] delta=new short[reg.alpha.length*3];
        for(int y=0;y<h;y++){
            if((y&15)==0)Faces.check(stop);
            int py=reg.rect.top+y;
            for(int x=0;x<w;x++){
                int index=y*w+x;
                int alpha=reg.alpha[index]&255;
                if(alpha==0)continue;
                int px=reg.rect.left+x;
                float u=(float)(fit.a*px-fit.b*py+fit.tx)+PAD;
                float v=(float)(fit.b*px+fit.a*py+fit.ty);
                if(u<PAD||u>PAD+W-1||v<0||v>H-1)continue;
                for(int c=0;c<3;c++)
                    delta[index*3+c]=PortraitCore.quant(PortraitCore.bi(field,c*PLANE,STRIDE,H,u,v)*(alpha/255f));
            }
        }
        return delta;
    }

    static PortraitCore.Field prepare(OrtOps o,int[] px,int w,int h,List<Faces.Region> regions,Faces.Stop stop)throws Exception {
        Faces.check(stop);
        if(w<=0||h<=0||(long)w*h!=px.length)throw new IllegalArgumentException("Invalid neutral pixels");
        PortraitCore.Field field=new PortraitCore.Field(w,h);
        for(Faces.Region reg:regions){
            Faces.check(stop);
            int rw=reg.rect.width(),rh=reg.rect.height();
            if(reg.rect.left<0||reg.rect.top<0||reg.rect.right>w||reg.rect.bottom>h||
               rw<=0||rh<=0||(long)rw*rh!=reg.alpha.length||reg.alpha.length>2_097_152)
                throw new IllegalArgumentException("Invalid "+ID+" region");
            Fit fit=new Fit(reg.points257());
            long tick=o.start();
            float[] in=pack(px,w,h,fit,stop);
            o.measure(ID+"Pack195",tick);
            changes(in,infer(o,in,stop),stop);
            field.patches.add(new PortraitCore.Patch(reg,project(reg,fit,in,stop)));
        }
        Faces.check(stop);
        return field;
    }
}
