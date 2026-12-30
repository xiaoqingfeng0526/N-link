package com.nikonlink.app.camera.gallery

import android.graphics.Bitmap
import com.nikonlink.app.camera.gallery.studio.finish.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34], application=android.app.Application::class)
class RapidPreviewUnitTest {
    @Test fun linearDraftAreaPreservesEnergyAndShapeOnOddSource() {
        val px=FloatArray(7*5*3){(it%3)*.5f+(it/3).toFloat()/100}
        val source=NikonRaw.Preview(7,5,px)
        val draft=source.draft(3,2)
        assertEquals(18,draft.rgb.size)
        repeat(3){ c ->
            assertEquals((c until px.size step 3).map{px[it]}.average(),
                (c until draft.rgb.size step 3).map{draft.rgb[it]}.average(),.000001)
        }
        assertSame(source,source.draft(7,5))
    }

    @Test fun exactFloatCoverageReuseRejectsShapeChangeButNotExposure() {
        val ref=Bitmap.createBitmap(97,73,Bitmap.Config.ARGB_8888)
        val m=LocalMask(LocalMaskKind.LINEAR,exposure=1f)
        val cache=LocalDevelop.PreviewAlphas()
        val a=cache.get(m,97,73,ref)
        assertNotNull(a);assertSame(a,cache.get(m.copy(exposure=2f),97,73,ref))
        assertNotSame(a,cache.get(m.copy(feather=15f),97,73,ref))
        assertNotSame(a,cache.get(m.copy(invert=true),97,73,ref))
        assertNull(cache.get(LocalMask(LocalMaskKind.LUMINANCE),97,73,ref))
        assertEquals(1L,cache.hits);assertEquals(3L,cache.misses)
        val sameA=LocalDevelop.mask(ref,ref,listOf(m))
        val sameB=LocalDevelop.mask(ref,ref,listOf(m),previewAlphas=cache)
        val n=97*73
        fun pixels(b:Bitmap)=IntArray(n).also{b.getPixels(it,0,97,0,0,97,73)}
        assertArrayEquals(pixels(sameA),pixels(sameB))
        cache.clear()
        assertNotSame(a,cache.get(m,97,73,ref))
    }
}
