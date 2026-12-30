package com.nikonlink.app.camera.gallery.studio.finish

import com.nikonlink.app.camera.liveview.MonitorLooks47
import com.nikonlink.app.ui.processing.onlyLook47
import com.nikonlink.app.ui.processing.stacked47
import com.nikonlink.app.ui.processing.withLook47
import org.junit.Assert.*
import org.junit.Test
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@org.junit.runner.RunWith(RobolectricTestRunner::class)
@Config(manifest=Config.NONE,sdk=[34],application=android.app.Application::class)
class ColorStack48Test {
    private val lut=ColorLayer(source=ColorSource.CUBE,cubePath="fixture.cube",cubeSha256="b".repeat(64))
    private val ai=ColorLayer(aes=AesLook(AesStyle.FLUX.wireId,.65f,.3f),adjust=Adjust(brightness=.2f))
    private val combined=FinishRecipe(color=ai.withLook47(lut))
    private val aiOnly=FinishRecipe(color=ai)

    @Test fun allSourceWarningsMatchAdmittedRecipe(){
        for(source in StudioSource.entries)for(fixed in listOf(combined,aiOnly))
        for(current in listOf(combined,aiOnly))for(previous in listOf(combined,aiOnly,null)){
            val on=AutoStudio(true,source,fixed)
            val expected=when(source){
                StudioSource.FIXED->fixed
                StudioSource.CURRENT->current
                StudioSource.PREVIOUS->previous
                StudioSource.ORIGINAL->FinishRecipe()
            }
            val off=on.copy(enabled=false)
            assertNull(off.recipe(current,previous))
            val admitted=on.recipe(current,previous)
            assertEquals(admitted,off.preview(current,previous))
            assertEquals(expected==combined,admitted?.color?.stacked47()==true)
            assertEquals(expected?.color?.aes,admitted?.color?.aes)
            assertEquals(expected?.color?.cubeSha256,admitted?.color?.cubeSha256)
        }
    }

    @Test fun savedRecipeAndBothMonitorPathsLeaveOriginalIntact(){
        for(style in AesStyle.entries){
            val base=combined.color.copy(aes=AesLook(style.wireId,.7f,.2f))
            val saved=FinishJson.readColorLayer(FinishJson.toJson(base))
            assertTrue(saved.stacked47())
            for(video in listOf(false,true)){
                val display=MonitorLooks47.photographic(saved,video)
                assertEquals(lut,display)
                assertNull(display!!.aes)
                assertFalse(display.stacked47())
            }
            assertEquals(base,saved)
            assertEquals(lut,saved.onlyLook47())
            assertEquals(saved.aes,saved.withLook47(ColorLayer()).aes)
        }
    }
}
