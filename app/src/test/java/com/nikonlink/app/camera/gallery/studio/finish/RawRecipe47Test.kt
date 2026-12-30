package com.nikonlink.app.camera.gallery.studio.finish

import com.nikonlink.app.shared.data.PhotoEdit
import com.nikonlink.app.camera.gallery.shaOfStream47
import com.nikonlink.portrait.api.Target
import org.junit.Assert.*
import org.junit.Test

class RawRecipe47Test {
    private val sky=LocalMask(LocalMaskKind.SKY,exposure=.55f,modelTag="sky.12",raster=LocalRaster(1,1,"a"))
    private val radial=LocalMask(LocalMaskKind.RADIAL,exposure=-.5f)
    private val jpeg=FinishRecipe(color=ColorLayer(rawDevelop=RawDevelopMode.CAMERA_REFERENCE,
        adjust=Adjust(contrast=11f), aes=AesLook(AesStyle.STEP.wireId,.8f,.9f),
        portrait=PortraitLayer("textured","1","a".repeat(64),.62f)),
        photoLocal=PhotoLocal(masks=listOf(radial,sky)),
        photoCrop=PhotoCrop(left=.2f,turns=1),meta=RecipeMeta(fingerprint="stale"))
    @Test fun sourceAndExistingRaw() {
        val saved=PhotoEdit("camera","automatic")
        val current=PhotoEdit("media","manual")
        assertEquals(current,RawRecipe47.source(current,saved,null))
        assertEquals(saved,RawRecipe47.source(current,saved,"camera"))
        assertEquals(saved,RawRecipe47.source(current.copy(revision=0),saved,null))
        assertNull(RawRecipe47.source(null,null,null))
        assertNull(RawRecipe47.first("nef",PhotoEdit("nef","edited"),"new"))
        val copied=RawRecipe47.first("nef",PhotoEdit("nef","",0,0,4,true),"new")!!
        assertTrue(copied.pending&&copied.favorite)
        assertEquals(4,copied.stars)
        assertNull(RawRecipe47.first("nef",copied,"changed"))
    }
    @Test fun openingPublishedOriginalIsReadOnlyAndVerifiesBothSources(){
        val bytes=ByteArray(260000){it.toByte()}
        val expected=shaOfStream47(bytes.inputStream())
        bytes[bytes.lastIndex]=42
        val replacement=shaOfStream47(bytes.inputStream())
        val owned=PhotoEdit("file://owned","resolved",revision=2)
        val published=PhotoEdit("content://original","public manual")
        fun allow(p:PhotoEdit?=null,o:PhotoEdit?=owned,a:String=expected,b:String=expected)=
            RawRecipe47.aliasAllowed(p,o,expected,a,b)
        assertTrue(allow())
        assertTrue(allow(published.copy(revision=0,stars=3)))
        assertFalse(allow(published))
        assertFalse(allow(o=null))
        assertFalse(allow(o=owned.copy(revision=0)))
        assertFalse(allow(a=replacement))
        assertFalse(allow(b=replacement))
        assertFalse(allow(a=replacement,b=replacement))
        assertFalse(RawRecipe47.shouldFlush(FinishRecipe()))
        assertFalse(RawRecipe47.shouldFlush(FinishRecipe(meta=RecipeMeta(displayName="临时代理"))))
        assertTrue(RawRecipe47.shouldFlush(jpeg))
        assertEquals(owned,RawRecipe47.source(null,owned,null))
    }
    @Test fun semanticallyReconstructAndRetainOrder() {
        val p=RawRecipe47.plan(jpeg,true)
        assertTrue(p.draft.photoLocal.masks.isEmpty())
        assertNull(p.draft.automaticMasks.single().parameters.raster)
        assertThrows(IllegalArgumentException::class.java){p.rebuild(emptyList())}
        val fresh=sky.copy(raster=LocalRaster(1,1,"b"))
        val output=p.rebuild(listOf(fresh))
        assertEquals(listOf(radial,fresh),output.photoLocal.masks)
        assertEquals(jpeg.photoCrop,output.photoCrop)
        assertEquals(jpeg.color.copy(rawDevelop=RawDevelopMode.LINEAR),output.color)
        assertTrue(output.automaticMasks.isEmpty()&&output.meta.fingerprint.isEmpty())
        assertNotEquals(jpeg.photoLocal.masks,output.photoLocal.masks)
    }
    @Test fun geometryAndMismatch() {
        val source=RawRecipe47.Frame(4000,6000,6)
        val raw=RawRecipe47.Frame(4040,6064,6)
        assertTrue(RawRecipe47.compatible(source,raw))
        assertFalse(RawRecipe47.compatible(source,raw.copy(orientation=8)))
        assertFalse(RawRecipe47.compatible(source,raw.copy(width=4900)))
        assertFalse(RawRecipe47.compatible(source,raw.copy(width=0)))
        assertThrows(IllegalArgumentException::class.java){RawRecipe47.plan(jpeg,false)}
        assertNotNull(RawRecipe47.plan(FinishRecipe(),false))
    }
    @Test fun noStaleFaceObjectOrColor() {
        for(kind in listOf(LocalMaskKind.OBJECT,LocalMaskKind.COLOR,LocalMaskKind.BRUSH)){
            val bad=jpeg.copy(photoLocal=PhotoLocal(masks=listOf(sky.copy(kind=kind))))
            assertThrows(IllegalArgumentException::class.java){RawRecipe47.plan(bad,true)}
        }
        val chosen=jpeg.color.portrait!!.copy(target=Target.SELECTED_THIS_IMAGE,
            selectedSource="1".repeat(64),selected=listOf(1))
        assertThrows(IllegalArgumentException::class.java){RawRecipe47.plan(jpeg.copy(color=jpeg.color.copy(portrait=chosen)),true)}
        val base=StaticColorBase("","a","b",1f,StaticBaseScope.SOURCE)
        assertThrows(IllegalArgumentException::class.java){RawRecipe47.plan(jpeg.copy(color=jpeg.color.copy(staticBase=base)),true)}
    }
    @Test fun preserveFrozenRequestAndDoNotOverwriteManual() {
        val request=FinishRecipe(automaticMasks=listOf(AutoMaskCommand.from(sky)))
        val actual=request.copy(photoLocal=PhotoLocal(masks=listOf(sky)))
        val value=RawRecipe47.applied(request,request,actual)!!
        assertEquals(sky,value.photoLocal.masks.single())
        assertTrue(value.automaticMasks.isEmpty())
        assertNotNull(RawRecipe47.plan(value,true).draft.automaticMasks.single())
        assertNull(RawRecipe47.applied(value,request,actual))
        assertNull(RawRecipe47.applied(request.copy(color=jpeg.color),request,actual))
        assertEquals(1,request.automaticMasks.size)
    }
}
