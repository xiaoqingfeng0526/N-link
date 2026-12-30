package com.nikonlink.app.camera.liveview.video
import org.junit.Assert.*
import org.junit.Test

class AfterFinalMonitorChannelsTest {
    private fun n(vararg types:Int):ByteArray=types.flatMap{listOf(0,0,1,(it shl 1),1,0x70)}.map{it.toByte()}.toByteArray()
    @Test fun hevcNeverUsesAnOldEpochOrOpenGopAfterGap(){
        val c=HevcAccessUnits(7,128)
        val idr=n(32,33,34,19);val p=n(1);val cra=n(32,33,34,21)
        assertEquals(HevcAccessUnits.Outcome.STALE,c.offer(6,1,0,idr,idr.size))
        assertEquals(HevcAccessUnits.Outcome.NEED_IDR,c.offer(7,1,0,cra,cra.size))
        assertEquals(HevcAccessUnits.Outcome.READY,c.offer(7,2,33,idr,idr.size))
        var pts=0L
        assertTrue(c.next(1){_,_,p->pts=p})
        assertEquals(33L,pts)
        assertEquals(HevcAccessUnits.Outcome.NEED_IDR,c.offer(7,4,99,p,p.size))
        assertEquals(1L,c.stats().missing)
        assertEquals(HevcAccessUnits.Outcome.READY,c.offer(7,5,132,idr,idr.size))
        c.close()
        assertFalse(c.next(1){_,_,_->fail("old frame after close")})
    }
    @Test fun hevcBackpressureDropsWholeReferenceChain(){
        val c=HevcAccessUnits(1,128)
        val idr=n(32,33,34,19);val p=n(1)
        assertEquals(HevcAccessUnits.Outcome.READY,c.offer(1,1,1,idr,idr.size))
        assertEquals(HevcAccessUnits.Outcome.READY,c.offer(1,2,2,p,p.size))
        assertEquals(HevcAccessUnits.Outcome.READY,c.offer(1,3,3,p,p.size))
        assertEquals(HevcAccessUnits.Outcome.BACKPRESSURE,c.offer(1,4,4,p,p.size))
        assertEquals(HevcAccessUnits.Outcome.NEED_IDR,c.offer(1,5,5,p,p.size))
        assertEquals(HevcAccessUnits.Outcome.INVALID,c.offer(1,6,6,n(19),6))
        assertEquals(HevcAccessUnits.Outcome.READY,c.offer(1,7,7,idr,idr.size))
        val seen=ArrayList<Long>();c.next(1){_,_,x->seen.add(x)};assertEquals(listOf(7L),seen)
    }
    @Test fun latestRawIsOneShotAndValidatesSizeAndEpoch(){
        val c=MonitorColor(MonitorTransfer.SDR,MonitorPrimaries.BT709,MonitorMatrix.BT709,MonitorRange.LIMITED)
        val s=YuvSpec(1508,846,YuvFormat.NV12,Plane(0,1520,1),Plane(1285920,1520,2),
            VisibleCrop(3,5,1501,835),1928880,c)
        val q=LatestRawFrames(9,s)
        val old=ByteArray(s.byteSize){1};val newer=ByteArray(s.byteSize){2}
        assertFalse(q.offer(8,1,old));assertFalse(q.offer(9,1,ByteArray(1)))
        assertTrue(q.offer(9,1,old));assertTrue(q.offer(9,2,newer));assertEquals(1L,q.overwritten.get())
        val input=q.stream()
        runCatching{q.stream()}.onSuccess {fail("second reader")}
        val got=ByteArray(s.byteSize)
        assertEquals(s.byteSize,input.read(got))
        assertEquals(2,got[0].toInt());assertEquals(2,got.last().toInt())
        input.close();assertEquals(-1,input.read(got))
    }
    @Test fun perMinuteSeparatesSamplesAndLateObservations(){
        val q=VideoMetrics("synthetic")
        val anchor=System.nanoTime()
        q.phase="wait"
        q.presented(anchor,anchor+1_000_000)
        q.presented(anchor+110_000_000,anchor+120_000_000)
        q.phase="publish"
        q.presented(anchor+60_100_000_000,anchor+60_300_000_000)
        val s=q.read()
        assertEquals(3L,s.framesRendered)
        assertTrue(s.minuteDelayAndGaps.contains("0:2:1:10:10:1:0:119.0:{wait=1}"))
        assertTrue(s.minuteDelayAndGaps.contains("1:1:200:200:200:1:1:"))
    }
}

