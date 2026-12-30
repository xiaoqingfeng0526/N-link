package com.nikonlink.app.camera.gallery.studio.finish

import org.junit.Assert.*
import org.junit.Test

class AutoStudioSourceTest {
    @Test fun allModesShareAResolutionAndFixedCancellationIsNoOp() {
        fun tweak(amount:Float)=FinishRecipe(color=ColorLayer(adjust=Adjust(brightness=amount)))
        val applied=tweak(.25f)
        val fixed=tweak(.5f)
        val previous=tweak(-.5f)
        val output=ExportLayer(jpegQuality=83)
        val config=AutoStudio(enabled=true,output=output)
        assertSame(config,config.choose(StudioSource.FIXED))
        for ((mode,expected) in listOf(StudioSource.CURRENT to applied, StudioSource.FIXED to fixed,
            StudioSource.PREVIOUS to previous, StudioSource.ORIGINAL to FinishRecipe())) {
            val selected=config.choose(mode,fixed.takeIf { mode==StudioSource.FIXED })
            assertEquals(expected.copy(export=output),selected.preview(applied,previous))
            assertEquals(selected.preview(applied,previous),selected.recipe(applied,previous))
            assertEquals(expected.copy(export=output),selected.copy(enabled=false).preview(applied,previous))
            assertNull(selected.copy(enabled=false).recipe(applied,previous))
        }
        assertNull(config.choose(StudioSource.PREVIOUS).preview(applied,null))
    }
}
