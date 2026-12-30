package com.nikonlink.app.camera.gallery.studio.finish

import com.nikonlink.portrait.api.Outcome
import com.nikonlink.portrait.pixelmaster.PixelMasterEngine
import org.junit.Assert.*
import org.junit.Test
import org.nlink.portrait.OrtOps
import org.robolectric.RuntimeEnvironment

/** Compatibility pins. A new endpoint must not be accepted as a revision of the original adapter. */
@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
@org.robolectric.annotation.Config(manifest=org.robolectric.annotation.Config.NONE,sdk=[34],application=android.app.Application::class)
class PortraitAdapter182Test {
    private val old="7c733510531cabed1a449d02618cb62b8de10a15426a17c23bdb226703a05ff8"
    private val v4="bdd00f8cbc5ed8d025bfd16d3666e4820cf739ab82e2ca2d531fb98eda46c16a"
    private val legacy=PortraitLayer("textured","pm-hf-d5d755b-yunet2023-b0-r3",old,.8f)
    @Test fun externallyRenamedV4IsNotTheOriginalAdapter() {
        val pin=PortraitModelUpdates.approved().single{it.id=="textured"}
        assertEquals(old,pin.hash)
        assertEquals(4944347L,pin.bytes)
        assertFalse(pin.upgradesFrom.contains(v4))
        assertEquals(old,OrtOps.HASH[OrtOps.id("textured")])
        PixelMasterEngine().use {engine->
            val original=engine.capabilities().single(legacy::selects)
            assertFalse(legacy.copy(models=v4).selects(original))
            assertFalse(legacy.copy(algorithm="face_textured_smooth").selects(original))
        }
    }

    @Test fun changedAdapterFailsEvenWhenAValidEffectIsAlsoSelected() {
        val context=RuntimeEnvironment.getApplication()
        val valid=PixelMasterEngine().use{e->e.capabilities().single{it.id=="face_skin_unify"}}
        val second=PortraitLayer(valid.id,valid.revision,valid.modelPackSha256,.7f)
        val invalid=listOf(legacy.copy(models=v4),legacy.copy(algorithm="face_textured_smooth",models=v4),
            legacy.copy(revision="another-abi"),legacy.copy(additional=listOf(second.copy(models=v4))))
        for(item in invalid) {
            val color=ColorLayer(portrait=item)
            val decoded=FinishJson.readColorLayer(FinishJson.toJson(color))
            val thrown=assertThrows(PortraitHost.Unavailable::class.java){
                PortraitHost.preflight(context,requireNotNull(decoded.portrait))
            }
            assertEquals(Outcome.UNSUPPORTED,thrown.outcome)
        }
    }
}
