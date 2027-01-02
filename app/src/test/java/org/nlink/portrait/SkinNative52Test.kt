package org.nlink.portrait

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Rect
import android.net.Uri
import com.nikonlink.app.camera.gallery.export.CubeLut
import com.nikonlink.app.camera.gallery.studio.finish.*
import com.nikonlink.portrait.api.CancelSignal
import com.nikonlink.portrait.api.FrameKey
import com.nikonlink.portrait.api.Target
import com.nikonlink.portrait.pixelmaster.SkinGuard44
import java.util.BitSet
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(manifest=Config.NONE,sdk=[34],application=Application::class)
class SkinNative52Test {
    private val sha="a".repeat(64)
    private val guard=SkinProtection(1f,SkinProtectionMode.RESTORE,Target.SELECTED_THIS_IMAGE,sha,listOf(1))
    private val layer=PortraitLayer("textured","v1","b".repeat(64),1f,Target.SELECTED_THIS_IMAGE,
        sha,listOf(1),nativeTexture=true)
    private val look=ColorLayer(source=ColorSource.CUBE,portrait=layer,skinGuard=guard,
        aes=AesLook.former())
    private val source=FinishRecipe(color=look,export=ExportLayer(sizeMode=SizeMode.SOURCE))

    @Test fun nativeNeedsSourceAndValidatedGeometry() {
        for (smoother in listOf("textured","neutral_gray")) {
            val c=look.copy(portrait=layer.copy(algorithm=smoother))
            for (grade in listOf(c,c.copy(aes=null),c.copy(source=ColorSource.NONE),
                c.copy(source=ColorSource.BUILTIN,filter=BuiltinFilter.WARM_FILM))) {
                val recipe=source.copy(color=grade)
                assertNull(SkinProtection.reason(recipe))
                SkinGrade44.checkRecipe(recipe)
                assertNotNull(SkinProtection.reason(recipe.copy(export=ExportLayer(sizeMode=SizeMode.SOCIAL))))
                assertNotNull(SkinProtection.reason(recipe.copy(export=recipe.export.copy(ultraHdr=true))))
                assertNotNull(SkinProtection.reason(recipe.copy(color=grade.copy(reshape="pending"))))
            }
        }
        assertNotNull(SkinProtection.reason(source.copy(color=look.copy(aes=null,source=ColorSource.NONE))))
        assertNotNull(SkinProtection.reason(source.copy(color=look.copy(source=ColorSource.NP3))))
        val normal=look.copy(portrait=layer.copy(nativeTexture=false))
        assertNull(SkinProtection.reason(FinishRecipe(color=normal)))
        val portable=look.portableColor44()
        assertEquals(Target.MAIN_FACE,portable.portrait!!.target)
        assertEquals(Target.MAIN_FACE,portable.skinGuard!!.target)
        assertTrue(portable.portrait!!.nativeTexture)
    }

