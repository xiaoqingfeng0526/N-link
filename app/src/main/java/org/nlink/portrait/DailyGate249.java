package org.nlink.portrait;

import java.io.Closeable;

/** Independent of the long-running ORT lock. Never wait behind a context build. */
final class DailyGate249 {
    static boolean budget251(int capacity,int thermal,int owned){
        return capacity==2 && thermal>=0 && thermal<=1 && owned>=0 && owned<=2;
    }
    private Lease warm;
    private int tickets;
    private boolean yield;
    private long epoch;
    private String status="idle";
    synchronized Lease begin(long generation) {
        if(epoch!=generation || warm!=null || tickets!=0)return null;
        yield=false;
        status="queued";
        return warm=new Lease(true,generation,false);
    }
    synchronized Lease export(boolean safe) {
        if(warm!=null)yield=true;
        tickets++;
        return new Lease(false,epoch,safe && warm==null);
    }
    synchronized boolean idle253(){return tickets==0 && warm==null;}
    synchronized String status(){return status;}
    synchronized void reset(long generation){
        if(generation>epoch){epoch=generation;status="invalidated";}
    }
    final class Lease implements Closeable {
        final boolean building;
        final long born;
        private boolean closed;
        final boolean accelerated;
        Lease(boolean warm,long epoch,boolean accelerated){
            building=warm;born=epoch;this.accelerated=accelerated;
        }
        boolean current(){
            synchronized(DailyGate249.this){
                return !closed && born==epoch && (!building || (warm==this && !DailyGate249.this.yield));
            }
        }
        void status(String state){
            synchronized(DailyGate249.this){
                if(warm==this && !closed && born==epoch)status=DailyGate249.this.yield?"deferred":state;
            }
        }
        public void close(){
            synchronized(DailyGate249.this){
                if(closed)return;
                closed=true;
                if(building)warm=null;
                else tickets--;
            }
        }
    }
}
