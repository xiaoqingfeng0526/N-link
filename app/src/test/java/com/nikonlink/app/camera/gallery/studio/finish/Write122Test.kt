package com.nikonlink.app.camera.gallery.studio.finish

import java.util.concurrent.CancellationException
import org.junit.Assert.*
import org.junit.Test

class Write122Test {
    private fun pixel(a:ByteArray,i:Int)=(-0x1000000 or ((a[i*3].toInt() and 255) shl 16)
        or ((a[i*3+1].toInt() and 255) shl 8) or (a[i*3+2].toInt() and 255))

    @Test fun dirtyRectanglesLeaveOutsideUntouchedEvenWithGapsAndLastBatch() {
        val scratch=IntArray(32768){0x335577}
        for((w,h) in listOf(1 to 1,19 to 7,257 to 8,361 to 9,513 to 97,8280 to 13,32768 to 2)){
            val src=ByteArray(w*h*3){(it*13+5).toByte()}
            val before=src.copyOf()
            val stride=w+4
            for(dense in listOf(false,true)){
                val out=ByteArray(src.size){i->if(dense || i%137==23 || i==src.lastIndex)
                    (src[i]+37).toByte() else src[i]}
                val dst=IntArray(stride*(h+3)){-1}
                val expected=dst.copyOf()
                for(i in 0 until w*h){
                    val d=(i/w+2)*stride+i%w+3
                    dst[d]=pixel(src,i)
                    expected[d]=pixel(out,i)
                }
                var writes=0
                val changes=PortraitHost.writeRows122(src,out,w,h,scratch,{}){
                    offset,x,y,span,rows->
                    writes++
                    assertTrue(x>=0 && x+span<=w && y>=0 && y+rows<=h)
                    assertTrue(rows in 1..8)
                    for(j in 0 until rows) scratch.copyInto(dst,(y+j+2)*stride+x+3,offset+j*w,offset+j*w+span)
                }
                assertEquals(out.indices.count{out[it]!=src[it]}.toLong(),changes)
                assertArrayEquals(expected,dst)
                assertArrayEquals(before,src)
                assertTrue(writes in 1..((h-1)/minOf(8,scratch.size/w)+1))
            }
        }
    }

    @Test fun noChangeWritesNothingAndSparseCoordinatesAreExact(){
        val a=ByteArray(13*17*3)
        val b=a.copyOf()
        val scratch=IntArray(32768){-1}
        val rects=ArrayList<List<Int>>()
        fun run()=PortraitHost.writeRows122(a,b,13,17,scratch,{}){offset,x,y,w,h->
            rects.add(listOf(offset,x,y,w,h))
        }
        assertEquals(0L,run())
        assertTrue(rects.isEmpty())
        b[(13*2+3)*3+1]=33
        b[(13*6+7)*3+2]=-1
        b[(13*16+2)*3]=77
        assertEquals(3L,run())
        assertEquals(listOf(listOf(29,3,2,5,5),listOf(2,2,16,1,1)),rects)
    }

    @Test fun cancelAfterPartialFlushAndCallbackFailurePropagate(){
        val a=ByteArray(9*23*3)
        val b=ByteArray(a.size){1}
        var writes=0
        val cancelled=runCatching{
            PortraitHost.writeRows122(a,b,9,23,IntArray(32768),{
                if(writes>0)throw CancellationException()
            }){_,_,_,_,_-> writes++ }
        }.exceptionOrNull()
        assertTrue(cancelled is CancellationException)
        assertEquals(1,writes)
        val failure=IllegalStateException("write")
        assertSame(failure,runCatching{
            PortraitHost.writeRows122(a,b,9,23,IntArray(32768),{}){_,_,_,_,_-> throw failure }
        }.exceptionOrNull())
        assertTrue(runCatching{
            PortraitHost.writeRows122(a,b,9,23,IntArray(8),{}){_,_,_,_,_-> fail("invalid buffer") }
        }.exceptionOrNull() is IllegalArgumentException)
    }
}
