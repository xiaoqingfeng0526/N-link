package com.nikonlink.app.camera.gallery.studio.finish

import org.junit.Assert.*
import org.junit.Test

class RawPoint138Test {
    private val basic=BasicAdjust(exposure=.5f)
    private val color=ColorLayer(adjust=Adjust(basic=basic))
    private val source=FinishRecipe(color=color,export=ExportLayer(sizeMode=SizeMode.SOURCE))
    @Test fun orientationsAndExtent(){
        for(f in -1..8)assertEquals(f in listOf(0,3,5,6),RawPoint138.prepare(source,8288,5520,f)!=null)
        for((w,h) in listOf(21 to 3000,3000 to 21,12001 to 100,100 to 12001,8000 to 9000,Int.MAX_VALUE to 1))
            assertNull(RawPoint138.prepare(source,w,h,0))
    }
    @Test fun sourceOnly(){
        assertTrue(RawPoint138.accepts(source))
        assertTrue(RawPoint138.accepts(source.copy(export=source.export.copy(format=StillFormat129.PNG))))
        assertFalse(RawPoint138.accepts(source.copy(color=ColorLayer())))
        val unsupported=listOf(
            source.copy(version=2),source.copy(export=ExportLayer()),source.copy(export=source.export.copy(ultraHdr=true)),
            source.copy(export=source.export.copy(hdrHighlights=.01f)),source.copy(photoCrop=PhotoCrop(turns=1)),
            source.copy(photoCrop=PhotoCrop(flipX=true)),source.copy(photoCrop=PhotoCrop(right=.95f)),
            source.copy(marks=MarksLayer(exifPlate=true)),source.copy(layout=LayoutLayer(rounded=true)),
            source.copy(automaticMasks=listOf(AutoMaskCommand(LocalMask(LocalMaskKind.SUBJECT,exposure=.3f)))),
            source.copy(photoLocal=PhotoLocal(masks=listOf(LocalMask(LocalMaskKind.RADIAL,exposure=.3f)))),
            source.copy(photoLocal=PhotoLocal(repairs=listOf(LocalRepair(LocalRepairKind.HEAL,
                LocalStroke(listOf(LocalPoint(.5f,.5f))))))))
        unsupported.forEach {assertFalse(RawPoint138.accepts(it))}
    }
    @Test fun rejectsUnsupportedCombinationEvenWithExposure(){
        val unsupported=listOf(
            color.copy(rawDevelop=RawDevelopMode.CAMERA_REFERENCE),color.copy(filter=BuiltinFilter.WARM_FILM),
            color.copy(source=ColorSource.NP3),color.copy(source=ColorSource.CUBE),
            color.copy(cubePath="stale"),color.copy(crossModel=true),
            color.copy(detail=DevelopDetail(texture=.4f)),color.copy(detail=DevelopDetail(sharpness=2f)),
            color.copy(detail=DevelopDetail(dehaze=.1f)),color.copy(develop=DevelopColor(monochrome=true)),
            color.copy(finishing=DevelopFinish(grain=3f)),color.copy(reshape="warp"),
            color.copy(aes=AesLook(AesStyle.FLUX.wireId)),color.copy(skinGuard=SkinProtection(.5f)),
            color.copy(portrait=PortraitLayer("textured","r","a".repeat(64),.2f)),
            color.copy(staticBase=StaticColorBase("a","a","a",1f,StaticBaseScope.SOURCE)))
        unsupported.forEach {assertFalse(RawPoint138.accepts(source.copy(color=it)))}
    }
    @Test fun rejectsGuideAndInvalidControls(){
        for(b in listOf(basic.copy(shadows=.00001f),basic.copy(highlights=-1f),
            basic.copy(exposure=Float.NaN),basic.copy(temperature=Float.POSITIVE_INFINITY),
            basic.copy(exposure=5.001f),basic.copy(sample=BalanceSample(0f,1f,1f))))
            assertFalse(RawPoint138.accepts(source.copy(color=color.copy(adjust=Adjust(basic=b)))))
        assertFalse(RawPoint138.accepts(source.copy(color=color.copy(adjust=Adjust(brightness=Float.NaN)))))
    }
    @Test fun oversizeFailsBeforeRead(){
        val r=checkNotNull(RawPoint138.prepare(source,8288,5520,0))
        for(box in listOf(EditorRegionGeometry.Box(0,0,2049,2048),EditorRegionGeometry.Box(8287,1,8289,2))){
            var read=false
            val failure=runCatching{r.render(box,0,{}){ read=true; error("unexpected read") }}.exceptionOrNull()
            assertFalse(read)
            assertTrue(failure is IllegalArgumentException)
        }
    }
}
