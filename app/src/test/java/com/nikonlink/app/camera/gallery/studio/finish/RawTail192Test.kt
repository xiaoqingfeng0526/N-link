package com.nikonlink.app.camera.gallery.studio.finish

import org.junit.Assert.*
import org.junit.Test

class RawTail192Test {
    @Test fun passiveAndThermallyCoolOnly(){
        val b=RawTail192.BYTES
        val p=JpegPacket76.Pressure((512L shl 20)+b,false,1,0L,QueuedMonitorPressure.PASSIVE,0L,2)
        val heap=(64L shl 20)+b+1
        assertTrue(RawTail192.permits(p,heap))
        assertFalse(RawTail192.permits(p,heap-1))
        for(k in QueuedMonitorPressure.entries)if(k!=QueuedMonitorPressure.PASSIVE)
            assertFalse(RawTail192.permits(p.copy(status=k),heap))
        for(change in listOf(p.copy(low=true),p.copy(held=1L),p.copy(backlog=1L),
            p.copy(slots=1),p.copy(thermal=-1),p.copy(thermal=2),p.copy(available=p.available-1)))
            assertFalse(RawTail192.permits(change,heap))
    }
}
