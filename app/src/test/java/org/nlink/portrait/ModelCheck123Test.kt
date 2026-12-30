package org.nlink.portrait

import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.*
import org.junit.Test

class ModelCheck123Test {
    private fun job(n:Long, work:()->Unit)=ModelCheck123.Work(n){work()}
    @Test fun allChecksRunAndBodyProofStaysWithOwner() {
        for(mode in 1..2){
            val owner=Thread.currentThread()
            val calls=AtomicInteger()
            ModelCheck123.begin(mode).use { s ->
                val work=(0..6).map{idx ->job(100L+idx){
                    if(idx==0)assertSame(owner,Thread.currentThread())
                    assertSame(s,ModelCheck123.active())
                    calls.incrementAndGet()
                    s.record(File("sample.onnx"),10,3)
                }}
                s.verify(work)
                assertEquals(7,calls.get())
                assertTrue(s.stats().contains("probeFiles=7 probeBytes=70"))
                assertTrue(s.stats().contains("parallel="+(mode-1)))
                assertThrows(IllegalStateException::class.java){ ModelCheck123.begin(mode) }
            }
            assertNull(ModelCheck123.active())
        }
    }
    @Test fun joinsAndPropagatesBothBranchesInOriginalOrder(){
        val done=AtomicInteger()
        ModelCheck123.begin(2).use{s ->
            val ex=assertThrows(java.io.IOException::class.java){
                s.verify(listOf(job(1){throw java.io.IOException("first")},
                    job(2){done.incrementAndGet();throw IllegalArgumentException("second")}))
            }
            assertEquals("first",ex.message)
            assertEquals(1,done.get())
            assertThrows(IllegalArgumentException::class.java){
                s.verify(listOf(job(1){},job(2){throw IllegalArgumentException("worker")}))
            }
        }
        assertNull(ModelCheck123.active())
    }
    @Test fun interruptsDoNotAbandonReaderOrClearInterrupt() {
        val done=AtomicInteger()
        try{
            ModelCheck123.begin(2).use{s ->
                s.verify(listOf(job(1){Thread.currentThread().interrupt()},job(2){Thread.sleep(10);done.incrementAndGet()}))
                assertTrue(Thread.currentThread().isInterrupted)
                assertEquals(1,done.get())
            }
        }finally{Thread.interrupted()}
    }
    @Test fun concurrentOwnerUsesSerialAndDoesNotInheritOtherEvidence(){
        ModelCheck123.begin(2).use{ s ->
            val caller=Thread.currentThread()
            val ready=CountDownLatch(1)
            val release=CountDownLatch(1)
            s.verify(listOf(job(1){
                assertTrue(ready.await(3,TimeUnit.SECONDS))
                try{
                    val b=Thread{
                        assertNull(ModelCheck123.active())
                        ModelCheck123.begin(2).use { second->
                            second.verify(listOf(job(1){},job(2){}))
                            check(second.stats().contains("parallel=0"))
                        }
                    }
                    val failure=java.util.concurrent.atomic.AtomicReference<Throwable>()
                    b.setUncaughtExceptionHandler{_,e->failure.set(e)}
                    b.start();b.join()
                    assertNull(failure.get())
                    assertSame(caller,Thread.currentThread())
                }finally{release.countDown()}
            },job(2){
                ready.countDown()
                assertTrue(release.await(5,TimeUnit.SECONDS))
            }))
        }
    }
    @Test fun canceledOrIncompleteWorkerIsNotAccepted(){
        ModelCheck123.begin(2).use{s->
            assertThrows(AssertionError::class.java){
                s.verify(listOf(job(1){},job(2){throw AssertionError("guard")}))
            }
            val count=AtomicInteger()
            s.verify(listOf(job(1){count.incrementAndGet()},job(2){count.incrementAndGet()}))
            assertEquals(2,count.get())
        }
    }
}
