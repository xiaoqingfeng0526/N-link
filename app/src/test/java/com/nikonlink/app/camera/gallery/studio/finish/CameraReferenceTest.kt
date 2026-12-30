package com.nikonlink.app.camera.gallery.studio.finish

import org.junit.Assert.*
import org.junit.Test

class CameraReferenceTest {
    @Test fun noThumbnailUsesPinnedBrightnessFallbackNotFakeColorProfile() {
        val ref=CameraReference.derive(16,12,FloatArray(16*12*3){.1f},null)
        assertEquals(1f,ref.chroma,0f)
        assertTrue(ref.source.contains("不可用"))
        val pixel=ref.display(.1,.1,.1)
        assertEquals(.906332,pixel.r,.0004)
        assertEquals(pixel.r,pixel.g,.000004)
        assertEquals(pixel.g,pixel.b,.000004)
        assertTrue(ref.display(1.6,1.6,1.6).r>.99)
    }
}