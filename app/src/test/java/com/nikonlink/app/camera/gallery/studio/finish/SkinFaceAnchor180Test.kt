package com.nikonlink.app.camera.gallery.studio.finish

import com.nikonlink.portrait.api.Face
import com.nikonlink.portrait.api.RectPx
import com.nikonlink.portrait.api.Target
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
@org.robolectric.annotation.Config(manifest=org.robolectric.annotation.Config.NONE,sdk=[34],application=android.app.Application::class)
class SkinFaceAnchor180Test {
    private val a="a".repeat(64)
    private val b="b".repeat(64)
    private fun face(id:Int,x:Int,y:Int=30,w:Int=100)=Face(id,RectPx(x,y,w,w),.91f)
    private val people=listOf(face(0,64),face(1,264),face(2,464))
    private val base=SkinProtection(.85f,SkinProtectionMode.RESTORE)
    private val old=base.copy(target=Target.SELECTED_THIS_IMAGE,selectedSource=a,selected=listOf(0))
    private val fixed=base.select180(a,people,listOf(0))
    private fun bad(block:()->Unit){assertTrue(runCatching{block()}.isFailure)}

    @Test fun reorderedDroppedOrAmbiguousMustNotQuietlyRetarget() {
        bad { fixed.checkFaces180(a,listOf(face(0,264),face(1,464))) }
        bad { fixed.checkFaces180(a,listOf(face(0,264),face(1,64),face(2,464))) }
        bad { fixed.checkFaces180(a,listOf(face(0,64),face(1,65),face(2,464))) }
        bad { fixed.checkFaces180(a,listOf(face(0,64),face(0,264),face(2,464))) }
        bad { fixed.checkFaces180(b,people) }
        bad { fixed.copy(selectedSource=b) }
        bad { fixed.copy(selected=listOf(1)) }
    }

    @Test fun smallRoundingAndConfidenceDriftKeepSelectedMultiFace() {
        val sel=base.select180(a,people,listOf(2,0))
        assertEquals(listOf(0,2),sel.selected)
        val drift=listOf(face(0,66,27,102).copy(confidence=.89f),face(1,280),face(2,458,32,96))
        sel.checkFaces180(a,drift)
        bad { sel.checkFaces180(a,drift.take(2)+face(2,491)) }
        bad { sel.checkFaces180(a,drift.take(2)+face(2,420,0,188)) }
    }

    @Test fun wireNoAutoPromotionNoSchemaDowngrade() {
        for(g in listOf(base,base.copy(target=Target.ALL_RELIABLE),old)){
            assertEquals(1,g.toJson().getInt("schema"))
            assertFalse(g.toJson().has("anchor180"))
            assertEquals(g,SkinProtection.read(JSONObject(g.toJson().toString())))
        }
        assertEquals(base,fixed.forAuto())
        assertEquals(2,fixed.toJson().getInt("schema"))
        assertEquals(fixed,SkinProtection.read(JSONObject(fixed.toJson().toString())))
        bad { SkinProtection.read(fixed.toJson().put("schema",1)) }
        bad { SkinProtection.read(fixed.toJson().apply{remove("anchor180")}) }
        bad { SkinProtection.read(fixed.toJson().put("anchor180","")) }
        bad { SkinProtection.read(fixed.toJson().put("source",b)) }
        bad { SkinProtection.read(old.toJson().put("schema",2)) }
    }

    @Test fun normalRecipeRetainsPinButPortableIsMain() {
        fun color(e:SkinProtection)=ColorLayer(source=ColorSource.BUILTIN,filter=BuiltinFilter.WARM_FILM,skinGuard=e)
        val fixedColor=color(fixed)
        assertEquals(fixedColor,FinishJson.readColorLayer(FinishJson.toJson(fixedColor)))
        assertEquals(base,fixedColor.portableColor44().skinGuard)
        fun key(e:SkinProtection)=FinishJson.fingerprintSha256(FinishRecipe(color=color(e)))
        assertNotEquals(key(old),key(fixed))
        assertNotEquals(key(fixed),key(base.select180(a,listOf(face(0,66))+people.drop(1),listOf(0))))
    }
}
