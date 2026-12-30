package com.nikonlink.app.camera.gallery.studio.finish
import org.junit.Assert.*
import org.junit.Test

class AesGuidedRawBandPlanTest {
    private val w=8280
    private val h=5520
    private val perRow=w.toLong()*14
    private val r=FinishRecipe(color=ColorLayer(aes=AesLook("firered_edit_v1p1",.7f,.85f),
        adjust=Adjust(basic=BasicAdjust(highlights=-38f,shadows=28f))),
        export=ExportLayer(sizeMode=SizeMode.SOURCE))
    private fun fit(k:Int)=JpegStreaming.required(w,h,r,k)+k*perRow
    private fun plan(cap:Long,explicit:Boolean=false,recipe:FinishRecipe=r,qualify:Boolean=true)=
        JpegStreaming.planned(w,h,recipe,cap,96,"F",explicit,qualify,perRow)
    @Test fun recomputesPerRowReserveBeforeChoosingRowsAndFailsBelowEight() {
        assertTrue(JpegStreaming.canResizeGuidedRaw(r))
        assertEquals(96,plan(fit(96))?.rows)
        assertEquals(48,plan(fit(96)-1)?.rows)
        assertEquals(48,plan(fit(48))?.rows)
        assertEquals(24,plan(fit(48)-1)?.rows)
        assertEquals(24,plan(fit(24))?.rows)
        for((higher,lower) in listOf(24 to 16,16 to 12,12 to 8)){
            assertTrue(fit(higher)>fit(lower))
            assertEquals(lower,plan(fit(higher)-1)?.rows)
            assertEquals(lower,plan(fit(lower))?.rows)
        }
        assertNull(plan(fit(8)-1))
        assertNull(JpegStreaming.planned(w,h,r,fit(24)-1,24,"F",true,true,perRow))
    }
    @Test fun exactOverrideAndExistingNonqualifiedGeometryRemainFixed() {
        assertNull(plan(fit(96)-1,explicit=true))
        assertNull(plan(fit(96)-1,qualify=false))
        assertFalse(JpegStreaming.canResizeGuidedRaw(r.copy(photoCrop=PhotoCrop(.1f,.1f,1f,1f))))
        assertFalse(JpegStreaming.canResizeGuidedRaw(r.copy(export=r.export.copy(ultraHdr=true))))
        assertFalse(JpegStreaming.canResizeGuidedRaw(r.copy(color=r.color.copy(detail=DevelopDetail(sharpness=2f)))))
    }
}
