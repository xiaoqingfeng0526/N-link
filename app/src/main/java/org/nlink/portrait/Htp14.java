package org.nlink.portrait;

import ai.onnxruntime.*;
import android.content.Context;
import android.system.Os;
import android.util.Log;
import com.nikonlink.app.BuildConfig;
import java.io.File;
import java.io.IOException;
import java.nio.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import android.app.ActivityManager;
import android.content.ComponentCallbacks2;
import android.content.res.Configuration;
import java.util.*;

/** Local accelerator routes. The ordinary release keeps the standard CPU runtime. */
public final class Htp14 implements AutoCloseable {
    private static final String TAG="NLinkHTP14";
    // Optional private build. Only the owner export thread may opt into this route.
    private static final ThreadLocal<Scope190> ticket190=new ThreadLocal<>();
    public static final class Unavailable190 extends IllegalStateException {
        public Unavailable190(String reason) {super("HTP190 "+reason);}
    }
    private static final class Scope190 implements java.io.Closeable {
        final long epoch=generation.get();
        boolean failed;
        AtomicBoolean ahead219;
        final Map<String,FourContext197> pins197=new HashMap<>();
        java.util.function.BooleanSupplier guard197;
        @Override public void close(){
            if(ticket190.get()!=this)throw new IllegalStateException("wrong HTP owner");
            ticket190.remove();
            if(ahead219!=null){
                AtomicBoolean token=ahead219;
                token.set(false);
                loader.execute(()->{synchronized(gate){release219(token);}});
            }
        }
    }
    public static boolean rgbEnabled(){
        return (BuildConfig.DEBUG && BuildConfig.NLINK_HTP14) || BuildConfig.NLINK_RGB_HTP190;
    }
    public static boolean strictActive190(){return BuildConfig.NLINK_RGB_HTP190 && ticket190.get()!=null;}
    public static boolean failed190(){
        Scope190 t=ticket190.get();
        return t!=null && (t.failed || t.epoch!=generation.get());
    }
    private static final DailyGate249 dailyGate249=new DailyGate249();
    public static boolean daily249(){
        return BuildConfig.NLINK_DAILY_HTP249 && BuildConfig.NLINK_RGB_HTP190;
    }
    public static String status249(){return daily249()?dailyGate249.status():"off";}
    private static void note249(String state,String id,long epoch,int live,long start){
        try{Log.i("NLinkHTP249","state="+state+" model="+id+" epoch="+epoch+
                " slots="+live+" elapsedNs="+(System.nanoTime()-start));}catch(RuntimeException ignored){}
    }
    // Never invalidate an active export. A busy session already has a bounded expiry.
    public static void releaseIdle253(){
        if(!daily249())return;
        loader.execute(()->{synchronized(gate){
            if(dailyGate249.idle253() && lease117==null && !slots.isEmpty()){
                trim(0);
                note249("idleReleased","all",generation.get(),slots.size(),System.nanoTime());
            }
        }});
    }
    // Capability only. No provider load on the Settings path, and no claim
    // of a working HTP graph until the strict provider actually returns.
    public static boolean candidate255(String vendor,String hardware,boolean rpc,String[] names){
        return FourContext197.transport255(vendor,hardware,rpc) &&
                !FourContext197.files255(names).isEmpty();
    }
    public static boolean packaged255(Context c){
        if(!BuildConfig.NLINK_RGB_HTP190)return false;
        try{
            if(!FourContext197.platformEligible255())return false;
            File lib=new File(c.getApplicationInfo().nativeLibraryDir);
            return !FourContext197.files255(FourContext197.installed255(lib)).isEmpty();
        }catch(RuntimeException|LinkageError ignored){return false;}
    }
    public static java.io.Closeable export249(boolean safe){
        if(!daily249())return null;
        DailyGate249.Lease lease=dailyGate249.export(safe && cache!=null && rejection190(generation.get())==null);
        if(!lease.accelerated)note249("cpu","all",generation.get(),-1,System.nanoTime());
        return lease;
    }
    public static boolean admitted249(java.io.Closeable lease){
        if(!(lease instanceof DailyGate249.Lease))return false;
        DailyGate249.Lease l=(DailyGate249.Lease)lease;
        return l.accelerated && l.current();
    }
    // A four-channel build consumes one slot (infer197 trims RGB to <=1).
    // RGB open likewise trims to one before allocating. No extra session is retained.
    private static final class WarmGuard251 implements java.util.function.BooleanSupplier {
        final long epoch;
        final DailyGate249.Lease owner;
        final java.util.function.BooleanSupplier safe;
        String phase="initial",model="all";
        WarmGuard251(long epoch,DailyGate249.Lease owner,java.util.function.BooleanSupplier safe){
            this.epoch=epoch;this.owner=owner;this.safe=safe;
        }
        void report(String next,String id){phase=next;model=id;}
        @Override public boolean getAsBoolean(){
            boolean current=owner.current();
            boolean allowed=current && safe.getAsBoolean();
            boolean valid=rejection190(epoch)==null && power122!=null && manager!=null &&
                pool122.size()==0 && lease117==null && !flag("single");
            ActivityManager.MemoryInfo m=new ActivityManager.MemoryInfo();
            if(manager!=null)manager.getMemoryInfo(m);
            int thermal=power122==null?-1:power122.getCurrentThermalStatus();
            int capacity=HtpCapacity24.limit(m.lowMemory,m.availMem,m.threshold,flag("single"));
            boolean eligible=allowed && valid && DailyGate249.budget251(capacity,thermal,slots.size());
            if(phase!=null || !eligible){
                Runtime rt=Runtime.getRuntime();
                long heap=rt.maxMemory()-rt.totalMemory()+rt.freeMemory();
                try{Log.i("NLinkHTP251","state=budget phase="+(phase!=null?phase:"reject")+
                    " model="+model+" epoch="+epoch+" slots="+slots.size()+" availB="+m.availMem+
                    " thresholdB="+m.threshold+" spareB="+(m.availMem-m.threshold)+" heapB="+heap+
                    " thermal="+thermal+" capacity="+capacity+" low="+(m.lowMemory?1:0)+
                    " extra122="+HtpPool122.limit(true,m.lowMemory,m.availMem,m.threshold,thermal)+
                    " active="+(current?1:0)+" allowed="+(allowed?1:0)+" valid="+(valid?1:0)+
                    " eligible="+(eligible?1:0));}catch(RuntimeException ignored){}
                phase=null;
            }
            return eligible;
        }
    }
    private static void check249(java.util.function.BooleanSupplier ready){
        if(!ready.getAsBoolean())throw new CancellationException("prewarm deferred");
    }
    // Only on an IO coroutine. Scope owns no photograph, Activity or face tensor.
    // No renderer acquires the context compiler lock while this lease is active.
    public static String prewarm249(Context c,String[] ids,java.util.function.BooleanSupplier safe){
        if(!daily249() || ids.length==0 || android.os.Looper.myLooper()==android.os.Looper.getMainLooper())return "off";
        long epoch=generation.get(),start=System.nanoTime();
        DailyGate249.Lease lease=dailyGate249.begin(epoch);
        if(lease==null){note249("deferred","all",epoch,-1,start);return "deferred";}
        try{
            note249("queued","all",epoch,-1,start);
            configure(c);
            synchronized(gate){
                String id="all",result="failed";
                try{
                    if(cache==null)throw new IOException("unavailable");
                    WarmGuard251 ready=new WarmGuard251(epoch,lease,safe);
                    check249(ready);
                    File root=new File(c.getNoBackupFilesDir(),"portrait-models-v01");
                    if(!root.isDirectory() || java.nio.file.Files.isSymbolicLink(root.toPath()))throw new IOException("root");
                    String[] systems=null;
                    for(String model:ids)if(FourContext197.target(model)){
                        id=model;long now=System.nanoTime();ready.model=id;
                        check249(ready);
                        if(systems==null)systems=FourContext197.identities216(c);
                        String system=systems[FourContext197.blemish(id)?1:0];
                        try{
                            new FourContext197(c,id,system,false);
                            check249(ready);
                            note249("validated",id,epoch,slots.size(),now);
                        }catch(IOException absent){
                            // A missing, stale or corrupt cache does not authorize a missing model.
                            OrtOps.verify(root,id);
                            check249(ready);
                            note249("compile",id,epoch,slots.size(),now);
                            float[] output=prepare197(c,id,new float[4*512*512],ready);
                            Arrays.fill(output,0f);
                            check249(ready);
                            new FourContext197(c,id,system,false);
                            note249("built",id,epoch,slots.size(),now);
                        }
                    }
                    int count=0;
                    for(String model:ids)if(edge(model)>0 && count++<2){
                        id=model;long now=System.nanoTime();ready.model=id;
                        check249(ready);
                        String proof=stamp219(root,id);
                        OrtOps.verify(root,id);
                        check249(ready);
                        Slot s=lookup(root,id,false,2);
                        if(s!=null && (s.ahead219!=null || !proof.equals(s.proof249))){discard(s);s=null;}
                        if(s!=null){note249("resident",id,epoch,slots.size(),now);continue;}
                        Slot stage=new Slot(root,id);
                        try{
                            trim(1);
                            open(OrtEnvironment.getEnvironment(),new File(root,id+".onnx"),cache,stage);
                            ready.report("rgbOpen",id);
                            check249(ready);
                            OrtOps.verify(root,id);
                            check249(ready);
                            if(stage.epoch!=epoch || !proof.equals(stamp219(root,id)))throw new IOException("changed");
                            stage.proof249=proof;
                            refresh(stage);
                            slots.put(id,stage);stage=null;
                            note249("opened",id,epoch,slots.size(),now);
                        }finally{if(stage!=null)stage.close();}
                    }
                    ready.report("ready","all");
                    check249(ready);
                    result="ready";
                }catch(Exception|LinkageError|OutOfMemoryError problem){
                    if(problem instanceof InterruptedException)Thread.currentThread().interrupt();
                    if(problem instanceof CancellationException || problem instanceof InterruptedException ||
                            !lease.current() || problem instanceof Unavailable190)result="deferred";
                    note249(result,id,epoch,slots.size(),start);
                    try{Log.i("NLinkHTP249","state=reason model="+id+" epoch="+epoch+
                        " kind="+problem.getClass().getSimpleName()+
                        " active="+(lease.current()?1:0)+" capacity="+capacity()+
                        " thermal="+(power122==null?-1:power122.getCurrentThermalStatus()));}catch(RuntimeException ignored){}
                    trim(0);
                }finally{
                    lease.status(result);
                    note249(status249(),"all",epoch,slots.size(),start);
                }
            }
            return status249();
        }finally{lease.close();}
    }
    public static boolean preview190(Context c){
        if(!BuildConfig.NLINK_RGB_HTP190 || ticket190.get()!=null)return false;
        configure(c);
        return rejection190(generation.get())==null;
    }
    public static java.io.Closeable strict190(Context c){
        if(!preview190(c))throw new Unavailable190("not ready");
        Scope190 t=new Scope190();
        ticket190.set(t);
        return t;
    }
    /** Isolated private Preview. Queue entries can only load already compiled artifacts. */
    public static boolean contexts197(){
        Scope190 t=ticket190.get();
        return t!=null && !t.pins197.isEmpty();
    }
    static boolean accepts197(String id){
        Scope190 t=ticket190.get();
        return t!=null && t.pins197.containsKey(id);
    }
    public static boolean opted216(Context c){
        if(daily249())return true;
        return BuildConfig.NLINK_RGB_HTP190
            && new File(c.getCacheDir(),"htp14-context197").isFile()
            && new File(c.getCacheDir(),"htp14-blemish216").isFile();
    }
    public static boolean pinned216(){return accepts197("blemish_multihead");}
    private static void ready197(Scope190 t,Faces.Stop stop)throws Exception{
        require190(t,stop);
        if(ticket190.get()!=t || t.guard197==null || !t.guard197.getAsBoolean() ||
           !flag("context197") || (pinned216() && !flag("blemish216")) || capacity()<2 || power122.getCurrentThermalStatus()>1 ||
           pool122.size()!=0 || probes104.get()!=null || lease117!=null)
            throw new Unavailable190("Pressure197");
    }
    public static java.io.Closeable strict197(Context c,String[] selected,java.util.function.BooleanSupplier safe){
        if(selected==null||selected.length==0||!flag("context197"))return strict190(c);
        java.io.Closeable scope=strict190(c);
        Scope190 t=ticket190.get();
        boolean returning=false;
        try{
            synchronized(gate){
                t.guard197=safe;
                ready197(t,null);
                String[] systems=FourContext197.identities216(c);
                for(String id:selected)if(!t.pins197.containsKey(id)){
                    ready197(t,null);
                    boolean six=FourContext197.blemish(id);
                    if(six&&!opted216(c))throw new Unavailable190("Opt216");
                    try{
                        t.pins197.put(id,new FourContext197(c,id,systems[six?1:0],false));
                    }catch(IOException absent){
                        // Only a not-yet-admitted optional graph may be omitted. The CPU
                        // path verifies its model on entry. A running HTP failure stays fatal.
                        if(!six)throw absent;
                        ready197(t,null);
                        note190("context197 state=miss216 reason="+absent.getClass().getSimpleName());
                    }
                }
                ready197(t,null);
            }
            note190("context197 state=ready graphs="+t.pins197.size());
            returning=true;return scope;
        }catch(Exception|LinkageError problem){
            t.pins197.clear();t.guard197=null;
            if(problem instanceof InterruptedException || Thread.currentThread().isInterrupted() ||
                    problem instanceof CancellationException || t.epoch!=generation.get()){
                if(problem instanceof InterruptedException)Thread.currentThread().interrupt();
                throw new CancellationException("cancelled context197");
            }
            note190("context197 state=miss reason="+problem.getClass().getSimpleName());
            returning=true;return scope;
        }finally{if(!returning)t.close();}
    }
    // Explicit offline provisioning only. Never called implicitly from a render.
    public static float[] prepare197(Context c,String id,float[] representative,java.util.function.BooleanSupplier safe)throws Exception{
        if(!FourContext197.target(id)||!BuildConfig.NLINK_RGB_HTP190||(FourContext197.blemish(id)&&!opted216(c))||
            android.os.Looper.myLooper()==android.os.Looper.getMainLooper())
            throw new Unavailable190("Provision197");
        try(java.io.Closeable ignored=strict190(c)){
            Scope190 t=ticket190.get();
            t.guard197=safe;
            synchronized(gate){
                ready197(t,null);
                FourContext197 item=new FourContext197(c,id,FourContext197.identities216(c)[FourContext197.blemish(id)?1:0],true);
                return infer197(t,item,representative,null,true);
            }
        }
    }
    static float[] load197(OrtOps owner,File dir,String id,float[] input,int side,int channels,Faces.Stop stop)throws Exception{
        Scope190 t=ticket190.get();
        if(t==null)throw new Unavailable190("Owner197");
        try{
            FourContext197 item=t.pins197.get(id);
            if(side!=512||channels!=4||item==null||!item.root.equals(dir.getCanonicalFile()))throw new Unavailable190("Source197");
            owner.counter(id+"InferenceAttempt",1);
            synchronized(gate){
                float[] out=infer197(t,item,input,stop,false);
                owner.counter(id+"InferenceSuccess",1);
                return out;
            }
        }catch(Exception|LinkageError|OutOfMemoryError problem){
            t.failed=true;
            note190("context197 model="+id+" state=failed reason="+problem.getClass().getSimpleName());
            throw problem;
        }
    }
    private static float[] infer197(Scope190 t,FourContext197 item,float[] input,Faces.Stop stop,boolean build)throws Exception{
        final long start=System.nanoTime();
        final String id=item.id;
        final int n=512*512;
        if(input==null||input.length!=4*n)throw new IOException("context197 shape");
        for(float v:input)if(!Float.isFinite(v))throw new IOException("context197 nonfinite input");
        final int channels=FourContext197.channels(id);
        FourContext197.Check check=()->{
            ready197(t,stop);
            if(channels==6&&!flag("blemish216"))throw new Unavailable190("Opt216");
        };
        check.verify();
        final OrtEnvironment env=OrtEnvironment.getEnvironment();
        // The transient graph consumes one existing RGB slot. Never retain a 4-channel session.
        if(slots.size()==2 && slots.containsKey("textured") && slots.containsKey("face_skin_unify"))
            discard(slots.get("face_skin_unify"));
        trim(1);
        float[] output=new float[channels*n];
        long open,run;
        boolean staged=false;
        try{
            try(OrtSession.SessionOptions opts=new OrtSession.SessionOptions()){
                opts.setIntraOpNumThreads(2);opts.setInterOpNumThreads(1);
                opts.setCPUArenaAllocator(false);opts.setMemoryPatternOptimization(false);
                opts.setSymbolicDimensionValue("batch",1);
                opts.setSymbolicDimensionValue("height",512);
                opts.setSymbolicDimensionValue("width",512);
                opts.addConfigEntry("session.disable_cpu_ep_fallback","1");
                File file;
                if(build){
                    File dest=item.begin();staged=true;
                    opts.addConfigEntry("ep.context_enable","1");
                    opts.addConfigEntry("ep.context_file_path",dest.getPath());
                    opts.addConfigEntry("ep.context_embed_mode","1");
                    file=item.model;
                }else{
                    file=item.open();opts.addConfigEntry("ep.context_enable","0");
                }
                Map<String,String> q=new HashMap<>();
                q.put("backend_path","libQnnHtp.so");q.put("offload_graph_io_quantization","0");
                q.put("enable_htp_fp16_precision","1");opts.addQnn(q);
                check.verify();
                long at=System.nanoTime();
                try(OrtSession ses=env.createSession(file.getPath(),opts)){
                    open=System.nanoTime()-at;
                    if(build && t.guard197 instanceof WarmGuard251)
                        ((WarmGuard251)t.guard197).report("fourOpen",id);
                    check.verify();
                    run=runBound216(env,ses,id,input,output,check);
                }
            }
            check.verify();
            if(build)item.commit(check);else item.verifySource();
            check.verify();
            note190("context197 model="+id+" epoch="+t.epoch+" state="+(build?"compiled":"returned")+" openNs="+open+" runNs="+run+" wallNs="+(System.nanoTime()-start)+(channels==6?" output=repair_and_masks finite=1572864":""));
            return output;
        }finally{
            if(staged)item.abandon();
        }
    }
    // The caller still owns the sealed graph, strict provider selection and ticket.
    static long runBound216(OrtEnvironment env,OrtSession ses,String id,float[] input,float[] output,
                            FourContext197.Check check)throws Exception{
        final int n=512*512,channels=FourContext197.channels(id);
        final String outputName=FourContext197.output(id);
        if(input.length!=4*n||output.length!=channels*n)throw new IOException("context197 count");
        if(!ses.getInputNames().equals(Collections.singleton("rgb_mask"))||
           !ses.getOutputNames().equals(Collections.singleton(outputName)))
            throw new IOException("context197 names");
        long[] xs={1,4,512,512},ys={1,channels,512,512};
        checkTensor((TensorInfo)ses.getInputInfo().get("rgb_mask").getInfo(),xs);
        checkTensor((TensorInfo)ses.getOutputInfo().get(outputName).getInfo(),ys);
        FloatBuffer x=null,y=null;
        try{
            x=Probe104.floats(4*n);y=Probe104.floats(channels*n);
            x.put(input);x.rewind();
            try(OnnxTensor in=OnnxTensor.createTensor(env,x,xs);
                OnnxTensor out=OnnxTensor.createTensor(env,y,ys)){
                check.verify();long at=System.nanoTime();
                try(OrtSession.Result result=ses.run(Collections.singletonMap("rgb_mask",in),Collections.singletonMap(outputName,out))){
                    long run=System.nanoTime()-at;
                    if(result.size()!=1||result.get(0)!=out)throw new IOException("context197 output");
                    y.rewind();y.get(output);
                    for(float v:output)if(!Float.isFinite(v))throw new IOException("context197 nonfinite output");
                    return run;
                }
            }
        }finally{Probe104.wipe(x);Probe104.wipe(y);}
    }
    private static String rejection190(long epoch){
        try{
            boolean configured=cache!=null && power122!=null && !flag("force-cpu") &&
                    !flag("profile") && !flag("serial") && OrtEnvironment.getAvailableProviders().contains(OrtProvider.QNN);
            return HtpGate190.denial(configured,configured?capacity():0,
                    configured?power122.getCurrentThermalStatus():-1,epoch,generation.get(),Thread.currentThread().isInterrupted());
        }catch(RuntimeException|LinkageError err){return "Config";}
    }
    private static void require190(Scope190 t,Faces.Stop stop)throws InterruptedException{
        if(t==null)return;
        Faces.check(stop);
        String reason=rejection190(t.epoch);
        if("Cancelled".equals(reason))throw new InterruptedException("HTP cancelled");
        if(t.failed || reason!=null)throw new Unavailable190(reason==null?"Invalid":reason);
    }
    private static void note190(String msg){
        try{Log.i("NLinkNikonRaw","HTP190 "+msg);}
        catch(RuntimeException ignored){}
    }

