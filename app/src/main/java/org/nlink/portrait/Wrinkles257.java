package org.nlink.portrait;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtSession;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.security.MessageDigest;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * PixelMaster 6dd21f4 face_wrinkles, signed RGB+support to gate, 9 zones, RGB and pooled head.
 * N-Link's single strength uses a conservative union of predicted zones. Five-point alignment
 * and the current selected skin are not the desktop LM194 alignment and eight separate sliders.
 * All buffers belong to this field preparation only. No prepared result crosses photos here.
 */
public final class Wrinkles257 {
    public static final String ID="face_wrinkles", REV="pm-hf-6dd21f4-wrinkles-r1";
    public static final String SHA="be0686b2ef3ab11b055836f704b0849b3977613587173cfefaf49eb5d57593f3";
    public static final int BYTES=18981583;
    private static final int N=1024,P=N*N;
    private Wrinkles257(){}

    static byte[] checked(File dir, boolean load) throws Exception {
        File file=new File(dir,ID+".onnx");
        if(!Files.isRegularFile(file.toPath(),LinkOption.NOFOLLOW_LINKS))throw new FileNotFoundException(ID);
        if(file.length()!=BYTES)throw new IOException("MODEL_CORRUPT "+ID);
        if(load) room(BYTES+(64L<<20));
        byte[] buf=new byte[load?BYTES:65536];
        MessageDigest digest=MessageDigest.getInstance("SHA-256");
        try(InputStream input=Files.newInputStream(file.toPath(), LinkOption.NOFOLLOW_LINKS)){
            for(int pos=0;pos<BYTES;){
                int off=load?pos:0;
                int got=input.read(buf,off,Math.min(65536,BYTES-pos));
                if(got<=0)throw new IOException("MODEL_CORRUPT "+ID);
                digest.update(buf,off,got);
                pos+=got;
            }
            if(input.read()!=-1)throw new IOException("MODEL_CORRUPT "+ID);
        }
        byte[] hash=digest.digest();
        for(int i=0;i<hash.length;i++)
            if((hash[i]&255)!=Integer.parseInt(SHA.substring(i*2,i*2+2),16))
                throw new IOException("MODEL_CORRUPT "+ID);
        return load?buf:null;
    }

    private static void room(long bytes)throws IOException {
        Runtime r=Runtime.getRuntime();
        if(r.maxMemory()-r.totalMemory()+r.freeMemory()<bytes)throw new IOException("Insufficient memory for "+ID);
    }

    // Five corresponding points of face_wrinkles.template.bin (a3e2cb86..., 1536 -> 1024).
    // Eye centres 26/44, nose tip 57, lip corners 73/83 in the zero-based template.
    private static final float[] TARGET={361.35776f,428.775f,676.0308f,437.19812f,511.61642f,632.0805f,
            394.65793f,773.4456f,609.67145f,782.88116f};

    static final class Alignment {
        final float a,b,tx,ty,ia,ib;
        final float[] pt=new float[10];
        Alignment(float[] points) {
            if(points==null || points.length!=10)throw new IllegalArgumentException("LOW_CONFIDENCE");
            double x=0,y=0,u=0,v=0;
            for(int i=0;i<10;i+=2){
                if(!Float.isFinite(points[i])||!Float.isFinite(points[i+1]))
                    throw new IllegalArgumentException("LOW_CONFIDENCE");
                x+=points[i]; y+=points[i+1]; u+=TARGET[i]; v+=TARGET[i+1];
            }
            x/=5; y/=5; u/=5; v/=5;
            double dot=0,cross=0,variance=0;
            for(int i=0;i<10;i+=2){
                double dx=points[i]-x,dy=points[i+1]-y,du=TARGET[i]-u,dv=TARGET[i+1]-v;
                dot+=dx*du+dy*dv; cross+=dx*dv-dy*du; variance+=dx*dx+dy*dy;
            }
            if(!(variance>16))throw new IllegalArgumentException("LOW_CONFIDENCE");
            a=(float)(dot/variance); b=(float)(cross/variance);
            tx=(float)(u-a*x+b*y); ty=(float)(v-b*x-a*y);
            float scale=a*a+b*b;
            if(!(scale>0 && Float.isFinite(scale)))throw new IllegalArgumentException("LOW_CONFIDENCE");
            ia=a/scale; ib=b/scale;
            for(int i=0;i<10;i+=2){
                float dx=pt[i]=a*points[i]-b*points[i+1]+tx;
                float dy=pt[i+1]=b*points[i]+a*points[i+1]+ty;
                if(!(Math.hypot(dx-TARGET[i],dy-TARGET[i+1])<135))throw new IllegalArgumentException("LOW_CONFIDENCE");
            }
        }
        private static float keep(float x,float y,float cx,float cy,float rx,float ry){
            float u=(x-cx)/rx,v=(y-cy)/ry;
            return PortraitCore.unit((u*u+v*v-1f)*1.5f);
        }
        float allow(float x,float y){
            float eye=Math.min(keep(x,y,pt[0],pt[1],72,40),keep(x,y,pt[2],pt[3],72,40));
            float lips=keep(x,y,(pt[6]+pt[8])*.5f,(pt[7]+pt[9])*.5f,Math.max(104,(pt[8]-pt[6])*.51f),50);
            return Math.min(Math.min(lips,eye),keep(x,y,pt[4],pt[5]+25,66,27));
        }
    }

