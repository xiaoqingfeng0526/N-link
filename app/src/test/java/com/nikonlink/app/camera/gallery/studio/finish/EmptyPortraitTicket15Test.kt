package com.nikonlink.app.camera.gallery.studio.finish

import com.nikonlink.portrait.api.FrameKey
import com.nikonlink.portrait.api.Outcome
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CancellationException

class EmptyPortraitTicket15Test {
    private val frame = FrameKey("a".repeat(64), 4016, 6016, 6, "off","neutral")
    private val epoch = PortraitHost.exportModelGeneration12()
    private fun session(outcome: Outcome, generation: Long? = epoch) =
        PortraitHost.Session(null,null,frame,outcome,modelEpoch12=generation)

    @Test fun copyOnlyConfirmedNoFace() {
        for (o in Outcome.values()) if (o != Outcome.NO_FACE) {
            assertNull(session(o).copyNoFaceForTicket(epoch,{}))
        }
        assertNull(session(Outcome.NO_FACE,null).copyNoFaceForTicket(epoch,{}))
        val original=session(Outcome.NO_FACE)
        assertNull(original.copyNoFaceForTicket(epoch+1,{}))
        var warnings=0
        val copy=requireNotNull(original.copyNoFaceForTicket(epoch,{}){warnings++})
        original.close()
        assertEquals(frame,copy.frame)
        assertEquals(Outcome.NO_FACE,copy.outcome)
        assertTrue(copy.faces.isEmpty())
        assertEquals(1,warnings)
        copy.close()
        assertTrue(runCatching{original.copyNoFaceForTicket(epoch,{})}.exceptionOrNull() is IllegalStateException)
    }

    @Test fun cancelledOrStaleNeverBecomesAValidTicket() {
        val original=session(Outcome.NO_FACE)
        var probes=0
        val cancel=runCatching { original.copyNoFaceForTicket(epoch,{if(++probes==2)throw CancellationException()}) }
        assertTrue(cancel.exceptionOrNull() is CancellationException)
        val stale=session(Outcome.NO_FACE,epoch-1)
        assertTrue(runCatching { stale.copyNoFaceForTicket(epoch-1,{}) }.exceptionOrNull() is PortraitHost.Unavailable)
    }
}
