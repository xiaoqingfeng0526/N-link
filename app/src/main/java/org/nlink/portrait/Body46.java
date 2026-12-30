package org.nlink.portrait;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OnnxJavaType;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtSession;
import ai.onnxruntime.TensorInfo;
import android.graphics.Bitmap;
import com.nikonlink.portrait.api.FrameKey;
import com.nikonlink.portrait.api.MappedRgb8;
import com.nikonlink.portrait.api.RectPx;
import com.nikonlink.portrait.api.Rgb8;
import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.nio.FloatBuffer;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Optional, one anchored subject per SDR render. Neutral upright whole-frame input only.
 * No product UI binding. A rejected selection never substitutes a whole-person mask.
 * ModelRoot must be an immutable, local installed pack while prepare runs.
 */
public final class Body46 {
    private Body46() {}
    public static final String SELFIE = "selfie6_v1.onnx";
    public static final String SELFIE_SHA = "627b6003d72e5c1c78a725e333002947185070426bb9fd600e748dff394f6409";
    public static final int FIELD_BYTES = 3*BodySkin46.D*2+4*BodySkin46.N;
    public static final String EFFECT = "body_skin_unify";
    public enum State { READY, NO_FACE, MULTIPLE_FACES, UNSAFE_MASK, TOO_SMALL, FACE_TOO_SMALL208 }

    public static boolean isBody(String id) { return EFFECT.equals(id) || Body257.ID.equals(id); }

    public static void verify(File root) throws Exception { verify(root,EFFECT); }
    public static void verify(File root,String id) throws Exception {
        if(!isBody(id))throw new IllegalArgumentException("unknown body model");
        OrtOps.verify(root,YuNet185.preferred(root));
        OrtOps.verify(root,id);
        verifySelfie108(root);
    }

    private static void verifySelfie108(File root) throws Exception {
        File f=new File(root,SELFIE);
        if(!f.isFile()) throw new FileNotFoundException(SELFIE);
        if(f.length()!=16307951L || !SELFIE_SHA.equals(OrtOps.hash(f))) throw new IOException("MODEL_CORRUPT "+SELFIE);
    }

    /** Use one immutable result for all ordinary SDR strength changes, crops and output strips.
     * The caller should bypass prepare entirely when the saved amount is zero. */
    public static Prepared prepare(File root,FrameKey frame,Bitmap neutral,Faces.Stop stop) throws Exception {
        return prepare(root,frame,neutral,stop,null);
    }

    /** A null anchor preserves standalone single-person behavior. Combined effects supply
     * the exact main face box ranked in the same upright frame by PixelMasterEngine. */
    public static Prepared prepare(File root,FrameKey frame,Bitmap neutral,Faces.Stop stop,RectPx anchor) throws Exception {
        return prepare108(root,frame,neutral,stop,anchor,null);
    }

    /** One owner, one call. Cannot certify a different file store or borrow last frame's guides.
     * No raw model snapshot and no session survives this scope. */
    public static final class Call108 {
        final boolean reuse, interruptible, arena;
        final int threads;
        final PortraitMetrics12 meter;
        private File verified;
        private String effect257;
        private Bitmap bitmap;
        private int generation;
        private int[] pixels;
        private List<float[]> guides;
        private boolean consumed;
        private boolean guideOnly207;
        private String detector207;
        /** Ordinary combined analysis keeps the old CPU, tensor and body policies.
         * No face/skin acceptance decision is reused, only the pre-segmentation eye list. */
        public static Call108 guideOnly207(PortraitMetrics12 meter) {
            Call108 call=new Call108(meter==null?Portrait195.current():meter,false,2,false,false);
            call.guideOnly207=true;
            return call;
        }
        private final Thread owner125=Thread.currentThread();
        private BodyFront125<Front> front125;
        private FrameKey frame125;
        private RectPx anchor125;

