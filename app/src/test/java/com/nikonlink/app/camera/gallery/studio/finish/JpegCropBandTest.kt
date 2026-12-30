package com.nikonlink.app.camera.gallery.studio.finish

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertSame
import org.junit.Test

class JpegCropBandTest {
    @Test fun rowCopiesMatchFlatCoordinateOracleAllOrientations() {
        for(w in listOf(1,2,7,33,72,5530,8288))for(rows in listOf(1,2,9,96)){
            val source=IntArray(w*rows){ it*1664525+1013904223 }
            val samples=listOf(0 to w,0 to 1,(w-1) to 1,w/3 to (w-w/3),(w/4) to (w-w/4).coerceAtMost(w/2+1))
            for((left,width) in samples)for(fx in listOf(false,true))for(fy in listOf(false,true)){
                val original=IntArray(width*rows){ i ->
                    val x=i%width;val y=i/width
                    source[(if(fy)rows-1-y else y)*w+left+(if(fx)width-1-x else x)]
                }
                assertArrayEquals("w=$w rows=$rows left=$left width=$width fx=$fx fy=$fy",original,
                    JpegStreaming.cropBand(source,w,rows,left,width,fx,fy))
            }
        }
    }
    @Test fun wholeUprightBandReturnsSameBuffer() {
        val source=IntArray(51)
        assertSame(source,JpegStreaming.cropBand(source,17,3,0,17,false,false))
    }
}
