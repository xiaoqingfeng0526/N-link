package com.nikonlink.app.camera.gallery

import com.nikonlink.app.camera.gallery.studio.finish.*
import org.junit.Assert.*
import org.junit.Test

class AutoOutputTest {
    private val nef = CameraFile(1, "DSC_4567.NEF", 500, 0, 1, CameraFileFormat.RAW,123456L)
    private val jpg = CameraFile(2, "DSC_4567.JPG", 100, 0, 1, CameraFileFormat.JPEG,123456L)
    private val recipe = FinishRecipe(color = ColorLayer(ColorSource.BUILTIN, BuiltinFilter.COOL_CYAN))

    @Test fun nefAloneMakesOneFilteredJpegByDefaultAndCanKeepEitherOrBoth() {
        assertEquals(AutoOutput.Mode.JPEG, AutoOutput.mode(""))
        fun from(mode: AutoOutput.Mode) = AutoOutput.plan(listOf(nef), mode, recipe).getValue(1)
        assertEquals(AutoOutput(true, false, recipe), from(AutoOutput.Mode.JPEG))
        assertEquals(AutoOutput(false, true, null), from(AutoOutput.Mode.NEF))
        assertEquals(AutoOutput(true, true, recipe), from(AutoOutput.Mode.BOTH))
    }

    @Test fun nativeJpegIsPreferredAndPairedNefCannotProduceAnExtraJpeg() {
        val pair = listOf(nef, jpg)
        assertEquals(mapOf(2 to AutoOutput(true, false, recipe)), AutoOutput.plan(pair, AutoOutput.Mode.JPEG, recipe))
        assertEquals(mapOf(1 to AutoOutput(false, true, null)), AutoOutput.plan(pair, AutoOutput.Mode.NEF, recipe))
        val both = AutoOutput.plan(pair, AutoOutput.Mode.BOTH, recipe)
        assertEquals(1, both.values.count { it.jpeg })
        assertEquals(1, both.values.count { it.nef })
        assertNull(AutoOutput.plan(pair, AutoOutput.Mode.JPEG, null).getValue(2).recipe)
        assertTrue(AutoOutput.plan(listOf(jpg), AutoOutput.Mode.NEF, recipe).isEmpty())
    }
}