        public boolean start125(File root,FrameKey frame,Bitmap b,RectPx anchor)throws Exception{
            return start208(root,frame,b,anchor,0);
        }
        public boolean start208(File root,FrameKey frame,Bitmap b,RectPx anchor,int minimum)throws Exception{
            if(Thread.currentThread()!=owner125||consumed||front125!=null||!root.equals(verified)||
                    bitmap!=b||b.isRecycled()||b.getGenerationId()!=generation)
                throw new IOException("expired body start");
            int w=b.getWidth(), h=b.getHeight();
            if(!reuse||arena||threads!=2||interruptible||guides==null||guides.isEmpty()||
               anchor==null||Math.min(w,h)<64||Math.max(w,h)>1280||
               Math.abs((long)w*frame.getHeight()-(long)h*frame.getWidth())>Math.max(frame.getHeight(),frame.getWidth()))return false;
            int i=match(guides,frame,w,h,anchor);
            if(Body257.ID.equals(effect257)&&guides.size()!=1)return false;
            if(i<0||!Guides208.allows(guides,i,frame.getWidth(),frame.getHeight(),minimum))return false;
            List<float[]> eyes=new java.util.ArrayList<>();
            for(float[] g:guides)eyes.add(g.clone());
            final int[] px=pixels;
            frame125=frame;anchor125=anchor;
            front125=BodyFront125.start(stop->{
                Faces.check(stop);
                for(int p:px)if((p>>>24)!=255)throw new IllegalArgumentException("opaque sRGB required");
                return front(root,px,w,h,eyes,i,stop,null,true,Body257.ID.equals(effect257));
            });
            if(front125!=null)count(this,"Started125",1);
            return front125!=null;
        }
        public void close125(){
            if(front125!=null)front125.close();
        }

