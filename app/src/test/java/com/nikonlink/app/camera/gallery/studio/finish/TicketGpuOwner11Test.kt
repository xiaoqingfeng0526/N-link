package com.nikonlink.app.camera.gallery.studio.finish

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.*
import org.junit.Test

class TicketGpuOwner11Test {
    @Test fun serialWorkSharesAnActualDedicatedOwnerAndPropagatesException() {
        val one=TicketGpuOwner11.call({}){ Thread.currentThread() }
        val two=TicketGpuOwner11.call({}){ Thread.currentThread() }
        assertSame(one,two);assertNotSame(Thread.currentThread(),one)
        assertEquals("nlink-export-gles",one.name)
        val err=IllegalStateException("test owner exception")
        assertSame(err,runCatching { TicketGpuOwner11.call<Unit>({}){throw err} }.exceptionOrNull())
    }

    @Test fun interruptAtSuccessfulCompletionDiscardsExactlyOnceAndPreservesSignal() {
        val caller=Thread.currentThread()
        val value=Any()
        val discarded=mutableListOf<Any>()
        assertFalse(caller.isInterrupted)
        try {
            val error=runCatching {
                TicketGpuOwner11.call({},drop={ item:Any ->
                    assertSame(caller,Thread.currentThread())
                    assertFalse(caller.isInterrupted)
                    discarded.add(item)
                }) {
                    // A native operation can finish without polling again.
                    caller.interrupt()
                    value
                }
            }.exceptionOrNull()
            assertTrue(error is InterruptedException)
            assertTrue(caller.isInterrupted)
            assertSame(value,discarded.single())
        }finally{Thread.interrupted()}
        assertSame(value,TicketGpuOwner11.call({}){value})
    }

    @Test fun nonInterruptibleOwnerCleanupPreservesCallerInterrupt() {
        val caller=Thread.currentThread()
        assertFalse(caller.isInterrupted)
        try {
            caller.interrupt()
            assertEquals(7,TicketGpuOwner11.call({},interruptible=false,drop={ _:Int->fail() }){7})
            assertTrue(caller.isInterrupted)
        }finally{Thread.interrupted()}
    }

    @Test fun cancellationWaitsForTheActualOwnerAndDoesNotReturnBorrowedWorkEarly() {
        val running=CountDownLatch(1);val allowExit=CountDownLatch(1)
        val finished=AtomicBoolean();val reported=AtomicBoolean();val error=AtomicReference<Throwable>()
        val caller=Thread {
            try {
                TicketGpuOwner11.call<Unit>({}){ alive->
                    running.countDown()
                    try{ assertTrue(allowExit.await(5,TimeUnit.SECONDS));alive() }
                    finally{finished.set(true)}
                }
            }catch(t:Throwable){error.set(t)}
            finally { reported.set(true) }
        }.apply{start()}
        try{
            assertTrue(running.await(5,TimeUnit.SECONDS))
            caller.interrupt()
            // The worker is explicitly blocked by the barrier, not by nondeterministic timing.
            assertFalse(reported.get());assertFalse(finished.get())
        }finally{
            allowExit.countDown();caller.join(5000)
        }
        assertTrue(finished.get()&&reported.get())
        assertTrue(error.get() is InterruptedException)
    }
}
