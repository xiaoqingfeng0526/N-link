package com.nikonlink.app.camera.gallery.studio.finish

import org.junit.Assert.*
import org.junit.Test
import java.util.Random

class GuideRows27Test {
    @Test fun bitExactAndReadOnce() {
        val sample=BasicAdjust(temperature=42f,tint=-19f,shadows=32f,highlights=-61f,
            sample=BalanceSample(.75f,1.25f,2f))
        for ((w,h) in listOf(1 to 1, 1 to 34, 13 to 5, 511 to 3, 512 to 8,
            513 to 15, 1001 to 71, 4001 to 29, 8280 to 27, 31 to 8256, 513 to 515,
            1024 to 768, 2049 to 1453, 1041 to 1507, 1632 to 843)) {
            for (setting in listOf(BasicAdjust(),sample)) {
                fun collect(fast:Boolean):BasicTone.Guide {
                    val rand=Random(17325)
                    var next=0
                    fun read(y:Int,row:IntArray) {
                        assertEquals(next++,y)
                        assertEquals(w,row.size)
                        for(x in row.indices)row[x]=when(y%11) {
                            1->0
                            3->-1
                            else->rand.nextInt()
                        }
                    }
                    val result=if(fast)BasicTone.jpegGuide27(w,h,setting,::read)
                        else BasicTone.guide(w,h,setting,::read)
                    assertEquals(h,next)
                    return result
                }
                val ref=collect(false)
                val trial=collect(true)
                assertEquals(ref.w,trial.w)
                assertEquals(ref.h,trial.h)
                for(i in ref.a.indices) {
                    assertEquals(ref.a[i].toRawBits(),trial.a[i].toRawBits())
                    assertEquals(ref.b[i].toRawBits(),trial.b[i].toRawBits())
                }
            }
        }
    }

    @Test fun readerFailureAndInterruptionStopOnTime() {
        var reads=0
        val aborted=IllegalStateException("cancelled")
        val failure=runCatching {
            BasicTone.jpegGuide27(8256,5504,BasicAdjust()){y,_->
                reads++
                if(y==16) throw aborted
            }
        }.exceptionOrNull()
        assertSame(aborted,failure)
        assertEquals(17,reads)
        reads=0
        try {
            val interrupted=runCatching {
                BasicTone.jpegGuide27(8256,5504,BasicAdjust()){y,_->
                    reads++
                    if(y==16)Thread.currentThread().interrupt()
                }
            }.exceptionOrNull()
            assertTrue(interrupted is InterruptedException)
            assertEquals(17,reads)
        } finally { Thread.interrupted() }
    }
}