        public Call108(PortraitMetrics12 meter,boolean reuse,int threads,boolean arena,boolean interruptible) {
            if(threads!=2 && threads!=4)throw new IllegalArgumentException("body threads");
            this.meter=meter; this.reuse=reuse; this.threads=threads;
            this.arena=arena; this.interruptible=interruptible;
        }
        public void verifyOnce(File root) throws Exception { verifyOnce(root,EFFECT); }
        public void verifyOnce(File root,String id) throws Exception {
            if(verified!=null||consumed)throw new IllegalStateException("used body proof");
            Body46.verify(root,id);
            effect257=id;
            verified=root;
        }
        /** Own the exact opaque neutral array the engine just produced for this bitmap.
         * Never borrow pixels supplied alongside an existing (possibly unrelated) bitmap. */
        public Bitmap createPacked215(int[] argb,int width,int height) {
            if(!guideOnly207 || Thread.currentThread()!=owner125 || verified==null ||
                    bitmap!=null || consumed || (long)width*height!=argb.length)
                throw new IllegalStateException("wrong packed body owner");
            Bitmap b=Bitmap.createBitmap(argb,width,height,Bitmap.Config.ARGB_8888);
            bitmap=b;generation=b.getGenerationId();pixels=argb;
            return b;
        }
        public void bind(Bitmap b,int[] argb) {
            if(verified==null||bitmap!=null||consumed||(long)b.getWidth()*b.getHeight()!=argb.length)
                throw new IllegalStateException("wrong body raster");
            bitmap=b; generation=b.getGenerationId(); pixels=guideOnly207?null:argb;
        }
        void remember207(Bitmap src,List<float[]> raw,String detector) throws IOException {
            if(!guideOnly207){remember(src,raw);return;}
            if(bitmap!=src||generation!=src.getGenerationId()||consumed||guides!=null||
                    owner125!=Thread.currentThread()||!detector.equals(YuNet185.preferred(verified)))
                throw new IOException("detector or neutral frame changed");
            detector207=detector;
            guides=Guides208.copy208(raw);
        }
        void remember(Bitmap src,List<float[]> raw) {
            if(!reuse)return;
            if(bitmap!=src||generation!=src.getGenerationId()||consumed||guides!=null)
                throw new IllegalStateException("wrong detector owner");
            // raw is in YuNet order, before clipping, sorting, confidence and ownership filters.
            guides=raw;
        }
        private void consume(File root,Bitmap b) throws Exception {
            if(Thread.currentThread()!=owner125||!root.equals(verified)||bitmap!=b||generation!=b.getGenerationId()||consumed)
                throw new IOException("body proof expired");
            consumed=true;
            // Detector and effect each keep their load-time SHA check. The selfie graph
            // opens a path directly, so never elide its final pre-use check.
            // Geometry reuse does not confer integrity on later body work.
            // Detect a replaced detector or body even when no region will run.
            Body46.verify(root,effect257);
            if(detector207!=null&&!detector207.equals(YuNet185.preferred(root)))
                throw new IOException("detector changed before body analysis");
        }
    }
    private static void elapsed(Call108 c,String phase,long start) {
        PortraitMetrics12 p=c==null?Portrait195.current():c.meter;
        if(p!=null)p.time("Body108"+phase,System.nanoTime()-start);
    }
    private static void count(Call108 c,String name,long n){
        PortraitMetrics12 p=c==null?Portrait195.current():c.meter;
        if(p!=null)p.add("Body108"+name,n);
    }
    public static Prepared prepare108(File root,FrameKey frame,Bitmap neutral,Faces.Stop stop,RectPx anchor,Call108 call) throws Exception {
        return prepare208(root,frame,neutral,stop,anchor,call,0);
    }
    public static Prepared prepare208(File root,FrameKey frame,Bitmap neutral,Faces.Stop stop,RectPx anchor,Call108 call,int minimum) throws Exception {
        return prepare208(root,frame,neutral,stop,anchor,call,minimum,EFFECT);
    }
    public static Prepared prepare208(File root,FrameKey frame,Bitmap neutral,Faces.Stop stop,RectPx anchor,Call108 call,int minimum,String id) throws Exception {
        return prepare208(root,frame,neutral,stop,anchor,call,minimum,id,null);
    }
    public static Prepared prepare208(File root,FrameKey frame,Bitmap neutral,Faces.Stop stop,RectPx anchor,Call108 call,int minimum,String id,RectPx[] requested) throws Exception {
        if(!isBody(id))throw new IllegalArgumentException("unknown body model");
        if(call!=null&&!id.equals(call.effect257))throw new IOException("body model changed");
        boolean affine=Body257.ID.equals(id);
        if(requested!=null){
            if(!affine)throw new IllegalArgumentException("explicit body targets require affine model");
            if(requested.length==0||requested.length>=16)return Prepared.rejected(frame,State.UNSAFE_MASK);
            requested=requested.clone();
        }
        Faces.check(stop);
        if(neutral.isRecycled() || neutral.getConfig()!=Bitmap.Config.ARGB_8888)
            throw new IllegalArgumentException("upright SDR software bitmap required");
        int w=neutral.getWidth(), h=neutral.getHeight(), gen=neutral.getGenerationId();
        if(Math.max(w,h)>2048 ||
            Math.abs((long)w*frame.getHeight()-(long)h*frame.getWidth())>Math.max(frame.getHeight(),frame.getWidth()))
            throw new IllegalArgumentException("expected a full-frame proxy, maximum edge 2048");
        Front ready125=null;
        if(call!=null && call.front125!=null){
            if(!frame.equals(call.frame125)||!call.anchor125.equals(anchor)||call.owner125!=Thread.currentThread()||
                    !root.equals(call.verified)||call.bitmap!=neutral||gen!=call.generation||call.consumed)
                throw new IOException("changed body ownership");
            ready125=call.front125.take(stop,call.meter);
        }
        long start=System.nanoTime();
        if(call==null)verify(root,id); else call.consume(root,neutral);
        elapsed(call,"Verify",start);
        Faces.check(stop);
        if(Math.min(w,h)<64) return Prepared.rejected(frame,State.TOO_SMALL);
        List<float[]> eyes;
        start=System.nanoTime();
        if(call!=null && call.guides!=null){
            eyes=call.guides;
            count(call,"YuNetReused",1);
            if(call.guideOnly207)count(call,"Guides207",1);
        } else {
            count(call,"YuNetRun",1);
            try(OrtOps detector=new OrtOps(root)) { eyes=YuNet.guides(detector,neutral,stop); }
        }
        elapsed(call,"YuNet",start);
        count(call,"RawFaces",eyes.size());
        Faces.check(stop);
        if(neutral.isRecycled() || neutral.getGenerationId()!=gen) throw new IOException("proxy changed");
        if(eyes.isEmpty()) return Prepared.rejected(frame,State.NO_FACE);
        if(eyes.size()>1 && requested==null && (anchor==null || affine)) return Prepared.rejected(frame,State.MULTIPLE_FACES);
        int[] wanted=null;
        if(requested!=null){
            wanted=subjects257(eyes,frame,w,h,requested);
            if(wanted==null)return Prepared.rejected(frame,State.UNSAFE_MASK);
            if(anchor!=null && (wanted.length!=1 || !anchor.equals(requested[0])))
                return Prepared.rejected(frame,State.UNSAFE_MASK);
        }
        int index=wanted!=null?wanted[0]:anchor==null?0:match(eyes,frame,w,h,anchor);
        if(index<0) return Prepared.rejected(frame,State.UNSAFE_MASK);
        // Keep every eye pair for isolation. Only the original anchored subject is eligible.
        if(wanted!=null&&wanted.length>1){
            int accepted=0;
            for(int i:wanted)if(Guides208.allows(eyes,i,frame.getWidth(),frame.getHeight(),minimum))
                wanted[accepted++]=i;
            if(accepted==0)return Prepared.rejected(frame,State.FACE_TOO_SMALL208);
            wanted=Arrays.copyOf(wanted,accepted);
            index=wanted[0];
        }
        if(!Guides208.allows(eyes,index,frame.getWidth(),frame.getHeight(),minimum)){
            count(call,"BelowMinimum208",1);
            return Prepared.rejected(frame,State.FACE_TOO_SMALL208);
        }
        start=System.nanoTime();
        int[] px;
        if(call!=null && (call.reuse || (call.guideOnly207 && call.pixels!=null))){
            px=call.pixels;
            if(call.guideOnly207)call.pixels=null;
            count(call,"ReadBytesAvoided",4L*px.length);
        }else px=Faces.pixels(neutral);
        if(neutral.isRecycled() || neutral.getGenerationId()!=gen) throw new IOException("proxy changed");
        for(int p:px) if((p>>>24)!=255) throw new IllegalArgumentException("opaque sRGB required");
        elapsed(call,"Pixels",start);
        Faces.check(stop);
        if(wanted!=null && eyes.size()>1){
            if(ready125!=null)throw new IOException("unexpected single subject evidence");
            Prepared result=multiple257(root,frame,px,w,h,eyes,wanted,stop,call);
            Faces.check(stop);
            if(neutral.isRecycled() || neutral.getGenerationId()!=gen)throw new IOException("proxy changed");
            return result;
        }
        Front data=ready125!=null?ready125:front(root,px,w,h,eyes,index,stop,call,false,affine);
        Faces.check(stop);
        if(data.state!=State.READY)return Prepared.rejected(frame,data.state);
        float[] tensor=data.tensor;
        byte[] support=data.support;
        BodySkin46.Window win=data.win;
        short[] q=null;
        float[] retouched=null;
        start=System.nanoTime();
        try(OrtOps ops=new OrtOps(root,false,call==null?null:call.meter)) {
            ops.body108(call);
            if(affine){
                q=Body257.run(ops,tensor,win,px,w,h,data.face257,eyes.get(index),stop);
                if(q==null)return Prepared.rejected(frame,State.UNSAFE_MASK);
                count(call,"Affine257",1);
            }else{
                retouched=ops.forward(EFFECT,tensor,BodySkin46.B,4,stop);
            }
        }
        elapsed(call,"Forward",start);
        start=System.nanoTime();
        Faces.check(stop);
        if(!affine)q=BodySkin46.delta(tensor,retouched);
        Faces.check(stop);
        byte[] reference=BodySkin46.reference(px,w,h,support);
        Faces.check(stop);
        elapsed(call,"DeltaAndReference",start);
        return new Prepared(frame,State.READY,support,win,q,reference);
    }

