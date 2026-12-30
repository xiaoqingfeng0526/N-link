package com.nikonlink.app.camera.gallery

import com.nikonlink.app.camera.gallery.studio.finish.FinishBatch47
import com.nikonlink.app.camera.gallery.studio.finish.FinishItem47
import com.nikonlink.app.shared.data.QueueRow47
import org.junit.Assert.*
import org.junit.Test

class IntakeFocus219Test {
    private val visit = ManualEpoch186(IntakeWire(IntakeChannel.USB,3),4,5)
    private val file = CameraFile(9,"DSC.NEF",65536,0xb103,1,CameraFileFormat.RAW,
        1734004800000L,captureProof158="123:20241212T120000.1")
    private fun row() = TransferTask(file,TransferTaskStatus.PENDING,
        automatic=AutoOutput(true,false,null,studioQueue=true,usbSession45=3,captureEpoch=4),
        row191=CardRow212(visit))

    @Test fun pausedOrNewVisitDropsNextTap() {
        val focus=IntakeFocus218()
        val a=row()
        val b=row()
        val rows=listOf(a,b)
        val first=focus.stopId219
        repeat(5) { assertTrue(focus.select(b.copy(),rows,visit)) }
        focus.stop219()
        assertNotEquals(first,focus.stopId219)
        assertNull(focus.take(rows,visit))
        assertTrue(focus.select(a.copy(),rows,visit))
        assertNull(focus.take(rows,visit.copy(camera=20)))
        assertNull(focus.take(rows,visit))
    }

    @Test fun retryRevokesSnapshotButPreservesAdmission() {
        val focus=IntakeFocus218()
        val a=row()
        val old=a.snapshot216()
        val items=FinishBatch47(listOf(FinishItem47("job","source","A",true)))
        assertTrue(focus.select(old,listOf(a),visit))
        focus.link(a,"source",visit,items)
        assertEquals(old.rowKey212(),focus.deliveries.value.single().row)
        a.status=TransferTaskStatus.FAILED
        focus.retry219(a)
        a.status=TransferTaskStatus.PENDING
        assertTrue(focus.deliveries.value.isEmpty())
        assertFalse(old.sameRow191(a))
        assertSame(old.automatic,a.automatic)
        assertSame(old.file,a.file)
        assertNull(focus.take(listOf(a),visit))
        assertFalse(focus.select(old,listOf(a),visit))
        assertTrue(focus.select(a.snapshot216(),listOf(a),visit))
        assertSame(a,focus.take(listOf(a),visit))
    }

    @Test fun sameNameNeedsLiveObjectOrCompleteProof() {
        val weak=file.copy(captureProof158=null)
        assertTrue(weak.sameCard219(weak))
        assertFalse(weak.sameCard219(weak.copy()))
        assertFalse(file.sameCard219(weak))
        assertFalse(file.sameCard219(file.copy(captureProof158="123:20241212T120000.2")))
        assertFalse(file.sameCard219(file.copy(storageId=2)))
        assertTrue(file.sameCard219(file.copy()))
    }

    @Test fun advancingJobKeepsExactSourceAndRejectsNewerUnrelatedHead() {
        val focus=IntakeFocus218()
        val item=FinishItem47("job","source","A",true)
        val old=item.copy(ticket="prior",state="done")
        focus.link(row(),"source",visit,FinishBatch47(listOf(old,item)))
        val link=focus.deliveries.value.single()
        val fresh=QueueRow47(item.ticket,item.source,item.name,true,"queued","")
        for(state in listOf("queued","running","blocked_base","done"))
            assertTrue(link.allows219(fresh.copy(state=state)))
        for (bad in listOf(null,fresh.copy(state="failed"),fresh.copy(state="cancelled"),
            fresh.copy(ticket=old.ticket),fresh.copy(ticket="repost"),fresh.copy(source="B"),
            fresh.copy(automatic=false))) assertFalse(link.allows219(bad))
    }
}