    // Test-only. An explicit owner-thread scope has no inheritance or shared cached slots.
    private static final ThreadLocal<Probe104> probes104=new ThreadLocal<>();
    private static int channels104(String model){
        if("blemish_multihead".equals(model))return 6;
        return "wrinkles_v2".equals(model)||"body_skin_unify".equals(model)?3:0;
    }
    static Probe104 selected104(String model){
        if(!BuildConfig.DEBUG||!BuildConfig.NLINK_HTP14||channels104(model)==0)return null;
        Probe104 p=probes104.get();
        return p!=null&&p.selected.contains(model)?p:null;
    }
    public static Probe104 begin104(String... models){
        if(!BuildConfig.DEBUG||!BuildConfig.NLINK_HTP14)throw new IllegalStateException("HTP104 disabled");
        if(probes104.get()!=null)throw new IllegalStateException("HTP104 already active");
        Probe104 p=new Probe104(models);
        probes104.set(p);
        return p;
    }
    static Object contextLock107(){return gate;}
    public static Probe104 begin107(Context base,String id,String mode,String token)throws Exception{
        Probe104 p=begin104(id);
        try{p.context107=new QnnContext107(base,id,mode,token);return p;}
        catch(Exception|Error e){p.close();throw e;}
    }
    // Same constraints as begin107(load), one context per four-channel model.
    // Three-channel sessions use normal routing throughout both arms.
    public static Probe104 begin110(Context base,String token)throws Exception{
        Probe104 p=begin104("wrinkles_v2","blemish_multihead","body_skin_unify");
        try{
            p.batch110=new LinkedHashMap<>();
            for(String id:p.selected)p.batch110.put(id,new QnnContext107(base,id,"load",token));
            return p;
        }catch(Exception|Error e){p.close();throw e;}
    }
    public static final class Probe104 implements AutoCloseable {
        private Map<String,QnnContext107> batch110;
        public Map<String,Map<String,String>> contexts110(){
            owned();
            Map<String,Map<String,String>> info=new LinkedHashMap<>();
            if(batch110!=null)for(Map.Entry<String,QnnContext107> e:batch110.entrySet())
                info.put(e.getKey(),e.getValue().details());
            return info;
        }
        private QnnContext107 context107;
        public Map<String,String> contextInfo107(){owned();return context107==null?Collections.emptyMap():context107.details();}
        void recovered107(String model,long begin){
            owned();add(model+"CpuReturned107",1);add(model+"CpuRecoveryNs107",System.nanoTime()-begin);
        }
        private final File[] lease122=lease117;
        private final Thread owner=Thread.currentThread();
        private final long epoch=generation.get();
        private final Set<String> selected=new HashSet<>();
        private final Map<String,Long> values=new LinkedHashMap<>();
        private final List<String> log=new ArrayList<>();
        private boolean closed,active;
        private Probe104(String[] ids){
            if(ids.length==0)ids=new String[]{"wrinkles_v2","body_skin_unify","blemish_multihead"};
            for(String id:ids)if(channels104(id)==0||!selected.add(id))throw new IllegalArgumentException("HTP104 model");
        }
        private void owned(){if(Thread.currentThread()!=owner)throw new IllegalStateException("HTP104 thread");}
        public Map<String,Long> stats(){owned();return new LinkedHashMap<>(values);}
        public List<String> events(){owned();return new ArrayList<>(log);}
        private void add(String k,long n){Long v=values.get(k);values.put(k,(v==null?0L:v)+n);}
        @Override public void close(){
            owned();if(closed)return;
            if(active||probes104.get()!=this)throw new IllegalStateException("HTP104 active or not owner");
            probes104.remove();closed=true;
        }
        private void valid(Faces.Stop stop)throws Exception{
            if(epoch!=generation.get())throw new IOException("model generation changed");
            if(Thread.currentThread().isInterrupted())throw new InterruptedException("HTP104 canceled");
            Faces.check(stop);
        }
        // Holds the session exclusively until all bound tensors have been closed and
        // erased. A failed, interrupted or stale run is closed, never returned to cache.
        private final class Hold122 implements AutoCloseable {
            final String model,key,identity;
            final OrtSession session;
            boolean success;
            Hold122(String model,String key,String identity,OrtSession session){
                this.model=model;this.key=key;this.identity=identity;this.session=session;
            }
            public void close()throws Exception{
                boolean retained=false;
                try{
                    if(success && identity!=null && !Thread.currentThread().isInterrupted()){
                        int limit=budget122(lease122,epoch,Probe104.this,key+"After");
                        HtpPool122.Entry<OrtSession> entry=pool122.put(lease122,epoch,model,identity,session,limit,now122());
                        if(entry!=null){
                            retained=true;
                            try{
                                entry.timer=loader.schedule(()->{synchronized(gate){pool122.expire(entry);}},
                                   HtpPool122.TTL_MS,TimeUnit.MILLISECONDS);
                            }catch(RuntimeException|Error e){pool122.expire(entry);throw e;}
                            add(key+"SessionRetained122",1);
                        }
                    }
                }finally{
                    if(!retained){session.close();add(key+"SessionClosed",1);}
                }
            }
        }
        private static FloatBuffer floats(int n){
            return ByteBuffer.allocateDirect(Math.multiplyExact(n,Float.BYTES)).order(ByteOrder.nativeOrder()).asFloatBuffer();
        }
        private static void wipe(FloatBuffer t){
            if(t!=null){t.clear();while(t.hasRemaining())t.put(ZERO,0,Math.min(t.remaining(),ZERO.length));t.rewind();}
        }
        private static void event(List<String> list,String v){list.add(v);Log.i(TAG,"probe104 "+v);}
        float[] run(OrtOps ops,OrtEnvironment env,File dir,String model,float[] x,int side,int ch,Faces.Stop stop)throws Exception{
            owned();
            if(selected104(model)!=this||closed||active)throw new IllegalStateException("HTP104 scope");
            QnnContext107 context107=batch110==null?this.context107:batch110.get(model);
            if(batch110!=null&&context107==null)throw new IllegalStateException("HTP110 unbound model");
            active=true;
            int out=channels104(model);
            String key=model+"Htp",stage="Input",name=out==6?"repair_and_masks":"rgb";
            long begin=System.nanoTime(),openNs=0,runNs=0;
            add(key+"Requested",1);
            try{
                if(side!=512||ch!=4||x.length!=4*512*512)throw new IOException("expected 1x4x512x512");
                valid(stop);
                stage="Verify";
                OrtOps.verify(dir,model);
                stage="Runtime";
                if(cache==null)throw new IOException(unavailable);
                if(flag("force-cpu"))throw new IOException("force-cpu marker");
                if(!OrtEnvironment.getAvailableProviders().contains(OrtProvider.QNN))throw new IOException("QNN EP unavailable");
                long start=System.nanoTime();
                float[] y;
                synchronized(gate){
                    add(key+"GateNs",System.nanoTime()-start);
                    valid(stop);
                    stage="Capacity";
                    int room=capacity();
                    int limit122=batch110!=null && lease122!=null && dir.equals(lease122[1]) && room==2?
                        budget122(lease122,epoch,this,key):0;
                    if(pool122.size()>0)pool122.trim(lease122,epoch,limit122,now122());
                    add(key+"Budget122",limit122);
                    if(room==0)throw new IOException("HTP104 memory pressure");
                    int prior=slots.size();
                    // Only on the measured five-stage route. Keep the first
                    // dependency of the next photo to avoid cyclic misses.
                    int normal=limit122==3?room:room-1;
                    if (normal==1 && batch110!=null && room==2 && slots.size()==2 &&
                        slots.containsKey("textured") && slots.containsKey("face_skin_unify")){
                        discard(slots.get("face_skin_unify"));
                        add(key+"KeepTextured113",1);
                    }
                    trim(normal);add(key+"NormalEvicted",prior-slots.size());
                    stage="Options";
                    try(OrtSession.SessionOptions opts=new OrtSession.SessionOptions()){
                        opts.setIntraOpNumThreads(2);opts.setInterOpNumThreads(1);
                        opts.setCPUArenaAllocator(false);opts.setMemoryPatternOptimization(false);
                        opts.setSymbolicDimensionValue("batch",1);
                        if(out==3){
                            opts.setSymbolicDimensionValue("height",512);
                            opts.setSymbolicDimensionValue("width",512);
                        }
                        opts.addConfigEntry("session.disable_cpu_ep_fallback","1");
                        Map<String,String> q=new HashMap<>();
                        q.put("backend_path","libQnnHtp.so");
                        q.put("offload_graph_io_quantization","0");
                        q.put("enable_htp_fp16_precision","1");
                        stage="Cache107";
                        File artifact=new File(dir,model+".onnx");
                        if(context107!=null)artifact=context107.configure(opts,q,artifact);
                        stage="AddQnn";
                        opts.addQnn(q);
                        // configure() rechecks the original graph and the entire sealed
                        // EPContext on every use. No hit based on a filename or timestamp.
                        String identity=null;
                        if(HtpPool122.accepts(model,limit122) && context107!=null){
                            Map<String,String> info=context107.details();
                            if("true".equals(info.get("validated")) && "load".equals(info.get("mode")) &&
                               info.get("key")!=null && info.get("contextSHA256")!=null)
                                identity=info.get("key")+":"+info.get("contextSHA256");
                        }
                        valid(stop);
                        stage="Open";start=System.nanoTime();
                        OrtSession borrowed=identity==null?null:pool122.take(lease122,epoch,model,identity,limit122,now122());
                        try(Hold122 use=new Hold122(model,key,identity,
                                borrowed!=null?borrowed:env.createSession(artifact.getAbsolutePath(),opts))){
                            OrtSession ses=use.session;
                            if(borrowed==null){
                                openNs=System.nanoTime()-start;add(key+"OpenNs",openNs);add(key+"SessionOpened",1);
                            }else add(key+"SessionBorrowed122",1);
                            valid(stop);
                            stage="Schema";
                            if(!ses.getInputNames().equals(Collections.singleton("rgb_mask"))||
                                !ses.getOutputNames().equals(Collections.singleton(name)))throw new IOException("unexpected graph names");
                            long[] xs={1,4,512,512},ys={1,out,512,512};
                            checkTensor((TensorInfo)ses.getInputInfo().get("rgb_mask").getInfo(),xs);
                            checkTensor((TensorInfo)ses.getOutputInfo().get(name).getInfo(),ys);
                            stage="Bind";
                            FloatBuffer xb=null,yb=null;
                            try{
                                xb=floats(x.length);yb=floats(out*512*512);
                                xb.put(x);xb.rewind();
                                try(OnnxTensor input=OnnxTensor.createTensor(env,xb,xs);
                                    OnnxTensor output=OnnxTensor.createTensor(env,yb,ys)){
                                    valid(stop);
                                    stage="Run";start=System.nanoTime();
                                    add(key+"RunAttempt",1);ops.counter(model+"InferenceAttempt",1);
                                    try(OrtSession.Result r=ses.run(Collections.singletonMap("rgb_mask",input),
                                                                   Collections.singletonMap(name,output))){
                                        runNs=System.nanoTime()-start;add(key+"RunNs",runNs);add(key+"RunCompleted",1);
                                        stage="Read";
                                        if(r.size()!=1||r.get(0)!=output)throw new IOException("output binding lost");
                                        valid(stop);
                                        y=new float[yb.capacity()];yb.rewind();yb.get(y);
                                        for(int c=0;c<out;c++){
                                            for(int i=c*512*512;i<(c+1)*512*512;i++)
                                                if(!Float.isFinite(y[i]))throw new IOException("nonfinite channel "+c);
                                            add(key+"FiniteC"+c,512*512);valid(stop);
                                        }
                                        stage="Close";
                                    }
                                }
                            }finally{wipe(yb);wipe(xb);}
                            if(context107!=null){stage="Profile107";context107.profile(ses);}
                            valid(stop);
                            use.success=true;
                        }
                    }
                    stage="Commit";valid(stop);
                    if(context107!=null){stage="Publish107";context107.complete();valid(stop);}
                }
                ops.counter(model+"InferenceSuccess",1);
                ops.counter(key+"Returned",1);ops.measure(key+"ProbeWall104",begin);
                add(key+"Returned",1);
                event(log,"model="+model+" returned=1 output="+name+" channels="+out+" openNs="+openNs+" runNs="+runNs+" totalNs="+(System.nanoTime()-begin));
                return y;
            }catch(Exception|LinkageError|OutOfMemoryError e){
                add(key+"Failed",1);add(key+"Failed"+stage,1);ops.counter(key+"Failed104",1);
                event(log,"model="+model+" returned=0 stage="+stage+" openNs="+openNs+" runNs="+runNs+" totalNs="+(System.nanoTime()-begin)+" error="+e.toString().replace('\n',' '));
                throw e;
            }finally{
                add(key+"TotalNs",System.nanoTime()-begin);active=false;
            }
        }
    }


