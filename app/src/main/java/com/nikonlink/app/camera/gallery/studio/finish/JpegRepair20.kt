package com.nikonlink.app.camera.gallery.studio.finish

import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/** One future, owned and consumed by the render thread. The executor must be
 * distinct from the odd-row executor used inside parallelRepair14. */
internal class JpegRepair20<T:Any> private constructor(
    private val checkpoint:()->Unit,private val release:(T)->Unit,
    private val worker:java.util.concurrent.ExecutorService
):StripRepair54<T> {
    constructor(checkpoint:()->Unit,release:(T)->Unit):this(checkpoint,release,
        Executors.newSingleThreadExecutor { Thread(it,"jpeg-repair20").apply{isDaemon=true} })
    private val owner=Thread.currentThread()
    // A peer only adds a result slot. The same scalar and odd-row helper MUST NOT
    // be entered concurrently. Closing either slot joins both ordered repairs.
    internal fun peer54():JpegRepair20<T> {
        check(Thread.currentThread()===owner && empty && !closed)
        return JpegRepair20(checkpoint,release,worker)
    }
    internal val queued54 get()=future!=null
    private var future:Future<T>?=null
    private var serial:(()->T)?=null
    private var key=-1
    private var rows=0
    private var begin=0L
    private var end=0L
    private var postBegin=0L
    private var postEnd=0L
    private var closed=false
    override var overlapNs=0L
        private set
    override val empty get()=future==null&&serial==null

    override fun offer(top:Int,n:Int,parallel:Boolean,repair:()->T){
        check(Thread.currentThread()===owner&&!closed&&empty&&top>=0&&n>0)
        checkpoint()
        key=top;rows=n;postBegin=0;postEnd=0
        if(!parallel){serial=repair;return}
        future=worker.submit(Callable {
            begin=System.nanoTime()
            try{repair()}finally{end=System.nanoTime()}
        })
    }
    override fun post(block:()->Boolean):Boolean {
        check(Thread.currentThread()===owner&&!closed)
        if(future==null)return block()
        postBegin=System.nanoTime()
        try{return block()}finally{postEnd=System.nanoTime()}
    }
    override fun take(top:Int,n:Int):T? {
        check(Thread.currentThread()===owner&&!closed)
        if(empty)return null
        check(key==top&&rows==n){"out-of-order JPEG repair"}
        overlapNs=0
        checkpoint()
        serial?.let{serial=null;return it()}
        val job=checkNotNull(future)
        while(true){
            try {
                val result=job.get(10,TimeUnit.MILLISECONDS)
                // Future.get publishes the worker timestamps and its completed bitmap.
                overlapNs=(minOf(end,postEnd)-maxOf(begin,postBegin)).coerceAtLeast(0L)
                future=null
                return result
            }catch(_:TimeoutException){checkpoint()}
            catch(e:ExecutionException){future=null;throw (e.cause?:e)}
            catch(e:InterruptedException){owner.interrupt();throw e}
        }
    }
    override fun close(){
        check(Thread.currentThread()===owner)
        if(closed)return
        closed=true
        serial=null
        worker.shutdown()
        var interrupted=false
        try {
            val job=future?:return
            future=null
            // Never cancel a future that could hide an owned bitmap or active JNI lane.
            while(true)try{release(job.get());break}
            catch(_:InterruptedException){interrupted=true}
            catch(_:ExecutionException){break}
        }finally{
            while(!worker.isTerminated)try{worker.awaitTermination(50,TimeUnit.MILLISECONDS)}
                catch(_:InterruptedException){interrupted=true}
            if(interrupted)owner.interrupt()
        }
    }
}


/** A momentary pressure change affects only this strip. A missing GPU candidate
 * disables speculative work for this export. The caller already owns the input. */
internal enum class RepairDisposition20 {
    OVERLAP, SERIAL, STOP;
    companion object {
        inline fun afterEvaluate(hasCandidate:Boolean, permitted:()->Boolean):RepairDisposition20 =
            when {
                !hasCandidate -> STOP
                !permitted() -> SERIAL
                else -> OVERLAP
            }
    }
}

internal interface StripRepair54<T:Any>:AutoCloseable {
    val empty:Boolean
    val overlapNs:Long
    fun take(top:Int,n:Int):T?
    fun offer(top:Int,n:Int,parallel:Boolean,repair:()->T)
    fun post(block:()->Boolean):Boolean
}

/** JPEG scheduler only. A second CPU repair is admitted at a group boundary.
 * Both jobs consume their own source and result arrays and execute in FIFO order
 * on one worker. All spool, GPU and delivery calls remain on the owner.
 */
internal class RepairQueue54<T:Any>(
    ahead:Boolean,checkpoint:()->Unit,private val trace:ExportPerf.Trace,release:(T)->Unit
):StripRepair54<T> {
    companion object {
        fun extraBytes(cells:Long)=if(cells in 1..6_000_000L)12L*cells+(256L shl 10) else 0L
        fun fits(working:Long,extra:Long,heap:Long)=working>=0 && extra in 1..(32L shl 20) &&
            heap>=working && heap-working>=extra+(24L shl 20)
    }
    private val first=JpegRepair20(checkpoint,release)
    private val second=if(ahead)first.peer54()else null
    private var expected=-1
    override val empty get()=first.empty && second?.empty!=false
    override var overlapNs=0L
        private set

    fun prepare(top:Int,n:Int,last:Boolean,h:Int,rows:Int,permitted:()->Boolean,launch:(Int,Int)->Unit){
        check(empty)
        launch(top,n)
        val next=top+n
        if(second==null||!last||next>=h||!first.queued54)return
        if(permitted())launch(next,minOf(rows,h-next))
        if(second.empty)trace.count("repair54Skipped",1)
    }
    override fun offer(top:Int,n:Int,parallel:Boolean,repair:()->T){
        if(empty){
            first.offer(top,n,parallel,repair)
            expected=top+n
        }else{
            check(first.queued54&&top==expected)
            checkNotNull(second).offer(top,n,parallel,repair)
            trace.count("repair54Second",1)
            if(!parallel)trace.count("repair54Serial",1)
        }
    }
    override fun post(block:()->Boolean):Boolean {
        val b=second
        if(b==null||b.empty)return first.post(block)
        return first.post{b.post(block)}
    }
    override fun take(top:Int,n:Int):T? {
        if(empty)return null
        if(!first.empty){
            val result=first.take(top,n)
            overlapNs=first.overlapNs
            return result
        }
        val b=checkNotNull(second)
        val start=System.nanoTime()
        val result=b.take(top,n)
        overlapNs=b.overlapNs
        trace.count("repair54WaitNs",System.nanoTime()-start)
        trace.count("repair54OverlapNs",overlapNs)
        trace.count("repair54Taken",1)
        return result
    }
    override fun close(){try{first.close()}finally{second?.close()}}
}
