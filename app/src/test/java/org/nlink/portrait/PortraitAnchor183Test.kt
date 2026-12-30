package org.nlink.portrait

import android.graphics.Rect
import com.nikonlink.app.camera.gallery.studio.finish.*
import com.nikonlink.portrait.api.FrameKey
import com.nikonlink.portrait.api.Target
import com.nikonlink.portrait.pixelmaster.PixelMasterEngine
import org.junit.Test
import org.junit.Assert.*

/** Deterministic detector catalog fixtures. Actual projected boxes and per-step target planners. */
@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
@org.robolectric.annotation.Config(manifest=org.robolectric.annotation.Config.NONE,sdk=[34],application=android.app.Application::class)
class PortraitAnchor183Test {
    private val sha="a".repeat(64)
    private val frame=FrameKey(sha,1728,600,1,"optics-off",PortraitHost.ANALYSIS)
    private fun face(id:Int,x:Int)=Faces.Region(Rect(x,100,x+100,200),ByteArray(100*100){120.toByte()},.94f,id)
    private val before=listOf(face(0,250),face(1,1100))
    private val missed=listOf(face(0,1100))
    private val reorder=listOf(face(0,1100),face(1,250))
    private val drift=listOf(face(0,255),face(1,1097))
    private val all=PixelMasterEngine().use{it.capabilities()}.filterNot{it.id=="body_skin_unify"}
    private fun catalog(found:List<Faces.Region>)=PixelMasterEngine.catalog24(frame,frame.width,frame.height,found)
    private fun base(id:String)=all.single {it.id==id}.let{PortraitLayer(it.id,it.revision,it.modelPackSha256,.5f)}
    private fun chosen(id:String,index:Int)=base(id).select183(sha,catalog(before),listOf(index))
    private fun restore(layer:PortraitLayer)=FinishJson.readColorLayer(FinishJson.toJson(ColorLayer(portrait=layer))).portrait!!
    private fun preview(layer:PortraitLayer,found:List<Faces.Region>):List<List<Int>> {
        val fields=layer.steps.map { s -> PixelMasterEngine.preparedField(frame, all.single(s::selects),
            PortraitCore.Field(frame.width,frame.height),catalog(found)) }
        return try { PortraitPass24.plan(frame,fields,layer).map{it.faces.map{it.id}} }
        finally { fields.forEach{it.close()} }
    }
    private fun native(layer:PortraitLayer,found:List<Faces.Region>)=
        OriginalPortrait.plan24(layer,frame,frame.width,frame.height,found).steps.map{step->step.map{it.id}}

    @Test fun rejectLostOrReindexedAcrossAllFiveSteps() {
        val legacy=all.filter{it.id in setOf("textured","neutral_gray","face_skin_unify","wrinkles_v2","blemish_multihead")}
        assertEquals(5,legacy.size)
        for(alg in all){
            val step=chosen(alg.id,0)
            val persisted=restore(step)
            assertEquals(step,persisted)
            assertEquals(listOf(listOf(0)),preview(persisted,drift))
            for(test in listOf(missed,reorder)){
                // Same old ID 0 still exists, but is now 850px away.
                assertEquals(1100,catalog(test).first().bounds.left)
                assertThrows(IllegalArgumentException::class.java){preview(persisted,test)}
                assertTrue(persisted.activeIds183(sha,catalog(test)).isEmpty())
                if(alg.id in listOf("textured","neutral_gray")){
                    val native=persisted.copy(nativeTexture=true)
                    assertEquals(listOf(listOf(0)),native(native,drift))
                    assertThrows(IllegalArgumentException::class.java){native(native,test)}
                    assertThrows(IllegalArgumentException::class.java){OriginalPortrait.plan24(native,null,1728,600,before)}
                }
                println("F31 "+alg.id+" faces="+test.size+" from=250 switched=1100 blocked=true")
            }
        }
    }
    @Test fun newBlemishRejectsLostOrReindexedAfterRestore(){
        val layer=chosen("face_blemish",0)
        val saved=restore(layer)
        assertEquals(layer,saved)
        assertEquals(listOf(listOf(0)),preview(saved,drift))
        for (test in listOf(missed,reorder)){
            assertThrows(IllegalArgumentException::class.java){preview(saved,test)}
            assertTrue(saved.activeIds183(sha,catalog(test)).isEmpty())
        }
    }
    @Test fun affineSkin187RejectsLostOrReindexedAndSharesOnlyTheSlot(){
        assertEquals(10,all.size)
        assertEquals(setOf("textured","neutral_gray","face_skin_unify","face_skin_affine187",
            "wrinkles_v2","blemish_multihead","face_blemish","face_textured_smooth","face_wrinkles","body_skin_affine257"),all.map{it.id}.toSet())
        val modern=chosen("face_skin_affine187",0)
        val previous=chosen("face_skin_unify",0)
        assertEquals(restore(modern),modern)
        assertEquals(listOf(listOf(0)),preview(modern,drift))
        for (test in listOf(missed,reorder)) {
            assertThrows(IllegalArgumentException::class.java){preview(modern,test)}
            assertTrue(modern.activeIds183(sha,catalog(test)).isEmpty())
        }
        assertEquals(modern,PortraitLayer.combine(listOf(previous,modern)))
        assertEquals(previous,PortraitLayer.combine(listOf(modern,previous)))
        assertThrows(IllegalArgumentException::class.java){modern.copy(additional=listOf(previous))}
        assertThrows(IllegalArgumentException::class.java){previous.copy(additional=listOf(modern))}
        assertNotEquals(previous.analysisKey(),modern.analysisKey())
        assertEquals(Target.MAIN_FACE,modern.forAuto().target)
        assertEquals("face_skin_affine187",modern.forAuto().algorithm)
    }