    // Only the measured RGB-to-RGB graphs share this binding contract.
    static int edge(String model){
        if("textured".equals(model)||"neutral_gray".equals(model))return 832;
        if("face_skin_unify".equals(model))return 512;
        return 0;
    }
    private static volatile File cache;
    private static volatile String unavailable="not configured";
    private final OrtOps owner;
    private static final ScheduledThreadPoolExecutor loader=new ScheduledThreadPoolExecutor(1,r->{
        Thread t=new Thread(r,"portrait-htp-loader");t.setDaemon(true);return t;
    });
    static {loader.setRemoveOnCancelPolicy(true);}
    private static final AtomicBoolean pending=new AtomicBoolean();
    private static final AtomicLong generation=new AtomicLong();
    private static final Object gate=new Object();
    private static volatile ActivityManager manager;
    private static volatile long blockedUntil;
    // Only the verified graph, never a user's face or per-request callback, owns this slot.
    private static final LinkedHashMap<String,Slot> slots=new LinkedHashMap<>(4,.75f,true);
    // Additional graphs are allowed only in a debug queue lease. Inference stays serialized.
    private static final HtpPool122<OrtSession> pool122=new HtpPool122<>();
    private static volatile android.os.PowerManager power122;
    private static long now122(){return android.os.SystemClock.elapsedRealtime();}
    private static int budget122(File[] owner,long epoch){return budget122(owner,epoch,null,null);}
    private static int budget122(File[] owner,long epoch,Probe104 probe,String key){
        if(owner==null || owner!=lease117 || epoch!=generation.get() || !retention122 ||
                manager==null || power122==null || now122()<blockedUntil || flag("single") ||
                flag("force-cpu") || flag("profile") || flag("serial"))return 0;
        try{
            ActivityManager.MemoryInfo info=new ActivityManager.MemoryInfo();
            manager.getMemoryInfo(info);
            int thermal=power122.getCurrentThermalStatus();
            if(probe!=null){
                probe.add(key+"SpareMiB122",Math.max(0,info.availMem-info.threshold)>>20);
                probe.add(key+"Thermal122",thermal);
                probe.add(key+"Sampled122",1);
            }
            return HtpPool122.limit(true,info.lowMemory,info.availMem,info.threshold,thermal);
        }catch(RuntimeException e){return 0;}
    }
    private static class Slot {
        final long epoch=generation.get();
        final File path;
        final String model;
        final long[] shape;
        final long born=System.nanoTime();
        boolean profiling;
        OrtSession session;
        int runs;
        ScheduledFuture<?> expiry;
        // Non-null only before the requesting ticket first claims a prefetched graph.
        AtomicBoolean ahead219;
        String proof219;
        String proof249;
        FloatBuffer x,y;
        OnnxTensor input,output;
        Slot(File path,String model){
            this.path=path;this.model=model;
            int n=edge(model);
            if(n==0)throw new IllegalArgumentException("unsupported HTP model");
            this.shape=new long[]{1,3,n,n};
        }
        void close(){
            if(input!=null)input.close();
            if(output!=null)output.close();
            if(session==null)return;
            if(profiling)try{session.endProfiling();}catch(Exception e){Log.w(TAG,"profile incomplete",e);}
            try{session.close();}catch(Exception e){Log.w(TAG,"session close",e);}
        }
    }
    /** Access only under gate. Model identity, installed generation and heap pressure
     * are rechecked on every foreground run. Never keep more than two HTP graphs. */
    private static int capacity(){
        if(manager==null||android.os.SystemClock.elapsedRealtime()<blockedUntil)return 0;
        ActivityManager.MemoryInfo info=new ActivityManager.MemoryInfo();
        manager.getMemoryInfo(info);
        return HtpCapacity24.limit(info.lowMemory,info.availMem,info.threshold,flag("single"));
    }
    public static void invalidate(){
        long epoch=generation.incrementAndGet();
        if(daily249()){
            dailyGate249.reset(epoch);
            note249("invalidated","all",epoch,-1,System.nanoTime());
        }
        loader.execute(()->{synchronized(gate){
            if(pool122.size()>0)pool122.trim(lease117,generation.get(),budget122(lease117,generation.get()),now122());
            for(Slot s:new ArrayList<>(slots.values()))if(s.epoch<epoch)discard(s);
        }});
    }
    private static void discard(Slot s){
        if(s==null||!slots.remove(s.model,s))return;
        if(s.expiry!=null){s.expiry.cancel(false);s.expiry=null;}
        s.close();
    }
    private static void trim(int count){
        while(slots.size()>count)discard(slots.values().iterator().next());
    }
    private static Slot lookup(File dir,String model,boolean profile,int capacity){
        for(Slot s:new ArrayList<>(slots.values())){
            if(s.epoch!=generation.get()||!s.path.equals(dir)||s.profiling!=profile)discard(s);
        }
        if(pool122.size()>0)pool122.trim(lease117,generation.get(),
            capacity==2?budget122(lease117,generation.get()):0,now122());
        Slot hit=slots.get(model);  // LRU: preserve the requested graph when possible.
        trim(capacity);
        return capacity==0?null:hit;
    }
    private static void release219(AtomicBoolean token){
        for(Slot s:new ArrayList<>(slots.values()))if(s.ahead219==token)discard(s);
    }
    // No inference or photograph on this loader. Two RGB slots remain the absolute
    // limit. No speculative eviction: fill only the first missing graph on the
    // measured textured -> unify -> temporary four-channel sequence.
    private static String stamp219(File dir,String id)throws Exception{
        File file=new File(dir,id+".onnx");
        if(!file.getCanonicalFile().getParentFile().equals(dir.getCanonicalFile()) ||
                java.nio.file.Files.isSymbolicLink(dir.toPath()))throw new IOException("graph owner");
        android.system.StructStat s=Os.lstat(file.getAbsolutePath());
        if(!android.system.OsConstants.S_ISREG(s.st_mode)||s.st_nlink!=1)throw new IOException("graph type");
        return s.st_dev+":"+s.st_ino+":"+s.st_size+":"+s.st_ctim.tv_sec+":"+s.st_ctim.tv_nsec;
    }
    private static String next219(File dir,long epoch){
        if(slots.isEmpty())return "textured";
        if(slots.size()!=1)return null;
        Slot first=slots.values().iterator().next();
        return "textured".equals(first.model) && first.runs>0 && first.epoch==epoch &&
                first.path.equals(dir) && !first.profiling && first.ahead219==null ?
                "face_skin_unify":null;
    }
    private static boolean allowed219(AtomicBoolean token,long epoch,java.util.function.BooleanSupplier safe){
        if(token==null||!token.get()||generation.get()!=epoch || manager==null || power122==null ||
           !flag("ahead219") || !flag("context197") || rejection190(epoch)!=null ||
           flag("single")||pool122.size()!=0 || lease117!=null || !safe.getAsBoolean())return false;
        ActivityManager.MemoryInfo m=new ActivityManager.MemoryInfo();
        manager.getMemoryInfo(m);
        return HtpPool122.limit(true,m.lowMemory,m.availMem,m.threshold,
                power122.getCurrentThermalStatus())>=1;
    }
    private static void note219(String id,String stage,long epoch,long start){
        try{Log.i("NLinkNikonRaw","HTP219 model="+id+" state="+stage+" epoch="+epoch+
                " elapsedNs="+(System.nanoTime()-start));}catch(RuntimeException ignored){}
    }
    public static void preopen219(File dir){
        Scope190 t=ticket190.get();
        if(!BuildConfig.NLINK_RGB_HTP190||
                t==null||t.failed||t.ahead219!=null||t.guard197==null||t.pins197.isEmpty()||
                !flag("ahead219")||!pending.compareAndSet(false,true))return;
        final AtomicBoolean token=t.ahead219=new AtomicBoolean(true);
        final long epoch=t.epoch;
        final java.util.function.BooleanSupplier safe=t.guard197;
        try{loader.execute(()->{
            try{synchronized(gate){
                String id=next219(dir,epoch);
                if(id==null)return;
                long start=System.nanoTime();
                Slot stage=null;
                try{
                    if(!allowed219(token,epoch,safe))return;
                    String stamp=stamp219(dir,id);
                    OrtOps.verify(dir,id);
                    if(!allowed219(token,epoch,safe))return;
                    stage=new Slot(dir,id);
                    stage.ahead219=token;
                    stage.proof219=stamp;
                    open(OrtEnvironment.getEnvironment(),new File(dir,id+".onnx"),cache,stage);
                    OrtOps.verify(dir,id);
                    if(stage.epoch!=epoch||!stamp.equals(stamp219(dir,id))||!allowed219(token,epoch,safe))return;
                    refresh(stage);
                    slots.put(id,stage);
                    stage=null;
                    note219(id,"opened",epoch,start);
                }catch(Exception|LinkageError|OutOfMemoryError problem){
                    note219(id,"declined",epoch,start);
                }finally{if(stage!=null)stage.close();}
            }}finally{pending.set(false);}
        });}catch(RejectedExecutionException ignored){pending.set(false);}
    }
    private static Slot allocate(File dir,String model,int count){
        trim(Math.max(0,count-1));
        Slot s=new Slot(dir,model);
        slots.put(model,s);
        return s;
    }
    private static void refresh(Slot kept){
        if(kept.expiry!=null)kept.expiry.cancel(false);
        int at=kept.runs;
        Probe104 batch=probes104.get();
        int seconds=batch!=null&&batch.batch110!=null?12:45;
        kept.expiry=loader.schedule(()->{synchronized(gate){
            if(kept.runs==at && slots.containsValue(kept)){
                discard(kept);
                if(daily249())note249("expired",kept.model,kept.epoch,slots.size(),kept.born);
            }
        }},seconds,TimeUnit.SECONDS);
    }
    private static boolean flag(String key){
        if(daily249()&&("context197".equals(key)||"blemish216".equals(key)||"ahead219".equals(key)))return true;
        return cache!=null&&new File(cache,"htp14-"+key).isFile();
    }
    /** For the dedicated parallel CPU worker only. No change to HTP, fallback or interactive sessions. */
    public static int parallelThreads35(){
        if(!BuildConfig.DEBUG || !BuildConfig.NLINK_HTP14 || !overlap26())return 2;
        return HtpCapacity24.workerThreads36(capacity(),Runtime.getRuntime().availableProcessors(),
                flag("baseline36"));
    }
    public static boolean parallel31(){
        // capacity() reads ActivityManager, not the graph map. Never take the loader gate here.
        return selected104("blemish_multihead")==null && parallelThreads35()==4;
    }
    public static boolean overlap26(){
        return cache!=null&&!flag("serial")&&!flag("force-cpu")&&!flag("profile")&&!flag("ordered26");
    }
    public static void prewarm(Context context,File dir){prewarm(context,dir,"textured");}
    // Capture prefetch is requested outside FinishProgress47's worker scope. Route the
    // two ordinary RGB graphs to the same private fixture root as the diagnostic job.
    private static volatile File[] lease117;
    private static volatile boolean retention122;
    public static synchronized void prewarmLease117(File installed,File models){
        if(!BuildConfig.DEBUG || !BuildConfig.NLINK_HTP14 || lease117!=null)
            throw new IllegalStateException("HTP117 not available");
        retention122=flag("retain122");
        lease117=new File[]{installed,models};
    }
    public static synchronized void endPrewarm117(File models){
        if(lease117!=null && lease117[1].equals(models)){
            boolean used=retention122;
            lease117=null;retention122=false;
            invalidate();
            if(used)synchronized(gate){
                int prior=pool122.size();
                pool122.trim(null,generation.get(),0,now122());
                Log.i("NLinkHTP117","pool122 released="+prior+" live="+pool122.size()+
                      " closed="+pool122.closed+" errors="+pool122.errors);
            }
        }
    }
    public static void prewarm(Context context,File requestedDir,String... models){
        if(BuildConfig.NLINK_RGB_HTP190)return;
        File[] active=lease117;
        final File dir=active!=null&&requestedDir.equals(active[0])?active[1]:requestedDir;
        configure(context);
        if(cache==null||flag("force-cpu")||flag("profile")||flag("serial")||capacity()==0||
            !pending.compareAndSet(false,true))return;
        long epoch=generation.get();
        String[] requested=models.clone();
        loader.execute(()->{
            try{
                int used=0;
                for(String model:requested){
                    if(edge(model)==0)continue;
                    synchronized(gate){
                        int limit=capacity();
                        if(generation.get()!=epoch||used>=limit||flag("force-cpu")||flag("profile")||flag("serial"))return;
                        used++;
                        if(lookup(dir,model,false,limit)!=null)continue;
                        OrtOps.verify(dir,model);
                        if(epoch!=generation.get())return;
                        Slot s=allocate(dir,model,limit);
                        try{
                            open(OrtEnvironment.getEnvironment(),new File(dir,model+".onnx"),cache,s);
                            int room=capacity();
                            if(s.epoch!=generation.get()||room<used){discard(s);trim(room);return;}
                            Log.i(TAG,"model="+model+" prefetchMs="+(System.nanoTime()-s.born)/1000000+" bootNs="+android.os.SystemClock.elapsedRealtimeNanos());
                            refresh(s);
                        }catch(Exception|LinkageError e){discard(s);throw e;}
                    }
                }
            }catch(Exception|LinkageError e){Log.w(TAG,"prewarm failed",e);}
            finally{pending.set(false);}
        });
    }
    private final Set<String> failed=new HashSet<>();
    private final Set<String> verified=new HashSet<>();
    Htp14(OrtOps owner){this.owner=owner;}

