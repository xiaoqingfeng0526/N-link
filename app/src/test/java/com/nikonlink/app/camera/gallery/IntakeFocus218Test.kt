package com.nikonlink.app.camera.gallery

import com.nikonlink.app.camera.gallery.studio.finish.FinishBatch47
import com.nikonlink.app.camera.gallery.studio.finish.FinishItem47
import org.junit.Assert.*
import org.junit.Test

class IntakeFocus218Test {
    private val visit = ManualEpoch186(IntakeWire(IntakeChannel.USB, 3), 4, 5)
    private val photo = CameraFile(9, "A.NEF", 65536, 0xb103, 1, CameraFileFormat.RAW,
        1734004800000L, captureProof158 = "123:20241212T120000.1")
    private fun row() = TransferTask(photo, TransferTaskStatus.PENDING,
        automatic = AutoOutput(true, false, null, studioQueue = true, usbSession45 = 3, captureEpoch = 4),
        row191 = CardRow212(visit))

    @Test fun latestTapOnlySameOwnerAndVisit() {
        val p = IntakeFocus218()
        val a = row()
        val b = row()
        val rows = listOf(a,b)
        assertFalse(p.select(row(),rows,visit))
        assertFalse(p.select(a.copy(file=photo.copy(storageId=2)),rows,visit))
        assertTrue(p.select(a.copy(),rows,visit))
        assertTrue(p.select(b.copy(),rows,visit))
        assertSame(b,p.take(rows,visit))
        assertNull(p.take(rows,visit))
        assertTrue(p.select(b.copy(),rows,visit))
        assertNull(p.take(rows,visit.copy(card=6)))
        assertTrue(p.select(b.copy(),rows,visit))
        assertNull(p.take(listOf(a,row()),visit))
    }

    @Test fun emptyOrChangedTicketIsNotAContinuation() {
        val p = IntakeFocus218()
        val a = row()
        val item = FinishItem47("ticket","file:///A","A.NEF",true)
        val batch = FinishBatch47(listOf(item))
        p.link(a,item.source,visit,batch)
        val link = p.deliveries.value.single()
        assertTrue(link.matches(photo))
        assertFalse(link.matches(photo.copy(storageId=2)))
        assertFalse(link.matches(photo.copy(captureProof158=null)))
        assertFalse(link.matches(photo.copy(captureProof158="124:20241212T120000.1")))
        assertEquals(item,link.active(batch))
        for (other in listOf(item.copy(state="done"),item.copy(ticket="other"),
            item.copy(automatic=false),item.copy(source="file:///B")))
            assertNull(link.active(FinishBatch47(listOf(other))))
    }
}