    private static FloatBuffer direct(int length){
        return ByteBuffer.allocateDirect(4*length).order(ByteOrder.nativeOrder()).asFloatBuffer();
    }
    private static final class Arena {
        final FloatBuffer input=direct(4*P),gate=direct(P),zones=direct(9*P),rgb=direct(3*P),aux=direct(144);

        void execute(OrtOps ops,OrtSession session,Faces.Stop stop)throws Exception {
            OrtEnvironment env=ops.environment257();
            // Binding by exact name and shape also prevents accidentally accepting v2's single RGB endpoint.
            try(OnnxTensor x=tensor(env,input,4,N);
                OnnxTensor g=tensor(env,gate,1,N);
                OnnxTensor z=tensor(env,zones,9,N);
                OnnxTensor c=tensor(env,rgb,3,N);
                OnnxTensor p=tensor(env,aux,1,12)){
                Map<String,OnnxTensor> out=new LinkedHashMap<>();
                out.put("t33",g); out.put("t67",z); out.put("t427",c); out.put("t233",p);
                if(!session.getInputNames().equals(Collections.singleton("t126"))||
                        !session.getOutputNames().equals(out.keySet()))throw new IOException("Invalid "+ID+" graph");
                Faces.check(stop);
                try(OrtSession.Result result=ops.runModel257(ID,session,Collections.singletonMap("t126",x),out)){
                    if(result.size()!=4)throw new IOException("Incomplete "+ID+" result");
                    for(String name:out.keySet())if(result.get(name).orElse(null)!=out.get(name))
                        throw new IOException("Unbound "+ID+" head "+name);
                }
            }
        }
        private static OnnxTensor tensor(OrtEnvironment env,FloatBuffer f,int c,int size)throws Exception {
            f.clear();
            return OnnxTensor.createTensor(env,f,new long[]{1,c,size,size});
        }
    }

    static float signed(float code){return (Math.round(code)-127.5f)*(2f/255f);}
    private static float mix(float p,float q,float r,float s,float u,float v){
        return ((1-u)*p+u*q)*(1-v)+((1-u)*r+u*s)*v;
    }

    static void pack(FloatBuffer input,int[] px,int w,int h,Wrinkle44.Area skin,Alignment m,Faces.Stop stop)
            throws InterruptedException {
        int support=0;
        for(int j=0;j<N;j++){
            if((j&15)==0)Faces.check(stop);
            float ry=j-m.ty;
            for(int i=0;i<N;i++){
                float rx=i-m.tx,dx=m.ia*rx+m.ib*ry,dy=m.ia*ry-m.ib*rx;
                int sx=(int)Math.floor(dx),sy=(int)Math.floor(dy);
                int l=Faces.clip(sx,0,w-1),r=Faces.clip(sx+1,0,w-1);
                int t=Faces.clip(sy,0,h-1),b=Faces.clip(sy+1,0,h-1);
                float u=dx-sx,v=dy-sy;
                int p=px[t*w+l],q=px[t*w+r],s=px[b*w+l],z=px[b*w+r],k=j*N+i;
                for(int c=0;c<3;c++){
                    int sh=16-8*c;
                    input.put(c*P+k,signed(mix(p>>sh&255,q>>sh&255,s>>sh&255,z>>sh&255,u,v)));
                }
                float a=mix(skin.alpha(sx,sy),skin.alpha(sx+1,sy),
                        skin.alpha(sx,sy+1),skin.alpha(sx+1,sy+1),u,v)*m.allow(i,j);
                input.put(3*P+k,signed(a*255f));
                if(a>.15f)support++;
            }
        }
        if(support<64||support==P)throw new IllegalArgumentException("LOW_CONFIDENCE");
    }

