package com.nikonlink.app.ui.processing

import com.nikonlink.app.camera.gallery.studio.finish.*
import com.nikonlink.portrait.api.Target
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class StrengthLane120Test {
    private class Main120(private val queue:ArrayDeque<Runnable>,private val owner:Thread,
                          private val now:Boolean=false):MainCoroutineDispatcher(){
        override val immediate:MainCoroutineDispatcher get()=if(now)this else Main120(queue,owner,true)
        override fun isDispatchNeeded(context:CoroutineContext)=!now || Thread.currentThread()!==owner
        override fun dispatch(context:CoroutineContext,block:Runnable){queue.addLast(block)}
    }
    private val layer=PortraitLayer("textured","test","a".repeat(64),.1f,Target.MAIN_FACE)
    private fun recipe(s:Float)=FinishRecipe(color=ColorLayer(portrait=layer.copy(strength=s)))

    @Test fun onlyValidatedInputCanWakeAnIdleMainCollectorBeforeTheNextTurn() {
        for(inline in listOf(false,true))runBlocking {
            val owner=Thread.currentThread()
            val queue=ArrayDeque<Runnable>()
            fun drain(){while(queue.isNotEmpty())queue.removeFirst().run()}
            val lane=StrengthLane117<Any>(true,inline)
            assertEquals(if(inline)"D" else "Q",lane.mode121)
            val target=Any()
            var active=EditorPreviewRequest(recipe(.1f),true,true,1,7)
            val observed=mutableListOf<Long>()
            val owned=launch(start=CoroutineStart.UNDISPATCHED){
                lane.mailbox.collectPreview91(true,lane.dispatcher120(Main120(queue,owner))){(r,t)->
                    if(r!=null){
                        assertSame(owner,Thread.currentThread())
                        assertSame(active,r);assertSame(target,t)
                        assertEquals(inline && r.clock==2L,lane.deliveredInline121(r))
                        assertFalse(lane.deliveredInline121(r.copy()))
                        observed.add(r.clock)
                    }
                }
            }
            lane.publish(active,target)
            assertTrue(observed.isEmpty());drain()
            assertEquals(listOf(1L),observed)
            assertTrue(lane.offer(active,recipe(.2f),2L,7L,target){active=it})
            assertEquals(if(inline)listOf(1L,2L)else listOf(1L),observed)
            assertFalse(lane.deliveredInline121(active))
            drain()
            assertSame(active,lane.acknowledge(recipe(.2f),7L,target))
            lane.publish(active,target);drain()
            assertEquals(listOf(1L,2L),observed)
            active=active.copy(dragging=false,epoch=8,clock=3)
            lane.publish(active,target)
            assertEquals(listOf(1L,2L),observed)
            drain();assertEquals(listOf(1L,2L,3L),observed)
            owned.cancel();drain();owned.join();lane.close()
        }
    }

    @Test fun mode121DistinguishesDisabledCommit(){
        assertEquals("M",StrengthLane117<Any>(false).mode121)
        assertEquals("M",StrengthLane117<Any>(false,false).mode121)
    }

    @Test fun glCompletionIsNotReentrantAndLatestPendingReleaseWins()=runBlocking {
        val queue=ArrayDeque<Runnable>()
        fun drain(){while(queue.isNotEmpty())queue.removeFirst().run()}
        val target=Any()
        val lane=StrengthLane117<Any>(true)
        var active=EditorPreviewRequest(recipe(.1f),true,true,1,7)
        val observed=mutableListOf<EditorPreviewRequest>()
        val gate=CompletableDeferred<Unit>()
        val owned=launch(start=CoroutineStart.UNDISPATCHED){
            lane.mailbox.collectPreview91(true,lane.dispatcher120(Main120(queue,Thread.currentThread()))){(r,_)->
                if(r!=null){
                    observed.add(r)
                    if(r.clock==2L)gate.await()
                }
            }
        }
        lane.publish(active,target);drain()
        for(i in 2L..501L)assertTrue(lane.offer(active,recipe(if(i%2==0L).2f else .3f),i,7,target){active=it})
        assertEquals(listOf(1L,2L),observed.map{it.clock})
        active=active.copy(dragging=false,epoch=8,clock=502)
        lane.publish(active,target)
        gate.complete(Unit)
        assertEquals(listOf(1L,2L),observed.map{it.clock})
        drain()
        assertEquals(listOf(1L,2L,502L),observed.map{it.clock})
        assertFalse(observed.last().dragging)
        assertEquals(recipe(.3f),observed.last().recipe)
        assertNull(lane.acknowledge(recipe(.3f),7,target))
        owned.cancel();drain();owned.join();lane.close()
        Unit
    }

    @Test fun targetSwitchEpochModelAndRetirementRejectPreviousRequests(){
        val a=Any();val b=Any()
        val lane=StrengthLane117<Any>(true)
        var q=EditorPreviewRequest(recipe(.1f),true,true,33,7)
        lane.publish(q,a)
        assertTrue(lane.offer(q,recipe(.2f),34,7,a){q=it})
        val old=q
        lane.publish(q,b)
        assertNull(lane.acknowledge(q.recipe,7,b))
        assertFalse(lane.offer(old,recipe(.1f),35,7,a){fail()})
        assertFalse(lane.offer(old,recipe(.1f),35,8,b){fail()})
        val other=FinishRecipe(color=ColorLayer(portrait=layer.copy(models="f".repeat(64))))
        assertFalse(lane.offer(old,other,35,7,b){fail()})
        assertTrue(lane.offer(q,recipe(.1f),35,7,b){q=it})
        assertFalse(lane.offer(old,recipe(.3f),36,7,b){fail()})
        lane.close();lane.publish(q,b)
        assertFalse(lane.offer(q,recipe(.4f),36,7,b){fail()})
        assertNull(lane.mailbox.value.first)
    }
}
