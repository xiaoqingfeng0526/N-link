package com.nikonlink.app.camera.gallery.studio.finish

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CancellationException

class RawAes147Test {
    @Test fun onlyLiveOrIdleWithinEnvelope() {
        val n=8280L*24
        val cap=(32L shl 20)+24L*n
        for(flag in QueuedMonitorPressure.entries){
            val expected=if(flag==QueuedMonitorPressure.READY||flag==QueuedMonitorPressure.PASSIVE)null
                else if(flag==QueuedMonitorPressure.LATE)"Late" else "Pressure"
            assertEquals(expected,RawAes147.denial(n,cap,flag,true))
        }
        assertEquals("Geometry",RawAes147.denial(n,cap,QueuedMonitorPressure.PASSIVE,false))
        assertEquals("Heap",RawAes147.denial(n,cap-1,QueuedMonitorPressure.PASSIVE,true))
        assertEquals("Geometry",RawAes147.denial(1_500_001L,Long.MAX_VALUE,QueuedMonitorPressure.PASSIVE,true))
        assertEquals("Geometry",RawAes147.denial(0L,cap,QueuedMonitorPressure.PASSIVE,true))
    }
    @Test fun controlDoesNotTouchRenderer(){
        for(k in 0..1){
            val t=RawAes147(k)
            assertNull(t.band<Int>(36,{error("pressure")}){error("render")})
            assertEquals(36,t.cpu)
        }
    }
    @Test fun completedPrefixIsNotRetried(){
        for(reason in listOf("Late","Pressure","Heap","Declined")){
            val t=RawAes147(2)
            var draws=0
            for(i in 0..4){
                val n=if(i<4)96L else 3L
                val out=t.band(n,{if(i==2 && reason!="Declined")reason else null}){
                    draws++
                    when(i){
                        0,1 -> {t.probe(0);t.completed(7);i}
                        2 -> null
                        else -> error("retried")
                    }
                }
                if(i<2)assertEquals(i,out) else assertNull(out)
            }
            assertEquals(if(reason=="Declined")3 else 2,draws)
            assertEquals(178,t.gpu);assertEquals(14,t.guards)
            assertEquals(195,t.cpu);assertEquals(2,t.bands)
            assertEquals(reason,t.why)
        }
    }
    @Test fun failedSelfTestCannotPublish(){
        val t=RawAes147(2)
        assertNull(t.band<Int>(25,{null}){t.probe(1);null})
        assertEquals("Parity",t.why)
        assertNull(t.band<Int>(25,{error("retired")}){error("no second attempt")})
        assertEquals(50,t.cpu)
    }
    @Test fun cancellationsAreNotDeclines(){
        val t=RawAes147(2)
        assertThrows(CancellationException::class.java){ t.band<Int>(35,{null}){throw CancellationException()} }
        assertThrows(InterruptedException::class.java){ t.band<Int>(35,{throw InterruptedException()}){null} }
        assertEquals(0,t.cpu);assertEquals(0,t.gpu)
    }
    @Test fun rejectInconsistentAccounting(){
        for(n in listOf(-1L,41L)){
            val t=RawAes147(2)
            assertThrows(IllegalStateException::class.java){t.band(40,{null}){t.probe(0);t.completed(n);7}}
            assertEquals(0,t.bands)
        }
    }
}
