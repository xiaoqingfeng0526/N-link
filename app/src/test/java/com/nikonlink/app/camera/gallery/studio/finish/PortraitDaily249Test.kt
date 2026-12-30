package com.nikonlink.app.camera.gallery.studio.finish

import org.junit.Assert.*
import org.junit.Test

class PortraitDaily249Test {
    private fun recipe(id:String,strength:Float=.8f)=FinishRecipe(
        color=ColorLayer(portrait=PortraitLayer(id,"v","a".repeat(64),strength,com.nikonlink.portrait.api.Target.MAIN_FACE)))
    @Test fun onlyMeasuredModelIds(){
        for(id in listOf("textured","neutral_gray","face_skin_unify","wrinkles_v2","body_skin_unify","blemish_multihead")){
            val r=recipe(id)
            assertEquals(listOf(id),PortraitDaily249.ids(r))
            assertTrue(PortraitDaily249.eligible("unexpected.NEF",r))
            assertTrue(PortraitDaily249.eligible("unseen.nef",r.copy(export=ExportLayer(format=StillFormat129.PNG))))
            assertFalse(PortraitDaily249.eligible("fallback.jpeg",r))
            assertFalse(PortraitDaily249.eligible("same.nef",r.copy(export=ExportLayer(ultraHdr=true))))
        }
        assertFalse(PortraitDaily249.eligible("any.NEF",recipe("textured",0f)))
        assertTrue(PortraitDaily249.ids(recipe("face_skin_affine187")).isEmpty())
        assertTrue(PortraitDaily249.ids(FinishRecipe()).isEmpty())
        assertTrue(PortraitDaily249.ids(null).isEmpty())
    }

    @Test fun noChangeToOldOptInRoute(){
        for(id in listOf("wrinkles_v2","body_skin_unify")){
            val r=recipe(id)
            assertFalse(PortraitRoute190.eligible("stock.nef",r))
            assertTrue(PortraitDaily249.eligible("stock.nef",r))
        }
    }
}