    static int[] subjects257(List<float[]> eyes,FrameKey frame,int w,int h,RectPx[] requested){
        if(eyes.size()>=16 || requested.length==0 || requested.length>eyes.size())return null;
        boolean[] seen=new boolean[eyes.size()];
        int[] ids=new int[requested.length];
        for(int k=0;k<requested.length;k++){
            if(requested[k]==null)return null;
            int i=match(eyes,frame,w,h,requested[k]);
            if(i<0||seen[i])return null;
            seen[i]=true;
            ids[k]=i;
        }
        return ids;
    }

    private static Prepared multiple257(File root,FrameKey frame,int[] px,int w,int h,List<float[]> eyes,
                                         int[] wanted,Faces.Stop stop,Call108 call)throws Exception{
        long start=System.nanoTime();
        float[] input=BodySkin46.segmentInput(px,w,h);
        elapsed(call,"SelfiePack",start);
        Faces.check(stop);
        start=System.nanoTime();
        float[] scores=segment(root,input,stop,call,false);
        elapsed(call,"Selfie",start);
        Faces.check(stop);
        Prepared[] parts=new Prepared[wanted.length];
        int n=0;
        boolean unsafe=false;
        float[] isolated=new float[scores.length];
        int[] privatePixels=new int[px.length],range=new int[2];
        try(OrtOps ops=new OrtOps(root,false,call==null?null:call.meter)){
            ops.body108(call);
            for(int i:wanted){
                Faces.check(stop);
                System.arraycopy(scores,0,isolated,0,scores.length);
                if(!BodySkin46.isolate257(isolated,eyes,i,w,h,range)){
                    unsafe=true;
                    continue;
                }
                // Remove the other people's RGB even from the unmasked context of both crops.
                // Their original face rectangles veto cells before the field is constructed.
                Body257.context257(px,privatePixels,w,h,range);
                Front front=features257(privatePixels,w,h,eyes,i,stop,call,true,isolated,true);
                if(front.state!=State.READY)continue;
                start=System.nanoTime();
                short[] q=Body257.run(ops,front.tensor,front.win,privatePixels,w,h,front.face257,eyes.get(i),stop);
                elapsed(call,"Forward",start);
                Faces.check(stop);
                if(q==null)continue;
                count(call,"Affine257",1);
                byte[] ref=BodySkin46.reference(px,w,h,front.support);
                parts[n++]=new Prepared(frame,State.READY,front.support,front.win,q,ref);
            }
        }
        if(n==0)return Prepared.rejected(frame,unsafe?State.MULTIPLE_FACES:State.UNSAFE_MASK);
        return Prepared.join257(frame,Arrays.copyOf(parts,n));
    }

