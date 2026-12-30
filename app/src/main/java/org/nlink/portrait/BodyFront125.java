package org.nlink.portrait;

import java.util.concurrent.atomic.AtomicBoolean;

/** A single export can overlap independent selfie preparation with the face passes.
 * No device ticket callbacks, shared inference sessions, or Android graphics on this worker. */
final class BodyFront125<T> implements AutoCloseable {
    interface Work<T> { T run(Faces.Stop stop) throws Exception; }
    private static final AtomicBoolean reserved=new AtomicBoolean();
    private final Thread owner=Thread.currentThread();
    private final Thread thread;
    private volatile boolean stopped;
    private T value;
    private Throwable failure;
    private long start, end;
    private boolean consumed, closed;
    private BodyFront125(Work<T> work){
        thread=new Thread(()->{
            start=System.nanoTime();
            try { value=work.run(()->stopped||Thread.currentThread().isInterrupted()); }
            catch(Throwable e) { failure=e; }
            finally { end=System.nanoTime(); }
        },"nlink-selfie125");
        thread.setDaemon(true);
    }
    static <T> BodyFront125<T> start(Work<T> work) {
        if(Thread.currentThread().isInterrupted()||!reserved.compareAndSet(false,true))return null;
        try {
            BodyFront125<T> state=new BodyFront125<>(work);
            state.thread.start();
            return state;
        } catch(SecurityException e){reserved.set(false);return null;}
        catch(Throwable e){reserved.set(false);throw e;}
    }
    private void checkOwner(){
        if(Thread.currentThread()!=owner)throw new IllegalStateException("wrong body preparation owner");
    }
    T take(Faces.Stop stop,PortraitMetrics12 meter) throws Exception {
        checkOwner();
        if(closed||consumed)throw new IllegalStateException("body preparation expired");
        consumed=true;
        long demand=System.nanoTime();
        try {
            while(thread.isAlive()){
                Faces.check(stop);
                try{thread.join(16);}catch(InterruptedException e){owner.interrupt();throw e;}
            }
            Faces.check(stop);
            if(owner.isInterrupted())throw new InterruptedException();
            if(failure instanceof Error)throw (Error)failure;
            if(failure instanceof Exception)throw (Exception)failure;
            if(failure!=null||value==null)throw new IllegalStateException("missing body preparation",failure);
            if(meter!=null){
                meter.add("Body108Joined125",1);
                meter.add("Body108WorkNs125",end-start);
                meter.add("Body108WaitNs125",System.nanoTime()-demand);
                meter.add("Body108OverlapNs125",Math.max(0,Math.min(end,demand)-start));
            }
            return value;
        } finally { close(); }
    }
    @Override public void close(){
        checkOwner();
        if(closed)return;
        stopped=true;
        boolean interrupted=false;
        while(thread.isAlive()){
            try { thread.join(); }catch(InterruptedException e){interrupted=true;}
        }
        value=null;
        closed=true;
        reserved.set(false);
        if(interrupted)owner.interrupt();
        if(!consumed&&failure instanceof Error)throw (Error)failure;
    }
}
