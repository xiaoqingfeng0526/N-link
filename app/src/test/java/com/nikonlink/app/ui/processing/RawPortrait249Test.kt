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
class RawPortrait249Test {
    @Test fun onlyLinearAtSameGrid(){
        val b=Bitmap.createBitmap(4,6,Bitmap.Config.ARGB_8888)
        val uri=Uri.parse("file:///local.nef")
        val d=FinishIo.Decoded(b,FinishPhoto(ExportFrame.ExifSummary(null,null,null,null,null,null),"","local.NEF"),"",1f,"",1280,
            rawPreview=NikonRaw.Preview(4,6,FloatArray(72)),sourceUri=uri)
        try{
            assertTrue(portraitSource249(d,uri,true,true,true))
            assertFalse(portraitSource249(d,uri,false,true,true))
            assertFalse(portraitSource249(d,uri,true,true,false))
            assertFalse(portraitSource249(d.copy(rawPreview=null),uri,true,true,true))
            assertFalse(portraitSource249(d.copy(rawPreview=NikonRaw.Preview(6,4,FloatArray(72))),uri,true,true,true))
            assertFalse(portraitSource249(d.copy(editorOffline=true),uri,true,true,true))
            assertFalse(portraitSource249(d.copy(photo=d.photo.copy(filename="sample.jpg")),uri,true,true,true))
            assertFalse(portraitSource249(d.copy(rawDeveloped=true),uri,true,true,true))
        }finally{b.recycle()}
    }
}
