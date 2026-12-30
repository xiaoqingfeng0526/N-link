package com.nikonlink.app.camera.liveview.video

import java.nio.ByteOrder
import org.junit.Assert.*
import org.junit.Test

class MonitorLut47Test {
    @Test fun onlyKnownSdrWithRealFramesCanActivate() {
        assertTrue(MonitorLut47.allowed("SDR Surface actual=video/avc",1,false,false))
        for(s in listOf(null,"","AVC IP · Surface","Surface output; source transfer unknown",
            "SDR codec tone map requested","HDR Surface requested","SDR Surface; GPU 效果不可用"))
            assertFalse(MonitorLut47.allowed(s,15,false,false))
        assertFalse(MonitorLut47.allowed("SDR Surface",0,false,false))
        assertFalse(MonitorLut47.allowed("SDR Surface",1,true,false))
        assertFalse(MonitorLut47.allowed("SDR Surface",1,false,true))
    }

    @Test fun uploadIsFrozenAndViewsDoNotShareCursor() {
        val values=FloatArray(24){(it-8)/10f}
        val reference=values.copyOf()
        val lut=MonitorLut47.prepare(2,values)
        values.fill(88f)
        val view=lut.uploadView()
        assertTrue(view.isDirect&&view.isReadOnly)
        assertEquals(ByteOrder.nativeOrder(),view.order())
        assertArrayEquals(reference,FloatArray(24).also{view.get(it)},0f)
        assertEquals(0,view.remaining())
        assertEquals(24,lut.uploadView().remaining())
    }

    @Test fun rejectsNonFiniteOversizedAndInvalidInputs() {
        for(v in listOf(Float.NaN,Float.NEGATIVE_INFINITY,65505f))
            assertTrue(runCatching{ MonitorLut47.prepare(2,FloatArray(24){v}) }.isFailure)
        assertTrue(runCatching{MonitorLut47.prepare(2,FloatArray(21))}.isFailure)
        assertTrue(runCatching{MonitorLut47.prepare(129,FloatArray(1))}.isFailure)
    }

    @Test fun normalizedCubeCoordinatesAddressTexelCentersInRedFastestOrder() {
        for(n in listOf(2,17,33,65)){
            val a=FloatArray(n*n*n*3){it.toFloat()/3/524288}
            val gl=MonitorLut47.prepare(n,a).uploadView()
            for(i in 0 until n){
                val c=i.toFloat()/(n-1)
                val center=(c*(n-1)+.5f)/n
                assertEquals(i+.5f,center*n,1e-5f)
                assertEquals(i.toFloat(),gl.get(3*i)*524288,0f)
                assertEquals((n*i).toFloat(),gl.get(3*n*i)*524288,0f)
                assertEquals((n*n*i).toFloat(),gl.get(3*n*n*i)*524288,0f)
            }
        }
    }
}
