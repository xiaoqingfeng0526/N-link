package com.nikonlink.app.camera.gallery.studio.finish

import org.junit.Assert.*
import org.junit.Test
import java.io.IOException
import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class RawGuideAhead15Test {
    @Test fun oneReadAtATimeOrderedAcrossPressureChangesAndTail(){
        val trace=ExportPerf.Trace("F")
        val owner=Thread.currentThread()
        val active=AtomicInteger()
        val order=mutableListOf<Int>()
        val prefetched=CountDownLatch(1)
        var permit=true
        val reader=RawGuideAhead15(29,8,trace,{}, {permit}, { _:Int -> fail("reclaimed consumed row") }){top,end->
            assertEquals(1,active.incrementAndGet())
            assertSame(trace,ExportPerf.current())
            if(top==8){assertNotSame(owner,Thread.currentThread());prefetched.countDown()}
            if(top==16)assertSame(owner,Thread.currentThread())
            order.add(top)
            active.decrementAndGet()
            end
        }
        ExportPerf.record(trace){
            reader.use {
                assertEquals(8,it.take(0,8))
                assertTrue(prefetched.await(5,TimeUnit.SECONDS))
                permit=false
                assertEquals(16,it.take(8,16))
                permit=true
                assertEquals(24,it.take(16,24))
                assertEquals(29,it.take(24,29))
            }
        }
        assertEquals(listOf(0,8,16,24),order)
        assertEquals(2L,trace.value("raw15PrefetchIssued"))
        assertEquals(2L,trace.value("raw15PrefetchConsumed"))
        assertEquals(1L,trace.value("raw15PrefetchPressureSerial"))
    }

    @Test fun cancellationJoinsBeforeReleaseEvenWithPendingRead(){
        val started=CountDownLatch(1)
        val unblock=CountDownLatch(1)
        val stopped=AtomicBoolean()
        val cancel=AtomicBoolean()
        val released=mutableListOf<Int>()
        val r=RawGuideAhead15(16,8,ExportPerf.Trace("F"),
            { if(cancel.get())throw CancellationException() },{ true },{ v:Int->
                assertTrue(stopped.get());released.add(v)
            }){top,_->
                if(top==8){started.countDown();assertTrue(unblock.await(5,TimeUnit.SECONDS));stopped.set(true)}
                top
            }
        try{
            assertEquals(0,r.take(0,8))
            assertTrue(started.await(5,TimeUnit.SECONDS))
            cancel.set(true)
            assertTrue(runCatching { r.take(8,16) }.exceptionOrNull() is CancellationException)
        }finally{unblock.countDown();r.close();r.close()}
        assertTrue(stopped.get())
        assertEquals(listOf(8),released)
    }

    @Test fun workerFailureCannotSilentlySubstituteAnEarlierBand(){
        val issue=IOException("read failed")
        RawGuideAhead15(16,8,ExportPerf.Trace("F"),{}, {true},{ _:Int->fail() }){top,_->
            if(top>0)throw issue
            42
        }.use {
            assertEquals(42,it.take(0,8))
            assertSame(issue,runCatching { it.take(8,16) }.exceptionOrNull())
        }
    }

    @Test fun memoryIncludesSeparateFloorAndBoundedExtraBand(){
        val cost=8280L*96*20+(2L shl 20)
        val needed=cost+(24L shl 20)
        assertEquals(cost,requireNotNull(RawGuideAhead15.cost(8280,96,needed)))
        assertNull(RawGuideAhead15.cost(8280,96,needed-1))
        assertNull(RawGuideAhead15.cost(Int.MAX_VALUE,96,Long.MAX_VALUE))
        assertNull(RawGuideAhead15.cost(8280,0,Long.MAX_VALUE))
    }

    @Test fun readyRequiresNoQueueNoThermalPressureAndBothReserves(){
        val mib=1L shl 20
        fun accepts(pressure:QueuedMonitorPressure=QueuedMonitorPressure.READY,
                    backlog:Long=0,low:Boolean=false,temp:Int=1,limit:Boolean=false,
                    free:Long=44*mib,available:Long=404*mib)=
            RawGuideAhead15.allows(pressure,backlog,low,temp,limit,free,available,20*mib)
        assertTrue(accepts())
        assertTrue(accepts(QueuedMonitorPressure.PASSIVE))
        assertFalse(accepts(QueuedMonitorPressure.LATE))
        assertFalse(accepts(QueuedMonitorPressure.TEMP_OR_MEMORY_DENIED))
        assertFalse(accepts(backlog=1))
        assertFalse(accepts(backlog=-1))
        assertFalse(accepts(temp=2))
        assertFalse(accepts(low=true))
        assertFalse(accepts(limit=true))
        assertFalse(accepts(free=44*mib-1))
        assertFalse(accepts(available=404*mib-1))
    }
}
