package com.nikonlink.app.camera.gallery.studio.finish

import android.graphics.Bitmap
import kotlinx.coroutines.CancellationException
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(manifest=Config.NONE,sdk=[34],application=android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RowLoan166Test {
    @get:Rule val root=TemporaryFolder()
    private val adjust=BasicAdjust(highlights=-47f,shadows=23f,temperature=56f,tint=-29f,
        sample=BalanceSample(.75f,1.25f,1.1f))
    private val seed=ColorLayer(adjust=Adjust(basic=adjust))
    private fun source(width:Int,top:Int,bottom:Int):Bitmap {
        val pixels=IntArray(width*(bottom-top)){i->
            val code=(top*width+i)*1371157
            code and 0xffffff or (when(i%29){0 -> 0; 1 -> 127;else -> 255} shl 24)
        }
        return Bitmap.createBitmap(pixels,width,bottom-top,Bitmap.Config.ARGB_8888)
    }
    private fun compare(w:Int,h:Int,rows:Int,fail:Int=-1,stop:Boolean=false,room:Boolean=true){
        val expected=BasicTone.guide(w,h,adjust){y,line->
            // getPixels has the same premultiplication and unpremultiplication as the spool input.
            val first=(y/rows)*rows
            val bmp=source(w,first,minOf(h,first+rows))
            try{bmp.getPixels(line,0,w,0,y-first,w,1)}finally{bmp.recycle()}
        }
        val dir=object:File(root.root.path){override fun getUsableSpace()=if(room)4L shl 30 else 0L}
        val trial=RawSpool145(2)
        var count=0
        var reads=0
        var interrupted=false
        val checkpoint={
            if(fail>=0 && !interrupted && Thread.currentThread().stackTrace.any{
                    it.className==LookSpool::class.java.name && it.methodName=="appendRows"} && ++count==fail){
                interrupted=true
                if(stop)throw CancellationException("cancel 166")
                throw IOException("simulated short write")
            }
        }
        try {
            GuidedBandTone(seed,spoolDir=dir,rawSource=true,trial145=trial).use{ tone->
                val g=tone.prepare(w,h,rows,checkpoint){a,b->
                    assertEquals(reads,a)
                    reads=b
                    source(w,a,b)
                }
                assertFalse(stop)
                assertEquals(h,reads)
                assertEquals(w,g.sourceWidth);assertEquals(h,g.sourceHeight)
                assertTrue(expected.a.contentEquals(g.a))
                assertTrue(expected.b.contentEquals(g.b))
                if(fail>=0 || !room)assertNull(tone.withoutSource(0,minOf(h,rows),w,g))
            }
        } catch(c:CancellationException) { if(!stop)throw c }
        assertEquals(fail>=0,interrupted)
        assertEquals(!room,trial.diskDenied)
        assertEquals(room,trial.used)
        if(!stop)assertEquals(if(fail>=0)1 else 0,trial.failed)
        if(room && fail<0)assertEquals(4L*w*h,trial.wrote)
        if(stop || !room) {
            assertEquals(0,trial.sharedRows166)
            assertEquals(0,trial.recoveredRows166)
        } else {
            assertEquals(h,trial.sharedRows166+trial.recoveredRows166)
            if(fail<0)assertEquals(h,trial.sharedRows166)
            else assertTrue(trial.recoveredRows166>0)
        }
        assertTrue(dir.listFiles().orEmpty().isEmpty())
    }
    @Test fun guideRowsMatchOriginalIncludingOddEdgesAndPartialAlpha(){
        for((w,h,rows) in listOf(Triple(1,1,1),Triple(513,145,48),Triple(1371,67,64),
            Triple(1025,101,96),Triple(9,513,2),Triple(8280,29,8)))compare(w,h,rows)
    }
    @Test fun lostSpoolMayNotLoseOrDoubleFeedAPartialBand(){
        for(index in listOf(1,4,17,22,53,80))compare(513,145,16,index)
        compare(513,145,16,room=false)
    }
    @Test fun cancellationDoesNotFinishOrKeepSpool()=compare(513,145,16,22,stop=true)
}
