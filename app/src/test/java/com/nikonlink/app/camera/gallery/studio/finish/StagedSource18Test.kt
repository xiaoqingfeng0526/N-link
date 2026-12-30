package com.nikonlink.app.camera.gallery.studio.finish

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class StagedSource18Test {
    @Test fun onlyOneHelperAndBoundedExtraMemory() {
        val live=ExportPressure.Gate(1,false,2)
        val need=7956L*96*20+(2L shl 20)
        val room=need+(24L shl 20)
        fun plan(g:ExportPressure.Gate)=JpegStreaming.sourceCost18(7956,4973,96,room,g)
        assertEquals(need,requireNotNull(plan(live)))
        assertNull(plan(live.copy(decodeAhead=true)))
        assertNull(plan(live.copy(waitingSlots=0)))
        assertNull(plan(live.copy(waitingSlots=2)))
        assertNull(JpegStreaming.sourceCost18(7956,4973,96,room-1,live))
        assertNull(JpegStreaming.sourceCost18(7956,96,96,room,live))
        assertNull(JpegStreaming.sourceCost18(12100,6000,128,Long.MAX_VALUE,live))
    }

    @Test fun nextSourceIsReadyBeforeCurrentColorEndsAndBacklogSwitchesToSerial() {
        val owner=Thread.currentThread()
        val trace=ExportPerf.Trace("F")
        val gate=ExportPressure.Gate(1,false,2)
        val room=80L shl 20
        val reserve=requireNotNull(JpegStreaming.sourceCost18(6000,214,96,room,gate))
        var backlog=0L
        val prefetched=CountDownLatch(1)
        val calls=mutableListOf<Int>()
        val reader=RawGuideAhead15<Int>(214,96,trace,{},{
            RawGuideAhead15.allows(QueuedMonitorPressure.READY,backlog,false,0,false,room,1024L shl 20,reserve)
        },{ fail("unexpected disposal") }) { top,end ->
            assertSame(trace,ExportPerf.current())
            calls.add(top)
            if(top==96){
                assertNotSame(owner,Thread.currentThread())
                prefetched.countDown()
            }else assertSame(owner,Thread.currentThread())
            end
        }
        ExportPerf.record(trace) {
            reader.use {
                assertEquals(96,it.take(0,96))
                assertTrue(prefetched.await(5,TimeUnit.SECONDS))
                backlog=1L
                assertEquals(192,it.take(96,192))
                assertEquals(214,it.take(192,214))
            }
        }
        assertEquals(listOf(0,96,192),calls)
        assertEquals(1L,trace.value("raw15PrefetchConsumed"))
        assertEquals(1L,trace.value("raw15PrefetchPressureSerial"))
    }
}
