package com.nikonlink.app.camera.gallery

import com.nikonlink.app.camera.gallery.studio.finish.AutoDelivery11
import com.nikonlink.app.camera.gallery.studio.finish.FinishRecipe
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class PairConflict159Test {
    private val a = "100:20241212T120000.1"
    private val changed = listOf("100:20241212T120000.9", "900:20241212T120000.1")
    private val j=CameraFile(41,"A.JPG",120,0x3801,1,CameraFileFormat.JPEG,1734000000000L,captureProof158=a)
    private val r=j.copy(handle=42,fileName="A.NEF",format=CameraFileFormat.RAW,formatCode=0xb103,size=200)
    private val camera=UsbBody47(5,rawHash47("usb:body"))
    private fun source(file:CameraFile)=RawSource47(camera.digest,file,rawHash47("old bytes"))
    private inner class Card : RawCardPort47 {
        var files=listOf(j,r)
        override fun body()=camera
        override suspend fun handles(card:Int)=files.mapTo(linkedSetOf()){it.handle}
        override suspend fun info(handle:Int)=files.singleOrNull{it.handle==handle}
        override suspend fun names()=files
    }
    @Test fun conflictingObjectInfoIsNotAnExposurePair()=runBlocking {
        for(proof in listOf(a,null)+changed) {
            val raw=r.copy(captureProof158=proof)
            val card=listOf(raw,j)
            val same=proof==null || proof==a
            val plan=planCameraIntake(CameraIntakeOrigin.CAPTURE,card,true,true,AutoOutput.Mode.BOTH,
                FinishRecipe(),"DCIM","usb:body",delivery=AutoDelivery11.BOTH)
            val paired=plan.outputs.values.any{it.pairedDeliveryGroup!=null}
            val cardRead=RawCardBatch47(Card().apply { files=card })
            val located=runCatching{cardRead.locate(source(j.copy(captureProof158=null)))}.isSuccess
            val rawOnly=rawSelection47(listOf(j),card).isNotEmpty()
            println("proof=$proof autoPair=$paired locate=$located indirectRAW=$rawOnly")
            assertEquals(same,paired)
            assertEquals(same,located)
            assertEquals(same,rawOnly)
            assertEquals(listOf(raw),rawSelection47(listOf(raw),card))
            assertEquals(2,plan.files.size)
        }
    }
    @Test fun usbCompletionAndDirectReadMustObserveKnownChanges()=runBlocking {
        for(proof in changed) {
            val switched=r.copy(captureProof158=proof)
            val port=Card()
            val req=DirectRawRead47(port,5)
            val fromMtp=r.copy(captureProof158=null)
            req.verify(fromMtp)
            port.files=listOf(j,switched)
            val direct=runCatching{req.verify(fromMtp)}.isSuccess
            val accepted=acceptsUsbDownload46(r,switched,r.size,false,5,5)
            val cardDelete=unchangedRaw47(r,switched)
            println("swap=$proof accepted=$accepted direct=$direct cardDelete=$cardDelete")
            assertFalse(accepted)
            assertFalse(direct)
            assertFalse(cardDelete)
            assertTrue(acceptsUsbDownload46(r,fromMtp,r.size,false,5,5))
            assertTrue(acceptsUsbDownload46(r,r,r.size,false,5,5))
        }
    }
    @Test fun matchingIntentPinsFreshJpegEvenForPreProofReceipt()=runBlocking {
        for(changeJpeg in listOf(true,false)) for(proof in changed) {
            val port=Card()
            val read=RawCardBatch47(port)
            val selected=read.locate(source(j.copy(captureProof158=null)))
            read.confirm(selected)
            port.files=if(changeJpeg)listOf(j.copy(captureProof158=proof),r) else listOf(j,r.copy(captureProof158=proof))
            val result=runCatching{read.confirm(selected)}
            println("jpeg=$changeJpeg confirmAllowed="+result.isSuccess)
            assertTrue(result.exceptionOrNull() is IllegalStateException)
        }
    }
    @Test fun cameraScopeNeverConfusesSimilarSlots() {
        val raw=r.copy(storageId=2,captureProof158=changed.last())
        assertTrue(RawJpegPairing.plan(listOf(raw,j)).isEmpty)
        assertFalse(RawJpegPairing.plan(listOf(raw,j),mapOf(j.handle to "event",raw.handle to "event")).isEmpty)
    }
}
