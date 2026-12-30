package com.nikonlink.app.camera.gallery.studio.finish

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CancellationException

class GuidePacked76Test {
    private val adjust=BasicAdjust(temperature=42f,tint=-19f,highlights=-61f,shadows=32f,
        sample=BalanceSample(.75f,1.25f,2f))

    private fun verify(w:Int,h:Int,rows:Int,failedAt:Int=h) {
        fun fill(y:Int,buf:IntArray,offset:Int) {
            for (x in 0 until w) {
                val v=when((x+y) and 15) {
                    0 -> 0
                    1 -> -1
                    else -> x*1_732_971+y*13_151_937 xor ((x*y) shl 13)
                }
                buf[offset+x]=v or -0x1000000
            }
        }
        val gold=BasicTone.jpegGuide27(w,h,adjust) { y,row->fill(y,row,0) }
        val rolling=requireNotNull(BasicTone.newJpegGuide44(w,h,adjust))
        val scratch=IntArray(w)
        var seen=0
        var first=0
        var recovered=0
        var packed=0
        for (top in 0 until h step rows) {
            val bottom=minOf(top+rows,h)
            val count=bottom-top
            if (top<=failedAt) {
                val strip=IntArray(w*count)
                repeat(count) { i->fill(top+i,strip,i*w) }
                rolling.appendPacked76(top,count,strip){}
                packed+=count
                // The source Bitmap has not been graded. Even when the spool is lost now
                // the active strip must be complete and the Bitmap must stay unread.
                strip.fill(0)
            }
            rolling.completeBand(top,bottom,scratch) { local,row->
                check(top>failedAt)
                fill(top+local,row,0)
                recovered++
            }
            assertEquals(bottom,rolling.rowsRead)
            assertTrue(rolling.ready in seen..gold.h)
            if (rolling.ready>seen) {
                if (first==0) first=bottom
                val (a,b)=rolling.copyReady(seen,rolling.ready)
                for (i in a.indices) {
                    val j=i+seen*gold.w
                    assertEquals(gold.a[j].toRawBits(),a[i].toRawBits())
                    assertEquals(gold.b[j].toRawBits(),b[i].toRawBits())
                }
                a.fill(Double.NaN)
                b.fill(Double.NaN)
            }
            seen=rolling.ready
        }
        assertEquals(h,packed+recovered)
        assertEquals(gold.h,seen)
        val out=rolling.finish()
        assertTrue(gold.a.contentEquals(out.a)&&gold.b.contentEquals(out.b))
        if (w>=5504 && h>=4000) {
            check(first in 1 until h)
            println("K76 w=$w h=$h band=$rows readyAt=$first firstRowAfter=${rolling.firstReadyAfter} packed=$packed recovered=$recovered matchedFP64=${2*gold.a.size}")
        }
    }

    @Test fun fullSizeAndPartialTail() {
        verify(6000,4000,112)
        verify(5504,8256,112)
        verify(8256,5504,96)
    }
    @Test fun tinyAndFallback() {
        for (band in intArrayOf(1,64,96,112)) {
            verify(1,1,band)
            verify(1,19,band)
            verify(1025,1,band)
            for (fail in intArrayOf(0,band,515)) verify(513,515,band,fail)
        }
    }
    @Test fun rejectsOutOfOrderMalformedAndCancelled() {
        val g=requireNotNull(BasicTone.newJpegGuide44(11,33,adjust))
        val strip=IntArray(11*33)
        assertThrows(IllegalStateException::class.java) { g.appendPacked76(1,32,strip){} }
        for (n in intArrayOf(Int.MIN_VALUE,0,1,34,Int.MAX_VALUE)) {
            assertThrows(IllegalArgumentException::class.java) { g.appendPacked76(0,n,strip){} }
        }
        assertThrows(IllegalArgumentException::class.java) { g.appendPacked76(0,33,IntArray(11*33-1)){} }
        assertEquals(0,g.rowsRead)
        var n=0
        assertThrows(CancellationException::class.java) {
            g.appendPacked76(0,33,strip) { if (++n==2) throw CancellationException() }
        }
        assertEquals(16,g.rowsRead)
        assertThrows(IllegalStateException::class.java) { g.appendPacked76(0,33,strip){} }
        assertThrows(IllegalStateException::class.java) { g.finish() }
    }
}
