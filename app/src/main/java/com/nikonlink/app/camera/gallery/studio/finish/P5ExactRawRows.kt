package com.nikonlink.app.camera.gallery.studio.finish

import android.graphics.Bitmap
import java.util.concurrent.*
import java.util.concurrent.atomic.AtomicBoolean

/** Opt-in exact preview only: one shared immutable guide, disjoint packed rows, one bitmap commit. */
internal object P5ExactRawRows {
    private val inPreview=ThreadLocal<Boolean>()
    private val lease=AtomicBoolean()
    private val pool=ThreadPoolExecutor(2,2,10,TimeUnit.SECONDS,ArrayBlockingQueue(2),{run->
        Thread(run,"nlink-p5-exact-pixels").apply{isDaemon=true;priority=Thread.NORM_PRIORITY-1}
    }).apply{allowCoreThreadTimeOut(true)}

    fun <T> within(enabled:Boolean,block:()->T):T{
        if(!enabled)return block()
        val old=inPreview.get()
        inPreview.set(true)
        return try{block()}finally{if(old==null)inPreview.remove()else inPreview.set(old)}
    }

    fun apply(src:Bitmap,reuse:Boolean,top:Int,fn:(Int,Int,Int)->Int):Bitmap?{
        if(inPreview.get()!=true||src.config!=Bitmap.Config.ARGB_8888)return null
        val w=src.width;val h=src.height;val n=w.toLong()*h
        val lanes=(Runtime.getRuntime().availableProcessors()-1).coerceIn(1,3)
        if(lanes<2||n !in 240_000L..2_500_000L||RenderMemory.remainingHeap()<n*8+32L*1024*1024||
            ExportPressure.queuedMonitorPressure()!=QueuedMonitorPressure.PASSIVE||!lease.compareAndSet(false,true))return null
        val cancelled=AtomicBoolean()
        val work=ArrayList<Future<*>>(lanes-1)
        try {
            val data=IntArray(n.toInt())
            src.getPixels(data,0,w,0,0,w,h)
            fun rows(start:Int,end:Int){
                for(y in start until end){
                    if(cancelled.get()||Thread.currentThread().isInterrupted)throw InterruptedException()
                    var i=y*w
                    for(x in 0 until w){data[i]=fn(data[i],x,top+y);i++}
                }
            }
            for(i in 1 until lanes){work.add(pool.submit{rows((h*i)/lanes,(h*(i+1))/lanes)})}
            rows(0,h/lanes)
            for(x in work)x.get()
            if(Thread.currentThread().isInterrupted)throw InterruptedException()
            val own=!(reuse&&src.isMutable)
            val result=if(own)Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888)else src
            try{result.setPixels(data,0,w,0,0,w,h);return result}
            catch(t:Throwable){if(own)result.recycle();throw t}
            finally{if(reuse&&own)src.recycle()}
        }catch(e:ExecutionException){
            throw (e.cause?:e)
        }finally{
            cancelled.set(true)
            work.forEach{if(!it.isDone)it.cancel(true)}
            pool.purge()
            lease.set(false)
        }
    }
}
