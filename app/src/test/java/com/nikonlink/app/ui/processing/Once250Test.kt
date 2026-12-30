package com.nikonlink.app.ui.processing

import com.nikonlink.app.camera.gallery.studio.finish.*
import org.junit.Test
import org.junit.Assert.*

class Once250Test {
    private val recipe=FinishRecipe(color=ColorLayer(portrait=PortraitLayer("textured","1","b".repeat(64),.5f)))
    private val req=EditorPreviewRequest(recipe,false,true,12L,1L)

    @Test fun firstAnalysisIsNotCancelledByTheNewSurface(){
        fun prepare(fixed:Boolean):Boolean{
            val token=Any()
            val gate=PortraitGate202{0L}
            gate.observe(recipe);gate.attach(token)
            val once=ExactDispatch250()
            assertFalse(once.same(req))
            once.accepted(req)
            val active=gate.begin(token,recipe,false,false)
            active.enterAnalysis()
            if(!fixed || !once.same(req.copy())){
                active.failed()
                assertThrows(PortraitGate202.Pending::class.java){gate.begin(token,recipe,false,false)}
                assertTrue(gate.pending.value)
                assertEquals(1L,gate.approvedCount202)
                return false
            }
            active.finish(true)
            active.failed()
            assertEquals(1L,gate.approvedCount202)
            return gate.ready(recipe)
        }
        assertFalse(prepare(false))
        assertTrue(prepare(true))
    }
    @Test fun releasedAndExplicitRetriesAreDistinct(){
        val once=ExactDispatch250()
        assertFalse(once.same(req))
        assertFalse(once.same(req))
        once.accepted(req)
        assertTrue(once.same(req))
        for(change in listOf(req.copy(epoch=2),req.copy(clock=13),req.copy(dragging=true),
            req.copy(fit=false),req.copy(recipe=FinishRecipe()))){
            assertFalse(once.same(change))
            assertFalse(once.same(req))
            once.accepted(req)
        }
        val drag=req.copy(dragging=true)
        once.accepted(drag)
        assertFalse(once.same(drag))
        assertFalse(ExactDispatch250().same(req))
    }
    @Test fun manualHoldStillNeedsAClickAndSeparateTicket(){
        val gate=PortraitGate202{0L}
        val owner=Any()
        gate.observe(recipe,true);gate.attach(owner)
        val once=ExactDispatch250()
        once.accepted(req)
        assertThrows(PortraitGate202.Pending::class.java){gate.begin(owner,recipe,false,false)}
        assertTrue(once.same(req))
        assertEquals(0L,gate.approvedCount202)
        assertTrue(gate.request(recipe)>0)
        val retry=req.copy(epoch=req.epoch+1)
        assertFalse(once.same(retry))
        gate.begin(owner,recipe,false,false).apply{enterAnalysis();finish(true);failed()}
        assertTrue(gate.ready(recipe))
        assertEquals(1L,gate.approvedCount202)
    }
}
