package com.nikonlink.app.camera.gallery.studio.finish

import com.nikonlink.portrait.api.Target
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
@org.robolectric.annotation.Config(manifest=org.robolectric.annotation.Config.NONE,sdk=[34],application=android.app.Application::class)
class SkinProtectionRecipe44Test {
    private val look=ColorLayer(source=ColorSource.BUILTIN,filter=BuiltinFilter.WARM_FILM)
    private val guard=SkinProtection(.6f,SkinProtectionMode.CHROMA,Target.SELECTED_THIS_IMAGE,"a".repeat(64),listOf(1,4))
    private fun recipe(g:SkinProtection?)=FinishRecipe(color=look.copy(skinGuard=g))
    private fun signature(g:SkinProtection?)=FinishJson.fingerprintSha256(recipe(g))
    @Test fun zeroDoesNotChangeSerializedRecipesOrKeys(){
        val zero=guard.copy(strength=0f)
        assertEquals(signature(null),signature(zero))
        assertEquals(FinishJson.toJson(recipe(null)).toString(),FinishJson.toJson(recipe(zero)).toString())
        assertFalse(FinishJson.toJson(look).has("skinGuard"))
        assertNull(FinishJson.readColorLayer(FinishJson.toJson(look)).skinGuard)
    }
    @Test fun sourceModeAndIntensitySurviveRoundTrip(){
        val original=recipe(guard)
        val decoded=FinishJson.fromJson(JSONObject(FinishJson.toJson(original).toString()))
        assertEquals(guard,decoded.color.skinGuard)
        assertEquals(signature(guard),signature(guard.copy(selected=listOf(4,1))))
        assertEquals(6,setOf(signature(guard),signature(null),signature(guard.copy(strength=.4f)),
            signature(guard.copy(mode=SkinProtectionMode.RESTORE)),signature(guard.copy(selected=listOf(1))),
            signature(guard.copy(selectedSource="b".repeat(64)))).size)
    }
    @Test fun corruptOrAmbiguousProtectorsFailClosed(){
        for(change in listOf<Pair<String,Any>>("schema" to 99,"mode" to "unknown","source" to "bad",
            "target" to "ALL_RELIABLE","strength" to 2,"selected" to org.json.JSONArray(listOf(1,1)))) {
            val c=FinishJson.toJson(recipe(guard).color)
            c.getJSONObject("skinGuard").put(change.first,change.second)
            assertTrue(runCatching { FinishJson.readColorLayer(c) }.isFailure)
        }
    }
    @Test fun autoNeverCarriesPreviousFaceIdentity(){
        val input=recipe(guard)
        val expected=SkinProtection(.6f)
        for(source in listOf(StudioSource.CURRENT,StudioSource.PREVIOUS,StudioSource.FIXED)){
            val applied=AutoStudio(true,source,input).recipe(input,input)!!
            assertEquals(expected,applied.color.skinGuard)
        }
        assertNull(AutoStudio(true,StudioSource.ORIGINAL).recipe(input,input)!!.color.skinGuard)
        assertEquals(expected,input.portablePreset24("test",0).color.skinGuard)
        assertEquals(guard,input.color.skinGuard)
        val all=SkinProtection(1f,target=Target.ALL_RELIABLE)
        assertEquals(all,all.forAuto())
    }
    @Test fun fourLayerOrderAndPhotoIdentitySurviveOrdinaryRoundTrip(){
        fun layer(id:String)=PortraitLayer(id,"r","b".repeat(64),.3f,
            Target.SELECTED_THIS_IMAGE,guard.selectedSource,guard.selected)
        val ordered=listOf("textured","face_skin_unify","wrinkles_v2","blemish_multihead").map(::layer)
        val stack=requireNotNull(PortraitLayer.combine(ordered.reversed()))
        val color=look.copy(portrait=stack,skinGuard=guard)
        assertEquals(ordered,stack.steps)
        assertEquals(color,FinishJson.readColorLayer(FinishJson.toJson(color)))
        assertEquals(4,stack.atFullStrength().steps.size)
        val copied=color.portableColor44()
        assertTrue(copied.portrait!!.steps.all{it.target==Target.MAIN_FACE && it.selected.isEmpty()})
        assertEquals(SkinProtection(.6f),copied.skinGuard)
        assertEquals(ordered.filterNot{it.algorithm=="wrinkles_v2"},
            PortraitLayer.combine(ordered+ordered[2].copy(strength=0f))!!.steps)
        val sameSlot=PortraitLayer.combine(ordered+layer("neutral_gray"))!!
        assertEquals(4,sameSlot.steps.size)
        assertEquals("neutral_gray",sameSlot.algorithm)
        assertTrue(runCatching{stack.copy(additional=stack.additional+ordered.last())}.isFailure)
    }
    @Test fun unsupportedCombinationsHaveAnExplanation(){
        assertNull(SkinProtection.reason(look))
        assertNotNull(SkinProtection.reason(ColorLayer()))
        assertNotNull(SkinProtection.reason(ColorLayer(source=ColorSource.NP3)))
        assertNotNull(SkinProtection.reason(recipe(guard).copy(export=ExportLayer(ultraHdr=true))))
        assertNull(SkinProtection.reason(recipe(guard)))
        assertNotNull(SkinProtection.reason(look.copy(filter=BuiltinFilter.MONO_SILVER)))
        assertNotNull(HdrEditor.reason(recipe(guard)))
        val native=PortraitLayer("textured","1","a".repeat(64),.5f,nativeTexture=true)
        assertNotNull(SkinProtection.reason(look.copy(portrait=native)))
    }
}
