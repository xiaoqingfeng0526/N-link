package com.nikonlink.app.ui.processing

import com.nikonlink.app.camera.gallery.studio.finish.PortraitLayer
import com.nikonlink.portrait.api.Face
import com.nikonlink.portrait.api.RectPx
import com.nikonlink.portrait.api.Target
import org.junit.Assert.*
import org.junit.Test

class People282ControlsTest {
    private val sha="a".repeat(64)
    private val texture=PortraitLayer("textured","test",sha,.2f,Target.MAIN_FACE)
    private val face=Face(0,RectPx(30,20,70,90),.99f)

    @Test fun pickerUsesDetectorIdsAndNeverGuessesAnOverlap() {
        val other=Face(9,RectPx(95,20,70,90),.98f)
        val faces=listOf(face,other)
        assertEquals(0,hitPerson282(faces,30f,20f))
        assertEquals(9,hitPerson282(faces,100f,32f))
        assertNull(hitPerson282(faces,96f,23f))
        assertNull(hitPerson282(faces,74f,110f))
        assertNull(hitPerson282(faces,1f,1f))
    }

    @Test fun bindingKeepsEffectsButNeverStoresAnOldFaceOrSource() {
        val chosen=texture.select183(sha,listOf(face),listOf(0)).copy(minFacePercent=10)
        val stack=PortraitLayer.combine(listOf(chosen,texture.copy(algorithm="face_skin_unify",strength=.6f)))
        val preset=requireNotNull(portraitForPerson282(stack))
        assertEquals(10,preset.minFacePercent)
        assertEquals(listOf(.2f,.6f),preset.steps.map{it.strength})
        assertTrue(preset.steps.all{it.target==Target.ALL_RELIABLE && it.selected.isEmpty() &&
            it.selectedSource.isEmpty() && it.anchor183==null})
    }

    @Test fun cannotRebindPerPersonResultsOrPartiallyApplyUnsupportedSteps() {
        assertNull(portraitForPerson282(null))
        assertNull(portraitForPerson282(texture.copy(strength=0f)))
        assertNull(portraitForPerson282(texture.copy(nativeTexture=true)))
        val withBody=PortraitLayer.combine(listOf(texture,texture.copy(algorithm="body_skin_unify")))
        assertNull(portraitForPerson282(withBody))
        val matched=requireNotNull(PortraitLayer.bindPeople282(sha,listOf(face),mapOf(0 to texture)))
        assertNull(portraitForPerson282(matched))
    }
}
