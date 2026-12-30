package com.nikonlink.app.camera.gallery.studio.finish
import org.junit.Assert.*
import org.junit.Test

class ExportBandPlanTest {
    @Test fun fitsAllOrientationsAndOddTails() {
        for ((width,height) in listOf(2560 to 1707,1707 to 2560,2047 to 2049,1 to 128,8280 to 5520,65535 to 16)) {
            val rows=ExportBandPlan.rows(width)
            var end=0
            for(top in 0 until height step rows) {
                assertEquals(end,top)
                val n=minOf(rows,height-top)
                assertTrue(n.toLong()*width in 1L..393216L)
                end+=n
            }
            assertEquals(height,end)
        }
    }
    @Test fun exactResamplingGeometry() {
        for((w,target) in listOf(8280 to 2560, 4140 to 1280,3067 to 997,1 to 1,12000 to 1,4096 to 4096)){
            val step=w.toDouble()/target
            val axis=RawAreaAxis(w,target)
            for(x in 0 until target){
                val l=x*step;val r=(x+1)*step
                var index=axis.offsets[x]
                assertEquals(l.toInt(),axis.starts[x])
                for(n in l.toInt() until kotlin.math.ceil(r).toInt().coerceAtMost(w)){
                    val expected=minOf(n+1.0,r)-maxOf(n.toDouble(),l)
                    assertEquals(expected.toBits(),axis.weights[index++].toBits())
                }
                assertEquals(axis.offsets[x+1],index)
            }
        }
    }
    @Test fun originalBandsAreNotSubdivided() {
        assertFalse(AesColorRoute(true,true,12,raw12Product=true).bitmapExport)
    }
    @Test(expected=IllegalArgumentException::class) fun rejectZeroWidth(){ExportBandPlan.rows(0)}
}
