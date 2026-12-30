package com.nikonlink.app.camera.gallery.studio.finish

import org.junit.Assert.*
import org.junit.Test

class GuideRows44Test {
    private val sample=BasicAdjust(temperature=42f,tint=-19f,shadows=32f,highlights=-61f,
        sample=BalanceSample(.75f,1.25f,2f))
    private fun verify(w:Int,h:Int,band:Int,failAt:Int,adjust:BasicAdjust) {
        fun read(y:Int,row:IntArray) {
            for(x in 0 until w) row[x]=when(y%17) {
                0 -> 0
                1 -> -1
                else -> (x*1_732_971+y*13_151_937) xor ((x*y) shl 13)
            }
        }
        val ref=BasicTone.jpegGuide27(w,h,adjust,::read)
        val inc=requireNotNull(BasicTone.newJpegGuide44(w,h,adjust))
        val pixels=IntArray(w)
        var reads=0
        var mature=0
        for(top in 0 until h step band) {
            val bottom=minOf(h,top+band)
            for(y in top until minOf(bottom,failAt)) {
                assertEquals(reads++,y)
                read(y,pixels)
                inc.append(y,pixels)
            }
            inc.completeBand(top,bottom,pixels){local,row->
                assertEquals(reads++,top+local)
                read(top+local,row)
            }
            assertTrue(inc.ready in mature..ref.h)
            if(inc.ready>mature) {
                val (a,b)=inc.copyReady(mature,inc.ready)
                for(i in a.indices) {
                    assertEquals(ref.a[i+mature*ref.w].toRawBits(),a[i].toRawBits())
                    assertEquals(ref.b[i+mature*ref.w].toRawBits(),b[i].toRawBits())
                }
                a.fill(Double.NaN)
                b.fill(Double.NaN)
                mature=inc.ready
            }
        }
        assertEquals(h,reads)
        assertEquals(ref.h,mature)
        val out=inc.finish()
        assertTrue(out.a.contentEquals(ref.a) && out.b.contentEquals(ref.b))
        if(w==5504&&h==8256)assertEquals(565,inc.firstReadyAfter)
    }
    @Test fun sameCoefficientsThroughEveryMaturePrefix() {
        for((w,h) in listOf(1 to 1,1 to 34,13 to 5,511 to 3,512 to 8,513 to 15,
            1001 to 71,4001 to 29,8280 to 27,31 to 8256,513 to 515,1024 to 768,
            2049 to 1453,1041 to 1507,1632 to 843,5504 to 8256))
            verify(w,h,96,h,sample)
    }
    @Test fun spoolFailureOnlyReadsUnseenSuffix() {
        for(failAt in listOf(0,1,63,64,65,129,402,514,515))
            verify(513,515,64,failAt,BasicAdjust())
    }
    @Test fun invalidOrCancelledDoesNotPublish() {
        val inc=requireNotNull(BasicTone.newJpegGuide44(17,9,sample))
        val pixels=IntArray(17)
        assertThrows(IllegalStateException::class.java){inc.append(1,pixels)}
        assertThrows(IllegalArgumentException::class.java){inc.copyReady(0,1)}
        assertThrows(IllegalArgumentException::class.java){inc.append(0,IntArray(16))}
        assertThrows(IllegalStateException::class.java){inc.finish()}
        try {
            Thread.currentThread().interrupt()
            assertThrows(InterruptedException::class.java){inc.append(0,pixels)}
        } finally {Thread.interrupted()}
        assertEquals(0,inc.rowsRead)
        val failure=java.io.IOException("injected read failure")
        val error=runCatching{inc.completeBand(0,9,pixels){y,_->if(y==4)throw failure}}.exceptionOrNull()
        assertSame(failure,error)
        assertEquals(4,inc.rowsRead)
        assertThrows(IllegalStateException::class.java){inc.finish()}
        assertThrows(IllegalStateException::class.java){inc.append(3,pixels)}
        inc.completeBand(0,9,pixels){_,_->}
        inc.finish()
        assertThrows(IllegalStateException::class.java){inc.finish()}
    }
}
