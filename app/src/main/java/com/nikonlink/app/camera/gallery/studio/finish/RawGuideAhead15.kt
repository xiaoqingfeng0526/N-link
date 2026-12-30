package com.nikonlink.app.camera.gallery.studio.finish

import java.io.Closeable
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * One consumer and at most one extra RAW source band. Only the source read can
 * cross threads. No GL, guide accumulator, model execution or spool writing here.
 * Consecutive reads never race, including a transition back to serial.
 */
internal class RawGuideAhead15<T:Any>(
    private val height:Int, private val rows:Int, private val trace:ExportPerf.Trace,
    private val checkpoint:()->Unit, private val permitted:()->Boolean,
    private val release:(T)->Unit, private val read:(Int,Int)->T
):Closeable {
    private val executor=Executors.newSingleThreadExecutor { Thread(it,"NLinkRawGuide15") }
    private var pending:Future<T>?=null
    private var expected=0
    private var closed=false

    private fun measured(top:Int,end:Int):T =
        ExportPerf.measure(trace,"raw15SourceWork"){read(top,end)}

    fun take(top:Int,end:Int):T {
        check(!closed && top==expected && top<height && end==minOf(height,top+rows))
        checkpoint()
        val task=pending
        val image=if(task==null) measured(top,end) else {
            val start=System.nanoTime()
            try {
                await(task).also { pending=null;trace.count("raw15PrefetchConsumed",1) }
            }finally{trace.time("raw15PrefetchWait",System.nanoTime()-start)}
        }
        expected=end
        try {
            checkpoint()
            if(end<height){
                if(permitted()){
                    pending=executor.submit(Callable {
                        ExportPerf.record(trace){
                            checkpoint()
                            measured(end,minOf(height,end+rows))
                        }
                    })
                    trace.count("raw15PrefetchIssued",1)
                }else trace.count("raw15PrefetchPressureSerial",1)
            }
            return image
        }catch(t:Throwable){release(image);throw t}
    }

    private fun await(task:Future<T>):T {
        while(true){
            checkpoint()
            try{return task.get(15,TimeUnit.MILLISECONDS)}
            catch(_:TimeoutException){}
            catch(e:ExecutionException){throw (e.cause?:e)}
        }
    }

    override fun close(){
        if(closed)return
        closed=true
        // A cancelled Future would hide the returned bitmap. Wait for JNI to
        // finish before reclaiming it and allowing callers to release the P6.
        executor.shutdown()
        var interrupted=false
        try{
            val task=pending?:return
            pending=null
            while(true){
                try{release(task.get());break}
                catch(_:InterruptedException){interrupted=true}
                catch(_:ExecutionException){break} // original failure propagated via await or caller
            }
        }finally{
            while(!executor.isTerminated)try{executor.awaitTermination(50,TimeUnit.MILLISECONDS)}
            catch(_:InterruptedException){interrupted=true}
            if(interrupted)Thread.currentThread().interrupt()
        }
    }

    companion object {
        fun allows(pressure:QueuedMonitorPressure,backlog:Long,low:Boolean,temp:Int,
                   limitCpu:Boolean,freeHeap:Long,available:Long,reserve:Long):Boolean =
            (pressure==QueuedMonitorPressure.PASSIVE||pressure==QueuedMonitorPressure.READY) &&
                backlog==0L && !low && !limitCpu && temp>=0 &&
                temp<android.os.PowerManager.THERMAL_STATUS_MODERATE &&
                reserve in 1L..(32L shl 20) && freeHeap>=reserve+(24L shl 20) &&
                available>=reserve+(384L shl 20)

        // ARGB input + narrowed ARGB result + two RGB arrays + copy/row scratch.
        // Includes the helper stack and a separate 24 MiB heap floor.
        fun cost(width:Int,rows:Int,free:Long):Long? {
            if(width !in 1..12000 || rows !in 8..128)return null
            val bytes=width.toLong()*rows*20L+(2L shl 20)
            return bytes.takeIf { it<=(32L shl 20) && free>=it+(24L shl 20) }
        }
    }
}
