package com.nikonlink.app.camera.gallery.studio.finish

import android.graphics.Bitmap
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest=Config.NONE,sdk=[34],application=android.app.Application::class)
class RawMixer225Test {
    private val colors=DevelopColor().with(MixerColor.BLUE,DevelopHsl(16f,27f,-8f))
    @Test fun budgetNeverShrinksBands() {
        val n=LumenColor.EXACT_MIXER_BYTES+64L
        assertEquals(n,JpegStreaming.rawMixer225(true,false,false,colors,n))
        assertEquals(0L,JpegStreaming.rawMixer225(true,false,false,colors,n-1))
        assertEquals(0L,JpegStreaming.rawMixer225(true,false,false,colors,-1))
        assertEquals(0L,JpegStreaming.rawMixer225(true,true,false,colors,n))
        assertEquals(0L,JpegStreaming.rawMixer225(false,false,false,colors,n))
        assertEquals(0L,JpegStreaming.rawMixer225(true,false,true,colors,n))
        assertEquals(0L,JpegStreaming.rawMixer225(true,false,false,DevelopColor(),n))
    }
    @Test fun collisionsAndAlphaKeepExactRgbAndPerPixelOpacity() {
        val idx=IntArray(1 shl 18){-1}
        var a=-1;var b=-1
        for(n in 0..(1 shl 18)){
            val id=(n*0x9e3779b9.toInt()) ushr 14
            if(idx[id]!=-1){a=idx[id];b=n;break}
            idx[id]=n
        }
        check(a>=0&&b>a)
        val p=intArrayOf(a,b,b,a,0,0xffffff,0x1010ff,0x1010ff)
        val w=257;val h=53
        for(look in listOf(colors,colors.with(MixerColor.BLUE,DevelopHsl(-79f,36f,-80f)))){
            var n=0L;var hits=0L
            val cached=LumenColor.prepare225(look,true){a,b->hits+=a;n+=a+b}
            for(i in 0..1){
                val src=Bitmap.createBitmap(IntArray(w*h){j->
                    val alpha=if(i==0)255 else (j*53)and 255
                    (alpha shl 24) or p[j%p.size]
                },w,h,Bitmap.Config.ARGB_8888)
                val first=LumenColor.prepare(look,false)(src,false)
                val second=cached(src,false)
                try { assertTrue(first.sameAs(second)) }
                finally { first.recycle();second.recycle();src.recycle() }
            }
            assertEquals(2L*w*h,n)
            assertTrue(hits>0 && hits<n)
        }
    }
}
