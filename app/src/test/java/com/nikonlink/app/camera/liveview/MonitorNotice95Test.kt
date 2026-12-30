package com.nikonlink.app.camera.liveview

import com.nikonlink.app.camera.gallery.studio.finish.*
import org.junit.Assert.*
import org.junit.Test

class MonitorNotice95Test {
    private val fixed=ColorLayer(source=ColorSource.CUBE,cubePath="sample.cube",cubeSha256="a".repeat(64))
    private val stack=fixed.copy(aes=AesLook("test",1f))
    @Test fun liveLookAlwaysDropsTheAiLayerAndLeavesTheOriginalRecipeAlone() {
        for(video in listOf(true,false)){
            val monitor=MonitorLooks47.photographic(stack,video)
            assertEquals(fixed,monitor)
            assertNull(monitor?.aes)
            assertTrue(stack.aes?.active==true)
        }
    }
    @Test fun noticesMatchResolvedSourceAndCurrentSettings() {
        for(src in listOf(StudioSource.FIXED,StudioSource.CURRENT)){
            val text=MonitorLooks47.notice95(true,src,stack,fixed)
            assertTrue("先 AI 调色" in text && "同一 LUT" in text)
            assertFalse("同一 LUT" in MonitorLooks47.notice95(true,src,stack,fixed.copy(cubeSha256="b".repeat(64))))
            assertTrue("只套一次" in MonitorLooks47.notice95(true,src,fixed,fixed))
            assertFalse("AI" in MonitorLooks47.notice95(true,src,fixed.copy(aes=AesLook("test",0f)),fixed))
            assertFalse("AI" in MonitorLooks47.notice95(false,src,stack,fixed))
        }
        assertFalse("AI" in MonitorLooks47.notice95(true,StudioSource.ORIGINAL,stack,fixed))
        assertTrue("沿用" in MonitorLooks47.notice95(true,StudioSource.PREVIOUS,stack,fixed))
    }
}
