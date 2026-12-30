package com.nikonlink.app.camera.gallery.studio.finish
import org.junit.Assert.*
import org.junit.Test
import com.nikonlink.portrait.api.Target

class PortraitGate202Test {
    private var version=2L
    private val g=PortraitGate202{ version }
    private val worker=Any()
    private val p=PortraitLayer("textured","1","b".repeat(64),0.3f)
    private val q=PortraitLayer("neutral_gray","1","a".repeat(64),0.6f)
    private fun r(layer:PortraitLayer?)=FinishRecipe(color=ColorLayer(portrait=layer))
    private fun paint(layer:PortraitLayer?,cached:Boolean=false,fast:Boolean=false){
        g.observe(r(layer))
        g.begin(worker,r(layer),fast,cached).finish(layer?.active==true || cached)
    }
    private fun blocked(layer:PortraitLayer,fast:Boolean){
        assertThrows(PortraitGate202.Pending::class.java){paint(layer,false,fast)}
        assertFalse(g.ready(r(layer)))
    }
    init {g.attach(worker)}
    @Test fun firstOnceThenNeedsClickAtBothDragAndRelease(){
        paint(p)
        assertTrue(g.ready(r(p)))
        blocked(q,true);blocked(q,false)
        assertTrue(g.pending.value)
        assertEquals(1L,g.request(r(q)));assertEquals(0L,g.request(r(q)))
        blocked(q,true)
        assertFalse(g.pending.value)
        paint(q);assertTrue(g.ready.value)
        blocked(p,false)
    }
    @Test fun strengthAndPublishedFieldSurviveUndo(){
        paint(p);blocked(q,false)
        val toned=p.copy(strength=.9f)
        g.observe(r(toned));assertFalse(g.pending.value);assertFalse(g.ready(r(toned)))
        paint(toned,true,true);paint(toned,true,false)
        assertTrue(g.ready(r(p)))
        paint(p.copy(strength=0f),true)
        paint(p,true)
        assertFalse(g.pending.value)
        paint(null)
        assertTrue(g.ready(r(null)))
        blocked(p,false)
    }
    @Test fun stagedButtonCannotRunAfterLaterEditOrWorkerReplacement(){
        paint(p);blocked(q,false)
        assertEquals(1L,g.request(r(q)))
        val old=g.begin(worker,r(q),false,false)
        val changed=q.copy(models="c".repeat(64))
        g.observe(r(changed))
        assertThrows(PortraitGate202.Stale::class.java){old.check()}
        assertThrows(PortraitGate202.Stale::class.java){old.finish(true)}
        assertTrue(g.pending.value)
        assertEquals(2L,g.request(r(changed)))
        val latest=g.begin(worker,r(changed),false,false)
        old.failed();latest.finish(true)
        assertTrue(g.ready(r(changed)))
        g.attach(Any())
        assertFalse(g.ready(r(changed)))
        assertThrows(PortraitGate202.Stale::class.java){g.begin(worker,r(changed),false,true)}
    }
    @Test fun failureAndCancellationNeedExplicitRetry(){
        g.observe(r(p))
        g.begin(worker,r(p),false,false).failed()
        blocked(p,false)
        assertTrue(g.pending.value)
        assertTrue(g.request(r(p))>0L)
        g.begin(worker,r(p),false,false).failed()
        blocked(p,true)
        assertTrue(g.request(r(p))>0L)
        paint(p)
        assertTrue(g.ready.value)
        version++
        assertFalse(g.ready(r(p)))
        blocked(p,false)
    }
    @Test fun individualTargetAndEachStepParticipateInIdentity(){
        val step=PortraitLayer("wrinkles_v2","1","e".repeat(64),.3f)
        val stack=p.copy(additional=listOf(step))
        paint(stack)
        val ids=mutableListOf(2)
        val picked=stack.copy(additional=listOf(step.copy(
            target=Target.SELECTED_THIS_IMAGE,selectedSource="d".repeat(64),selected=ids)))
        blocked(picked,false)
        assertTrue(g.request(r(picked))>0)
        ids[0]=3
        blocked(picked,false)
        assertTrue(g.pending.value)
    }
    @Test fun freshPhotoWithoutEffectsWaitsForFirstAdditionAndRejectsOldButtons(){
        paint(null);blocked(p,true);blocked(p,false)
        assertEquals(0L,g.request(r(q)))
        assertTrue(g.pending.value)
        assertTrue(g.request(r(p))>0L)
        paint(p)
        g.observe(r(null));g.observe(r(p))
        assertFalse(g.ready(r(p)))
        assertFalse(g.pending.value)
        paint(p,true)
        assertTrue(g.ready(r(p)))
    }
    @Test fun switchedBeforeFirstDisplayIsNotAnInitialLoad(){
        g.observe(r(p))
        blocked(q,false)
        assertEquals(0L,g.request(r(p)))
        assertTrue(g.request(r(q))>0L)
    }
    @Test fun restoredPendingBlocksFirstRenderButIsNotRearmedOnRecomposition(){
        g.observe(r(p),restore=true)
        blocked(p,true);blocked(p,false)
        assertTrue(g.request(r(p))>0)
        g.observe(r(p),restore=true)
        paint(p)
        g.observe(r(p),restore=true)
        assertTrue(g.ready(r(p)))
        assertFalse(g.pending.value)
    }
    @Test fun onlyOneInferenceEntryWithinAnApprovedRender(){
        g.observe(r(p))
        val turn=g.begin(worker,r(p),false,false)
        assertEquals(1L,g.approvedCount202)
        turn.enterAnalysis()
        assertThrows(PortraitGate202.Pending::class.java){turn.enterAnalysis()}
        assertEquals(1L,g.approvedCount202)
        turn.failed()
        assertTrue(g.pending.value)
        blocked(p,false)
        assertEquals(1L,g.approvedCount202)
    }
    @Test fun secondWorkerOrResetNeverSharesRights(){
        paint(p)
        g.reset();val second=Any();g.attach(second);g.observe(r(q))
        assertThrows(PortraitGate202.Stale::class.java){g.begin(worker,r(q),false,false)}
        g.begin(second,r(q),false,false).finish(true)
        assertTrue(g.ready(r(q)))
        g.detach(worker)
        assertTrue(g.ready(r(q)))
        g.detach(second)
        assertFalse(g.ready(r(q)))
    }
    @Test fun commitBeforeSwitchDoesNotWaitForAnotherFrame(){
        paint(null)
        val first=r(p)
        assertTrue(g.needsHold203(r(null),first))
        assertFalse(g.needsHold203(first,first.copy(export=ExportLayer(sizeMode=SizeMode.SOURCE))))
        assertFalse(g.needsHold203(first,r(p.copy(strength=.9f))))
        assertFalse(g.needsHold203(first,r(null)))
        assertFalse(g.needsHold203(first,r(q.copy(strength=0f))))
        assertTrue(g.needsHold203(first,r(q)))
        assertEquals(0L,g.approvedCount202)
        blocked(p,false)
    }
    @Test fun readOnlyCommitCheckPreservesCompletedFieldAndSameFrameUndo(){
        val first=r(p)
        val next=r(q)
        assertFalse(g.needsHold203(first,first))
        paint(p)
        assertTrue(g.needsHold203(first,next))
        assertFalse(g.needsHold203(next,first))
        assertTrue(g.ready(first))
        assertFalse(g.pending.value)
        blocked(q,false)
        assertFalse(g.needsHold203(next,first))
        assertTrue(g.pending.value)
        assertEquals(1L,g.approvedCount202)
        version++
        assertTrue(g.needsHold203(next,first))
        assertFalse(g.ready(first))
    }

