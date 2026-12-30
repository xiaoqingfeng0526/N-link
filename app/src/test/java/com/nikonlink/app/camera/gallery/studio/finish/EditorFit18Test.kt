package com.nikonlink.app.camera.gallery.studio.finish

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EditorFit18Test {
    @Test fun fractionalEdgeOnly(){
        val small=checkNotNull(EditorFit18.uv(6000,4000,1280,853))
        val big=checkNotNull(EditorFit18.uv(5504,8256,853,1280))
        assertEquals(1f,small.first,0f)
        assertEquals(1f,big.second,0f)
        assertEquals(1f/3f,(small.second-1f)*853f,.0001f)
        assertEquals(big.first,small.second,0f)
        assertNull(EditorFit18.uv(4096,4096,1280,1280))
        assertNull(EditorFit18.uv(5504,8256,1280,853))
        assertNull(EditorFit18.uv(5504,8256,1707,2560))
    }
}
