package com.nikonlink.app.camera.gallery.studio.finish

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class AesOpen127Test {
    private val direct: (()->Unit)->Unit = { it() }

    @Test fun simultaneousArrivalsOnlyRequestOneOpen() {
        val gate=AesOpen127()
        val n=AtomicInteger()
        val admitted=AtomicInteger()
        val start=CountDownLatch(1)
        val actors=List(12) { Thread {
            start.await()
            gate.submit({false},{admitted.incrementAndGet();true},direct){n.incrementAndGet()}
        }}
        actors.forEach{it.start()}
        start.countDown()
        actors.forEach{it.join(3000);assertFalse(it.isAlive)}
        assertEquals(1,n.get())
        assertEquals(2,admitted.get())
        assertTrue(gate.receipt().startsWith("state=done "))
    }

    @Test fun foregroundClaimAndChangingPressure() {
        for(ready in listOf(true,false)){
            val gate=AesOpen127()
            var loaded=false
            var allow=true
            var pending:(()->Unit)?=null
            gate.submit({loaded},{allow},{pending=it}){error("stale prefetch")}
            assertTrue(gate.receipt().startsWith("state=queued "))
            loaded=ready
            allow=false
            requireNotNull(pending)()
            assertTrue(gate.receipt().startsWith(if(ready)"state=claimed " else "state=late "))
        }
    }

    @Test fun noWorkerIfAlreadyLoadedOrHot() {
        for(ready in listOf(true,false)){
            val gate=AesOpen127()
            gate.submit({ready},{false},{fail()}){fail()}
            assertTrue(gate.receipt().startsWith(if(ready)"state=already " else "state=pressure "))
        }
    }

    @Test fun loadFailuresLeaveNormalOpenPossible() {
        for(e in listOf(java.io.IOException(), IllegalStateException(), UnsatisfiedLinkError())){
            val gate=AesOpen127()
            gate.submit({false},{true},direct){throw e}
            assertTrue(gate.receipt().startsWith(if(e is LinkageError)"state=link " else "state=failed "))
            assertTrue(gate.receipt().endsWith("origin=none"))
            gate.opened(false,1,2,3,4,5,6)
            assertTrue(gate.receipt().contains("origin=demand locked=1 read=2 verified=3 ort=4 created=5 ready=6"))
        }
    }

    @Test fun schedulingRejectedAndCancellationPropagates() {
        val gate=AesOpen127()
        gate.submit({false},{true},{throw java.util.concurrent.RejectedExecutionException()}){fail()}
        assertTrue(gate.receipt().startsWith("state=rejected "))
        try {
            AesOpen127().submit({false},{true},direct){throw CancellationException()}
            fail()
        }catch(_:CancellationException){}
    }

    @Test fun speculativeOomHasNoRetryAndNoFakeHandle(){
        for(step in 0..2){
            val gate=AesOpen127()
            gate.submit({false},{if(step==0) throw OutOfMemoryError() else true},
                {if(step==1)throw OutOfMemoryError() else it()}){throw OutOfMemoryError()}
            gate.submit({false},{true},direct){fail()}
            assertTrue(gate.receipt().startsWith("state=oom "))
            assertTrue(gate.receipt().endsWith("origin=none"))
        }
    }

    @Test fun submitDoesNotAwaitModelOrCaptureTicket() {
        val gate=AesOpen127()
        val started=CountDownLatch(1)
        val release=CountDownLatch(1)
        lateinit var runner:Thread
        gate.submit({false},{true},{work->runner=Thread{work()};runner.start()}){
            started.countDown()
            check(release.await(3,TimeUnit.SECONDS))
            gate.opened(true,1,2,3,4,5,6)
        }
        try {
            assertTrue(started.await(3,TimeUnit.SECONDS))
            assertTrue(gate.receipt().startsWith("state=running "))
        }finally { release.countDown();runner.join(3000) }
        assertFalse(runner.isAlive)
        assertTrue(gate.receipt().contains("origin=intake "))
    }
}
