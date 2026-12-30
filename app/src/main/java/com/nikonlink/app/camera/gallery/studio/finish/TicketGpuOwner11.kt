package com.nikonlink.app.camera.gallery.studio.finish

import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.FutureTask
import java.util.concurrent.ExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.ReentrantLock

/** One bounded GLES mailbox for this app; never runs I/O, camera or presentation work. */
internal object TicketGpuOwner11 {
    private val admission=ReentrantLock(true)
    private val executor=ThreadPoolExecutor(1,1,0L,TimeUnit.MILLISECONDS,
        ArrayBlockingQueue<Runnable>(1),{ r->Thread(r,"nlink-export-gles").apply{isDaemon=true} })
    internal fun <T> call(checkpoint:()->Unit,interruptible:Boolean=true,drop:(T)->Unit={},
                          action:(()->Unit)->T):T {
        if(interruptible){checkpoint();admission.lockInterruptibly()}else admission.lock()
        try {
            val cancelled=AtomicBoolean()
            var interrupted=false
            val work=FutureTask {
                action{
                    if(cancelled.get())throw InterruptedException("Cancelled owner ticket")
                    checkpoint()
                }
            }
            executor.execute(work)
            try{
                fun awaitStopped():T {
                    while(true){
                        try{return work.get()}
                        catch(e:ExecutionException){throw e.cause?:e}
                        catch(_:InterruptedException){interrupted=true;if(interruptible)cancelled.set(true)}
                    }
                }
                val result=awaitStopped()
                // A completed FutureTask can return before observing the caller's
                // pending interrupt. Check again at the transfer of ownership.
                // Run drop with the flag cleared, then restore it in finally.
                if(interruptible && Thread.interrupted())interrupted=true
                if(interrupted&&interruptible){
                    drop(result)
                    throw InterruptedException("Cancelled export GLES mailbox")
                }
                return result
            }finally{if(interrupted)Thread.currentThread().interrupt()}
        }finally{admission.unlock()}
    }
}
