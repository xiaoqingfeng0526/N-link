package com.nikonlink.app.camera.gallery.studio.finish

import org.junit.Assert.*
import org.junit.Test

class ExportPressureTest {
    private val mb=1048576L
    @Test fun tierCapacityAndExtraHeap() {
        val a=ExportPressure.decide(8*1024*mb,2000*mb,22*mb,3*mb,false,0,false,false)
        val b=ExportPressure.decide(12*1024*mb,2000*mb,22*mb,3*mb,false,0,false,false)
        val c=ExportPressure.decide(16*1024*mb,2000*mb,22*mb,3*mb,false,0,false,false)
        assertEquals(1,a.waitingSlots); assertEquals(2,b.waitingSlots); assertEquals(3,c.waitingSlots)
        assertTrue(c.decodeAhead)
        val d=ExportPressure.decide(16*1024*mb,2000*mb,5*mb,3*mb,false,0,false,false,3)
        assertEquals(0,d.waitingSlots);assertFalse(d.decodeAhead)
    }
    @Test fun liveAndThermalOverrideRequestedBenchmarkSlots() {
        val live=ExportPressure.decide(16*1024*mb,2000*mb,30*mb,3*mb,false,0,true,true,3)
        val hot=ExportPressure.decide(16*1024*mb,2000*mb,30*mb,3*mb,false,3,false,false,3)
        val low=ExportPressure.decide(16*1024*mb,120*mb,30*mb,3*mb,false,0,false,false,3)
        for(t in listOf(live,hot,low)){assertEquals(0,t.waitingSlots);assertFalse(t.decodeAhead)}
        assertTrue(live.paceMs>0);assertTrue(hot.paceMs>0)
    }
    @org.junit.Test fun measuredBandBudgetLimitsGraphReservation() {
        val m=1048576L
        val bytes=ExportPressure.stencilBytes(8288,5520,96,254,true)
        org.junit.Assert.assertTrue(bytes in 79*m..96*m)
        val request=ExportPressure.RenderBudget(146*m,bytes+6*m)
        org.junit.Assert.assertTrue(ExportPressure.fitsGraph(850*m,0,request,false,0))
        org.junit.Assert.assertFalse(ExportPressure.fitsGraph(850*m,request.total,request,false,0))
        org.junit.Assert.assertFalse(ExportPressure.fitsGraph(310*m,0,request,false,0))
        org.junit.Assert.assertFalse(ExportPressure.fitsGraph(850*m,0,request,false,3))
    }
}