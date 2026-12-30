package org.nlink.portrait

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Rect
import android.net.Uri
import com.nikonlink.app.camera.gallery.studio.finish.*
import com.nikonlink.portrait.api.CancelSignal
import com.nikonlink.portrait.api.FrameKey
import com.nikonlink.portrait.api.Target
import com.nikonlink.portrait.pixelmaster.PixelMasterEngine
import com.nikonlink.portrait.pixelmaster.SkinGuard44
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.BitSet
import java.util.concurrent.CancellationException

@RunWith(RobolectricTestRunner::class)
@Config(manifest=Config.NONE,sdk=[34],application=Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NativeGuard52Test {
    private val frame=FrameKey("c".repeat(64),64,64,1,"optics-off",PortraitHost.ANALYSIS)
    private val before=0xffac7652.toInt()
    private val posed=0xffb6805c.toInt()
    private fun source()=Bitmap.createBitmap(64,16,Bitmap.Config.ARGB_8888).apply{
        setHasAlpha(false)
        eraseColor(before)
    }
    private fun field()=NativePhoto.Field().apply{
        pieces.add(NativePhoto.Slice(Rect(8,8,56,56),ShortArray(48*48*3){1280},0))
    }

    @Test fun protectedSingleUsesSameProjectedWinnerAsSkinGuard(){
        val faces=listOf(Rect(0,0,1,1),Rect(1,1,2,2)).mapIndexed{i,r->Faces.Region(r,byteArrayOf(-1),.9f,i)}
        val model=PixelMasterEngine().use{it.capabilities().single{m->m.id=="textured"}}
        val layer=PortraitLayer(model.id,model.revision,model.modelPackSha256,1f,Target.MAIN_FACE,nativeTexture=true)
        assertEquals(0,OriginalPortrait.plan24(layer,null,5,5,faces).steps.single().single().id)
        val projected=OriginalPortrait.plan24(layer,frame.copy(width=8,height=6),5,5,faces)
        assertEquals(1,projected.steps.single().single().id)
    }

    @Test fun restoreKeepsNativeRetouchOnANonzeroBandAndNeverChangesTheDecode(){
        val guard=SkinProtection(1f,SkinProtectionMode.RESTORE)
        val owner=SkinGuard44.Owner(frame,PortraitHost.exportModelGeneration12(),guard.selection())
        val regions=listOf(Faces.Region(Rect(8,8,56,56),ByteArray(48*48){-1},.99f,0))
        val matte=SkinGuard44.fromRegions(owner,64,64,regions,true,CancelSignal{false})
        val ctor=SkinGrade44::class.java.declaredConstructors.single{it.parameterCount==7}
        ctor.isAccessible=true
        val skin=ctor.newInstance(Uri.EMPTY,owner,64,64,regions,BitSet(),matte) as SkinGrade44
        val color=ColorLayer(source=ColorSource.BUILTIN,filter=BuiltinFilter.WARM_FILM,skinGuard=guard)
        val prepared=BaseColorRuntime.Prepared(null,null,{}).also{it.skin44=skin}
        val decoded=source()
        OriginalPortrait.Band(field(),false,protectedFrame=frame).use { band->
            val ref=band.render(decoded,24,1f){}
            assertNotSame(decoded,ref)
            assertFalse(ref.isMutable)
            assertEquals(posed,ref.getPixel(32,8))
            assertEquals(before,decoded.getPixel(32,8))
            BaseColorRuntime.use(prepared){
                val out=ColorPipeline.baseTransformAt(color)(ref,0,24,64,64)
                assertEquals(posed,out.getPixel(32,8))
                assertNotEquals(before,out.getPixel(0,8))
                assertEquals(before,ref.getPixel(0,8))
                assertEquals(posed,ref.getPixel(32,8))
                out.recycle()
            }
            ref.recycle()
            assertEquals(before,decoded.getPixel(32,8))
        }
        decoded.recycle()
    }

    @Test fun bypassCancelAndWrongFrameCannotPublishOrOverwriteDecodedPixels(){
        val decoded=source()
        OriginalPortrait.Band(field(),false,protectedFrame=frame).use{band->
            val bypass=band.render(decoded,24,0f){}
            assertNotSame(decoded,bypass)
            assertFalse(bypass.isMutable)
            assertEquals(before,bypass.getPixel(32,8))
            bypass.recycle()
            assertTrue(runCatching{band.render(decoded,49,1f){}}.isFailure)
            var checks=0
            val failure=runCatching{band.render(decoded,24,1f){
                if(++checks==5)throw CancellationException()
            }}.exceptionOrNull()
            assertTrue(failure is CancellationException)
            assertFalse(decoded.isRecycled)
            assertEquals(before,decoded.getPixel(32,8))
        }
        OriginalPortrait.Band(null,false,epoch=-1,protectedFrame=frame).use{stale->
            assertTrue(runCatching{stale.render(decoded,0,0f){}}.isFailure)
        }
        decoded.recycle()
    }

    @Test fun opaqueRotationIsAcceptedButTransparentInputIsNeverFlattened(){
        val decoded=source().apply{setHasAlpha(true)}
        OriginalPortrait.Band(field(),false,protectedFrame=frame).use{band->
            val reference=band.render(decoded,24,1f){}
            assertFalse(reference.hasAlpha())
            assertEquals(posed,reference.getPixel(32,8))
            reference.recycle()
            decoded.setPixel(32,8,0)
            assertTrue(runCatching{band.render(decoded,24,1f){}}.isFailure)
            assertEquals(0,decoded.getPixel(32,8))
        }
        decoded.recycle()
    }

    @Test fun rotatedReadRejectsUnexpectedDecodeExtentAndReleasesIt(){
        val decoded=source()
        val bad=object:NativePhoto.Source{
            override fun width()=64
            override fun height()=64
            override fun read(q:Rect)=decoded
        }
        assertTrue(runCatching{NativePhoto.Upright(bad,6).read(Rect(0,0,32,16))}.isFailure)
        assertTrue(decoded.isRecycled)
    }
}