    private static final class Front {
        final State state;
        final byte[] support;
        final BodySkin46.Window win;
        final float[] tensor;
        final byte[] face257;
        Front(State state,byte[] support,BodySkin46.Window win,float[] tensor){
            this(state,support,win,tensor,null);
        }
        Front(State state,byte[] support,BodySkin46.Window win,float[] tensor,byte[] face){
            face257=face;
            this.state=state;this.support=support;this.win=win;this.tensor=tensor;
        }
    }
    private static Front front(File root,int[] px,int w,int h,List<float[]> eyes,int index,Faces.Stop stop,Call108 call,boolean frozen,boolean affine)throws Exception{
        long start=System.nanoTime();
        float[] selfie=BodySkin46.segmentInput(px,w,h);
        elapsed(call,"SelfiePack",start);
        Faces.check(stop);
        start=System.nanoTime();
        float[] scores=segment(root,selfie,stop,call,frozen);
        elapsed(call,"Selfie",start);
        start=System.nanoTime();
        Faces.check(stop);
        if(eyes.size()>1 && !BodySkin46.isolate(scores,eyes,index,w,h))
            return new Front(State.MULTIPLE_FACES,null,null,null);
        Faces.check(stop);
        return features257(px,w,h,eyes,index,stop,call,affine,scores,false);
    }

    private static Front features257(int[] px,int w,int h,List<float[]> eyes,int index,Faces.Stop stop,
                                     Call108 call,boolean affine,float[] scores,boolean multiple)throws Exception{
        long start=System.nanoTime();
        byte[] support=BodySkin46.permitted(scores,eyes.get(index),w,h);
        if(multiple && support!=null&&!Body257.guard257(support,eyes,index,w,h))support=null;
        if(support==null) return new Front(State.UNSAFE_MASK,null,null,null);
        BodySkin46.Window win=new BodySkin46.Window(support,w,h);
        float[] tensor=win.input(px,w,h,support);
        Faces.check(stop);
        elapsed(call,"SupportAndPack",start);
        if(!affine)return new Front(State.READY,support,win,tensor);
        byte[] face=Body257.face(scores,support,eyes.get(index),w,h);
        if(face==null)return new Front(State.UNSAFE_MASK,null,null,null);
        return new Front(State.READY,support,win,tensor,face);
    }
    static int match(List<float[]> eyes,FrameKey frame,int w,int h,RectPx anchor) {
        int match=-1;
        for(int i=0;i<eyes.size();i++){
            float[] g=eyes.get(i);
            int side=Math.max(40,Math.round(3.95f*g[2]));
            int x=Math.round(g[0]-side/2f),y=Math.round(g[1]-1.70f*g[2]);
            if(anchor.getLeft()!=Math.floor((double)Math.max(x,0)*frame.getWidth()/w)
                || anchor.getTop()!=Math.floor((double)Math.max(y,0)*frame.getHeight()/h)
                || anchor.getRight()!=Math.ceil((double)Math.min(x+side,w)*frame.getWidth()/w)
                || anchor.getBottom()!=Math.ceil((double)Math.min(y+side,h)*frame.getHeight()/h)) continue;
            if(match!=-1) return -1;
            match=i;
        }
        return match;
    }

