package com.nikonlink.app.camera.gallery.studio.finish

import org.junit.Assert.*
import org.junit.Test

class P0AdaptiveStreamBudgetTest {
    @Test fun boundedNativeTilesPermit45mpWhileKeepingAdaptiveToneUnchanged() {
        val w=5504;val h=8256
        val recipe=FinishRecipe(export=ExportLayer(sizeMode=SizeMode.SOURCE),
            layout=LayoutLayer(formatId="WHITE_BORDER"),color=ColorLayer(detail=DevelopDetail(clarity=18f,sharpness=22f)))
        val high=requireNotNull(JpegStreaming.planned(w,h,recipe,170L shl 20,variant="C"))
        val low=requireNotNull(JpegStreaming.planned(w,h,recipe,107L shl 20,variant="C"))
        assertEquals(96,high.rows)
        assertTrue(high.rolling&&low.rolling)
        assertTrue(low.rows<high.rows||low.columns<high.columns)
        assertTrue(low.peakBytes<=107L shl 20)
        val adaptive=recipe.copy(color=recipe.color.copy(adjust=Adjust(basic=BasicAdjust(highlights=-25f))))
        val a=JpegStreaming.planned(w,h,adaptive,170L shl 20,variant="C")
        if(a!=null){assertFalse(a.rolling);assertEquals(96,a.rows)}
        assertNull(JpegStreaming.planned(w,h,recipe,30L shl 20,variant="C"))
    }
}