    @Test fun muteFinalSliderWhileStrippingPixelsKeepsTheSameAnalysis(){
        paint(p)
        val muted=p.adjustStrength256(p,0f)
        assertFalse(muted.active)
        assertNull(r(muted).effective254().color.portrait)
        paint(null,cached=true)
        val restored=muted.adjustStrength256(muted,.75f)
        assertFalse(g.needsHold203(r(muted),r(restored)))
        paint(restored,true,true)
        paint(restored,true)
        assertTrue(g.ready(r(restored)))
        assertEquals(1L,g.approvedCount202)
    }

    @Test fun mutedStepUsesOnlyMatchingFaceFieldsAndCanReturnToTheWholeStack(){
        val wrinkle=PortraitLayer("wrinkles_v2","1","c".repeat(64),.7f)
        val stack=p.copy(additional=listOf(wrinkle))
        paint(stack)
        val part=p.adjustStrength256(stack,0f)
        assertEquals(wrinkle,part)
        assertTrue(g.needsHold203(r(stack),r(part))) // no proof of a complete prepared stack yet
        g.begin(worker,r(stack),false,true).finish(true,true)
        assertFalse(g.needsHold203(r(stack),r(part)))
        g.observe(r(part))
        assertFalse(g.pending.value)
        assertFalse(g.ready(r(part)))
        g.begin(worker,r(part),true,true).finish(true,true)
        assertTrue(g.ready(r(part)))
        val back=p.adjustStrength256(part,.81f)
        assertFalse(g.needsHold203(r(part),r(back)))
        paint(back,true)
        assertEquals(1L,g.approvedCount202)
        assertFalse(stack.analysisKey().covers256(part.copy(minFacePercent=5).analysisKey()))
        assertFalse(stack.analysisKey().covers256(part.copy(target=Target.MAIN_FACE).analysisKey()))
        assertFalse(stack.analysisKey().covers256(part.copy(models="d".repeat(64)).analysisKey()))
        val body=PortraitLayer("body_skin_unify","1","e".repeat(64),.4f,Target.MAIN_FACE)
        assertFalse(p.copy(additional=listOf(body)).analysisKey().covers256(body.analysisKey()))
        version++
        blocked(back,false)
    }

    @Test fun abandonedPartiallyPreparedFieldCannotClearPendingOrAuthorizeNewModel(){
        g.observe(r(p))
        g.begin(worker,r(p),false,false).failed()
        assertThrows(PortraitGate202.Pending::class.java){paint(p,true)}
        assertTrue(g.pending.value)
        assertTrue(g.request(r(p))>0)
        paint(p,true)
        assertTrue(g.ready(r(p)))
        assertThrows(PortraitGate202.Pending::class.java){paint(q,true)}
        assertTrue(g.pending.value)
    }
}