    /** The worker opens only the bytes it authenticated. The owner independently rechecks
     * all three live paths in consume(), even on a rejected support mask. */
    private static byte[] selfie125(File root,Faces.Stop stop)throws Exception{
        byte[] exact=new byte[16307951];
        try(java.io.DataInputStream in=new java.io.DataInputStream(new java.io.FileInputStream(new File(root,SELFIE)))){
            for(int at=0;at<exact.length;at+=65536){
                Faces.check(stop);
                in.readFully(exact,at,Math.min(65536,exact.length-at));
            }
            if(in.read()!=-1)throw new IOException("unexpected selfie file size");
        }
        byte[] digest=java.security.MessageDigest.getInstance("SHA-256").digest(exact);
        StringBuilder h=new StringBuilder(64);
        for(byte b:digest)h.append(Character.forDigit((b>>>4)&15,16)).append(Character.forDigit(b&15,16));
        if(!SELFIE_SHA.contentEquals(h))throw new IOException("MODEL_CORRUPT "+SELFIE);
        Faces.check(stop);
        return exact;
    }
    private static float[] segment(File root,float[] input,Faces.Stop stop,Call108 call,boolean frozen) throws Exception {
        OrtEnvironment env=OrtEnvironment.getEnvironment();
        try(OrtSession.SessionOptions opt=new OrtSession.SessionOptions()) {
            opt.setInterOpNumThreads(1);
            opt.setIntraOpNumThreads(call==null?2:call.threads);
            opt.setCPUArenaAllocator(call!=null&&call.arena);
            count(call,"Threads",call==null?2:call.threads);
            count(call,"Arena",call!=null&&call.arena?1:0);
            opt.setMemoryPatternOptimization(false);
            long open195=System.nanoTime();
            try(OrtSession ses=frozen?env.createSession(selfie125(root,stop),opt):env.createSession(new File(root,SELFIE).getAbsolutePath(),opt)){
                elapsed(call,"SessionOpen195",open195);
                long tensor195=System.nanoTime();
                try(OnnxTensor src=OnnxTensor.createTensor(env,FloatBuffer.wrap(input),new long[]{1,256,256,3})) {
                elapsed(call,"Tensor195",tensor195);
                Faces.check(stop);
                long start=System.nanoTime();
                try(OrtSession.Result out=call!=null&&call.interruptible
                    ? BodyRun108.run(ses,Collections.singletonMap("t0",src),stop)
                    : ses.run(Collections.singletonMap("t0",src))) {
                    elapsed(call,"SelfieInference",start);
                    Faces.check(stop);
                    OnnxTensor t=(OnnxTensor)out.get(0);
                    TensorInfo info=t.getInfo();
                    if (info.type!=OnnxJavaType.FLOAT || !Arrays.equals(info.getShape(),new long[]{1,256,256,6}))
                        throw new IOException("unexpected selfie output");
                    long fetch195=System.nanoTime();
                    FloatBuffer f=t.getFloatBuffer();
                    if(f==null || f.remaining()!=6*BodySkin46.N)throw new IOException("wrong selfie length");
                    // The result is detached; isolate() mutates only this array. Never expose a direct view.
                    boolean own=f.hasArray() && f.arrayOffset()==0 && f.position()==0 && f.remaining()==f.array().length;
                    float[] result=OrtOps.takeOutput49(f);
                    if(own)count(call,"SelfieCopyBytesAvoided215",4L*result.length);
                    elapsed(call,"Read195",fetch195);
                    return result;
                }
                }
            }
        }
    }

