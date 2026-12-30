package com.nikonlink.app.camera.gallery.studio.finish

import org.junit.Assert.*
import org.junit.Test

class BodyPressure125Test {
    private val mib=1048576L
    private val ready=JpegPacket76.Pressure(1536*mib,false,1,512*mib,QueuedMonitorPressure.READY,0,2)
    @Test fun minAvailableBudgetAfterRawReservation(){
        assertTrue(PortraitHost.fits125(128*mib,ready,true))
        assertTrue(PortraitHost.fits125(128*mib,ready.copy(status=QueuedMonitorPressure.PASSIVE),true))
        assertFalse(PortraitHost.fits125(128*mib-1,ready,true))
        assertFalse(PortraitHost.fits125(128*mib,ready.copy(held=512*mib+1),true))
        assertFalse(PortraitHost.fits125(128*mib,ready.copy(held=-1),true))
        assertFalse(PortraitHost.fits125(128*mib,ready.copy(available=Long.MIN_VALUE),true))
    }
    @Test fun neverRunAheadOfLatePreviewOrResourceDenial(){
        for(p in listOf(ready.copy(low=true),ready.copy(thermal=2),ready.copy(thermal=-1),
            ready.copy(backlog=1),ready.copy(backlog=-1),ready.copy(slots=1),
            ready.copy(status=QueuedMonitorPressure.LATE),ready.copy(status=QueuedMonitorPressure.TEMP_OR_MEMORY_DENIED))){
            assertFalse(PortraitHost.fits125(256*mib,p,true))
        }
        assertFalse(PortraitHost.fits125(256*mib,ready,false))
    }
}
