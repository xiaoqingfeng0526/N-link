package com.nikonlink.app.camera.gallery.studio.finish

import java.io.File
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PackedMeter242Test {
    @get:Rule val dir=TemporaryFolder()
    private fun output()=File(dir.root,"finish-raw-graph-123.jpg")
    private fun enable(){dir.newFile("raw-packed242")}

    @Test fun markerIsExplicitAndPerAttempt(){
        val pool=Packed239.open(true,0,false)
        assertNull(PackedMeter242.open(output(),true,pool,0,false))
        enable()
        assertNull(PackedMeter242.open(File(dir.root,"other.jpg"),true,pool,0,false))
        val once=requireNotNull(PackedMeter242.open(output(),true,pool,0,false))
        once.selected(IntArray(5),null)
        val retry=requireNotNull(PackedMeter242.open(output(),true,Packed239.open(true,0,false),0,false))
        assertEquals("PACKED242 packed=1 allowed=1 slots=0 png=0 freshBands=0 freshBytes=0 reusedBands=0 reusedBytes=0 sentBands=0 sentBytes=0",retry.summary())
        assertTrue(once.summary().contains("freshBands=1 freshBytes=20"))
    }

    @Test fun z6iiSameLengthAndShortTail(){
        enable()
        val pool=requireNotNull(Packed239.open(true,0,false))
        val m=requireNotNull(PackedMeter242.open(output(),true,pool,0,false))
        for(y in 0 until 4040 step 96){
            val cells=6064*minOf(96,4040-y)
            val previous=pool.take()
            val actual=previous?.takeIf{it.size==cells}?:IntArray(cells)
            m.selected(actual,previous)
            pool.written(actual)
            m.sent(actual)
        }
        assertEquals("PACKED242 packed=1 allowed=1 slots=0 png=0 freshBands=2 freshBytes=2522624 reusedBands=41 reusedBytes=95471616 sentBands=43 sentBytes=97994240",m.summary())
    }

    @Test fun offeredDoesNotMeanReusedAndReadFailureDoesNotMeanSent(){
        enable()
        val m=requireNotNull(PackedMeter242.open(output(),true,Packed239.open(true,0,false),0,false))
        val candidate=IntArray(10)
        val actual=candidate.copyOf()
        m.selected(actual,candidate)
        m.sent(actual)
        m.selected(actual,actual)
        assertEquals("PACKED242 packed=1 allowed=1 slots=0 png=0 freshBands=1 freshBytes=40 reusedBands=1 reusedBytes=40 sentBands=1 sentBytes=40",m.summary())
    }

    @Test fun workerPngAndIneligibleReportNoLoan(){
        enable()
        for((packed,slots,png) in listOf(Triple(true,1,false),Triple(true,0,true),Triple(true,1,true),Triple(false,0,false))){
            val pool=Packed239.open(packed,slots,png)
            val m=requireNotNull(PackedMeter242.open(output(),packed,pool,slots,png))
            if(packed)repeat(2){val data=IntArray(15);m.selected(data,null);m.sent(data)}
            assertTrue(m.summary().contains(" allowed=0 "))
            assertTrue(m.summary().contains(" reusedBands=0 reusedBytes=0 "))
            assertTrue(m.summary().contains(if(packed)" freshBands=2 freshBytes=120 " else " freshBands=0 freshBytes=0 "))
        }
    }
}