    public static final class Prepared {
        public final FrameKey frame;
        public final State state;
        private final byte[] support;
        private final BodySkin46.Window win;
        private final short[] q;
        private final byte[] reference;
        private final Prepared[] parts257;
        private Prepared(FrameKey frame,Prepared[] parts) {
            this.frame=frame; state=State.READY; parts257=parts.clone();
            support=null;win=null;q=null;reference=null;
        }
        static Prepared join257(FrameKey frame,Prepared[] parts){
            if(parts.length==0||parts.length>=16)return rejected(frame,State.UNSAFE_MASK);
            boolean[] used=new boolean[BodySkin46.N];
            for(Prepared part:parts){
                if(part==null||part.parts257!=null||part.state!=State.READY||!frame.equals(part.frame))
                    return rejected(frame,State.UNSAFE_MASK);
                for(int i=0;i<used.length;i++)if(part.support[i]!=0){
                    if(used[i])return rejected(frame,State.UNSAFE_MASK);
                    used[i]=true;
                }
            }
            return parts.length==1?parts[0]:new Prepared(frame,parts);
        }
        public int people257(){return parts257!=null?parts257.length:state==State.READY?1:0;}

        public static Prepared rejected(FrameKey key,State s) {
            if(s==State.READY) throw new IllegalArgumentException("missing body field");
            return new Prepared(key,s,null,null,null);
        }
        Prepared(FrameKey key,State s,byte[] support,BodySkin46.Window win,short[] q) {
            this(key,s,support,win,q,null);
        }
        Prepared(FrameKey key,State s,byte[] support,BodySkin46.Window win,short[] q,byte[] reference) {
            this.reference=reference;
            parts257=null;
            frame=key;state=s;this.support=support;this.win=win;this.q=q;
        }

        /** No borrowed bitmap, session or full-res memory. Includes mask, local color and Q7 payload. */
        public int payloadBytes() {
            if(parts257==null)return q==null ? 0 : q.length*2+support.length+(reference==null?0:reference.length);
            int total=0;for(Prepared part:parts257)total+=part.payloadBytes();
            return total;
        }
        /** Conservative broad-phase test in the same upright coordinate system as apply(). */
        public boolean intersects(RectPx rect) {
            if(parts257!=null){
                for(Prepared part:parts257)if(part.intersects(rect))return true;
                return false;
            }
            return state==State.READY
                && rect.getLeft() < Math.ceil(win.x1*frame.getWidth())
                && rect.getRight() > Math.floor(win.x0*frame.getWidth())
                && rect.getTop() < Math.ceil(win.y1*frame.getHeight())
                && rect.getBottom() > Math.floor(win.y0*frame.getHeight());
        }
        /** Conservative bounds for a 1:1, upright band only. apply() gates a pixel by the
         * cell containing its centre, before reading any bilinear delta. Round cell edges
         * outwards, never resample a mask, and keep the original full-frame coordinates. */
        public RectPx supportInBand121(RectPx band) {
            if (!intersects(band)) return null;
            if (!frame.getBounds().contains(band)) throw new IllegalArgumentException("body band outside frame");
            if(parts257!=null){
                int left=Integer.MAX_VALUE,top=Integer.MAX_VALUE,right=0,bottom=0;
                for(Prepared part:parts257){
                    RectPx box=part.supportInBand121(band);if(box==null)continue;
                    left=Math.min(left,box.getLeft());top=Math.min(top,box.getTop());
                    right=Math.max(right,(int)box.getRight());bottom=Math.max(bottom,(int)box.getBottom());
                }
                return right>left&&bottom>top?new RectPx(left,top,right-left,bottom-top):null;
            }
            final int n=BodySkin46.SIDE, w=frame.getWidth(), h=frame.getHeight();
            final int x0=(int)((long)band.getLeft()*n/w), x1=(int)((band.getRight()*n+w-1)/w);
            final int y0=(int)((long)band.getTop()*n/h), y1=(int)((band.getBottom()*n+h-1)/h);
            int l=x1,t=y1,r=0,b=0;
            for (int y=y0;y<y1;y++) {
                int first=x0,last=x1,base=y*n;
                while (first<last && support[base+first]==0) first++;
                if (first==last) continue;
                while (last>first && support[base+last-1]==0) last--;
                l=Math.min(l,first); r=Math.max(r,last);
                t=Math.min(t,y); b=y+1;
            }
            if (r<=l) return null;
            l=(int)Math.max(band.getLeft(),(long)l*w/n);
            t=(int)Math.max(band.getTop(),(long)t*h/n);
            r=(int)Math.min(band.getRight(),((long)r*w+n-1)/n);
            b=(int)Math.min(band.getBottom(),((long)b*h+n-1)/n);
            return r>l && b>t ? new RectPx(l,t,r-l,b-t) : null;
        }
        byte[] supportCopy() {
            if(parts257==null)return support.clone();
            byte[] union=new byte[BodySkin46.N];
            for(Prepared part:parts257)for(int i=0;i<union.length;i++)
                if(part.support[i]!=0)union[i]=part.support[i];
            return union;
        }

