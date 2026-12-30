package com.nikonlink.app.camera.gallery.studio.finish

import org.junit.Assert.*
import org.junit.Test

class HdrLinearEvidenceTest {
    @Test fun rawmakaseShoulderNumericsRemainBeforeClipping() {
        val h=HdrHighlight(2.5f)
        assertEquals(.6f,h.lift(-.5f,.5f,1.2f),1e-6f)
        assertEquals(.638201659f,h.lift(.5f,.5f,1.2f),1e-6f)
        assertEquals(.691802524f,h.lift(1f,.5f,1.2f),1e-6f)
        assertEquals(.590983346f,h.lift(1.6f,.5f,1.2f),1e-6f)
        assertEquals(.199796167f,h.lift(2.2f,.5f,1.2f),1e-6f)
        assertEquals(0f,h.lift(2.4f,.5f,1.2f),1e-6f)
        assertEquals(0f,h.lift(1.9f,0f,1.2f))
    }
    @Test fun preQuantizationStatisticsDistinguishNeutralSdrAndActualValues() {
        val linear=floatArrayOf(.1f,-.03f,.05f, .9f,1.6f,.7f, 1.01f,.98f,.91f)
        val v=HdrLinearEvidence.of(linear)
        assertEquals(3,v.count);assertEquals(2,v.overWhite)
        assertEquals(1.6,v.maximum,1e-6)
        val clamped=HdrLinearEvidence.of(linear.map{it.coerceIn(0f,1f)}.toFloatArray())
        assertEquals(0,clamped.overWhite)
        assertEquals(1.0,clamped.maximum,0.0)
    }
}
