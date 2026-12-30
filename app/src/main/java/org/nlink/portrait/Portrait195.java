package org.nlink.portrait;

import android.util.Log;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

/** Preview-only, owner-thread, one prepare() call. Never creates an ExportPerf trace. */
public final class Portrait195 implements PortraitMetrics12 {
    private static final ThreadLocal<Portrait195> local=new ThreadLocal<>();
    private static final AtomicInteger serial=new AtomicInteger();
    private final int seq=serial.incrementAndGet();
    private final boolean four;
    private final String phase;
    private final BooleanSupplier gate;
    private final Map<String,Long> counters=new LinkedHashMap<>();
    private boolean denied;
    public Portrait195(String phase,boolean four,BooleanSupplier gate){
        this.phase="AesSeed".equals(phase)?"seed":"FinalBinder".equals(phase)?"final":"other";
        this.four=four;this.gate=gate;
    }
    public void enter(){
        if(local.get()!=null)throw new IllegalStateException("nested analysis");
        local.set(this);
    }
    public void leave(){
        if(local.get()==this)local.remove();
    }
    static Portrait195 current(){return local.get();}
    @Override public void add(String key,long n){
        counters.put(key,counters.getOrDefault(key,0L)+n);
    }
    @Override public void time(String key,long ns){add(key+"Ns",ns);}
    static void hash(Portrait195 p,java.io.File f,long n,long t){
        if(p==null)return;
        String key=f.getName();
        if(!key.endsWith(".onnx"))return;
        key=key.substring(0,key.length()-5);
        // Do not log arbitrary URI/file-derived names.
        if(!"selfie6_v1".equals(key)&&!java.util.Arrays.asList(OrtOps.IDS).contains(key))return;
        p.add(key+"HashBytes",n); p.time(key+"Hash",System.nanoTime()-t);p.add(key+"Hashes",1);
    }
    static boolean heavy(String id){
        return "textured".equals(id)||"face_skin_unify".equals(id)||"body_skin_unify".equals(id)
            ||"blemish_multihead".equals(id)||"wrinkles_v2".equals(id);
    }
    boolean permit(String id){
        if(!four||denied||this!=current()||!heavy(id))return false;
        try{
            if(!Thread.currentThread().isInterrupted()&&!Htp14.strictActive190()&&gate.getAsBoolean())return true;
        }catch(RuntimeException ignored){add("gateError",1);}
        denied=true;
        add("pressureDenied",1);return false;
    }
    // Called only after the body helper has terminated. No shared mutable map
    // while inference is running and no independent logger with a fake ticket.
    public void merge201(Portrait195 child){
        if(this==child || this!=current())throw new IllegalStateException("wrong meter owner");
        child.counters.forEach(this::add);
    }
    public void flush(){
        final String head="FACE195 seq="+seq+" phase="+phase+" arm="+(four?4:2);
        int chunk=0;
        StringBuilder line=new StringBuilder();
        for(Map.Entry<String,Long> e:counters.entrySet()){
            if(line.length()>1550){
                Log.i("NLinkNikonRaw",head+" part="+(chunk++)+line.toString());
                line.setLength(0);
            }
            line.append(' ').append(e.getKey()).append('=').append(e.getValue());
        }
        Log.i("NLinkNikonRaw",head+" part="+chunk+line.toString()+" parts="+(chunk+1));
    }
}