        /** Writes the caller's RGB strip only. Use a private work buffer and discard it on cancellation.
         * sourceRect is measured on the unwarped, EXIF-upright frame. */
        public void apply(FrameKey expected,MappedRgb8 band,int amount,Faces.Stop stop) throws InterruptedException {
            if(!frame.equals(expected) || amount<0 || amount>100 ||
                    !frame.getBounds().contains(band.getSourceRect())) throw new IllegalArgumentException("frame, bounds or amount");
            Faces.check(stop);
            if(amount==0) return;
            if(state!=State.READY) throw new IllegalStateException(state.name());
            if(parts257!=null){
                for(Prepared part:parts257)if(part.intersects(band.getSourceRect()))part.apply(expected,band,amount,stop);
                Faces.check(stop);
                return;
            }
            Rgb8 rgb=band.getPixels();
            RectPx rect=band.getSourceRect();
            double sx=(double)rect.getWidth()/rgb.getWidth(), sy=(double)rect.getHeight()/rgb.getHeight();
            int lo=Math.max(0,(int)Math.floor((win.x0*frame.getWidth()-rect.getLeft())/sx)-1);
            int hi=Math.min(rgb.getWidth(),(int)Math.ceil((win.x1*frame.getWidth()-rect.getLeft())/sx)+1);
            int side=BodySkin46.B, model=BodySkin46.SIDE;
            byte[] data=rgb.getData();
            for(int i=0;i<rgb.getHeight();i++) {
                if((i&15)==0) Faces.check(stop);
                double v=(rect.getTop()+(i+.5)*sy)/frame.getHeight();
                if(v<win.y0 || v>=win.y1) continue;
                double y=Math.max(0,Math.min(side-1,(v-win.y0)*side/(win.y1-win.y0)-.5));
                int row=(int)y*side, dy=y<side-1?side:0, mrow=(int)(v*model)*model;
                float ty=(float)(y-(int)y);
                int base=rgb.getOffset()+i*rgb.getRowStride();
                for(int j=lo;j<hi;j++) {
                    double u=(rect.getLeft()+(j+.5)*sx)/frame.getWidth();
                    if(u<win.x0 || u>=win.x1 || support[mrow+(int)(u*model)]==0) continue;
                    double x=Math.max(0,Math.min(side-1,(u-win.x0)*side/(win.x1-win.x0)-.5));
                    int a=row+(int)x, dx=x<side-1?1:0, z=base+3*j;
                    float guard=reference==null?1f:BodySkin46.confidence(reference,mrow+(int)(u*model),data,z);
                    if(guard<=0) continue;
                    float tx=(float)(x-(int)x);
                    for(int c=0;c<3;c++,a+=BodySkin46.D,z++) {
                        float top=q[a]*(1-tx)+q[a+dx]*tx;
                        float bottom=q[a+dy]*(1-tx)+q[a+dy+dx]*tx;
                        float change=((1-ty)*top+ty*bottom)*(amount/12800f)*guard;
                        data[z]=(byte)Math.min(255,Math.max(0,(data[z]&255)+Math.round(change)));
                    }
                }
            }
            Faces.check(stop);
        }
    }
}

