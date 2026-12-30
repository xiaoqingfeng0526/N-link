package com.nikonlink.app.camera.liveview.video

import org.junit.Assert.*
import org.junit.Test

class LxFrameWindow62Test {
    private var ticks=0
    private val metrics=VideoMetrics("lx65") { ticks++ }
    private val frames=LxFrameWindow62(metrics) { false }
    private fun depth()=metrics.exportBacklog(true)
    private fun release(i:Int,window:LxFrameWindow62=frames,ns:Long=System.nanoTime()) {
        window.queued(i.toLong(),ns)
        assertTrue(window.release(i.toLong()))
    }

    @Test fun fiveMissesDoNotKeepPressureOrForgePresentation() {
        repeat(155) {
            release(it)
            if(it>=5) {
                frames.rendered(it.toLong())
                assertEquals(0L,depth())
                assertFalse(frames.awaitingFeedback())
            } else assertEquals(it+1L,depth())
        }
        assertEquals(150,ticks)
        assertEquals(150L,metrics.rendered.get())
    }

    @Test fun lateDuplicatesDoNotPayForTheStalledTailOrRefreshCadence() {
        repeat(6) { release(it) }
        frames.rendered(5)
        repeat(2) { release(6+it,ns=System.nanoTime()-1_100_000_000L) }
        assertEquals(-1L,depth())
        for(i in 4 downTo 0)repeat(2) { frames.rendered(i.toLong()) }
        assertEquals(-1L,depth())
        assertEquals(6L,metrics.rendered.get())
        assertEquals(1,ticks)
        assertTrue(frames.awaitingFeedback())
        frames.rendered(7)
        assertEquals(0L,depth())
        assertEquals(2,ticks)
    }

    @Test fun decoderSwitchReusesZeroPtsWithoutCreditingOldCallbacks() {
        release(0)
        frames.retire()
        val next=LxFrameWindow62(metrics) { false }
        release(0,next)
        frames.rendered(0)
        frames.retire()
        assertEquals(1L,depth())
        assertEquals(0,ticks)
        next.rendered(0)
        next.rendered(0)
        assertEquals(0L,depth())
        assertEquals(1,ticks)
        assertEquals(1L,metrics.rendered.get())
    }

    @Test fun silentSurfaceKeepsPressureAndEvictedCallbacksStayUncredited() {
        repeat(180) { release(it) }
        assertEquals(128L,depth())
        repeat(52) { frames.rendered(it.toLong()) }
        assertEquals(128L,depth())
        assertEquals(0,ticks)
        frames.rendered(179)
        assertEquals(0L,depth())
        assertEquals(1,ticks)
    }

    @Test fun discardedOrOutOfOrderDecodesCannotBePresented() {
        release(0)
        frames.queued(1,System.nanoTime())
        assertEquals(2L,depth())
        frames.discardPending()
        assertTrue(frames.needsRestart)
        assertEquals(1L,depth())
        assertFalse(frames.release(1))
        assertFalse(frames.needsRestart)
        frames.rendered(1)
        frames.rendered(0)
        assertEquals(1,ticks)
        frames.queued(2,System.nanoTime())
        frames.queued(3,System.nanoTime())
        assertFalse(frames.release(3))
        assertFalse(frames.release(2))
        assertTrue(frames.needsRestart)
        assertEquals(0L,depth())
        assertEquals(1L,metrics.rendered.get())
    }

    @Test fun nonLxRoutesKeepLifetimeAccounting() {
        metrics.offered.addAndGet(7L)
        metrics.presented(1,2)
        assertEquals(6L,metrics.exportBacklog(false))
        assertEquals(0L,depth())
        assertEquals(1,ticks)
    }
}
