package com.nikonlink.app.camera.gallery.studio.finish

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest=Config.NONE,sdk=[34],application=android.app.Application::class)
class RetiredLayer196Test {
    private val sha="b".repeat(64)
    private fun old()=JSONObject().put("schema",1).put("path","old.cube").put("sha",sha)
        .put("photoSha",sha).put("strength",.4).put("locked",false)
    private fun face(id:String="textured")=FinishJson.toJson(ColorLayer(
        portrait=PortraitLayer(id,"1",sha,.7f))).getJSONObject("portrait")
    private fun invalid(key:String,value:Any) {
        val input=FinishJson.toJson(FinishRecipe())
        input.getJSONObject("color").put(key,value)
        assertTrue("accepted $key=$value",runCatching { FinishJson.fromJson(input) }.isFailure)
    }
    @Test fun onlyVerifiedStyleNamesAndValidStrengths() {
        for(style in AesStyle.entries){
            val c=ColorLayer(aes=AesLook(style.wireId,.7f,0f))
            assertEquals(c,FinishJson.readColorLayer(FinishJson.toJson(c)))
        }
        val a=JSONObject().put("schema",1).put("style",AesStyle.STEP.wireId)
        for(v in listOf("obsolete",.1,JSONObject.NULL))invalid("aes",v)
        for((k,v) in listOf("schema" to 1.7,"style" to "retired","localStrength" to "n/a","strength" to 2)){
            invalid("aes",JSONObject(a.toString()).put(k,v))
        }
    }
    @Test fun singleStepAndMixedRecordsRejectMalformedControls() {
        for((k,v) in listOf("algorithm" to 123,"schema" to 1.1,"nativeTexture" to "true","revision" to 2))
            invalid("portrait",face().put(k,v))
        val steps=JSONArray().put(face()).put(face("face_skin_unify"))
        invalid("portrait",JSONObject().put("schema",2).put("steps",steps).put("target","MAIN_FACE"))
        invalid("portrait",JSONObject().put("schema","2").put("steps",steps))
    }
    @Test fun retiredSingleStepIsRecoverableButNeverRunnable() {
        val old=face().put("algorithm","obsolete")
        val color=FinishJson.readColorLayer(JSONObject().put("portrait",old))
        val failed=assertThrows(PortraitHost.Unavailable::class.java) {
            PortraitHost.preflight(org.robolectric.RuntimeEnvironment.getApplication(),color.portrait!!)
        }
        assertEquals(com.nikonlink.portrait.api.Outcome.UNSUPPORTED,failed.outcome)
        assertEquals("obsolete",FinishJson.toJson(color).getJSONObject("portrait").getString("algorithm"))
    }
    @Test fun migrationRemovesOldInvocationWithoutOverwritingSecondLut() {
        val data=JSONObject().put("adaptive",old()).put("source","CUBE").put("cubePath","kept.cube")
        val migrated=FinishJson.toJson(FinishJson.readColorLayer(data))
        assertFalse(migrated.has("adaptive"))
        assertEquals("kept.cube",migrated.getString("cubePath"))
        val ref=migrated.getJSONObject("staticBase")
        assertEquals(sha,ref.getString("digest"))
        assertTrue(runCatching{FinishJson.readColorLayer(data.put("staticBase",ref))}.isFailure)
    }
    @Test fun corruptLegacyMustNotBecomePortableOrSilentlyLoseEffect() {
        for((k,v) in listOf("locked" to "true","scope" to "PORTABLE","schema" to 1.01,"strength" to "0")){
            val c=FinishJson.readColorLayer(JSONObject().put("adaptive",old().put(k,v)))
            val ref=c.staticBase!!
            assertNotNull(ref.retainedRecord)
            assertEquals(StaticBaseScope.SOURCE,ref.scope)
            assertTrue(ref.active)
            assertEquals(c,FinishJson.readColorLayer(FinishJson.toJson(c)))
        }
    }
}