    static float finite(float value)throws IOException{
        if(!Float.isFinite(value))throw new IOException("Non-finite "+ID+" output");
        return value;
    }

    static float residual(float clean,float input,float gate,float zone) {
        return (clean-Math.round(input*127.5f+127.5f))*PortraitCore.unit(gate)*PortraitCore.unit(zone);
    }

    private static void residuals(Arena a,Faces.Stop stop)throws Exception {
        // t233 is a pooled diagnostic head, not a full-resolution mask.
        for(int i=0;i<144;i++)finite(a.aux.get(i));
        for(int k=0;k<P;k++){
            if((k&16383)==0)Faces.check(stop);
            float zone=0;
            for(int c=0;c<9;c++)zone=Math.max(zone,finite(a.zones.get(c*P+k)));
            float gate=finite(a.gate.get(k));
            if(a.input.get(3*P+k)<=-1f)gate=0;
            for(int c=0;c<3;c++){
                int i=c*P+k;
                a.rgb.put(i,residual(finite(a.rgb.get(i)),a.input.get(i),gate,zone));
            }
        }
    }

    private static short[] project(Arena a,Wrinkle44.Area area,Alignment m,Faces.Stop stop)throws Exception{
        short[] delta=new short[3*area.skin.length];
        for(int y=0;y<area.h;y++){
            if((y&15)==0)Faces.check(stop);
            for(int x=0;x<area.w;x++){
                int pos=y*area.w+x;
                float skin=PortraitCore.unit(((area.skin[pos]&255)/255f-.15f)/.30f);
                if(skin<=0)continue;
                float dx=m.a*(area.x+x)-m.b*(area.y+y)+m.tx,dy=m.b*(area.x+x)+m.a*(area.y+y)+m.ty;
                if(!(dx>=0&&dy>=0&&dx<N-1&&dy<N-1))continue;
                float weight=skin*m.allow(dx,dy);
                if(weight<=0)continue;
                int l=(int)dx,t=(int)dy;
                for(int c=0;c<3;c++){
                    int i=c*P+t*N+l;
                    float d=mix(a.rgb.get(i),a.rgb.get(i+1),a.rgb.get(i+N),a.rgb.get(i+N+1),dx-l,dy-t);
                    delta[pos*3+c]=PortraitCore.quant(Math.max(-80,Math.min(175,d))*weight);
                }
            }
        }
        return delta;
    }

    static PortraitCore.Field prepare(OrtOps o,int[] px,int w,int h,List<Faces.Region> selected,Faces.Stop stop)
            throws Exception {
        Faces.check(stop);
        if(w<1||w>2048||h<1||h>2048||(long)w*h!=px.length||selected==null||selected.isEmpty()||selected.size()>16)
            throw new IllegalArgumentException("Invalid "+ID+" selection");
        PortraitCore.Field field=new PortraitCore.Field(w,h);
        Arena a=null;
        OrtSession session=null;
        for(Faces.Region region:selected){
            Faces.check(stop);
            android.graphics.Rect r=region.rect;
            Wrinkle44.Area area=new Wrinkle44.Area(r.left,r.top,r.width(),r.height(),region.alpha);
            if(r.right>w||r.bottom>h)throw new IllegalArgumentException("Invalid "+ID+" region");
            if(region.lostWrinkleSupport53){
                field.patches.add(new PortraitCore.Patch(region,new short[3*area.skin.length]));
                continue;
            }
            Wrinkle44.bounds(w,h,area,false); // Shared region validation only. Never invoke legacy inference.
            Alignment m=new Alignment(region.points257());
            if(a==null){
                o.barrier257();
                Faces.check(stop);
                session=o.session(ID);
                room((17L*P+144)*4+(32L<<20));
                a=new Arena();
                o.counter(ID+"BoundScratchBytes",(17L*P+144)*4);
            }
            long start=o.start();
            pack(a.input,px,w,h,area,m,stop);
            o.measure(ID+"Pack195",start);
            a.execute(o,session,stop);
            Faces.check(stop);
            start=o.start();
            residuals(a,stop);
            field.patches.add(new PortraitCore.Patch(region,project(a,area,m,stop)));
            o.measure(ID+"Post257",start);
        }
        Faces.check(stop);
        if(a==null)throw new IllegalStateException("LOW_CONFIDENCE");
        return field;
    }
}
