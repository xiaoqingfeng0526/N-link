package com.nikonlink.app.ui.processing

import com.nikonlink.app.camera.gallery.studio.finish.*
import org.junit.Assert.*
import org.junit.Test

class Early250Test {
    private fun ev(v:Float)=FinishRecipe(color=ColorLayer(adjust=Adjust(basic=BasicAdjust(exposure=v))))
    private val first=EditorPreviewRequest(ev(.1f),true,true,19,3)
    @Test fun sharedMailboxRequiresPresentationAndAcknowledgesExactlyOnce(){
        val ui=StrengthLane117<Any>(true)
        val lane=Exposure89(ui.mailbox)
        val surface=Any()
        ui.publish(first,surface)
        assertFalse(lane.offer(first,ev(.25f),20,3,surface){fail()})
        lane.presented(surface)
        var seen:EditorPreviewRequest?=null
        assertTrue(lane.offer(first,ev(.25f),21,3,surface){
            assertSame(first,ui.mailbox.value.first)
            seen=it
        })
        assertSame(seen,ui.mailbox.value.first)
        val q=lane.acknowledge(ev(.25f),3,surface)
        val pair=ui.mailbox.value
        lane.publish(q,surface);ui.publish(q,surface)
        assertSame(pair,ui.mailbox.value)
        assertTrue(lane.cancel())
        assertNull(ui.mailbox.value.first)
        assertNull(lane.acknowledge(ev(.25f),3,surface))
        ui.publish(first.copy(dragging=false,epoch=4),surface)
        assertFalse(lane.offer(first,ev(.75f),29,3,surface){fail()})
    }

    @Test fun switchedSurfaceAndClosedWorkerCannotDeliver(){
        val ui=StrengthLane117<Any>(true)
        val lane=Exposure89(ui.mailbox)
        val a=Any()
        val b=Any()
        ui.publish(first,a)
        lane.presented(a)
        assertTrue(lane.offer(first,ev(.2f),21,3,a){})
        val q=requireNotNull(ui.mailbox.value.first)
        lane.publish(q,b);ui.publish(q,b)
        assertNull(lane.acknowledge(ev(.2f),3,b))
        assertFalse(lane.offer(q,ev(.4f),23,3,b){fail()})
        lane.presented(b)
        assertFalse(lane.offer(q,ev(.4f),23,4,b){fail()})
        assertTrue(lane.offer(q,ev(.4f),23,3,b){})
        assertTrue(lane.cancel(true))
        ui.close()
        lane.publish(q,b);lane.presented(b)
        assertFalse(lane.offer(q,ev(.55f),25,3,b){fail()})
        assertNull(ui.mailbox.value.first)
    }
}
