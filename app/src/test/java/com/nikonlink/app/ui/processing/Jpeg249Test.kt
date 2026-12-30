package com.nikonlink.app.ui.processing

import android.graphics.Bitmap
import android.net.Uri
import com.nikonlink.app.camera.gallery.export.ExportFrame
import com.nikonlink.app.camera.gallery.studio.finish.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34],manifest=Config.NONE,application=android.app.Application::class)
class Jpeg249Test {
    private val layer=PortraitLayer("textured","1","c".repeat(64),.5f)
    private val base=FinishRecipe(color=ColorLayer(portrait=layer))
    @Test fun activeGalleryOnly(){
        val b=Bitmap.createBitmap(4,6,Bitmap.Config.ARGB_8888)
        val uri=Uri.parse("content://media/external/images/media/92")
        val d=FinishIo.Decoded(b,FinishPhoto(ExportFrame.ExifSummary(null,null,null,null,null,null),"","f.JpEg"),"",1f,"",1280,sourceUri=uri)
        try {
            for(flag in listOf(true,false))for(gallery in listOf(true,false))for(manual in listOf(true,false))
                assertEquals(flag&&gallery&&manual,portraitSource249(d,uri,flag,gallery,manual))
            assertFalse(portraitSource249(d,Uri.EMPTY,true,true,true))
            assertFalse(portraitSource249(d.copy(editorOffline=true),uri,true,true,true))
            assertFalse(portraitSource249(d.copy(rawDeveloped=true),uri,true,true,true))
            assertFalse(portraitSource249(d.copy(photo=d.photo.copy(filename="f.NEF")),uri,true,true,true))
        } finally { b.recycle() }
        assertFalse(portraitSource249(d,uri,true,true,true))
    }
    @Test fun onlyPortraitNoLookNoLayoutNoNativeNoHdr(){
        assertTrue(portraitRecipe249(base))
        for(c in listOf(ColorLayer(),ColorLayer(portrait=layer.copy(strength=0f)),ColorLayer(portrait=layer.copy(nativeTexture=true)),
            ColorLayer(portrait=layer.copy(algorithm="body_skin_unify",target=com.nikonlink.portrait.api.Target.MAIN_FACE)),
            base.color.copy(source=ColorSource.CUBE),base.color.copy(reshape="x"),
            base.color.copy(adjust=Adjust(basic=BasicAdjust(exposure=.5f)))))assertFalse(portraitRecipe249(base.copy(color=c)))
        assertFalse(portraitRecipe249(base.copy(export=base.export.copy(ultraHdr=true))))
    }
}
