package com.nikonlink.portrait.pixelmaster
import com.nikonlink.app.camera.gallery.studio.finish.*
import org.junit.Test
import org.junit.Assert.*
import java.io.Closeable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class CpuPair201Test {
    private val p=JpegPacket76.Pressure(3500L shl 20,false,0,0L,QueuedMonitorPressure.PASSIVE,0L,2)
    private val heap=250L shl 20
    private var leases=0
    private fun ticket()=Closeable{leases++}
    @Test fun normalBudgetAndRejection(){
        assertTrue(CpuPair201.permits(p,heap,true,false))
        assertTrue(CpuPair201.permits(p.copy(held=CpuPair201.CLAIM),heap,true,true))
        for (bad in listOf(p.copy(slots=1),p.copy(held=1),p.copy(available=2100L shl 20),
            p.copy(low=true),p.copy(backlog=1),p.copy(thermal=2),p.copy(thermal=-1),
            p.copy(status=QueuedMonitorPressure.READY),p.copy(status=QueuedMonitorPressure.LATE)))
            assertFalse(CpuPair201.permits(bad,heap,true,false))
        assertFalse(CpuPair201.permits(p,191L shl 20,true,false))
        assertFalse(CpuPair201.permits(p,heap,false,false))
        assertNull(CpuPair201.launch<Closeable>(ticket(),{false}){error("not admitted")})
        assertNull(CpuPair201.launch<Closeable>(ticket(),{error("pressure")}){error("not admitted")})
        assertEquals(2,leases)
    }
    @Test fun successAndRepeatedClaim(){
        var disposed=0
        val field=Closeable{disposed++}
        val it=CpuPair201.launch(ticket(),{true}){field}!!
        assertSame(field,it.take{})
        assertThrows(IllegalStateException::class.java){it.take{}}
        it.close();it.close()
        assertEquals(1,leases)
        assertEquals(0,disposed)
        field.close();assertEquals(1,disposed)
    }
    @Test fun cancellationReleasesUnclaimedResult(){
        val count=AtomicInteger()
        val start=CountDownLatch(1)
        val it=CpuPair201.launch(ticket(),{true}){
            start.countDown()
            Closeable{count.incrementAndGet()}
        }!!
        assertTrue(start.await(3,TimeUnit.SECONDS))
        it.close()
        assertEquals(1,count.get())
        assertEquals(1,leases)
    }
    @Test fun losePressureThenResumeWhenOwnerJoins(){
        val calls=AtomicInteger()
        val runs=AtomicInteger()
        val cold=CountDownLatch(1)
        val it=CpuPair201.launch(ticket(),{
            if(calls.incrementAndGet()==1)true else {cold.countDown();false}
        }){runs.incrementAndGet();Closeable{}}!!
        try{
            assertTrue(cold.await(3,TimeUnit.SECONDS))
            assertEquals(0,runs.get())
            it.take{}.close()
            assertTrue(it.parked)
            assertEquals(1,runs.get())
        }finally{it.close()}
        assertEquals(1,leases)
    }
    @Test fun cancelJoinAndFailureNeverRestart(){
        val runs=AtomicInteger()
        val entered=CountDownLatch(1)
        val a=CpuPair201.launch<Closeable>(ticket(),{true}){ stop->
            runs.incrementAndGet();entered.countDown()
            while(!stop())Thread.sleep(1)
            throw InterruptedException()
        }!!
        assertTrue(entered.await(3,TimeUnit.SECONDS))
        assertThrows(InterruptedException::class.java){a.take{throw InterruptedException()}}
        a.close()
        val b=CpuPair201.launch<Closeable>(ticket(),{true}){runs.incrementAndGet();error("loss")}!!
        assertThrows(IllegalStateException::class.java){b.take{}}
        b.close()
        assertEquals(2,runs.get())
        assertEquals(2,leases)
        assertFalse(Thread.getAllStackTraces().keys.any{it.name=="nlink-body201"&&it.isAlive})
    }
    @Test fun blockedAdmissionCancelAndCrossWorkerClaim(){
        val cold=CountDownLatch(1)
        val calls=AtomicInteger()
        val result=AtomicInteger()
        val pair=CpuPair201.launch<Closeable>(ticket(),{
            if(calls.incrementAndGet()==1)true else {cold.countDown();false}
        }){error("must remain parked")}!!
        try {
            assertTrue(cold.await(3,TimeUnit.SECONDS))
            val other=Thread {
                if(runCatching{pair.take{}}.exceptionOrNull() is IllegalStateException)result.incrementAndGet()
                if(runCatching{pair.close()}.exceptionOrNull() is IllegalStateException)result.incrementAndGet()
            }
            other.start();other.join(3000)
            assertEquals(2,result.get())
            assertEquals(0,leases)
        }finally{pair.close()}
        assertEquals(1,leases)
        assertFalse(Thread.getAllStackTraces().keys.any{it.name=="nlink-body201"&&it.isAlive})
    }
    @Test fun pressureWhileBusyYieldsWithoutRestart(){
        val ran=AtomicInteger()
        val yieldNow=CountDownLatch(1)
        val starts=CountDownLatch(1)
        val gate=java.util.concurrent.atomic.AtomicBoolean(true)
        val step=CpuPair201.launch(ticket(),{
            if(gate.get())true else {yieldNow.countDown();false}
        }){ stop->
            ran.incrementAndGet()
            starts.countDown()
            while(gate.get() && !stop())Thread.sleep(1)
            Thread.sleep(40)
            if(stop())throw InterruptedException()
            Closeable{}
        }!!
        try{
            assertTrue(starts.await(3,TimeUnit.SECONDS))
            gate.set(false)
            assertTrue(yieldNow.await(3,TimeUnit.SECONDS))
            step.take{}.close()
            assertTrue(step.parked)
        }finally{gate.set(false);step.close()}
        assertEquals(1,ran.get())
        assertEquals(1,leases)
    }
}
