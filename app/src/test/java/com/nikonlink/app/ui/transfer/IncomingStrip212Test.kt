package com.nikonlink.app.ui.transfer

import com.nikonlink.app.camera.gallery.*
import org.junit.Assert.*
import org.junit.Test

class IncomingStrip212Test {
    private val visit=ManualEpoch186(IntakeWire(IntakeChannel.USB,45),77,3)
    private fun arrival(handle:Int) = TransferTask(
        CameraFile(handle,"DSC0001.NEF",5000L,0,88,CameraFileFormat.RAW),
        TransferTaskStatus.DOWNLOADING,automatic=AutoOutput(false,true,null,usbSession45=45,captureEpoch=77),
        row191=CardRow212(visit))

    @Test fun fileNamesDoNotBindTicksOrOverwriteSiblings() {
        val x=arrival(5)
        val y=arrival(6)
        val shown=arriving212(listOf(x,y,x.copy()),visit)
        assertEquals(2,shown.size)
        val reading=TransferState.Downloading(x.file,2500,5000)
        assertEquals(50,shown.first().download212(reading)?.percent)
        assertNull(shown.last().download212(reading)?.percent)
        assertNull(x.download212(TransferState.Downloading(x.file.copy(),2500,5000))?.percent)
    }

    @Test fun excludesOldCardAndHandsOffToProcessing() {
        val row=arrival(9)
        val batch=listOf(row)
        assertTrue(arriving212(batch,null).isEmpty())
        assertTrue(arriving212(batch,visit.copy(card=4)).isEmpty())
        assertTrue(arriving212(batch,visit.copy(wire=IntakeWire(IntakeChannel.USB,46))).isEmpty())
        assertTrue(arriving212(batch,visit.copy(wire=IntakeWire(IntakeChannel.WIFI,45))).isEmpty())
        assertTrue(arriving212(listOf(row.copy(automatic=null)),visit).isEmpty())
        val saved=listOf(row.copy(outputPath="content://test/output"))
        assertEquals(saved,arriving212(saved,visit))
        assertEquals(saved,arriving212(saved,visit){it=="content://test/another"})
        assertTrue(arriving212(saved,visit){it=="content://test/output"}.isEmpty())
        for(end in listOf(TransferTaskStatus.COMPLETED,TransferTaskStatus.CANCELLED,TransferTaskStatus.FAILED)){
            assertTrue(arriving212(listOf(row.copy(status=end)),visit).isEmpty())
        }
    }
}
