package com.nikonlink.app.camera.gallery.studio.finish

import android.graphics.Bitmap
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
class P0ColorLocalTest {
    @Test fun newWheelsAreIndependentAndOldWheelsAreStillLegacy(){
        val light=DevelopGrading(shadows=DevelopWheel(220f,luminance=50f),midtones=DevelopWheel(30f,luminance=-25f),
            highlights=DevelopWheel(45f,luminance=30f),global=DevelopWheel(0f,luminance=20f),balance=-25f,blending=70f)
        fun point(v:DevelopGrading)=LightCraftGrade(v){it}.apply(.33,0.0,0.0).l
        assertEquals(.37865281536,point(light),1e-9)
        assertEquals(.41318489088,point(light.copy(blending=20f)),1e-9)
        assertEquals(.344682994176,point(light.copy(balance=45f)),1e-9)
        assertEquals(.024,point(light)-point(light.copy(global=DevelopWheel(0f))),1e-9)
        val classic=DevelopGrading(shadows=DevelopWheel(220f,43f))
        assertFalse(classic.extended)
        val a=FinishRecipe(color=ColorLayer(develop=DevelopColor(grading=classic)))
        val json=FinishJson.toJson(a)
        assertFalse(json.toString().contains("blending"))
        assertEquals(a,FinishJson.fromJson(json))
        val n=a.copy(color=a.color.copy(develop=DevelopColor(grading=light)))
        assertEquals(n,FinishJson.fromJson(FinishJson.toJson(n)))
    }

    @Test fun darkVignetteProtectsLinearHighlightsNotDarkAreas(){
        val white=0xffffffff.toInt();val dark=0xff383838.toInt()
        val src=IntArray(21*21){if(it%21<10) white else dark}
        val darkV=DevelopFinish(vignette=-85f,midpoint=10f,feather=35f)
        val old=src.clone();val protected=src.clone()
        SpatialDevelop.finishRows(21,21,darkV,PhotoCrop())(old,0)
        SpatialDevelop.finishRows(21,21,darkV.copy(highlightProtection=100f),PhotoCrop())(protected,0)
        assertEquals(white,protected.first())
        assertNotEquals(old.first(),protected.first())
        assertEquals(old[20],protected[20])
        val packed=FinishRecipe(color=ColorLayer(finishing=darkV.copy(highlightProtection=86f)))
        assertEquals(packed,FinishJson.fromJson(FinishJson.toJson(packed)))
    }

    @Test fun localToneControlsRespectZeroCoverageAndPersist(){
        val reference=Bitmap.createBitmap(12,4,Bitmap.Config.ARGB_8888)
        val off=LocalMask(LocalMaskKind.COLOR,contrast=65f,whites=40f,blacks=-33f,tint=25f,hue=-32f)
        val base=0xff928255.toInt()
        val values=IntArray(48){base}
        // A missing/false raster must not be given full-image adjustments.
        LocalDevelop.maskRows(listOf(off,off.copy(invert=true)),12,4)(values,reference,0)
        assertTrue(values.all{it==base})
        val raster=LocalRaster.of(12,4,ByteArray(48){i->if(i%12>=6)255.toByte() else 0})
        val m=off.copy(feather=0f,raster=raster)
        LocalDevelop.maskRows(listOf(m),12,4)(values,reference,0)
        assertTrue(values[0]==base&&values[11]!=base)
        val recipe=FinishRecipe(photoLocal=PhotoLocal(masks=listOf(m.copy(texture=-28f,dehaze=34f,denoise=65f))))
        assertEquals(recipe,FinishJson.fromJson(FinishJson.toJson(recipe)))
        assertTrue(JpegStreaming.unsupported(recipe)?.contains("大气统计")==true)
        reference.recycle()
    }
}
