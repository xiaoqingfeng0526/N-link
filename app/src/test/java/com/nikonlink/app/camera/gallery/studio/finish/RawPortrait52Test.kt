package com.nikonlink.app.camera.gallery.studio.finish

import com.nikonlink.app.shared.data.PhotoEdit
import com.nikonlink.portrait.api.Target
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest=Config.NONE,sdk=[34],application=android.app.Application::class)
class RawPortrait52Test {
    private val key = "d".repeat(64)
    private val steps = listOf("textured","face_skin_unify","wrinkles_v2","blemish_multihead","body_skin_unify")
        .mapIndexed { i, name -> PortraitLayer(name,"1",key,(i+1)/10f,Target.MAIN_FACE) }
    private val jpeg = FinishRecipe(color=ColorLayer(
        portrait=PortraitLayer.combine(steps),
        rawDevelop=RawDevelopMode.CAMERA_REFERENCE,
        skinGuard=SkinProtection(.63f,SkinProtectionMode.RESTORE),
        aes=AesLook(AesStyle.STEP.wireId,.67f,.41f),
        adjust=Adjust(basic=BasicAdjust(contrast=9f),contrast=.09f)))
    private fun json(r:FinishRecipe) = FinishJson.toJson(r).toString()

    @Test fun autoToRatedProxyAndRawPreservesTheEditableStack() {
        val auto = AutoStudio(true,StudioSource.FIXED,jpeg).recipe(FinishRecipe(),null)!!
        val rated = PhotoEdit("jpeg","",0,0,5,true)
        val request = PhotoEdit("camera",json(auto),revision=1)
        val original = RawRecipe47.source(rated,request,null)!!
        assertEquals(request,original)
        val resolved = FinishJson.fromJson(JSONObject(original.recipe))
        val plan = RawRecipe47.plan(resolved,true)
        val linear = plan.rebuild(emptyList())
        val edit = RawRecipe47.first("raw",PhotoEdit("raw","",0,0,4,true),json(linear))!!
        val restored = FinishJson.fromJson(JSONObject(edit.recipe))
        assertEquals(jpeg.color.copy(rawDevelop=RawDevelopMode.LINEAR),restored.color)
        assertEquals(steps.map{it.strength},restored.color.portrait!!.steps.map{it.strength})
        assertEquals(4,edit.stars)
        assertTrue(edit.favorite)
        assertNull(RawRecipe47.first("raw",edit,"must not replace edits"))
    }

    @Test fun imageSpecificEditsCannotSilentlyFollowTheNextFile() {
        val picked = PortraitLayer("textured","1",key,.7f,Target.SELECTED_THIS_IMAGE,key,listOf(1))
        val c = jpeg.color
        for (invalid in listOf(
            c.copy(portrait=picked),
            c.copy(skinGuard=SkinProtection(.7f,SkinProtectionMode.RESTORE,Target.SELECTED_THIS_IMAGE,key,listOf(1))),
            c.copy(reshape="R48;"+key+";1;-;0,0.4,0.5,0.1;0,28,11,2,0,8,4,0")
        )) {
            assertThrows(IllegalArgumentException::class.java) { RawRecipe47.plan(jpeg.copy(color=invalid),true) }
        }
    }
}
