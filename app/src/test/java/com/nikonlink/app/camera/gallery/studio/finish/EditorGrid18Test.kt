package com.nikonlink.app.camera.gallery.studio.finish

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EditorGrid18Test {
    @Test fun acceptsOnlyExactSampling(){
        assertTrue(EditorGrid18.geometry(6000,4000,1500,1000,1))
        assertTrue(EditorGrid18.geometry(5504,8256,1376,2064,1))
        assertFalse(EditorGrid18.geometry(5504,8256,2064,1376,1))
        assertFalse(EditorGrid18.geometry(6001,4000,1500,1000,1))
        assertFalse(EditorGrid18.geometry(6000,4000,1280,853,1))
        assertFalse(EditorGrid18.geometry(1024,768,1024,768,1))
        for(o in 2..8)assertFalse(EditorGrid18.geometry(6000,4000,1500,1000,o))
    }
    @Test fun bypassesUnqualifiedCombinations(){
        val base=FinishRecipe()
        assertTrue(EditorGrid18.eligible(base))
        val full=base.copy(photoLocal=PhotoLocal(masks=listOf(LocalMask(LocalMaskKind.LINEAR,exposure=.25f))))
        assertTrue(EditorGrid18.eligible(full))
        assertFalse(EditorGrid18.eligible(base.copy(export=base.export.copy(ultraHdr=true))))
        assertFalse(EditorGrid18.eligible(base.copy(photoLocal=PhotoLocal(masks=listOf(LocalMask(LocalMaskKind.BRUSH))))))
    }
}
