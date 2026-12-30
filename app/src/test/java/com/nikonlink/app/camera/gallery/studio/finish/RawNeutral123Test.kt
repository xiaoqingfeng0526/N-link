package com.nikonlink.app.camera.gallery.studio.finish

import android.graphics.Bitmap
import android.graphics.ColorSpace
import java.util.concurrent.CancellationException
import org.junit.Assert.*
import org.junit.Test
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@org.junit.runner.RunWith(RobolectricTestRunner::class)
@Config(manifest=Config.NONE,sdk=[34],application=android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RawNeutral123Test {
    private val key=RawNeutral123.Key("a".repeat(64),4000,6000,6,9L,PortraitLayer("textured","r","b".repeat(64),.5f))
    private fun image(w:Int=48)=Bitmap.createBitmap(w,72,Bitmap.Config.ARGB_8888,false,ColorSpace.get(ColorSpace.Named.SRGB))
    private fun keep(b:Bitmap)=checkNotNull(RawNeutral123.retain(b,b.generationId,key){true})

    @Test fun consumeOnceAndReleaseEvenOnInterrupt(){
        for(stop in 0..2){
            val b=image()
            val draft=keep(b)
            var verified=0
            var consumed=0
            val result=runCatching { draft.useOnce(key,{
                verified++
                if(stop==1)throw CancellationException()
            }){
                assertSame(b,it)
                assertFalse(it.isRecycled)
                consumed++
                if(stop==2)throw CancellationException()
                true
            } }
            if(stop==0)assertEquals(true,result.getOrThrow())
            else assertTrue(result.exceptionOrNull() is CancellationException)
            assertEquals(1,verified)
            assertEquals(if(stop==1)0 else 1,consumed)
            assertTrue(b.isRecycled)
            assertNull(draft.useOnce(key,{fail()}){true})
            draft.close()
        }
    }

    @Test fun mismatchNeverReachesModelAndCancelledTicketReleases(){
        for(other in listOf(key.copy(sha="c".repeat(64)),key.copy(w=3999),key.copy(h=6001),
            key.copy(orientation=1),key.copy(epoch=10L),key.copy(layer=key.layer.copy(strength=.9f)))){
            val b=image()
            val result=runCatching{keep(b).useOnce(other,{fail()}){fail()}}
            assertFalse(result.exceptionOrNull() is AssertionError)
            assertTrue(b.isRecycled)
        }
        val b=image()
        val draft=keep(b)
        draft.close()
        assertTrue(b.isRecycled)
        assertNull(draft.useOnce(key,{fail()}){true})
        val c=image()
        val failed=runCatching{keep(c).useOnce(key,{error("re-hash")}){fail()}}
        assertEquals("re-hash",failed.exceptionOrNull()?.message)
        assertTrue(c.isRecycled)
    }

    @Test fun staleAndDeniedDraftsAreNeverUsed(){
        val b=image()
        assertNull(RawNeutral123.retain(b,b.generationId,key){false})
        assertNull(RawNeutral123.retain(b,b.generationId+1,key){true})
        assertFalse(b.isRecycled)
        val draft=keep(b)
        b.setPixel(0,0,0xff987654.toInt())
        assertNull(draft.useOnce(key,{fail()}){true})
        val big=image(1281)
        assertNull(RawNeutral123.retain(big,big.generationId,key){true})
        big.recycle()
        val c=image()
        val retired=keep(c)
        c.recycle()
        assertNull(retired.useOnce(key,{fail()}){true})
    }
}
