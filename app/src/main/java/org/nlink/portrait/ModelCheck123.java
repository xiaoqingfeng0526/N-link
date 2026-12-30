package org.nlink.portrait;

import java.io.File;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** Scoped to one synchronous analysis or final preflight. No digest is reused.
 * Work is split by declared length, used only for scheduling. Every check still
 * resolves its own file and verifies the entire stream against the pinned SHA. */
public final class ModelCheck123 implements AutoCloseable {
    private static final ThreadLocal<ModelCheck123> current=new ThreadLocal<>();
    private static final AtomicBoolean busy=new AtomicBoolean();
    public static ModelCheck123 active(){return current.get();}
    private final Thread caller=Thread.currentThread();
    private final int mode;
    private long files,bytes,ns,contexts,ctxBytes,ctxNs,probeFiles,probeBytes,probeNs,workerBytes,workerNs,parallel;
    private boolean checking,closed;
    private ModelCheck123(int mode){this.mode=mode;}
    public static ModelCheck123 begin(int mode){
        if(mode<1||mode>2||active()!=null)throw new IllegalStateException("model check scope");
        ModelCheck123 s=new ModelCheck123(mode);
        current.set(s);
        return s;
    }
    private void owned(){
        if(closed||caller!=Thread.currentThread()||active()!=this)throw new IllegalStateException("model check owner");
    }
    public void close(){
        owned();
        if(checking)throw new IllegalStateException("model check running");
        current.remove();
        closed=true;
    }
    public synchronized String stats(){
        return "mode="+mode+" parallel="+parallel+" files="+files+" bytes="+bytes+" sumNs="+ns+
            " contexts="+contexts+" ctxBytes="+ctxBytes+" ctxNs="+ctxNs+" probeFiles="+probeFiles+
            " probeBytes="+probeBytes+" probeNs="+probeNs+" workerBytes="+workerBytes+" workerNs="+workerNs;
    }
    synchronized void record(File file,long count,long elapsed){
        if(active()!=this||closed)throw new IllegalStateException("model check lifetime");
        if(file.getName().equals("model_ctx.onnx")){
            contexts++;ctxBytes+=count;ctxNs+=elapsed;
        }else if(file.getName().endsWith(".onnx")){
            files++;bytes+=count;ns+=elapsed;
            if(checking){probeFiles++;probeBytes+=count;}
            if(caller!=Thread.currentThread()){workerBytes+=count;workerNs+=elapsed;}
        }
    }
    public interface Step { void run()throws Exception; }
    public static final class Work {
        final long bytes;
        final Step verify;
        public Work(long bytes,Step verify){
            this.bytes=Math.min(256L<<20,Math.max(1,bytes));
            this.verify=Objects.requireNonNull(verify);
        }
    }
    public void verify(List<Work> jobs)throws Exception{
        owned();
        if(checking)throw new IllegalStateException("nested check");
        long t=System.nanoTime();
        checking=true;
        try{
            if(mode!=2||jobs.size()<2||caller.isInterrupted()||!busy.compareAndSet(false,true)){
                for(Work job:jobs)job.verify.run();
                return;
            }
            try{split(jobs);}finally{busy.set(false);}
        }finally{
            checking=false;
            probeNs+=System.nanoTime()-t;
        }
    }
    private void split(List<Work> jobs)throws Exception{
        // The first entry may be Body46.Call108. Only its owner can issue that proof.
        int n=jobs.size();
        boolean[] other=new boolean[n];
        long main=jobs.get(0).bytes,side=0;
        List<Integer> order=new ArrayList<>();
        for(int i=1;i<n;i++)order.add(i);
        order.sort((a,b)->Long.compare(jobs.get(b).bytes,jobs.get(a).bytes));
        for(int i:order){
            if(side<main){other[i]=true;side+=jobs.get(i).bytes;}
            else main+=jobs.get(i).bytes;
        }
        Throwable[] errors=new Throwable[n];
        boolean[] verified=new boolean[n];
        Thread lane=new Thread(()->{
            current.set(this);
            try{
                for(int i=1;i<n;i++)if(other[i]){
                    try{jobs.get(i).verify.run();verified[i]=true;}
                    catch(Throwable e){errors[i]=e;break;}
                }
            }finally{current.remove();}
        },"nlink-model-check");
        try{lane.start();}
        catch(SecurityException unavailable){
            for(Work job:jobs)job.verify.run();
            return;
        }
        parallel++;
        try{
            for(int i=0;i<n;i++)if(!other[i]){
                try{jobs.get(i).verify.run();verified[i]=true;}
                catch(Throwable e){errors[i]=e;break;}
            }
        }finally{
            boolean interrupted=false;
            while(lane.isAlive())try{lane.join();}catch(InterruptedException e){interrupted=true;}
            if(interrupted)caller.interrupt();
        }
        // A fatal worker error is not an ordinary missing or corrupt file.
        for(Throwable e:errors)if(e instanceof Error)throw (Error)e;
        for(Throwable e:errors)if(e instanceof Exception)throw (Exception)e;
        for(boolean ok:verified)if(!ok)throw new IllegalStateException("incomplete model verification");
    }
}
