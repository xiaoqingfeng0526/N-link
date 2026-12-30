package com.nikonlink.app.camera.gallery

import com.nikonlink.app.camera.gallery.studio.finish.FinishBatch47
import com.nikonlink.app.camera.gallery.studio.finish.FinishItem47
import com.nikonlink.app.shared.data.QueueRow47
import org.junit.Assert.*
import org.junit.Test

class Focus233Test {
    private val visit = ManualEpoch186(IntakeWire(IntakeChannel.USB,3),4,5)
    private val file = CameraFile(9,"DSC.NEF",65536,0xb103,1,CameraFileFormat.RAW,
        1734004800000L,captureProof158="123:20241212T120000.1")
    private fun row() = TransferTask(file,TransferTaskStatus.PENDING,
        automatic=AutoOutput(true,false,null,studioQueue=true,usbSession45=3,captureEpoch=4),
        row191=CardRow212(visit))


    @Test fun pauseExpiresTheCallbackButKeepsOnlyTheSameVisit() {
        for (event in listOf("same","card","camera","wire","cancel","retry","replacement")) {
            val focus=IntakeFocus218()
            val selected=row()
            val other=row()
            val before=focus.stopId219
            assertTrue(focus.select(selected.snapshot216(),listOf(selected,other),visit))
            focus.pause233(other)
            focus.pause233(null)
            assertNotEquals(before,focus.stopId219)
            val eligible=when(event) {
                "card"->visit.copy(card=6)
                "camera"->visit.copy(camera=5)
                "wire"->visit.copy(wire=IntakeWire(IntakeChannel.USB,7))
                else->visit
            }
            if(event=="cancel")focus.stop219()
            if(event=="retry")focus.retry219(selected)
            val rows=if(event=="replacement")listOf(row(),other) else listOf(selected,other)
            val offered=focus.take(rows,eligible)
            if(event=="same")assertSame(selected,offered) else assertNull(event,offered)
            assertNull(focus.take(rows,visit))
        }
    }

    @Test fun tapOnCurrentOverridesPreviousChoiceButCannotFollowOtherWork() {
        for (event in listOf("same","another","retry","done","remove","otherVisit")) {
            val focus=IntakeFocus218()
            val a=row().also{it.status=TransferTaskStatus.DOWNLOADING}
            val b=row()
            val rows=listOf(a,b)
            assertTrue(focus.select(b.snapshot216(),rows,visit))
            assertTrue(focus.select(a.snapshot216(),rows,visit))
            if(event=="done")a.status=TransferTaskStatus.COMPLETED
            if(event=="retry")focus.retry219(a)
            if(event=="remove")focus.stop219()
            focus.pause233(if(event=="another")b else a)
            a.status=TransferTaskStatus.PENDING
            val result=focus.take(rows,if(event=="otherVisit")visit.copy(camera=6) else visit)
            if(event=="same")assertSame(a,result) else assertNull(event,result)
            assertNull(focus.take(rows,visit))
        }
    }

    @Test fun inFlightCanOnlyResumeKnownPendingOrder() {
        val focus=IntakeFocus218()
        val a=row()
        val b=row()
        val rows=listOf(a,b)
        assertTrue(focus.select(a.snapshot216(),rows,visit))
        a.admission131=kotlinx.coroutines.CompletableDeferred()
        focus.pause233(null)
        assertNull(focus.take(rows,visit))
        a.admission131!!.complete("ok")
        assertSame(a,focus.take(rows,visit))
        a.status=TransferTaskStatus.DOWNLOADING
        assertTrue(focus.select(b.snapshot216(),rows,visit))
        focus.pause233(a)
        a.status=TransferTaskStatus.PENDING
        assertSame(b,focus.take(rows,visit))
        assertNull(focus.take(rows,visit))
    }
}
