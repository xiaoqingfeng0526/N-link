package com.nikonlink.app.camera.gallery.studio.finish

import org.junit.Assert.*
import org.junit.Test

class OriginalSdrPointColor22Test {
    private fun color()=ColorLayer(source=ColorSource.CUBE,cubePath="owned-test.cube",
        cubeSha256="a".repeat(64), adjust=Adjust(brightness=.13f,contrast=-.15f,saturation=.18f,
            basic=BasicAdjust(temperature=18f,tint=-11f,exposure=.22f)))

    @Test fun admitsOnlyPinnedOrdinaryBoundedPointColor() {
        val c=color()
        assertTrue(OriginalSdrPointColor21.eligible(c))
        assertTrue(OriginalSdrPointColor21.eligible(ColorLayer()))
        assertFalse(OriginalSdrPointColor21.eligible(c.copy(cubeSha256="")))
        assertFalse(OriginalSdrPointColor21.eligible(c.copy(cubePath="")))
        assertFalse(OriginalSdrPointColor21.eligible(c.copy(source=ColorSource.NP3)))
        assertFalse(OriginalSdrPointColor21.eligible(c.copy(source=ColorSource.BUILTIN)))
        assertFalse(OriginalSdrPointColor21.eligible(c.copy(source=ColorSource.NONE)))
        assertFalse(OriginalSdrPointColor21.eligible(c.copy(crossModel=true)))
        assertFalse(OriginalSdrPointColor21.eligible(c.copy(aes=AesLook("flux2_dev",.5f,.8f))))
    }

    @Test fun rejectsGuideSpatialInvalidAndNonfiniteInputs() {
        val c=color()
        assertFalse(OriginalSdrPointColor21.eligible(c.copy(detail=DevelopDetail(clarity=12f))))
        val a=c.adjust
        for(b in listOf(
            a.basic.copy(exposure=Float.NaN),a.basic.copy(temperature=Float.POSITIVE_INFINITY),
            a.basic.copy(exposure=7f),a.basic.copy(shadows=10f),a.basic.copy(highlights=-20f),
            a.basic.copy(vibrance=9f),a.basic.copy(whites=1f))) {
            assertFalse(OriginalSdrPointColor21.eligible(c.copy(adjust=a.copy(basic=b))))
        }
        assertFalse(OriginalSdrPointColor21.eligible(c.copy(adjust=a.copy(brightness=-1.01f))))
    }
}


