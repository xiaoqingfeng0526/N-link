package com.nikonlink.app.camera.gallery.studio.finish

import java.nio.ByteBuffer
import java.util.concurrent.*
import java.util.concurrent.atomic.AtomicBoolean

/** Diagnostic only. Guard15's exact arithmetic with a disjoint modulo-four partition. */
internal object CodedGuard65 {
    private val available by lazy {
        try { System.loadLibrary("nlinkguard65"); true }
        catch (_: UnsatisfiedLinkError) { false }
    }
    external fun repair(dst:IntArray,src:IntArray,width:Int,height:Int,top:Int,rows:Int,parity:Int,
                        gw:Int,gh:Int,ga:DoubleArray,gb:DoubleArray,params:DoubleArray,encoding:ByteBuffer):Long

    private val busy=AtomicBoolean(false)
    // Process-wide limit of two extra threads, never a second expanded repair in flight.
    private val extras by lazy {
        ThreadPoolExecutor(2,2,3L,TimeUnit.SECONDS,ArrayBlockingQueue<Runnable>(2),
            ThreadFactory { Thread(it,"jpeg-rounding65").apply{ isDaemon=true } }).apply{allowCoreThreadTimeOut(true)}
    }
    internal fun dense(p:IntArray,n:Int):Boolean {
        if(n<16 || p.size<65536 || p.size>6000000)return false
        var zeros=0
        val target=((p.size+196)/197+23)/24
        for(i in p.indices step 197)if(p[i]==0 && ++zeros>=target)return true
        return false
    }
    internal fun tryFour(trace:ExportPerf.Trace,p:IntArray,n:Int,base:ExecutorService,work:(Int)->Long):Long? {
        if(trace.value("guard15")!=1L||trace.value("guard23")==1L||
            !CodedGuard15.available||!available||Runtime.getRuntime().availableProcessors()<6){
            trace.count("cpu66Unavailable",1);return null
        }
        if(!dense(p,n)){trace.count("cpu66Light",1);return null}
        val gate=ExportPressure.readyAesDecision()
        if(gate.backlog!=0L || (gate.pressure!=QueuedMonitorPressure.READY && gate.pressure!=QueuedMonitorPressure.PASSIVE) ||
            ExportPressure.publicationSlots(2)<2 || RenderMemory.remainingHeap()<(32L shl 20) ||
            !busy.compareAndSet(false,true)){
            trace.count("cpu66Pressure",1);return null
        }
        try {
            trace.count("cpu66Bands",1)
            val result=joinFour(base,extras,work)
            trace.count("cpu66Pixels",result ushr 32)
            return result
        }finally{busy.set(false)}
    }

    /** Allocate all task holders up front; never abandon in-flight array writes. */
    internal fun joinFour(base:Executor,extra:Executor,work:(Int)->Long):Long {
        val tasks=Array(3){i->FutureTask(Callable { work(i+1) })}
        var started=0
        var interrupted=false
        var failure:Throwable?=null
        var result=0L
        try{
            for(i in tasks.indices){
                (if(i==0)base else extra).execute(tasks[i])
                started++
            }
            result=work(0)
        }catch(t:Throwable){failure=t}
        finally{
            for(i in 0 until started){
                while(true){
                    try{result+=tasks[i].get();break}
                    catch(_:InterruptedException){interrupted=true}
                    catch(t:Throwable){if(failure==null)failure=t;break}
                }
            }
            if(interrupted)Thread.currentThread().interrupt()
        }
        failure?.let{throw it}
        if(Thread.currentThread().isInterrupted)throw InterruptedException()
        return result
    }
}
