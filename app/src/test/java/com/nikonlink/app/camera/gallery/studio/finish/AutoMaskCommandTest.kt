package com.nikonlink.app.camera.gallery.studio.finish

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [35])
class AutoMaskCommandTest {
    @Test fun transfersParamsButNeverRasterStrokesOrCoordinates() {
        val m=LocalMask(LocalMaskKind.PERSON,start=LocalPoint(.01f,.02f),end=LocalPoint(.98f,.88f),
            strokes=listOf(LocalStroke(listOf(LocalPoint(.4f,.4f)))),
            raster=LocalRaster.of(2,2,byteArrayOf(0,3,122,255.toByte())),
            contrast=22f,tint=-33f,texture=13f,denoise=5f,exposure=.3f,invert=true)
        val cmd=AutoMaskCommand.from(m)
        assertNull(cmd.parameters.raster)
        assertTrue(cmd.parameters.strokes.isEmpty())
        assertEquals(LocalMask(LocalMaskKind.PERSON).start,cmd.parameters.start)
        assertEquals(22f,cmd.parameters.contrast)
        assertEquals(-33f,cmd.parameters.tint)
        assertEquals(13f,cmd.parameters.texture)
        assertEquals(5f,cmd.parameters.denoise)
        assertTrue(cmd.parameters.invert)
        val recipe=FinishRecipe(automaticMasks=listOf(cmd))
        val str=FinishJson.toJson(recipe).toString()
        assertFalse(str.contains("raster"))
        assertEquals(recipe,FinishJson.fromJson(JSONObject(str)))
        assertEquals(recipe,AutoStudio(enabled=true).recipe(recipe,null))
        assertEquals(FinishRecipe(),AutoStudio(enabled=true,source=StudioSource.ORIGINAL).recipe(recipe,null))
        assertThrows(IllegalArgumentException::class.java){ AutoMaskCommand(m) }
        assertThrows(IllegalArgumentException::class.java){ AutoMaskCommand.from(LocalMask(LocalMaskKind.OBJECT)) }
    }
}
