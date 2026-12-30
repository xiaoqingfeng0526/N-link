package com.nikonlink.app.camera.gallery.studio.finish

import org.junit.Assert.*
import org.junit.Test

class RawClock124Test {
    @Test fun overlapAndRetry(){
        val trace=ExportPerf.Trace("F")
        val clock=RawClock124()
        trace.clock124=clock
        trace.timed124("raw12DraftReadWall",4,14)
        trace.timed124("raw12AheadDecodeAndSpool",8,24)
        trace.timed124("raw12DraftReadWall",25,27)
        trace.timed124("untracked",10,200)
        trace.timed124("rawGlobalGuide",28,86)
        trace.timed124("aesQuantGuardCpu",35,55)
        assertEquals("lost=0 intervals=draft:4:14,ahead:8:24,draft:25:27,guide:28:86",clock.report())
        assertTrue(trace.summary124().contains("raw12DraftReadWall=12 "))
        assertTrue(trace.summary124().contains("aesQuantGuardCpu=20 "))
        assertTrue(trace.summary124().contains("aesGpuFence=-1 "))
        assertTrue(trace.summary124().contains("rawGlobalGuide=58 "))
    }
    @Test fun boundedAcrossWorkers(){
        val clock=RawClock124()
        val workers=List(3){Thread{repeat(9){clock.add("portrait12AesSeedPrepareWall",1,9)}}}
        workers.forEach{it.start()}
        workers.forEach{it.join()}
        clock.add("rawGlobalGuide",5,1)
        assertTrue(clock.report().startsWith("lost=12 "))
        assertEquals(16,clock.report().split(",").size)
        assertTrue(clock.report().length<1500)
    }
    @Test fun stableLogLength(){
        val trace=ExportPerf.Trace("F")
        assertNull(trace.clock124)
        RawClock124.metrics.forEach{trace.time(it,Long.MAX_VALUE)}
        assertTrue(trace.summary124().length<2500)
    }
}
