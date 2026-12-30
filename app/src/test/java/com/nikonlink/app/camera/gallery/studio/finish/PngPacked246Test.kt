package com.nikonlink.app.camera.gallery.studio.finish

import java.io.File
import java.util.concurrent.CancellationException
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PngPacked246Test {
    @get:Rule val folder=TemporaryFolder()

    @Test fun onlyConcreteSynchronousPngMayBorrow(){
        val f=File(folder.root,"direct.png")
        PngBandSink97(f,1,1,null,{}).use{direct->
            val wrapper=object:ExportBandSink by direct {}
            assertNotNull(Packed239.forEncoder246(true,0,true,direct))
            assertNull(Packed239.forEncoder246(false,0,true,direct))
            assertNull(Packed239.forEncoder246(true,0,true,wrapper))
            for(i in intArrayOf(-1,1,2,3))assertNull(Packed239.forEncoder246(true,i,true,direct))
            assertNull(Packed239.open(true,0,true))
            assertNull(Packed239.forEncoder246(true,1,false,wrapper))
            assertNotNull(Packed239.forEncoder246(true,0,false,wrapper))
        }
    }

    @Test fun overwriteAfterWriteDoesNotChangePngEvenWithShortLastBand(){
        val w=211
        val h=145
        fun render(loan:Boolean):ByteArray{
            val f=File(folder.root,"trial-$loan.png")
            PngBandSink97(f,w,h,null,{}).use{sink->
                val owner=Packed239.forEncoder246(loan,0,true,sink)
                var hits=0
                for(top in 0 until h step 36){
                    val rows=minOf(36,h-top)
                    val a=owner?.take()?.takeIf{it.size==rows*w}?.also{hits++}?:IntArray(rows*w)
                    for(i in a.indices)a[i]=-16777216 or (((i+top*w)*1103515245) and 0xffffff)
                    sink.write(a,rows)
                    if(loan)a.fill(0x13579bdf)
                    owner?.written(a)
                }
                assertEquals(if(loan)3 else 0,hits)
                sink.finish()
            }
            return f.readBytes()
        }
        val fresh=render(false)
        assertTrue(fresh.isNotEmpty())
        assertArrayEquals(fresh,render(true))
    }

    @Test fun interruptedPngReleasesNoRowsToNextAttempt(){
        val f=File(folder.root,"abort.png")
        var stop=false
        PngBandSink97(f,33,3,null,{if(stop)throw CancellationException()}).use{sink->
            val owner=requireNotNull(Packed239.forEncoder246(true,0,true,sink))
            val a=IntArray(33){-1}
            sink.write(a,1)
            owner.written(a)
            stop=true
            assertThrows(CancellationException::class.java){
                val data=requireNotNull(owner.take())
                sink.write(data,1)
                owner.written(data)
            }
            assertNull(owner.take())
        }
        assertEquals(0L,f.length())
        PngBandSink97(File(folder.root,"retry.png"),33,3,null,{}).use{sink->
            val fresh=requireNotNull(Packed239.forEncoder246(true,0,true,sink))
            assertNull(fresh.take())
            sink.write(IntArray(99){-1},3)
            sink.finish()
        }
    }
}
