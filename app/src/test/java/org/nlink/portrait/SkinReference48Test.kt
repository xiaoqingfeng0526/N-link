package org.nlink.portrait

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Rect
import android.net.Uri
import com.nikonlink.app.camera.gallery.studio.finish.*
import com.nikonlink.portrait.api.CancelSignal
import com.nikonlink.portrait.api.FrameKey
import com.nikonlink.portrait.pixelmaster.SkinGuard44
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.BitSet

@RunWith(RobolectricTestRunner::class)
@Config(manifest=Config.NONE,sdk=[34],application=Application::class)
class SkinReference48Test {
    @org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
    @Test fun restoreUsesRetouchedPixelsBeforeLutFormerAndPhotographicLutEvenOnDragHit(){
        val frame=FrameKey("a".repeat(64),64,64,1,"optics-off",PortraitHost.ANALYSIS)
        val guard=SkinProtection(1f,SkinProtectionMode.RESTORE)
        val owner=SkinGuard44.Owner(frame,PortraitHost.exportModelGeneration12(),guard.selection())
        val region=Faces.Region(Rect(8,8,56,56),ByteArray(48*48){-1},.99f,0)
        val field=SkinGuard44.fromRegions(owner,64,64,listOf(region),true,CancelSignal{false})
        val ctor=SkinGrade44::class.java.declaredConstructors.single{it.parameterCount==7}
        ctor.isAccessible=true
        val skin=ctor.newInstance(Uri.EMPTY,owner,64,64,listOf(region),BitSet(),field) as SkinGrade44
        val aes=com.nikonlink.app.camera.gallery.export.CubeLut.fromPlanarRgb(17,FloatArray(3*4913){ i->
            val index=i%4913
            when(i/4913){0->index%17*.55f;1->index/17%17*1f;else->index/289*.6f}/16f
        })
        val color=ColorLayer(source=ColorSource.BUILTIN,filter=BuiltinFilter.WARM_FILM,
            aes=AesLook.former(),skinGuard=guard)
        val pixel=0xffac7652.toInt()
        val posed=Bitmap.createBitmap(64,64,Bitmap.Config.ARGB_8888).apply{eraseColor(pixel)}
        val memo=SkinPrefix45 { 128L shl 20 }
        val prepared=BaseColorRuntime.Prepared(null,null,{}).also{it.former=aes}.also{it.skin44=skin}
        BaseColorRuntime.use(prepared){
            assertTrue(memo.bind(posed,color,prepared,null))
            prepared.prefix45=memo
            val op=ColorPipeline.baseTransform(color)
            repeat(2){
                val out=op(posed)
                assertEquals(pixel,out.getPixel(32,32))
                assertNotEquals(pixel,out.getPixel(0,0))
                assertEquals(pixel,posed.getPixel(0,0))
                assertNotNull(memo.current())
                out.recycle()
            }
            memo.clear()
            assertFalse(posed.isRecycled)
            val only=color.copy(source=ColorSource.NONE,filter=BuiltinFilter.NONE)
            assertNull(SkinProtection.reason(only))
            val out=ColorPipeline.base(posed,only)
            assertEquals(pixel,out.getPixel(32,32))
            assertNotEquals(pixel,out.getPixel(0,0))
            out.recycle()
        }
        posed.recycle()
    }
}
