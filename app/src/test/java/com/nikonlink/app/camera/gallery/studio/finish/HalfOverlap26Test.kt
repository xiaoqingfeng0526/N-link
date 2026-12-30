package com.nikonlink.app.camera.gallery.studio.finish

import org.junit.Assert.*
import org.junit.Test

class HalfOverlap26Test {
    private val mib=1L shl 20
    private val width=8280
    private val height=5520
    // Synthetic probe with optical margins. These dimensions are not a camera claim.
    private val sensorBytes=2L*8320*5568
    private val active=width.toLong()*height
    private val full=sensorBytes+9L*active+50L*mib
    private val probe=NikonRaw.Info(width,height,0,14,full,DoubleArray(4),null)

    @Test fun orientationAndSensorMarginsAreCountedOnce(){
        val expected=sensorBytes+3L*active+(50+64)*mib
        assertEquals(expected,requireNotNull(NikonRaw.halfOverlapCost26(probe)))
        for(flip in listOf(5,6)){
            val upright=probe.copy(width=height,height=width,flip=flip)
            assertEquals(expected,requireNotNull(NikonRaw.halfOverlapCost26(upright)))
        }
    }

    @Test fun invalidProbesCannotStartTheSecondNativeInstance(){
        assertNull(NikonRaw.halfOverlapCost26(probe.copy(nativeBytes=576*mib+1)))
        assertNull(NikonRaw.halfOverlapCost26(probe.copy(nativeBytes=full-6*active)))
        assertNull(NikonRaw.halfOverlapCost26(probe.copy(nativeBytes=full+1)))
        assertNull(NikonRaw.halfOverlapCost26(probe.copy(width=Int.MAX_VALUE)))
        assertNull(NikonRaw.halfOverlapCost26(probe.copy(flip=4)))
    }

    @Test fun bothInstancesModelsAndSystemFloorMustFit(){
        val extra=requireNotNull(NikonRaw.halfOverlapCost26(probe))
        val threshold=512*mib
        val minimum=threshold+(576+512+384)*mib+extra
        assertTrue(NikonRaw.halfOverlapFits26(extra,minimum,threshold,false))
        assertFalse(NikonRaw.halfOverlapFits26(extra,minimum-1,threshold,false))
        assertFalse(NikonRaw.halfOverlapFits26(extra,minimum,threshold,true))
        assertFalse(NikonRaw.halfOverlapFits26(0,minimum,threshold,false))
        assertFalse(NikonRaw.halfOverlapFits26(513*mib,Long.MAX_VALUE,threshold,false))
        assertFalse(NikonRaw.halfOverlapFits26(extra,minimum,Long.MAX_VALUE,false))
    }
}
