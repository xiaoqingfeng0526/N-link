package com.nikonlink.app.camera.gallery.studio.finish

import com.nikonlink.portrait.api.*
import com.nikonlink.portrait.api.Target
import com.nikonlink.portrait.pixelmaster.BodyStep46
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(manifest=Config.NONE, sdk=[34], application=android.app.Application::class)
class PortraitUpgrade257Test {
    private fun step(id:String):PortraitLayer {
        val a=PortraitHost.algorithms.single{it.id==id}
        return PortraitLayer(id,a.revision,a.modelPackSha256,.57f,Target.MAIN_FACE)
    }
    @Test fun sourceAndSlotCompatibility(){
        val old=PortraitModelUpdates.approved()
        val active=PortraitModelUpdates.current257()
        assertEquals(6,active.map{it.id}.distinct().size)
        assertEquals(1,active.map{it.revision}.distinct().size)
        assertEquals(86242403L,active.sumOf{it.bytes})
        active.zip(old).forEach{(a,b)->
            assertTrue(a.source.endsWith("/models/retouch/"+b.upstream+".onnx"))
            assertEquals(a.id==b.id,a.hash==b.hash)
            assertEquals(step(a.id).models,a.hash)
            assertEquals(PortraitLayer.slot(a.id),PortraitLayer.slot(b.id))
            assertEquals(step(a.id), PortraitLayer.combine(listOf(step(b.id),step(a.id))))
        }
    }
    @Test fun oldAndNewRestoreDistinctRevisions(){
        fun check(ids:List<String>):PortraitLayer {
            val layer=PortraitLayer.combine(ids.map(::step))!!
            val color=ColorLayer(portrait=layer)
            val decoded=FinishJson.readColorLayer(FinishJson.toJson(color)).portrait!!
            assertEquals(layer,decoded)
            assertNull(decoded.incompatible199(PortraitHost.algorithms))
            assertEquals(5,decoded.steps.size)
            return decoded
        }
        val a=check(PortraitModelUpdates.approved().map{it.id}.filterNot{it=="neutral_gray"})
        val b=check(PortraitModelUpdates.current257().map{it.id}.filterNot{it=="neutral_gray"})
        assertNotEquals(a,b)
        assertFalse(a.covers256(b))
        assertFalse(b.covers256(a))
        assertEquals(Target.ALL_RELIABLE,step("body_skin_affine257").copy(target=Target.ALL_RELIABLE).forAuto().target)
        assertTrue(runCatching{step("body_skin_unify").copy(target=Target.ALL_RELIABLE)}.isFailure)
    }

    @Test fun stablePeopleDoNotPromoteOrRetarget(){
        val faces=listOf(Face(0,RectPx(10,20,60,60),.99f),Face(1,RectPx(180,30,44,44),.98f))
        val all=Selection(Target.ALL_RELIABLE)
        assertEquals(faces,BodyStep46.bodyTargets257(faces,all,null))
        assertEquals(faces.drop(1),BodyStep46.bodyTargets257(faces,all,setOf(1)))
        assertTrue(BodyStep46.bodyTargets257(faces,Selection(Target.MAIN_FACE),setOf(1)).isEmpty())
        val pick=Selection(Target.SELECTED_THIS_IMAGE,listOf(1))
        assertEquals(faces.drop(1),BodyStep46.bodyTargets257(faces,pick,null))
        assertTrue(runCatching{BodyStep46.bodyTargets257(faces.take(1),pick,null)}.isFailure)
        val sha="a".repeat(64)
        val layer=step("body_skin_affine257").select183(sha,faces,listOf(1))
        val restored=FinishJson.readColorLayer(FinishJson.toJson(ColorLayer(portrait=layer))).portrait!!
        assertEquals(listOf(1),restored.activeIds183(sha,faces))
        assertTrue(restored.activeIds183("b".repeat(64),faces).isEmpty())
        assertTrue(runCatching{restored.copy(anchor183=null)}.isFailure)
    }
}
