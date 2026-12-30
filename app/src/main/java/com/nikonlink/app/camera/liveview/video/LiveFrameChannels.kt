package com.nikonlink.app.camera.liveview.video
import java.io.Closeable
import java.util.ArrayDeque
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/** Local negotiated HEVC AU boundary; not an extension to legacy NLV1. */
internal class HevcAccessUnits(val epoch:Long,val maxAu:Int=2*1024*1024):Closeable {
    init{require(epoch>0&&maxAu in 64..2*1024*1024)}
    enum class Outcome{READY,STALE,ORDER,INVALID,NEED_IDR,BACKPRESSURE,CLOSED}
    private data class Slot(val bytes:ByteArray,var n:Int=0,var pts:Long=0)
    private val lock=ReentrantLock()
    private val arrived=lock.newCondition()
    private val spare=ArrayDeque<Slot>().apply{repeat(3){add(Slot(ByteArray(maxAu)))}}
    private val pending=ArrayDeque<Slot>()
    private var waiting=true
    private var seq=0L
    private var pts=-1L
    private var closed=false
    private var seen=0L
    private var missing=0L
    private var rejected=0L
    data class Stats(val offered:Long,val missing:Long,val rejected:Long)
    fun stats()=lock.withLock{Stats(seen,missing,rejected)}
    fun offer(e:Long,s:Long,p:Long,b:ByteArray,n:Int):Outcome=lock.withLock{
        fun toss(x:Outcome):Outcome{rejected++;return x}
        if(closed)return toss(Outcome.CLOSED)
        if(e!=epoch)return toss(Outcome.STALE)
        seen++
        if(s<=seq||p<=pts||s<=0)return toss(Outcome.ORDER)
        if(seq!=0L&&s!=seq+1){missing+=s-seq-1;resetLocked()}
        seq=s;pts=p
        if(n !in 6..minOf(maxAu,b.size)){resetLocked();return toss(Outcome.INVALID)}
        val marks=marks(b,n)
        val idr=marks and 1!=0
        if(marks and 16==0||idr&&marks and 15!=15){resetLocked();return toss(Outcome.INVALID)}
        if(waiting&&!idr)return toss(Outcome.NEED_IDR)
        if(spare.isEmpty()){
            resetLocked()
            if(!idr||spare.isEmpty())return toss(Outcome.BACKPRESSURE)
        }
        val u=spare.removeFirst();b.copyInto(u.bytes,0,0,n);u.n=n;u.pts=p
        pending.addLast(u);waiting=false;arrived.signal(); Outcome.READY
    }
    private fun resetLocked(){waiting=true;while(pending.isNotEmpty()){spare.addLast(pending.removeFirst());rejected++}}
    fun decoderStalled(){lock.withLock{resetLocked()}}
    fun next(timeoutMs:Long,consumer:(ByteArray,Int,Long)->Unit):Boolean {
        val slot=lock.withLock{
            if(pending.isEmpty()&&!closed)arrived.await(timeoutMs,TimeUnit.MILLISECONDS)
            if(pending.isEmpty())return !closed
            pending.removeFirst()
        }
        try{consumer(slot.bytes,slot.n,slot.pts)}
        finally{lock.withLock{spare.addLast(slot)}}
        return true
    }
    override fun close(){lock.withLock{closed=true;resetLocked();arrived.signalAll()}}
    private fun marks(a:ByteArray,n:Int):Int{
        var mask=0;var zeros=0;var i=0
        while(i<n){
            val v=a[i++].toInt() and 255
            if(v==1&&zeros>=2&&i+1<n){
                val hdr=a[i].toInt() and 255
                if(hdr and 128!=0||a[i+1].toInt() and 7==0)return 0
                val kind=(hdr ushr 1) and 63
                if(kind<32)mask=mask or 16
                mask=mask or when(kind){19,20->1;32->2;33->4;34->8;else->0}
                zeros=0
            }else zeros=if(v==0)zeros+1 else 0
        }
        return mask
    }
}
internal class LatestRawFrames(val epoch:Long,val spec:YuvSpec):Closeable {
    init{require(epoch>0)}
    private val lock=ReentrantLock()
    private val arrived=lock.newCondition()
    private val slots=ArrayDeque<ByteArray>().apply{repeat(2){add(ByteArray(spec.byteSize))}}
    private var queued:ByteArray?=null
    private var index=0L
    private var closed=false
    private var open=false
    val overwritten=java.util.concurrent.atomic.AtomicLong()
    fun offer(e:Long,s:Long,frame:ByteArray):Boolean=lock.withLock{
        if(closed||e!=epoch||s<=index||frame.size!=spec.byteSize)return false
        val a=queued?.also{overwritten.incrementAndGet()}?:slots.pollFirst()?:return false
        frame.copyInto(a);queued=a;index=s;arrived.signal();true
    }
    fun stream():java.io.InputStream{
        lock.withLock{check(!open&&!closed);open=true}
        return object:java.io.InputStream(){
            override fun read()=throw UnsupportedOperationException("Read full raw frames only")
            override fun read(b:ByteArray,off:Int,len:Int):Int{
                require(off==0&&len==spec.byteSize&&b.size>=len)
                val a=lock.withLock{
                    while(queued==null&&!closed)arrived.await()
                    queued?.also{queued=null}
                }?:return -1
                try{a.copyInto(b,0,0,len)}finally{lock.withLock{slots.addLast(a)}}
                return len
            }
            override fun close(){this@LatestRawFrames.close()}
        }
    }
    override fun close(){lock.withLock{closed=true;queued?.let{slots.addLast(it)};queued=null;arrived.signalAll()}}
}