    public static synchronized void configure(Context context) {
        if(!rgbEnabled() || cache!=null)return;
        if(BuildConfig.NLINK_RGB_HTP190 && !packaged255(context))return;
        try {
            String lib=context.getApplicationInfo().nativeLibraryDir;
            if(!new File(lib,"libQnnHtp.so").isFile())throw new IOException("HTP runtime not extracted");
            Os.setenv("ADSP_LIBRARY_PATH",lib+";/vendor/lib/rfsa/adsp;/vendor/dsp/cdsp;/system/lib/rfsa/adsp",true);
            manager=context.getSystemService(ActivityManager.class);
            power122=context.getSystemService(android.os.PowerManager.class);
            context.getApplicationContext().registerComponentCallbacks(new ComponentCallbacks2(){
                public void onConfigurationChanged(Configuration c){}
                public void onLowMemory(){onTrimMemory(80);}
                public void onTrimMemory(int level){
                    if(level>=10){
                        blockedUntil=android.os.SystemClock.elapsedRealtime()+30000;
                        invalidate();
                    }
                }
            });
            cache=context.getCacheDir();
        }catch(Exception|LinkageError e){
            unavailable=e.toString();
            Log.w(TAG,"CPU fallback at configuration",e);
        }
    }
    private static void open(OrtEnvironment env,File model,File root,Slot state)throws Exception{
        if(root==null)throw new IOException(unavailable);
        if(!OrtEnvironment.getAvailableProviders().contains(OrtProvider.QNN))
            throw new IOException("QNN EP unavailable");
        try(OrtSession.SessionOptions opts=new OrtSession.SessionOptions()){
            opts.setIntraOpNumThreads(2); opts.setInterOpNumThreads(1);
            opts.setCPUArenaAllocator(false);opts.setMemoryPatternOptimization(false);
            opts.setSymbolicDimensionValue("batch",1);
            opts.setSymbolicDimensionValue("height",state.shape[2]);
            opts.setSymbolicDimensionValue("width",state.shape[3]);
            opts.addConfigEntry("session.disable_cpu_ep_fallback","1");
            Map<String,String> q=new HashMap<>();
            q.put("backend_path","libQnnHtp.so");
            q.put("offload_graph_io_quantization","0");
            q.put("enable_htp_fp16_precision","1");
            state.profiling=new File(root,"htp14-profile").isFile();
            if(state.profiling){
                File folder=new File(root,"htp14-"+UUID.randomUUID());
                if(!folder.mkdir())throw new IOException("profile folder");
                opts.enableProfiling(new File(folder,"ort").getPath());
                q.put("profiling_level","detailed");
                q.put("profiling_file_path",new File(folder,"htp.csv").getPath());
                Log.i(TAG,"trace="+folder.getName());
            }
            opts.addQnn(q);
            OrtSession session=state.session=env.createSession(model.getAbsolutePath(),opts);
            if(!session.getInputNames().equals(Collections.singleton("input"))||
               !session.getOutputNames().equals(Collections.singleton("output")))
                throw new IOException("unexpected graph signature");
            checkTensor((TensorInfo)session.getInputInfo().get("input").getInfo(),state.shape);
            checkTensor((TensorInfo)session.getOutputInfo().get("output").getInfo(),state.shape);
            int bytes=Math.toIntExact(3L*state.shape[2]*state.shape[3]*Float.BYTES);
            state.x=ByteBuffer.allocateDirect(bytes).order(ByteOrder.nativeOrder()).asFloatBuffer();
            state.y=ByteBuffer.allocateDirect(bytes).order(ByteOrder.nativeOrder()).asFloatBuffer();
            state.input=OnnxTensor.createTensor(env,state.x,state.shape);
            state.output=OnnxTensor.createTensor(env,state.y,state.shape);
        }
    }
    private static void checkTensor(TensorInfo info,long[] shape)throws IOException{
        if(info.type!=OnnxJavaType.FLOAT||!Arrays.equals(info.getShape(),shape))
            throw new IOException("expected static FP32 NCHW "+Arrays.toString(shape));
    }
    float[] tryForward(OrtEnvironment env,File dir,String model,float[] chw,Faces.Stop stop)throws Exception{
        Scope190 t190=ticket190.get();
        if(BuildConfig.NLINK_RGB_HTP190 && t190==null)return null;
        if(t190!=null){
            try{
                require190(t190,stop);
                float[] y=forward190(env,dir,model,chw,t190,stop);
                if(y==null)throw new Unavailable190("Rejected");
                return y;
            }catch(Exception|LinkageError e){
                t190.failed=true;
                if(e instanceof InterruptedException || Thread.currentThread().isInterrupted() ||
                        e instanceof CancellationException)throw e;
                note190("model="+model+" epoch="+t190.epoch+" state=failed reason="+e.getClass().getSimpleName());
                throw e;
            }
        }
        return forward190(env,dir,model,chw,null,stop);
    }
    private float[] forward190(OrtEnvironment env,File dir,String model,float[] chw,
                                Scope190 t190,Faces.Stop stop)throws Exception{
        File root=cache;
        if(root!=null&&new File(root,"htp14-force-cpu").isFile()){
            owner.counter(model+"HtpReferenceCpu",1);return null;
        }
        if(failed.contains(model)){owner.counter(model+"HtpCpuFallback",1);return null;}
        // Corrupt or missing model must never be classified as a hardware failure.
        if(!verified.contains(model)){OrtOps.verify(dir,model);verified.add(model);}
        long waiting=owner.start();
        synchronized(gate){
            owner.measure(model+"HtpGateWait",waiting);
            if(Thread.currentThread().isInterrupted())throw new InterruptedException("cancelled");
            Slot s=null;
            try{
                require190(t190,stop);
                boolean profile=flag("profile");
                int limit=profile||flag("serial")?0:capacity();
                if(t190!=null && limit==0)throw new Unavailable190("Pressure");
                long start249=daily249()?System.nanoTime():0L;
                String proof249=daily249()?stamp219(dir,model):null;
                s=lookup(dir,model,profile,limit);
                if(proof249!=null && s!=null && s.ahead219==null && !proof249.equals(s.proof249)){
                    discard(s);s=null;
                }
                if(s!=null && s.ahead219!=null){
                    boolean approved=false;
                    try{approved=t190!=null && t190.ahead219==s.ahead219 &&
                            s.proof219.equals(stamp219(dir,model)) && allowed219(s.ahead219,t190.epoch,t190.guard197);}
                    catch(Exception ignored){}
                    if(approved){
                        s.ahead219=null;s.proof219=null;
                        note219(model,"claimed",t190.epoch,s.born);
                    }else{discard(s);s=null;}
                }
                String admission249=s==null?"cold":s.runs==0?"consumed":"hit";
                if(s==null){
                    long t=owner.start();
                    s=allocate(dir,model,limit);
                    try{open(env,new File(dir,model+".onnx"),root,s);}
                    finally{owner.measure(model+"HtpOpenWall",t);}
                    owner.counter(model+"HtpSessionOpened",1);
                }else owner.counter(s.runs>0?model+"HtpWarmHit":model+"HtpPrefetchHit",1);
                if(proof249!=null){
                    if(!proof249.equals(stamp219(dir,model)))throw new IOException("model changed");
                    s.proof249=proof249;
                }
                owner.counter(model+"HtpResidentGraphs"+slots.size(),1);
                long t=owner.start();
                require190(t190,stop);
                if(t190!=null && s.epoch!=t190.epoch)throw new Unavailable190("Epoch");
                s.x.clear();s.x.put(chw);s.x.rewind();s.y.clear();
                owner.counter(model+"InferenceAttempt",1);
                final long runStart190=t190!=null?System.nanoTime():0;
                long start=owner.start();
                try(OrtSession.Result r=s.session.run(Collections.singletonMap("input",s.input),
                                                       Collections.singletonMap("output",s.output))){
                    final long runNs190=t190!=null?System.nanoTime()-runStart190:0;
                    require190(t190,stop);
                    owner.measure(model+"InferenceWall",start);
                    if(r.get(0)!=s.output)throw new IOException("output binding lost");
                    float[] y=new float[chw.length];s.y.get(y);s.y.rewind();
                    for(float v:y)if(!Float.isFinite(v))throw new IOException("nonfinite HTP pixel");
                    s.runs++;
                    owner.counter(model+"InferenceSuccess",1);
                    owner.counter(model+"HtpReturned",1);
                    owner.measure(model+"HtpRunCopyWall",t);
                    // Clear intermediate image contents before another user of the slot.
                    s.x.clear();s.y.clear();
                    for(int k=0;k<chw.length;k+=4096){
                        int n=Math.min(4096,chw.length-k);s.x.put(ZERO,0,n);s.y.put(ZERO,0,n);
                    }
                    s.x.clear();s.y.clear();
                    require190(t190,stop);
                    if(proof249!=null && !proof249.equals(stamp219(dir,model)))throw new IOException("model changed");
                    int keep=Math.min(limit,capacity());
                    if(keep>0&&s.epoch==generation.get()){trim(keep);refresh(s);}
                    else {discard(s);trim(keep);}
                    if(t190!=null){
                        require190(t190,stop);
                        if(daily249())note249(admission249,model,t190.epoch,slots.size(),start249);
                        note190("model="+model+" epoch="+t190.epoch+" state=returned runNs="+runNs190+" warm="+(s.runs>1?1:0));
                    }
                    return y;
                }
            }catch(Exception|LinkageError e){
                failed.add(model);discard(s);
                if(t190!=null)throw e;
                if(Thread.currentThread().isInterrupted())throw new InterruptedException("HTP cancelled");
                owner.counter(model+"HtpCpuFallback",1);
                Log.w(TAG,model+" HTP session or inference rejected, retrying on explicit CPU",e);
                return null;
            }
        }
    }
    private static final float[] ZERO=new float[4096];
    @Override public void close(){verified.clear();failed.clear();}
}
