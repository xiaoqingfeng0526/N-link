package com.nikonlink.app.camera.gallery.studio.finish
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class ModelSealedPublication20Test {
    @Test fun staleAesCannotPublishToMemoOrReadWarmPrevious(){
        val m=AesPredictionMemo12<String,String>();val e=AtomicInteger()
        fun guard(x:Int)=Runnable { check(e.get()==x) }
        assertEquals("a",m.obtain("a",guard(0),{"a"},{}))
        e.incrementAndGet()
        assertTrue(runCatching{m.obtain("a",guard(0),{"bad"},{})}.isFailure)
        assertTrue(runCatching{m.obtain("b",guard(1),{e.incrementAndGet();"bad"},{})}.isFailure)
        assertEquals("fresh",m.obtain("b",guard(2),{"fresh"},{}))
    }
    @Test fun staleSlotAndSameModelReinstallAreRejectedWithoutInvalidatingOtherSlot(){
        val g=MaskEpochGuard12(3);val a=g.lease(0);val b=g.lease(1)
        g.changing(0){
            assertTrue(runCatching{g.lease(0)}.exceptionOrNull() is MaskEpochGuard12.Changed)
            assertEquals(1,b.committing{1})
        };g.changing(0){}
        assertTrue(runCatching{a.committing{error("stale")}}.exceptionOrNull() is MaskEpochGuard12.Changed)
        assertEquals(2,b.committing{2});assertEquals(3,g.lease(0).committing{3})
    }
    @Test fun publishBeforeDeleteRemainsVisible(){
        val g=MaskEpochGuard12(1);val a=g.lease(0)
        val start=CountDownLatch(1);val attempt=CountDownLatch(1);val done=CountDownLatch(1)
        val order=java.util.concurrent.ConcurrentLinkedQueue<String>()
        val t=Thread{
            check(start.await(3,TimeUnit.SECONDS));attempt.countDown()
            g.changing(0){order.add("mutated");done.countDown()}
        }; t.start()
        try{
            a.committing{
                start.countDown();check(attempt.await(3,TimeUnit.SECONDS))
                assertFalse(done.await(75,TimeUnit.MILLISECONDS));order.add("published")
            }
            assertTrue(done.await(3,TimeUnit.SECONDS));t.join(3000)
            assertEquals(listOf("published","mutated"),order.toList())
            assertTrue(runCatching{a.check()}.exceptionOrNull() is MaskEpochGuard12.Changed)
        }finally{t.interrupt();t.join(3000)}
    }
}
