package org.nlink.portrait;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ScheduledFuture;

/**
 * Synchronous, gate-owned graph reservations, only for the queue's explicitly leased
 * four-channel context route. No pixel arrays, tensor bindings, callbacks or Context.
 * Taking removes the entry. Only a successful inference can offer it back.
 */
final class HtpPool122<T extends AutoCloseable> {
    private static final long GIB=1L<<30;
    static final long TTL_MS=25_000L;
    static int limit(boolean allowed,boolean low,long available,long threshold,int thermal) {
        if(!allowed || low || threshold<0 || available<=threshold || thermal<0 || thermal>1)return 0;
        // Extra graphs, independent of the two existing RGB slots. Experimental only.
        long spare=available-threshold;
        return spare>5*GIB?3:spare>3*GIB?1:0;
    }
    static boolean accepts(String model,int count) {
        if(count!=1 && count!=3)return false;
        return "wrinkles_v2".equals(model) || (count==3 &&
               ("blemish_multihead".equals(model)||"body_skin_unify".equals(model)));
    }
    static final class Entry<T> {
        private final Object owner;
        final long epoch, stored;
        final String model,identity;
        final T value;
        ScheduledFuture<?> timer;
        Entry(Object owner,long epoch,String model,String identity,T value,long now){
            this.owner=owner;this.epoch=epoch;this.model=model;this.identity=identity;
            this.value=value;stored=now;
        }
    }
    private final Map<String,Entry<T>> entries=new LinkedHashMap<>();
    int size(){return entries.size();}
    int closed,errors;
    private void cancel(Entry<T> e) {
        if(e.timer!=null){e.timer.cancel(false);e.timer=null;}
    }
    void expire(Entry<T> e){
        if(!entries.remove(e.model,e))return;
        cancel(e);
        try{e.value.close();closed++;}catch(Exception|LinkageError ex){errors++;}
    }
    void trim(Object owner,long epoch,int limit,long now){
        for(Entry<T> e:new java.util.ArrayList<>(entries.values()))
            if(e.owner!=owner || e.epoch!=epoch || !accepts(e.model,limit) ||
               now<e.stored || now-e.stored>=TTL_MS)expire(e);
    }
    T take(Object owner,long epoch,String model,String identity,int limit,long now){
        trim(owner,epoch,limit,now);
        Entry<T> e=entries.get(model);
        if(e==null)return null;
        if(!e.identity.equals(identity)){expire(e);return null;}
        entries.remove(model);
        cancel(e);
        return e.value;
    }
    Entry<T> put(Object owner,long epoch,String model,String identity,T value,int limit,long now){
        trim(owner,epoch,limit,now);
        if(owner==null || identity==null || identity.isEmpty() || value==null ||
           !accepts(model,limit) || entries.size()>=limit || entries.containsKey(model))return null;
        Entry<T> e=new Entry<>(owner,epoch,model,identity,value,now);
        entries.put(model,e);
        return e;
    }
}
