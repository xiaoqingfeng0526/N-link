package com.nikonlink.app.camera.liveview.video

import org.junit.Assert.*
import org.junit.Test

class LxGenerationStatsTest {
    private val route = LxBinding(LxBinding.PROFILE, 7, 4, 3)
    private fun packet(g: Long, n: Int) = LxPacket(g, 1, 0, true, ByteArray(n), n)

    @Test fun sameWireTupleReboundAndLateFeedback() {
        val m = VideoMetrics("lx")
        val mode = LxMode(1024, 682, 30, 1, 31)
        fun bind() = LxGenerationMeter(route, 3, LxGenerationMeter.nextBinding(), mode, true)
            .also { m.lxGeneration = it }
        val a = bind()
        val old = LxFrameWindow62(m,a) { false }
        a.opened()
        a.slot(300000)
        a.acknowledged(3)
        a.complete(packet(3, 40960))
        a.queued(packet(3, 40960))
        old.queued(0, 1)
        a.decoded()
        assertTrue(old.release(0))
        old.retire()
        val done = a.finish()
        assertEquals(1L,done.decoded)
        assertEquals(0L,done.rendered)
        val b = bind()
        assertNotEquals(done.bindingId, b.snapshot().bindingId)
        assertNull(b.snapshot().minSlotBytes)
        assertEquals(false,b.snapshot().usbReady)
        val current = LxFrameWindow62(m,b) { false }
        b.opened()
        b.slot(400000)
        b.acknowledged(3)
        b.complete(packet(3, 80))
        b.queued(packet(3, 80))
        current.queued(0, 1)
        b.decoded()
        assertTrue(current.release(0))
        old.rendered(0)
        current.rendered(1)
        assertEquals(0L,m.read().lx!!.rendered)
        current.rendered(0)
        current.rendered(0)
        current.retire()
        assertEquals(1L,m.read().framesRendered)
        assertEquals(1L,m.read().lx!!.rendered)
        assertEquals(80,m.read().lx!!.completePeakBytes)
        assertEquals(400000,m.read().lx!!.minSlotBytes)
        assertEquals(done,a.snapshot())
    }

    @Test fun sameBindingRestartRetainsMinimumButSwitchResetsIt() {
        val binding = LxGenerationMeter.nextBinding()
        val mode = LxMode(3840,2160,30000,1001,51,2097152)
        val a = LxGenerationMeter(route,3,binding,mode,false)
        a.opened()
        a.slot(2400000)
        a.slot(2100000)
        a.complete(packet(3,2097152)) // received but never queued
        a.opened()
        a.slot(3000000)
        val idr = packet(3,424696)
        a.complete(idr)
        a.queued(idr)
        val end = a.finish()
        assertEquals(2,end.decoderStarts)
        assertEquals(2100000,end.minSlotBytes)
        assertEquals(2097152,end.negotiatedMaxAu)
        assertEquals(2097152,end.completePeakBytes)
        assertEquals(424696,end.queuedPeakBytes)
        assertEquals(2L,end.complete)
        assertEquals(1L,end.queued)
        assertNull(end.usbReady)
        val b = LxGenerationMeter(route,4,binding,mode.copy(fpsNum=30,fpsDen=1),false)
        assertTrue(runCatching { b.complete(idr) }.isFailure)
        val next = b.finish()
        assertEquals(end.bindingId,next.bindingId)
        assertNull(next.minSlotBytes)
        assertEquals(0L,next.complete)
        assertEquals(0,next.queuedPeakBytes)
        assertTrue(end.event().contains("fps=30000/1001"))
        assertTrue(next.event().contains("fps=30/1"))
    }

    @Test fun diagnosticRejectedBut157ByteReadsReassemble() {
        var count = 0
        var resets = 0
        fun wire() = Lx65Wire(LxBinding(LxBinding.PROFILE,1,1,3),262144,
            LxFile { _,_,_,_ -> error("unexpected file") },object:LxSink {
                override fun reset(generation:Long) { resets++ }
                override fun packet(au:LxPacket) { count++ }
            })
        assertTrue(runCatching { wire().feed(ByteArray(157)) }.isFailure)
        assertEquals(0,resets)
        assertEquals(0,count)
        val input = checkNotNull(javaClass.getResourceAsStream("/fixtures/lx87/photo.bin")).use { it.readBytes() }
        val stream = wire()
        for(i in input.indices step 157) stream.feed(input,i,minOf(157,input.size-i))
        stream.end()
        assertEquals(1,resets)
        assertEquals(1,count)
    }
}
