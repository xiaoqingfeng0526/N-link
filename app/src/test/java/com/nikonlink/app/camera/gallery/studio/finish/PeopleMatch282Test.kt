package com.nikonlink.app.camera.gallery.studio.finish

import com.nikonlink.portrait.api.Face
import com.nikonlink.portrait.api.RectPx
import org.junit.Assert.*
import org.junit.Test
import org.json.JSONObject

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
@org.robolectric.annotation.Config(manifest=org.robolectric.annotation.Config.NONE,sdk=[34],application=android.app.Application::class)
class PeopleMatch282Test {
    private fun vec(i:Int) = FloatArray(128){if(it==i)1f else 0f}
    private val a=vec(0)
    private val b=vec(1)
    private val unknown=vec(2)
    private val db=listOf(a,b)
    private val stamp="f4".repeat(16)
    private val sha="a".repeat(64)
    private val boxes=List(4){ RectPx(200*it+12,20,128,156) }
    private val faces=boxes.mapIndexed{i,r->Face(i,r,.99f)}
    private val texture=PortraitLayer("textured","v1",sha,.32f)
    private val request=FinishRecipe(color=ColorLayer(portrait=texture))
    private fun roundtrip(recipe:FinishRecipe)=FinishJson.fromJson(JSONObject(FinishJson.toJson(recipe).toString()))

    @Test fun reordersAndSkipsPeople() {
        assertEquals(mapOf(0 to 1,2 to 0),PeopleMatch282.assignments(listOf(b,unknown,a),db))
        assertEquals(mapOf(0 to 1),PeopleMatch282.assignments(listOf(b),db))
        assertTrue(PeopleMatch282.assignments(listOf(unknown),db).isEmpty())
        assertTrue(PeopleMatch282.assignments(emptyList(),db).isEmpty())
    }
    @Test fun uncertainOrRepeatedFaceCannotStealPreset(){
        assertEquals(mapOf(2 to 1),PeopleMatch282.assignments(listOf(a,a,b),db))
        val equal=FloatArray(128){if(it<=1).70710677f else 0f}
        assertTrue(PeopleMatch282.assignments(listOf(equal),db).isEmpty())
        assertTrue(PeopleMatch282.assignments(listOf(a),listOf(a,a)).isEmpty())
        for(bad in listOf(FloatArray(0),FloatArray(128),FloatArray(128){Float.NaN}))
            assertThrows(IllegalArgumentException::class.java){PeopleMatch282.assignments(listOf(bad),db)}
    }
    @Test fun geometryMustAgreeUniquely() {
        assertEquals(mapOf(1 to 0,0 to 1),PeopleMatch282.link(boxes,listOf(boxes[1],boxes[0])))
        assertTrue(PeopleMatch282.link(boxes,listOf(boxes[0],boxes[0])).isEmpty())
        assertTrue(PeopleMatch282.link(listOf(boxes[0],boxes[0]),boxes).isEmpty())
    }
    @Test fun recordOnlyAnonymousGenerationAndRespectOptOut() {
        assertEquals(request,PeopleMatch282.freeze(request,StudioSource.CURRENT,null))
        val original=AutoStudio(enabled=true,source=StudioSource.ORIGINAL).recipe(request,null)!!
        assertEquals(original,PeopleMatch282.freeze(original,StudioSource.ORIGINAL,stamp))
        assertEquals(2,FinishJson.toJson(request).getInt("version"))
        for(s in listOf(StudioSource.CURRENT,StudioSource.PREVIOUS,StudioSource.FIXED)){
            val frozen=PeopleMatch282.freeze(request,s,stamp)
            assertEquals(stamp,frozen.peopleRevision282)
            assertNull(frozen.color.portrait)
            assertEquals(frozen,roundtrip(frozen))
            assertNull(frozen.portablePreset24("A",0).peopleRevision282)
            val j=FinishJson.toJson(frozen)
            j.remove("peopleRevision282")
            assertTrue(runCatching{FinishJson.fromJson(j)}.isFailure)
            j.put("peopleRevision282","bad-id")
            assertTrue(runCatching{FinishJson.fromJson(j)}.isFailure)
        }
    }
    @Test fun personalLevelsSurviveColdRecipeAndCannotCrossFrames() {
        val extra=texture.copy(algorithm="face_skin_unify",strength=.7f)
        val first=PortraitLayer.combine(listOf(texture,extra))!!
        val bound=PortraitLayer.bindPeople282(sha,faces,mapOf(3 to texture.copy(strength=.9f),1 to first))!!
        assertEquals(listOf(1,3),bound.selected)
        assertEquals(listOf(.32f,.9f),bound.faceStrengths282)
        assertEquals(listOf(1),bound.additional.single().selected)
        assertEquals(listOf(.7f),bound.additional.single().faceStrengths282)
        val saved=FinishRecipe(color=ColorLayer(portrait=bound))
        assertEquals(saved,roundtrip(saved))
        assertNull(saved.portablePreset24("A",1).color.portrait)
        assertNull(AutoStudio(source=StudioSource.PREVIOUS).preview(request,saved)!!.color.portrait)
        bound.checkFaces183(sha,faces)
        assertTrue(runCatching{bound.checkFaces183("b".repeat(64),faces)}.isFailure)
        assertNull(PortraitLayer.bindPeople282(sha,faces,emptyMap()))
    }
}
