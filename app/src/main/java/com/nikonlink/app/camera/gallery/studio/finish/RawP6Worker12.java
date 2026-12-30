package com.nikonlink.app.camera.gallery.studio.finish;

import java.io.Closeable;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.CountDownLatch;
import java.util.function.BooleanSupplier;

/** A single owner, single producer, and optional immutable result. Cancellation is not a join. */
final class RawP6Worker12<T extends Closeable> implements Closeable {
    interface Producer<T> { T make(BooleanSupplier stop) throws Exception; }
    private final Closeable lease;
    private final Thread thread;
    private final CountDownLatch done=new CountDownLatch(1);
    private volatile boolean stopping;
    private volatile long started,ended;
    private T stash;
    private Throwable problem;
    private boolean closed;
    private boolean startedThread;

    RawP6Worker12(Producer<T> producer,Closeable lease){
        this.lease=lease;
        thread=new Thread(()->{
            started=System.nanoTime();
            try { if(!stopping)stash=producer.make(()->stopping || Thread.currentThread().isInterrupted()); }
            catch(Throwable t){problem=t;}
            finally {
                try { lease.close(); }
                catch(Throwable t) { if(problem==null)problem=t; else problem.addSuppressed(t); }
                finally { ended=System.nanoTime();done.countDown(); }
            }
        },"NLinkClosedP6Ahead12");
    }
    void start(){
        if(closed||startedThread)throw new IllegalStateException("already used RAW ticket worker");
        try {thread.start();startedThread=true;}
        catch(RuntimeException|Error t){
            closed=true;
            try{lease.close();}catch(Throwable close){t.addSuppressed(close);}
            throw t;
        }
    }
    long startedNs(){return started;}
    long finishedNs(){return ended;}
    T await(Runnable checkpoint)throws InterruptedException {
        if(closed||!startedThread)return null;
        while(!done.await(12,TimeUnit.MILLISECONDS))checkpoint.run();
        thread.join(); // real thread termination, not Future.cancel/isDone.
        checkpoint.run();
        if(problem instanceof Error)throw (Error)problem;
        return problem==null?stash:null;
    }
    String failureKind(){return problem==null?null:problem.getClass().getSimpleName();}
    @Override public void close()throws java.io.IOException {
        if(closed)return;
        closed=true;
        boolean interrupted=false;
        try {
            stopping=true;
            if(startedThread){
                thread.interrupt();
                for (;;) {
                    try { thread.join();break;}
                    catch(InterruptedException e){ interrupted=true; }
                }
            }else lease.close();
            // No consumer sees a partially written spool. Only the owner releases the verified result.
            T x=stash; stash=null;
            if(x!=null)x.close();
        }finally{if(interrupted)Thread.currentThread().interrupt();}
    }
}
