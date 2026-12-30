package org.nlink.portrait

import android.graphics.Rect
import com.nikonlink.app.camera.gallery.studio.finish.OriginalPortrait
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest=Config.NONE,sdk=[34],application=android.app.Application::class)
class ShapeMinimum209Test {
    private fun region(w:Float?,id:Int=0)=Faces.Region(Rect(0,0,60,60),ByteArray(3600),.9f,id,
        w?.let{Guides208.Box(it,50f,640,400)})
    private fun skip(old:List<Faces.Region>,remaining:List<Faces.Region> = emptyList(),percent:Int=10) =
        OriginalPortrait.excluded209(old,remaining,640,400,percent)

    @Test fun onlyAllProvenSmallMayBypassZeroNativeCalls() {
        val small=region(39.99f)
        val threshold=region(40f,1)
        assertTrue(skip(listOf(small)))
        assertTrue(skip(listOf(small,region(30f,1))))
        assertFalse(skip(listOf(small),percent=0))
        assertFalse(skip(listOf(small),listOf(small)))
        assertFalse(skip(listOf(threshold)))
        assertFalse(skip(listOf(small,threshold)))
        assertFalse(skip(listOf(small,threshold),listOf(threshold)))
    }
    @Test fun neverWaiveUncertainOrMissingDetections() {
        assertFalse(skip(emptyList()))
        for (w in listOf(null,0f,-1f,Float.NaN,Float.POSITIVE_INFINITY)){
            assertFalse(skip(listOf(region(w))))
            assertFalse(skip(listOf(region(10f),region(w,1))))
        }
    }
}