    @Test fun affineSkin187BindsOnlyTheNewModelAndLeavesLegacyUntouched() {
        val modern=base("face_skin_affine187")
        val legacy=base("face_skin_unify")
        val adapter=all.single(modern::selects)
        assertEquals("d79a3686c607d62144c213b8a066e0f97bcc1a4780a70bd1b6f61641a3af770f",legacy.models)
        assertEquals("a17883887ecff5ba995b09fae672acd534ef82da1d28cd8f610992bf43a21c9f",modern.models)
        assertFalse(modern.copy(revision=legacy.revision).selects(adapter))
        assertFalse(modern.copy(models=legacy.models).selects(adapter))
        assertFalse(legacy.copy(models=modern.models).selects(adapter))
        val noModels=java.io.File(org.robolectric.RuntimeEnvironment.getApplication().cacheDir,"missing-187")
        PixelMasterEngine().use { engine ->
            val state=engine.probe(noModels,adapter)
            assertEquals(com.nikonlink.portrait.api.Outcome.MODEL_MISSING,state.result)
            assertTrue(modern.algorithm in state.missingIds)
            assertFalse(legacy.algorithm in state.missingIds)
        }
        val combined=PortraitLayer.combine(listOf(base("textured").copy(nativeTexture=true),chosen(modern.algorithm,1),base("wrinkles_v2"),chosen("blemish_multihead",0)))!!
        assertEquals(listOf(listOf(0,1),listOf(1),listOf(0,1),listOf(0)),native(restore(combined),drift))
        assertEquals(native(combined,drift),preview(combined,drift))
        assertThrows(IllegalArgumentException::class.java){native(combined,missed)}
    }

    @Test fun eachStepOwnsSelectionAndAutomaticClearsIt() {
        val mixed=restore(PortraitLayer.combine(listOf(chosen("textured",0).copy(nativeTexture=true),
            chosen("face_skin_unify",1),base("wrinkles_v2"),chosen("blemish_multihead",0)))!!)
        val expect=listOf(listOf(0),listOf(1),listOf(0,1),listOf(0))
        assertEquals(expect,preview(mixed,drift))
        assertEquals(expect,native(mixed,drift))
        val secondMoved=listOf(face(0,250),face(1,700))
        assertThrows(IllegalArgumentException::class.java){preview(mixed,secondMoved)}
        assertThrows(IllegalArgumentException::class.java){native(mixed,secondMoved)}
        assertEquals(base("wrinkles_v2"),mixed.forOtherPhoto())
        assertEquals(listOf(0),mixed.activeIds183(sha,catalog(drift)))
        val auto=mixed.forAuto()
        assertTrue(auto.steps.all{it.anchor183==null && it.selected.isEmpty() && it.selectedSource.isEmpty()})
        assertEquals(listOf(Target.MAIN_FACE,Target.MAIN_FACE,Target.ALL_RELIABLE,Target.MAIN_FACE),auto.steps.map{it.target})
        assertEquals(2,preview(base("textured"),reorder).single().size)
        assertEquals(listOf(0,1),restore(base("textured").select183(sha,catalog(before),listOf(1,0))).selected)
    }
    @Test fun noRetroactiveAnchorOrWireDowngrade(){
        val old=base("textured").copy(target=Target.SELECTED_THIS_IMAGE,selectedSource=sha,selected=listOf(0))
        val oldWire=FinishJson.toJson(ColorLayer(portrait=old)).getJSONObject("portrait")
        assertEquals(1,oldWire.getInt("schema"))
        assertFalse(oldWire.has("anchor183"))
        assertEquals(old,restore(old))
        assertTrue(restore(old).activeIds183(sha,catalog(before)).isEmpty())
        assertEquals(1100,OriginalPortrait.plan24(old,null,1728,600,missed).steps.single().single().rect.left)
        val step=chosen("textured",0)
        assertNotEquals(old.analysisKey(),step.analysisKey())
        fun hash(s:PortraitLayer)=FinishJson.fingerprintSha256(FinishRecipe(color=ColorLayer(portrait=s)))
        assertNotEquals(hash(old),hash(step))
        assertEquals(hash(old),hash(restore(old)))
        val wire=FinishJson.toJson(ColorLayer(portrait=step))
        val selected=wire.getJSONObject("portrait")
        assertEquals(3,selected.getInt("schema"))
        selected.put("schema",1)
        assertThrows(IllegalArgumentException::class.java){FinishJson.readColorLayer(wire)}
        selected.put("schema",3).remove("anchor183")
        assertThrows(IllegalArgumentException::class.java){FinishJson.readColorLayer(wire)}
        assertThrows(IllegalArgumentException::class.java){step.copy(selected=listOf(1))}
        assertThrows(IllegalArgumentException::class.java){step.copy(selectedSource="b".repeat(64))}
        assertThrows(IllegalArgumentException::class.java){step.checkFaces183(sha,emptyList())}
        assertThrows(IllegalArgumentException::class.java){step.checkFaces183(sha,catalog(listOf(face(0,251),face(1,253))))}
    }
}