    @Test fun overlappingOriginalBandsCountExactlyOnceAndDiscardedAttemptCannotQualify() {
        val rows=SkinRows52(160,117)
        rows.record(0,0,80,58,80,58)
        rows.record(0,0,159,117,160,117)
        rows.record(0,71,160,46,160,117)
        repeat(3) { rows.record(0,0,160,70,160,117) }
        assertFalse(rows.complete())
        rows.record(0,62,160,19,160,117)
        assertTrue(rows.complete())
        rows.clear()
        assertFalse(rows.complete())
        assertThrows(IllegalArgumentException::class.java) { rows.record(0,99,160,19,160,117) }
        rows.record(0,0,160,117,160,117)
        assertTrue(rows.complete())
    }

    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun nativeBandThenLutFormerAndCubeRestoresOnlySelectedRetouchAcrossStripBoundary() {
        val frame=FrameKey(sha,160,96,6,"optics-off",PortraitHost.ANALYSIS)
        val owner=SkinGuard44.Owner(frame,PortraitHost.exportModelGeneration12(),guard.selection(),sha)
        val faces=listOf(4,44).mapIndexed { id,x ->
            Faces.Region(Rect(x,8,x+32,40),ByteArray(32*32){-1},.99f,id)
        }
        val field=SkinGuard44.fromRegions(owner,80,48,faces,true,CancelSignal{false})
        val ctor=SkinGrade44::class.java.declaredConstructors.single{it.parameterCount==7}
        ctor.isAccessible=true
        val skin=ctor.newInstance(Uri.EMPTY,owner,80,48,faces,BitSet(),field) as SkinGrade44
        val rows=SkinRows52(160,96)
        SkinGrade44::class.java.getDeclaredField("originalRows").apply{isAccessible=true}.set(skin,rows)
        assertSame(faces,skin.borrow(frame,owner.modelGeneration,80,48))
        assertThrows(IllegalArgumentException::class.java) { skin.borrow(frame,owner.modelGeneration+1,80,48) }
        assertThrows(IllegalArgumentException::class.java) { skin.borrow(frame,owner.modelGeneration,80,47) }
        val aes=com.nikonlink.app.camera.gallery.export.CubeLut.fromPlanarRgb(17,FloatArray(3*4913){ i->
            val index=i%4913
            when(i/4913){0->index%17*.55f;1->index/17%17*1f;else->index/289*.6f}/16f
        })
        val cube=requireNotNull(CubeLut.parse("LUT_3D_SIZE 2\n"+listOf(
            "0 0 0","0 0 1","0 1 0","0 1 1","1 0 0","1 0 1","1 1 0","1 1 1").joinToString("\n")))
        val prepared=BaseColorRuntime.Prepared(null,null,{}).also{it.former=aes}.also{it.skin44=skin}
        val original=0xffac7652.toInt()
        val retouched=0xffb07a56.toInt()
        val delta=NativePhoto.Field().apply {
            pieces.add(NativePhoto.Slice(Rect(88,16,152,80),ShortArray(64*64*3){512},1))
        }
        BaseColorRuntime.use(prepared) {
            val transform=ColorPipeline.baseTransformAt(look,cube)
            val control=ColorPipeline.baseTransformAt(look.copy(skinGuard=null),cube)
            OriginalPortrait.Band(delta,false,protectedFrame=frame).use { band ->
                for (top in listOf(0,47)) {
                    val n=if(top==0)47 else 49
                    val src=Bitmap.createBitmap(160,n,Bitmap.Config.ARGB_8888).apply {
                        setHasAlpha(false)
                        eraseColor(original)
                    }
                    val posed=band.render(src,top,1f){}
                    val expected=control(posed,0,top,160,96)
                    val graded=transform(posed,0,top,160,96)
                    val y=if(top==0)n-1 else 0
                    assertEquals(original,src.getPixel(120,y))
                    assertEquals(retouched,posed.getPixel(120,y))
                    assertNotEquals(retouched,expected.getPixel(120,y))
                    assertEquals(retouched,graded.getPixel(120,y))
                    assertEquals(expected.getPixel(30,y),graded.getPixel(30,y))
                    assertNotEquals(original,graded.getPixel(30,y))
                    assertEquals(top!=0,rows.complete())
                    graded.recycle()
                    expected.recycle()
                    posed.recycle()
                    src.recycle()
                }
            }
        }
        skin.restart()
        assertFalse(rows.complete())
        val old=Bitmap.createBitmap(160,96,Bitmap.Config.ARGB_8888)
        val dst=Bitmap.createBitmap(160,96,Bitmap.Config.ARGB_8888)
        try {
            val guide=ExportPerf.Trace("F")
            ExportPerf.record(guide) {
                ExportPerf.aesPhase(guide,"Guide") { skin.apply(guard,old,dst,0,0,160,96){} }
            }
            assertFalse(rows.complete())
            assertThrows(IllegalArgumentException::class.java) {
                skin.apply(guard.copy(selected=listOf(0)),old,dst,0,0,160,96){}
            }
            var checks=0
            assertThrows(InterruptedException::class.java) {
                skin.apply(guard,old,dst,0,0,160,96) { if(++checks==6) throw InterruptedException() }
            }
            assertFalse(rows.complete())
        } finally {
            old.recycle()
            dst.recycle()
        }
    }
}
