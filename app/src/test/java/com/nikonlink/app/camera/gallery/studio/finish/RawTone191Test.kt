package com.nikonlink.app.camera.gallery.studio.finish

import android.graphics.Bitmap
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(manifest=Config.NONE,sdk=[34],application=android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RawTone191Test {
    private val preview=com.nikonlink.app.BuildConfig.BUILD_TYPE=="preview"
    private val a=BasicAdjust(shadows=82f,highlights=65f,blacks=-31f,whites=62f,temperature=71f,tint=-88f,exposure=3f)
    private val w=257
    private val h=73
    private val pixels=IntArray(w*h) {
        when(it%17){
            0->0
            1->0x80ffffff.toInt()
            2->-1
            3->-16777216
            else->-16777216 or (it*136097)
        }
    }
    private fun guide()=BasicTone.guide(w,h,a){y,row->pixels.copyInto(row,0,w*y,w*y+w)}
    private fun plan(params:BasicAdjust=a,spare:Long=Long.MAX_VALUE)=RawTone191.plan(true,true,false,w,h,params,spare)
    private fun bmp(top:Int,rows:Int)=Bitmap.createBitmap(pixels,w*top,w,w,rows,Bitmap.Config.ARGB_8888)
    private fun read(b:Bitmap)=IntArray(b.width*b.height).also {b.getPixels(it,0,w,0,0,w,b.height)}

    @Test fun eligibilityAndMemory() {
        for(params in listOf(BasicAdjust(),a.copy(contrast=.1f),a.copy(vibrance=1f),a.copy(saturation=-1f)))
            assertNull(plan(params))
        assertNull(RawTone191.plan(false,true,false,w,h,a,Long.MAX_VALUE))
        assertNull(RawTone191.plan(true,false,false,w,h,a,Long.MAX_VALUE))
        assertNull(RawTone191.plan(true,true,true,w,h,a,Long.MAX_VALUE))
        if(!preview){assertNull(plan());return}
        val bytes=requireNotNull(plan()).bytes
        assertNotNull(plan(spare=bytes))
        assertNull(plan(spare=bytes-1))
        assertNull(RawTone191.plan(true,true,false,Int.MAX_VALUE,Int.MAX_VALUE,a,1L shl 30))
    }

    @Test fun sameGuideOverlappingBandsAndTransparentFallback() {
        if(!preview)return
        val g=guide()
        val route=requireNotNull(plan())
        val direct=BasicTone.SelectiveScalar12(a,g,true)
        var zero=0
        for(y in 0 until h)for(x in 0 until w)if(direct.opaqueOrStock(pixels[y*w+x],x,y)==0)zero++
        assertTrue(zero>500)
        assertTrue(direct.exactGamutPixels25>500)
        for((top,rows) in listOf(0 to 1,7 to 33,15 to 58,0 to h)){
            val src=bmp(top,rows)
            val expected=BasicTone.apply(src,a,false,g,top)
            val actual=requireNotNull(route.apply(src,false,g,top,a))
            assertArrayEquals(read(expected),read(actual))
            val inplace=src.copy(Bitmap.Config.ARGB_8888,true)
            assertSame(inplace,route.apply(inplace,true,g,top,a))
            assertArrayEquals(read(expected),read(inplace))
            src.recycle();expected.recycle();actual.recycle();inplace.recycle()
        }
    }

    @Test fun refusalAndInterruptDoNotConsumeBorrowedInput() {
        if(!preview)return
        val g=guide()
        val route=requireNotNull(plan())
        val src=bmp(1,17)
        val before=read(src)
        val other=src.copy(Bitmap.Config.RGB_565,false)
        assertNull(route.apply(src,false,g,-1,a))
        assertNull(route.apply(src,false,g,h-16,a))
        assertNull(route.apply(src,false,g,1,a.copy(whites=0f)))
        assertNull(route.apply(other,false,g,1,a))
        Thread.currentThread().interrupt()
        try{
            route.apply(src,false,g,1,a)
            fail("interrupt ignored")
        }catch(_:InterruptedException){}finally{Thread.interrupted()}
        assertArrayEquals(before,read(src))
        assertNull(route.apply(src,false,guide(),1,a))
        val after=requireNotNull(route.apply(src,false,g,1,a))
        assertTrue(route.report().contains(" hitRows=17 stockBandRows=85 "))
        after.recycle();other.recycle();src.recycle()
    }
}
